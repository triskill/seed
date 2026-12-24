package cz.trety.seed.bridge

import cz.trety.seed.ipc.Limits
import java.io.Closeable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Synchronous Binder calls cannot be interrupted. Never pin guest sockets behind them.
 * A wedged service consumes at most two IPC slots and prevents replacement until it exits. */
internal class BoundedIpc : Closeable {
    private val threads = ThreadPoolExecutor(Limits.INFLIGHT, Limits.INFLIGHT, 0, TimeUnit.MILLISECONDS,
        SynchronousQueue(), { r -> Thread(r, "companion-binder").apply { isDaemon = true } })

    fun submit(timeout: Long, open: () -> NativeCall?): NativeCall? {
        if (timeout <= 0) return null
        val result = CompletableFuture<NativeCall?>()
        try {
            threads.execute {
                if (result.isCancelled) return@execute
                val call = try { open() } catch (_: Exception) { null }
                if (!result.complete(call)) runCatching { call?.close() }
            }
            return result.get(minOf(timeout, 2000L), TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            // Exactly one side owns a late reply, even at the handoff/timeout boundary.
            if (!result.cancel(false)) result.getNow(null)?.close()
            return null
        }
    }

    /** Local pipe closure already tells the broker to stop; this signal is best effort. */
    fun cancel(action: () -> Unit) {
        try { threads.execute { runCatching(action) } }
        catch (_: RejectedExecutionException) { /* saturated or closing; never queue */ }
    }

    override fun close() = threads.shutdown()
    fun awaitStopped(timeout: Long) = threads.awaitTermination(timeout, TimeUnit.MILLISECONDS)
}
