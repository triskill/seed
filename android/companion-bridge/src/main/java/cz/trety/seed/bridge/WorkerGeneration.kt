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

/** A single worker's result cannot certify retirement of its generation. */
internal sealed interface WorkerCompletion {
    object Reaped : WorkerCompletion
    object Rejected : WorkerCompletion
    object Uncertain : WorkerCompletion
}

/** Observe retirement on the generation that owns the attempt, including an empty one.
 * Incomplete means the caller stopped waiting, not a terminal cleanup failure. */
internal sealed interface Retirement {
    object Confirmed : Retirement
    object Uncertain : Retirement
    object Incomplete : Retirement
}

/** One fixed set of managed workers, not proof of quiescence of an Android UID. */
internal class WorkerGeneration(private val elapsed: () -> Long) {
    enum class State { ACCEPTING, DRAINING, CONFIRMED, UNCERTAIN }
    sealed interface Handle
    private class Entry(val worker: OwnedWorker) : Handle {
        var reaping = false
    }

    private val lock = Any()
    // Claimed workers awaiting a reap result, not a census of live processes. Even a
    // failed wait removes the entry; UNCERTAIN records unresolved children or drains.
    private val active = mutableSetOf<Entry>()
    private val done = CountDownLatch(1)
    private var pending = 0 // reserved launches and outstanding stop calls
    private var uncertain = false
    @Volatile var state = State.ACCEPTING
        private set

    /** Reserve before spawning. Rejection returns null, never a handle. This generation
     * owns cleanup of any newly claimed process, even if late or unverified. A duplicate
     * receipt stays with its original owner. */
    fun launch(spawn: () -> OwnedWorker?): Handle? {
        synchronized(lock) {
            if (state != State.ACCEPTING) return null
            pending++
        }
        val worker = try { spawn() } catch (_: Throwable) { null }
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
    fun complete(handle: Handle, worker: OwnedWorker): WorkerCompletion {
        synchronized(lock) {
            if (handle !is Entry || handle.worker !== worker || handle !in active || handle.reaping) {
                return WorkerCompletion.Rejected
            }
            handle.reaping = true
        }
        val clean = try {
            val exit = worker.awaitExit()
            exit.leaderReaped && exit.childrenResolved && exit.drainsJoined
        } catch (_: Throwable) { false }
        val stops = synchronized(lock) {
            if (!clean) uncertain = true
            val remaining = if (clean) emptyList() else drainLocked()
            active.remove(handle)
            finishLocked()
            remaining
        }
        stop(stops)
        return if (clean) WorkerCompletion.Reaped else WorkerCompletion.Uncertain
    }

    /** Close admission and signal every worker without waiting for process or broker IO. */
    fun beginRetirement() = stop(synchronized(lock) { drainLocked() })

    /** Timeout bounds this caller only. Subsequent callers observe the same cleanup.
     * elapsed() must supply monotonic milliseconds; the latch waits in real time. */
    fun retire(timeoutMillis: Long): Retirement {
        require(timeoutMillis in 1..30000)
        val started = elapsed()
        beginRetirement()
        val remaining = timeoutMillis - (elapsed() - started)
        val finished = try {
            remaining > 0 && done.await(remaining, TimeUnit.MILLISECONDS) &&
                elapsed() - started in 0 until timeoutMillis
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!finished) return Retirement.Incomplete
        return if (state == State.CONFIRMED) Retirement.Confirmed else Retirement.Uncertain
    }

    private fun drainLocked(): List<Entry> {
        if (state != State.ACCEPTING) return emptyList()
        state = State.DRAINING
        pending += active.size
        finishLocked()
        return active.toList()
    }

    // The trusted launcher supplies a small fixed set. One thread per worker keeps
    // a stuck stop or wait from delaying the other workers' stop requests.
    private fun stop(entries: List<Entry>) {
        for (entry in entries) thread(name = "companion-worker-stop", isDaemon = true) {
            val signalled = try { entry.worker.stop(); true } catch (_: Throwable) { false }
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
