package cz.trety.seed.broker

import cz.trety.seed.ipc.Limits
import cz.trety.seed.security.CredentialResult
import cz.trety.seed.security.ProviderRegistry
import cz.trety.seed.security.TrustedCredentialUse
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import java.io.Closeable
import java.util.concurrent.TimeUnit

/** The per-call ceiling never extends a session or grant. */
internal data class BrokerConfig(val overallMillis: Long = Limits.INFERENCE_MILLIS, val readMillis: Long = 30000,
    val connectMillis: Long = 10000, val writeMillis: Long = 10000) {
    init { require(overallMillis in 1..Limits.INFERENCE_MILLIS && readMillis in 1..30000 && connectMillis in 1..10000 && writeMillis in 1..10000) }
}

/** One bounded socket cancellation slot. Late registration cancels immediately. */
internal class BrokerCancellation {
    @Volatile var cancelled = false; private set
    private var socket: (() -> Unit)? = null
    fun register(action: () -> Unit) {
        val cancel = synchronized(this) { if (cancelled) true else { socket = action; false } }
        if (cancel) action()
    }
    fun clear() { synchronized(this) { socket = null } }
    fun cancel() {
        val action = synchronized(this) { cancelled = true; socket.also { socket = null } }
        runCatching { action?.invoke() }
    }
    fun check() { if (cancelled) throw BrokerFailure() }
    override fun toString() = "BROKER_CANCELLATION"
}

/** Private client: no shared ApiModule interceptors, redirects, retries or caller destinations. */
internal class OpenRouterClient private constructor(private val keys: TrustedCredentialUse, private val url: HttpUrl,
    config: BrokerConfig, loopback: Boolean = false) : Closeable {
    constructor(keys: TrustedCredentialUse, config: BrokerConfig = BrokerConfig()) : this(keys, ProviderRegistry.resolve("openrouter")!!.chatUrl.toHttpUrl(), config)
    private val client = OkHttpClient.Builder().apply {
        if (loopback) proxy(java.net.Proxy.NO_PROXY).socketFactory(DirectFixtureSockets)
    }.followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(config.connectMillis,TimeUnit.MILLISECONDS).readTimeout(config.readMillis,TimeUnit.MILLISECONDS)
        .writeTimeout(config.writeMillis,TimeUnit.MILLISECONDS).callTimeout(config.overallMillis,TimeUnit.MILLISECONDS).build()
    fun stream(body: String, cancellation: BrokerCancellation, authorized: () -> Boolean, emit: (String) -> Unit) {
        try {
            cancellation.check()
            // Vault lock is held ONLY here, not during call creation, execution or streaming.
            var authorization: String? = null
            val result = keys.use("openrouter") { authorization = "Bearer " + String(it,Charsets.US_ASCII) }
            if (result != CredentialResult.OK) throw BrokerFailure()
            cancellation.check()
            val request = Request.Builder().url(url).header("Authorization",authorization ?: throw BrokerFailure())
                .header("Accept","text/event-stream").post(body.toRequestBody("application/json".toMediaType())).build()
            authorization = null
            val call = client.newCall(request)
            cancellation.register(call::cancel)
            // Lookup can block. Recheck outside the vault lock, not just on a watchdog tick.
            if (!authorized()) throw BrokerFailure()
            cancellation.check()
            call.execute().use { response ->
                if (response.code != 200) throw BrokerFailure()
                val source = response.body?.source() ?: throw BrokerFailure()
                SseDecoder(source,cancellation,emit).read()
            }
        } catch (_: Exception) {
            emit(if (cancellation.cancelled) ProviderErrorSanitizer.CANCELLED else ProviderErrorSanitizer.UPSTREAM)
        } finally { cancellation.clear() }
    }
    override fun close() { client.dispatcher.cancelAll(); client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }
    override fun toString() = "OPENROUTER_CLIENT"
    companion object {
        /** Synthetic fixtures only. Never route loopback requests via a system proxy. */
        fun forTest(keys: TrustedCredentialUse, url: HttpUrl, config: BrokerConfig): OpenRouterClient {
            require(url.host == "localhost" || url.host == "127.0.0.1" || url.host == "::1")
            return OpenRouterClient(keys, url, config, loopback = true)
        }
    }
}

// Disabling OkHttp's HTTP proxy alone still allows JVM sockets to use a SOCKS proxy.
// OkHttp connects an unbound socket; don't support other creation modes in the fixture.
private object DirectFixtureSockets : javax.net.SocketFactory() {
    override fun createSocket() = java.net.Socket(java.net.Proxy.NO_PROXY)
    override fun createSocket(host: String, port: Int): Nothing = error("Unexpected socket mode")
    override fun createSocket(host: java.net.InetAddress, port: Int): Nothing = error("Unexpected socket mode")
    override fun createSocket(host: String, port: Int, local: java.net.InetAddress, localPort: Int): Nothing = error("Unexpected socket mode")
    override fun createSocket(host: java.net.InetAddress, port: Int, local: java.net.InetAddress, localPort: Int): Nothing = error("Unexpected socket mode")
}

