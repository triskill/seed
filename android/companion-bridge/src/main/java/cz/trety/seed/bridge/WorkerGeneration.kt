package cz.trety.seed.bridge

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Single-use native process receipt. Even an unverified launch must return its process
 * for cleanup if known. Stop must target only that process and its verified children,
 * and may race the one canonical wait (including an already reaped process). */
internal abstract class OwnedWorker(val launchVerified: Boolean) {
    private val claimed = AtomicBoolean()
    fun claim() = claimed.compareAndSet(false, true)
    abstract fun stop()
    abstract fun awaitExit(): WorkerExit
}

internal class WorkerExit(val leaderReaped: Boolean, val childrenResolved: Boolean, val drainsJoined: Boolean)

/** One fixed set of managed workers, not proof of quiescence of an Android UID. */
internal class WorkerGeneration(private val elapsed: () -> Long) {
    enum class State { ACCEPTING, DRAINING, CONFIRMED, UNCERTAIN }
    sealed interface Handle
    private class Entry(val worker: OwnedWorker) : Handle {
        var reaping = false
    }

    private val lock = Any()
    private val active = mutableSetOf<Entry>()
    private val done = CountDownLatch(1)
    private var pending = 0 // reserved launches and outstanding stop calls
    private var uncertain = false
    @Volatile var state = State.ACCEPTING
        private set

    /** Reserve before spawning. A late process belongs to the drain, never to the caller. */
    fun launch(spawn: () -> OwnedWorker?): Handle? {
        synchronized(lock) {
            if (state != State.ACCEPTING) return null
            pending++
        }
        val worker = try { spawn() } catch (_: Exception) { null }
        val stops = synchronized(lock) {
            pending--
            val entry = worker?.takeIf { it.claim() }?.let { Entry(it) }
            if (entry != null) active.add(entry)
            if (entry == null || !entry.worker.launchVerified) uncertain = true
            when {
                state == State.ACCEPTING && !uncertain -> return entry
                state == State.ACCEPTING -> drainLocked()
                entry != null -> { pending++; listOf(entry) }
                else -> { finishLocked(); emptyList() }
            }
        }
        stop(stops)
        return null
    }

    /** A native waiter may observe natural exit before retirement. Never accept a
     * caller-supplied result, or let another waiter reap the same process twice. */
    fun complete(handle: Handle, worker: OwnedWorker): Boolean {
        synchronized(lock) {
            if (handle !is Entry || handle.worker !== worker || handle !in active || handle.reaping) return false
            handle.reaping = true
        }
        val clean = try {
            val exit = worker.awaitExit()
            exit.leaderReaped && exit.childrenResolved && exit.drainsJoined
        } catch (_: Exception) { false }
        val stops = synchronized(lock) {
            if (!clean) uncertain = true
            val remaining = if (clean) emptyList() else drainLocked()
            active.remove(handle)
            finishLocked()
            remaining
        }
        stop(stops)
        return clean
    }

    /** Timeout bounds this caller only. Subsequent callers observe the same cleanup. */
    fun retire(timeoutMillis: Long): Boolean {
        require(timeoutMillis in 1..30000)
        val started = elapsed()
        stop(synchronized(lock) { drainLocked() })
        val remaining = timeoutMillis - (elapsed() - started)
        return try {
            remaining > 0 && done.await(remaining, TimeUnit.MILLISECONDS) &&
                elapsed() - started in 0 until timeoutMillis && state == State.CONFIRMED
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun drainLocked(): List<Entry> {
        if (state != State.ACCEPTING) return emptyList()
        state = State.DRAINING
        pending += active.size
        finishLocked()
        return active.toList()
    }

    private fun stop(entries: List<Entry>) {
        for (entry in entries) thread(name = "companion-worker-stop", isDaemon = true) {
            val signalled = try { entry.worker.stop(); true } catch (_: Exception) { false }
            complete(entry, entry.worker) // An existing waiter retains its claim.
            synchronized(lock) {
                if (!signalled) uncertain = true
                pending--
                finishLocked()
            }
        }
    }

    private fun finishLocked() {
        if (state != State.DRAINING || pending != 0 || active.isNotEmpty()) return
        state = if (uncertain) State.UNCERTAIN else State.CONFIRMED
        done.countDown()
    }
}
