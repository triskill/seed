package cz.trety.seed.broker

import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Trusted server-side IO only. Future adapter MUST allocate all pipes after Binder/session auth.
 * No caller FD/proc-fd/arbitrary worker OutputStream API. Implementations must bound reads/writes,
 * and cancel/close must be idempotent, nonblocking, and unblock all pending reads AND writes.
 * Host memory channels validate the kernel, NOT Android pipe/Binder behavior.
 */
internal interface BrokerChannel : Closeable {
    fun read(buffer: ByteArray): Int
    /** Writes this bounded frame, or throws (possibly after a partial write); interruptible by cancel. */
    fun write(bytes: ByteArray)
    fun cancel()
}
internal class BrokerRequest(val session: String, val request: String, val grant: String,
    val provider: String, val model: String, val inputBytes: Int, val outputBytes: Int, val timeoutMillis: Long) {
    override fun toString() = "BROKER_REQUEST"
}

/** Additive host-tested kernel. No endpoint/service composes this yet. */
internal class ProviderBroker(private val grants: InferenceGrantStore,
    private val live: (Int,String)->Boolean, private val client: OpenRouterClient,
    private val config: BrokerConfig = BrokerConfig(), private val clock: () -> Long = { System.nanoTime()/1_000_000 }) : Closeable {
    private class Work(val uid: Int, val request: BrokerRequest, val channel: BrokerChannel,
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
    private fun valid(work: Work) = !work.cancel.cancelled && clock() < work.deadline &&
        clock() - work.progress < config.readMillis && work.lease.valid() && session(work.uid,work.request.session)

    /** observedUid comes ONLY from authenticated native caller, never input JSON. Ownership of
     * this private channel transfers on invocation (including rejection). No queued requests. */
    @Synchronized fun submit(observedUid: Int, request: BrokerRequest, channel: BrokerChannel): Boolean {
        fun reject(): Boolean { runCatching { channel.cancel() }; runCatching { channel.close() }; return false }
        if (closed || request.inputBytes !in 1..262144 || request.outputBytes !in 1..1048576 ||
            request.timeoutMillis !in 1..config.overallMillis || !session(observedUid,request.session)) return reject()
        val lease = grants.reserve(observedUid,request.session,request.grant,request.request,request.provider,request.model) ?: return reject()
        val key = Triple(observedUid,request.session,request.request)
        val work = Work(observedUid,request,channel,lease,clock()+request.timeoutMillis,clock())
        active[key] = work
        try {
            workers.execute {
                var output = 0
                fun emit(event: String) {
                    if (!valid(work)) throw BrokerFailure()
                    val bytes = event.toByteArray(Charsets.UTF_8)
                    if (bytes.size > request.outputBytes-output) throw BrokerFailure()
                    // Charge the WHOLE frame before IO: partial write failures must not create extra error capacity.
                    output += bytes.size
                    try { channel.write(bytes) }
                    catch (_: Exception) { work.stop(); throw BrokerFailure() }
                    if (!valid(work)) throw BrokerFailure()
                    work.progress = clock()
                }
                try {
                    val input = java.io.ByteArrayOutputStream(); val buffer = ByteArray(4096)
                    while (true) {
                        if (!valid(work)) throw BrokerFailure()
                        val n = channel.read(buffer)
                        if (n == -1) break
                        if (n !in 1..buffer.size || n > request.inputBytes-input.size()) throw BrokerFailure()
                        input.write(buffer,0,n); work.progress = clock()
                    }
                    val body = InferenceSchema.parse(input.toByteArray(),request.model,lease.maxTokens)
                    if (!valid(work)) throw BrokerFailure()
                    client.stream(body,work.cancel,::emit)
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
            lease.close(); return reject()
        }
        return true
    }
    @Synchronized fun cancel(observedUid: Int, session: String, request: String) { active[Triple(observedUid,session,request)]?.stop() }
    @Synchronized fun activeCount() = active.size
    override fun close() {
        val snapshot = synchronized(this) { if (closed) return; closed=true; active.values.toList() }
        snapshot.forEach { it.stop() }; watcher.shutdownNow(); workers.shutdown(); client.close()
    }
    override fun toString() = "PROVIDER_BROKER"
}