private class SseDecoder(private val source: BufferedSource, private val cancel: BrokerCancellation, private val emit: (String) -> Unit) {
    private var bytes = 0; private var frames = 0; private var done = false; private var finish: String? = null
    private fun event(type: String, vararg fields: Pair<String,Any?>) = emit(BoundedJson.encode(linkedMapOf("type" to type, *fields)) + "\n")
    private fun line(): String? {
        val buffer = okio.Buffer()
        while (true) {
            cancel.check()
            if (source.exhausted()) {
                if (buffer.size != 0L) throw BrokerFailure()
                return null
            }
            val b = source.readByte(); if (++bytes > 4_194_304) throw BrokerFailure()
            if (b.toInt() == 10) {
                val raw = buffer.readByteArray()
                val end = if (raw.isNotEmpty() && raw.last().toInt() == 13) raw.size-1 else raw.size
                return strictText(raw.copyOf(end))
            }
            buffer.writeByte(b.toInt()); if (buffer.size > 16384) throw BrokerFailure()
        }
    }
    private fun strictText(bytes: ByteArray): String {
        try { return Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
        catch (_: Exception) { throw BrokerFailure() }
    }
    fun read() {
        var data = StringBuilder(); var errorEvent = false
        while (true) {
            val line = line() ?: break
            if (line.isEmpty()) {
                if (errorEvent) throw BrokerFailure()
                if (data.isNotEmpty()) {
                    if (++frames > 4096) throw BrokerFailure()
                    chunk(data.toString().dropLast(1))
                    if (done) {
                        cancel.check(); event("success","finish_reason" to finish)
                        return
                    }
                    data = StringBuilder()
                }
                errorEvent = false
            } else if (!line.startsWith(":")) {
                val field = line.substringBefore(':'); var value = line.substringAfter(':',"")
                if (value.startsWith(" ")) value = value.drop(1)
                when (field) {
                    "data" -> { data.append(value).append('\n'); if (data.length > 65536) throw BrokerFailure() }
                    "event" -> if (value == "error") errorEvent = true
                }
            }
        }
        throw BrokerFailure()
    }
    private fun chunk(data: String) {
        if (done) throw BrokerFailure()
        if (data == "[DONE]") { if (finish == null) throw BrokerFailure(); done = true; return }
        val root = BoundedJson.obj(BoundedJson.parse(data.toByteArray(),65536))
        if (root.containsKey("error")) throw BrokerFailure()
        val choices = BoundedJson.array(root["choices"])
        if (choices.size > 1) throw BrokerFailure()
        choices.forEach { choice ->
            val c = BoundedJson.obj(choice)
            if (c.containsKey("error")) throw BrokerFailure()
            c["index"]?.let { if (BoundedJson.integer(it,0) != 0) throw BrokerFailure() }
            val reason = c["finish_reason"]?.let { BoundedJson.text(it,32) }
            if (reason != null && reason !in setOf("stop","length","tool_calls","content_filter")) throw BrokerFailure()
            val delta = c["delta"]?.let { BoundedJson.obj(it) } ?: emptyMap()
            if (delta.keys.any { it in setOf("reasoning","reasoning_content","reasoning_details","images","audio") && delta[it] != null && delta[it] != "" && delta[it] != emptyList<Any>() }) throw BrokerFailure()
            if (delta.containsKey("error")) throw BrokerFailure()
            delta["role"]?.let { if (it != "assistant") throw BrokerFailure() }
            val text = delta["content"]?.let { BoundedJson.text(it) }
            val calls = delta["tool_calls"]?.let { BoundedJson.array(it) } ?: emptyList<Any>()
            if (finish != null && (!text.isNullOrEmpty() || calls.isNotEmpty() || reason != null && reason != finish)) throw BrokerFailure()
            if (!text.isNullOrEmpty()) event("text","text" to text)
            if (calls.size > 32) throw BrokerFailure()
            calls.forEach { item ->
                val call = BoundedJson.obj(item); val index = BoundedJson.integer(call["index"],31)
                if (call["type"] != null && call["type"] != "function") throw BrokerFailure()
                val fn = call["function"]?.let { BoundedJson.obj(it) } ?: emptyMap()
                val out = linkedMapOf<String,Any?>("type" to "tool_delta","index" to index)
                call["id"]?.let { out["id"] = BoundedJson.text(it,128) }
                fn["name"]?.let { out["name"] = BoundedJson.text(it,64) }
                fn["arguments"]?.let { out["arguments"] = BoundedJson.text(it,32768) }
                emit(BoundedJson.encode(out)+"\n")
            }
            if (reason != null) finish = reason
        }
        root["usage"]?.let { value ->
            val usage = BoundedJson.obj(value)
            event("usage", "input_tokens" to BoundedJson.integer(usage["prompt_tokens"],8_388_608),
                "output_tokens" to BoundedJson.integer(usage["completion_tokens"],8_388_608),
                "total_tokens" to BoundedJson.integer(usage["total_tokens"],8_388_608))
        }
    }
}
