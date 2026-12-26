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
    private class Entry : Handle {
        var worker: OwnedWorker? = null // reserved, not yet published
        var reaping = false
    }

    private val lock = Any()
    // Reservations and claimed workers awaiting a reap result, not a census of live
    // processes. UNCERTAIN records unresolved children, drains or unscheduled cleanup.
    private val active = mutableSetOf<Entry>()
    private val done = CountDownLatch(1)
    private var pendingStops = 0
    private var uncertain = false
    @Volatile var state = State.ACCEPTING
        private set

    // Allocate and enroll the slot before spawning. Publication then needs only a
    // reference assignment, and the slot itself pins a concurrent drain.
    private fun reserve(): Entry? {
        val stops = synchronized(lock) {
            if (state != State.ACCEPTING) return null
            var entry: Entry? = null
            try {
                entry = Entry()
                check(active.add(entry))
                return entry
            } catch (_: Throwable) {
                uncertain = true
                if (entry != null) active.remove(entry) // add may have partially succeeded
                drainLocked()
            }
        }
        stop(stops)
        return null
    }

    /** Reserve before spawning. Rejection returns null, never a handle. This generation
     * owns cleanup of any newly claimed process, even if late or unverified. A duplicate
     * receipt stays with its original owner. */
    fun launch(spawn: () -> OwnedWorker?): Handle? {
        val entry = reserve() ?: return null
        val worker = try { spawn()?.takeIf { it.claim() } } catch (_: Throwable) { null }
        val stops = synchronized(lock) {
            entry.worker = worker
            if (worker == null) active.remove(entry)
            if (worker?.launchVerified != true) uncertain = true
            when {
                state == State.ACCEPTING && !uncertain -> return entry
                state == State.ACCEPTING -> drainLocked()
                worker != null -> { pendingStops++; listOf(entry) }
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
        val stops = active.filter { it.worker != null }
        pendingStops += stops.size
        finishLocked()
        return stops
    }

    // The trusted launcher supplies a small fixed set. One thread per worker keeps
    // a stuck stop or wait from delaying the other workers' stop requests.
    private fun stop(entries: List<Entry>) {
        for (entry in entries) {
            try {
                val task = try { stopThread(entry) } catch (_: Throwable) {
                    // Only construction is safe to retry: no process callback has run.
                    synchronized(lock) { uncertain = true }
                    stopThread(entry)
                }
                task.start()
            } catch (_: Throwable) {
                // No safe way to run blocking process work on the caller. Fail this
                // slot permanently without stranding it or skipping its siblings.
                synchronized(lock) {
                    uncertain = true
                    active.remove(entry)
                    pendingStops--
                    finishLocked()
                }
            }
        }
    }

    private fun stopThread(entry: Entry) = thread(start = false, name = "companion-worker-stop", isDaemon = true) {
        val worker = checkNotNull(entry.worker)
        val signalled = try { worker.stop(); true } catch (_: Throwable) { false }
        complete(entry, worker) // An existing waiter retains its claim.
        synchronized(lock) {
            if (!signalled) uncertain = true
            pendingStops--
            finishLocked()
        }
    }

    private fun finishLocked() {
        if (state != State.DRAINING || pendingStops != 0 || active.isNotEmpty()) return
        state = if (uncertain) State.UNCERTAIN else State.CONFIRMED
        done.countDown()
    }
}
