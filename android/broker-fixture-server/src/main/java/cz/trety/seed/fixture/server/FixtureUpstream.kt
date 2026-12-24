package cz.trety.seed.fixture.server

import cz.trety.seed.broker.*
import cz.trety.seed.security.CredentialResult
import cz.trety.seed.security.TrustedCredentialUse
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.buffer
import okio.source
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Serial, loopback-only synthetic HTTP peer. No proxy, redirects, recording or external DNS.
 * A stalled connection must actually close before the next request can succeed. */
internal class FixtureUpstream : Closeable {
    private val secret = "synthetic-${UUID.randomUUID()}"
    private val listener = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${listener.localPort}/fixture".toHttpUrl()
    @Volatile private var active: Socket? = null
    private var observedClose = false

    init {
        thread(isDaemon = true, name = "synthetic-upstream") {
            while (!listener.isClosed) {
                try {
                    listener.accept().use { socket ->
                        active = socket
                        if (!listener.isClosed) serve(socket)
                    }
                } catch (_: Exception) {
                    // A malformed local connection never produces a success response.
                } finally { active = null }
            }
        }
    }

    fun client(): OpenRouterClient = OpenRouterClient.forTest(object : TrustedCredentialUse {
        override fun use(providerId: String, block: (ByteArray) -> Unit): CredentialResult {
            check(providerId == "openrouter")
            val bytes = secret.toByteArray()
            try { block(bytes) } finally { bytes.fill(0) }
            return CredentialResult.OK
        }
    }, url, BrokerConfig())

    private fun serve(socket: Socket) {
        socket.soTimeout = 2000
        val input = socket.source().buffer()
        // Bound the entire request, not just idle time between unauthenticated bytes.
        input.timeout().deadline(2, TimeUnit.SECONDS)
        require(input.readUtf8LineStrict(128) == "POST /fixture HTTP/1.1")
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = input.readUtf8LineStrict(1024)
            if (line.isEmpty()) break
            require(headers.size < 32 && ':' in line)
            require(headers.put(line.substringBefore(':').lowercase(), line.substringAfter(':').trim()) == null)
        }
        require(headers["authorization"] == "Bearer $secret")
        val size = headers.getValue("content-length").toLong()
        require(size in 1..262144)
        val body = BoundedJson.obj(BoundedJson.parse(input.readByteArray(size)))
        require(body["model"] == "test-model" && body["stream"] == true)
        val messages = BoundedJson.array(body["messages"]).map(BoundedJson::obj)
        // The real CLI prepends its system prompt. Only a single synthetic user turn is accepted.
        require(messages.size == 1 || (messages.size == 2 && messages.first()["role"] == "system"))
        require(messages.last()["role"] == "user")
        val prompt = messages.last()["content"]
        val text = when (prompt) {
            "hello" -> "hello"
            "stall" -> "started"
            "check" -> if (observedClose) "closed" else "unexpected"
            else -> return
        }
        observedClose = false
        val output = socket.getOutputStream()
        output.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".toByteArray())
        output.write("data: {\"choices\":[{\"delta\":{\"content\":\"$text\"}}]}\n\n".toByteArray())
        if (prompt == "stall") {
            output.flush()
            input.timeout().deadline(10, TimeUnit.SECONDS)
            socket.soTimeout = 10000
            observedClose = input.exhausted()
        } else {
            output.write("data: {\"choices\":[{\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n".toByteArray())
        }
    }

    override fun close() {
        try { listener.close() } finally { active?.close() }
    }
}
