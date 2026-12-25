package cz.trety.seed.bridge

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

internal interface BindingEvents<T : Any> {
    fun connected(peer: T?)
    fun lost()
}

/** All potentially blocking operations run on the binding worker, never in callbacks. */
internal interface ServiceConnector<T : Any> {
    val policy: ServicePolicy
    fun elapsed(): Long
    fun inspect(): ServiceEvidence?
    fun bind(events: BindingEvents<T>): Boolean
    fun watch(peer: T): Boolean
    fun retire(): Boolean
    fun unbind()
}

/** One registration only. No queue, retry or opening sessions on connect. Call stop even
 * after an unsuccessful connect. Timeouts bound caller waits, not Android transactions. */
internal class InferenceBinding<T : Any>(private val service: ServiceConnector<T>) : BindingEvents<T> {
    private val claimed = AtomicBoolean()
    private val candidate = AtomicReference<T?>()
    private val callback = CountDownLatch(1)
    private val ready = CountDownLatch(1)
    private val revoked = CountDownLatch(1)
    private val done = CountDownLatch(1)
    private var clean = false
    val stopped get() = done.count == 0L && clean
    @Volatile private var published = false
    val peer: T? get() = if (published && !lost) candidate.get() else null
    private val lost get() = revoked.count == 0L

    override fun connected(peer: T?) {
        if (lost) return
        if (peer == null || !candidate.compareAndSet(null, peer)) lost() else callback.countDown()
    }

    override fun lost() {
        revoked.countDown()
        callback.countDown()
        ready.countDown()
    }

    fun connect(timeoutMillis: Long): Boolean {
        require(timeoutMillis in 1..30000)
        if (!claimed.compareAndSet(false, true)) return false
        val started = service.elapsed()
        fun remaining(): Long {
            val elapsed = service.elapsed() - started
            return if (elapsed in 0 until timeoutMillis) timeoutMillis - elapsed else 0
        }
        thread(name = "companion-binding", isDaemon = true) { run(::remaining) }
        if (ready.waitFor(remaining()) && !lost && remaining() > 0) {
            published = true
            if (peer != null) return true
        }
        lost()
        return false
    }

    fun stop(timeoutMillis: Long): Boolean {
        require(timeoutMillis in 1..30000)
        lost()
        if (claimed.compareAndSet(false, true)) {
            clean = true // stopped before connect
            done.countDown()
        }
        return done.waitFor(timeoutMillis) && clean
    }

    private fun CountDownLatch.waitFor(millis: Long) = try {
        await(millis, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    private fun run(remaining: () -> Long) {
        var attempted = false
        try {
            if (lost || remaining() == 0L) return
            val before = service.inspect() ?: return
            if (!service.policy.accepts(before) || lost || remaining() == 0L) return
            attempted = true
            if (!service.bind(this) || !callback.waitFor(remaining()) || lost || remaining() == 0L) return
            val remote = candidate.get() ?: return
            if (!service.policy.matches(before, service.inspect()) || lost || remaining() == 0L) return
            if (!service.watch(remote) || lost || remaining() == 0L) return
            if (!service.policy.matches(before, service.inspect()) || lost || remaining() == 0L) return
            ready.countDown()
            revoked.await()
        } catch (_: Exception) {
            // Fail closed on package lookup, binder or registration failure.
        } finally {
            lost()
            val retired = runCatching { service.retire() }.getOrDefault(false)
            // Android requires unbinding even if bindService returned false.
            val unbound = !attempted || runCatching { service.unbind() }.isSuccess
            clean = retired && unbound
            done.countDown()
        }
    }
}
