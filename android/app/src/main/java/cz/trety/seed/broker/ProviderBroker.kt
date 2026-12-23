package cz.trety.seed.broker

import cz.trety.seed.ipc.InferenceStream
import cz.trety.seed.ipc.Limits
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class BrokerRequest(val session: String, val request: String, val grant: String,
    val provider: String, val model: String, val inputBytes: Int, val outputBytes: Int, val timeoutMillis: Long) {
    override fun toString() = "BROKER_REQUEST"
}

/** Additive kernel. No production service activates it. */
internal class ProviderBroker(private val grants: InferenceGrantStore,
    private val live: (Int,String)->Boolean, private val client: OpenRouterClient,
    private val config: BrokerConfig = BrokerConfig(), private val clock: () -> Long = { System.nanoTime()/1_000_000 }) : Closeable {
    private class Work(val uid: Int, val request: BrokerRequest, val channel: InferenceStream,
        val lease: InferenceGrantStore.Lease, val deadline: Long, now: Long) {
        @Volatile var progress = now
        val cancel = BrokerCancellation()
        fun stop() { cancel.cancel(); runCatching { channel.cancel() } }
    }
    private val active = HashMap<Triple<Int,String,String>,Work>()
    private var closed = false
    private val workers = ThreadPoolExecutor(2,2,0,TimeUnit.MILLISECONDS,SynchronousQueue(),
        { r -> Thread(r,"native-broker").apply { isDaemon=true } })
    private val watcher = Executors.newSingleThreadScheduledExecutor { r -> Thread(r,"native-broker-watch").apply { isDaemon=true } }
    init { watcher.scheduleWithFixedDelay({
        val snapshot = synchronized(this) { active.values.toList() }
        snapshot.forEach { work -> if (!valid(work)) work.stop() }
    },10,10,TimeUnit.MILLISECONDS) }
    private fun session(uid: Int, session: String) = try { live(uid,session) } catch (_: Exception) { false }
    private fun valid(work: Work, now: Long = clock()) = !work.cancel.cancelled && now < work.deadline &&
        now - work.progress < config.readMillis && work.lease.valid() && session(work.uid,work.request.session) &&
        try { work.channel.connected() } catch (_: Exception) { false }

    /** Only the verified Binder caller supplies observedUid. Allocate private, nonblocking
     * pipes after reservation; the allocator must clean up partial construction on failure.
     * Success returns a handle for marshalling only. IO and closure belong to the worker. */
    @Synchronized fun <T : InferenceStream> open(observedUid: Int, request: BrokerRequest, allocate: () -> T): T? {
        val start = clock()
        if (closed || request.inputBytes !in 1..Limits.INFERENCE_INPUT_BYTES ||
            request.outputBytes !in 1..Limits.OUTPUT_BYTES.toInt() || request.timeoutMillis !in 1..config.overallMillis ||
            !session(observedUid,request.session)) return null
        val lease = grants.reserve(observedUid,request.session,request.grant,request.request,request.provider,request.model)
            ?: return null
        val channel = try { allocate() } catch (_: Exception) {
            lease.close()
            return null
        }
        val key = Triple(observedUid,request.session,request.request)
        val work = Work(observedUid,request,channel,lease,start + request.timeoutMillis,start)
        fun reject(): T? {
            work.stop()
            try { channel.close() } catch (_: Exception) { } finally { lease.close() }
            return null
        }
        if (closed || !valid(work)) return reject()
        active[key] = work
        try {
            workers.execute {
                var output = 0
                fun recordProgress() {
                    // A late IO completion must not renew an already expired idle window.
                    val now = clock()
                    if (!valid(work, now)) throw BrokerFailure()
                    work.progress = now
                }
                fun emit(event: String) {
                    if (!valid(work)) throw BrokerFailure()
                    val bytes = event.toByteArray(Charsets.UTF_8)
                    if (bytes.size > request.outputBytes-output) throw BrokerFailure()
                    // Charge the WHOLE frame before IO: partial write failures must not create extra error capacity.
                    output += bytes.size
                    try { channel.write(bytes) }
                    catch (_: Exception) { work.stop(); throw BrokerFailure() }
                    recordProgress()
                }
                try {
                    val input = java.io.ByteArrayOutputStream(); val buffer = ByteArray(4096)
                    while (true) {
                        if (!valid(work)) throw BrokerFailure()
                        val n = channel.read(buffer)
                        if (n == -1) break
                        if (n !in 1..buffer.size || n > request.inputBytes-input.size()) throw BrokerFailure()
                        recordProgress()
                        input.write(buffer,0,n)
                    }
                    val body = InferenceSchema.parse(input.toByteArray(),request.model,lease.maxTokens)
                    if (!valid(work)) throw BrokerFailure()
                    client.stream(body, work.cancel, { valid(work) }, ::emit)
                } catch (_: Exception) {
                    // Never exceed output cap, even to append a terminal failure.
                    runCatching { emit(if (work.cancel.cancelled) ProviderErrorSanitizer.CANCELLED else ProviderErrorSanitizer.REJECTED) }
                } finally {
                    runCatching { channel.close() }
                    synchronized(this) { if (active[key] === work) active.remove(key); lease.close() }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            if (active[key] === work) active.remove(key)
            return reject()
        }
        return channel
    }
    @Synchronized fun cancel(observedUid: Int, session: String, request: String) { active[Triple(observedUid,session,request)]?.stop() }
    @Synchronized fun activeCount() = active.size
    override fun close() {
        val snapshot = synchronized(this) { if (closed) return; closed=true; active.values.toList() }
        snapshot.forEach { it.stop() }; watcher.shutdownNow(); workers.shutdown(); client.close()
    }
    override fun toString() = "PROVIDER_BROKER"
}
