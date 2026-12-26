package cz.trety.seed.bridge

import android.content.Context
import android.os.Binder
import android.os.Process
import android.os.SystemClock
import cz.trety.seed.ipc.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val RETIREMENT_MILLIS = 30_000L

internal interface SessionBackend {
    val directory: File
    fun destroy(): Boolean
    fun abandon()
    val uid: Int
    val alive: Boolean
    val authorized: Boolean
    fun elapsed(): Long
    fun open(): IpcResult
    fun read(id: String): SessionApproval?
    fun bind(id: String, model: ApprovedModel, expires: Long, serving: () -> Boolean): OwnedSocket
    fun retire(id: String): Boolean
}

/** Capture once after publication for one serving attempt. Never retarget late work.
 * The trusted launcher must create exactly one receipt per process and return it only
 * to that attempt. First claim wins, not first reservation: sharing a receipt or wrapping
 * the same process twice defeats attribution. The generation checks object identity only. */
internal interface SessionWorkers {
    fun launch(spawn: () -> OwnedWorker?): WorkerGeneration.Handle?
    fun complete(handle: WorkerGeneration.Handle, worker: OwnedWorker): WorkerCompletion
}

internal interface OwnedSocket {
    val file: File
    val listening: Boolean
    fun close()
    fun awaitStopped(): Boolean
}

private class AndroidBackend(context: Context, private val api: IProviderInference,
    private val bound: () -> Boolean) : SessionBackend {
    private val runtime = RuntimeDirectory(context.noBackupFilesDir)
    override val directory = runtime.directory
    override fun destroy() = runtime.destroy()
    override fun abandon() = runtime.abandon()
    private val token = Binder()
    override val uid = Process.myUid()
    override val alive get() = api.asBinder().isBinderAlive
    override val authorized get() = bound()
    override fun elapsed() = SystemClock.elapsedRealtime()
    override fun open(): IpcResult = api.openSession(Limits.VERSION, token)
    override fun read(id: String): SessionApproval? = api.readApproval(Limits.VERSION, id)
    override fun bind(id: String, model: ApprovedModel, expires: Long, serving: () -> Boolean): OwnedSocket {
        val bridge = CompanionBridge.start(runtime, api, id, listOf(model), expires, serving)
        return object : OwnedSocket {
            override val file = bridge.socketFile
            override val listening get() = bridge.listening
            override fun close() = bridge.close()
            override fun awaitStopped() = bridge.awaitStopped(500).also {
                check(!bridge.cleanupFailed) // permanent listener failure: do not spin waiting for a retry
            }
        }
    }
    override fun retire(id: String): Boolean {
        val status = api.closeSession(Limits.VERSION, id).statusCode
        return status == Status.OK.ordinal || status == Status.SESSION_EXPIRED.ordinal
    }
}

/** One per companion process, with an already verified binding. Only successful stop releases
 * ownership, even after failed startup. An unconfirmed initial attempt pins the binding
 * for the life of the process; backend recovery alone cannot authorize replacement. */
class CompanionSessionOwner internal constructor(private val backend: SessionBackend,
    private val newLatch: () -> CountDownLatch = { CountDownLatch(1) },
    private val awaitMillis: (CountDownLatch, Long) -> Boolean = { latch, millis ->
        latch.await(millis, TimeUnit.MILLISECONDS)
    }) {
    internal constructor(context: Context, api: IProviderInference, bound: () -> Boolean) :
        this(AndroidBackend(context.applicationContext, api, bound))

    private val lock = Any()
    private var current: Generation? = null

    val directory: File get() = backend.directory
    private var finished = false
    private enum class Attempt { INITIAL, REPLACEMENT }
    private var next = Attempt.INITIAL
    @Volatile private var detached = false

    /** Null unless serving. Capture after the session is published and before spawning. */
    internal val workers: SessionWorkers? get() = synchronized(lock) { current }?.takeIf { it.serving() }

    /** Binding worker only. Observe cleanup for the full worker-drain budget, independent
     * of shorter stop callers. Detach remains terminal even if the deadline expires. */
    internal fun detach(): Boolean {
        synchronized(lock) { detached = true }
        return stop(RETIREMENT_MILLIS)
    }

    /** Final runtime teardown, never session retirement. Failure also forbids reuse. */
    internal fun destroy(): Boolean = synchronized(lock) {
        if (finished || current != null) return false
        finished = true
        backend.destroy()
    }

    fun start(timeoutMillis: Long): File? = open(timeoutMillis, Attempt.INITIAL)

    /** Only an explicit fixture request can start another attempt. The caller cannot
     * provide its own retirement evidence or substitute an empty worker generation. */
    internal fun replace(timeoutMillis: Long): File? = open(timeoutMillis, Attempt.REPLACEMENT)

    private fun open(timeoutMillis: Long, attempt: Attempt): File? {
        require(timeoutMillis in 1..30000)
        val started = backend.elapsed()
        val generation = synchronized(lock) {
            if (finished || detached || current != null || attempt != next) return null
            // An allocation failure has not consumed an attempt or opened a session.
            val created = try { Generation(started, timeoutMillis) } catch (_: Throwable) { return null }
            current = created
            next = Attempt.REPLACEMENT
            created
        }
        try {
            thread(name = "companion-session", isDaemon = true) { generation.run() }
        } catch (_: Throwable) {
            generation.failedToStart()
            return null
        }
        val remaining = timeoutMillis - (backend.elapsed() - started)
        if (remaining > 0 && generation.ready.waitFor(remaining)) {
            generation.publish()?.let { return it }
        }
        generation.cancel()
        return null
    }

    fun stop(timeoutMillis: Long): Boolean {
        require(timeoutMillis in 1..30000)
        val generation = synchronized(lock) { current ?: return true }
        generation.cancel()
        if (!generation.done.waitFor(timeoutMillis) || generation.retirement !== Retirement.Confirmed) return false
        synchronized(lock) { if (current === generation) current = null }
        return true
    }

    private fun CountDownLatch.waitFor(millis: Long) = try {
        awaitMillis(this, millis)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    private inner class Generation(private val started: Long, private val timeout: Long) : SessionWorkers {
        val ready = newLatch()
        val done = newLatch()
        private val cancelled = newLatch()
        private val workers = WorkerGeneration(backend::elapsed)
        var retirement: Retirement = Retirement.Incomplete
            private set
        @Volatile private var published = false
        private var socket: OwnedSocket? = null
        private var expires = 0L

        fun cancel() = synchronized(lock) {
            cancelled.countDown()
            ready.countDown()
        }

        // Check the local revocation gates last: a listener or backend check can
        // straddle cancellation and even a subsequent replacement.
        private fun active() = backend.alive && backend.authorized &&
            workers.state == WorkerGeneration.State.ACCEPTING && !detached && cancelled.count != 0L
        private fun inTime() = backend.elapsed() - started in 0 until timeout
        private fun starting() = inTime() && active()
        private fun live() = cancelled.count != 0L && socket?.listening == true && backend.elapsed() < expires && active()
        private fun canPublish() = live() && inTime()
        fun serving() = published && live()

        override fun launch(spawn: () -> OwnedWorker?): WorkerGeneration.Handle? {
            if (!serving()) return null
            val handle = workers.launch(spawn)
            if (serving()) return handle
            // Loss can precede the binding worker's detach or the session's next poll.
            cancel()
            return null
        }

        override fun complete(handle: WorkerGeneration.Handle, worker: OwnedWorker) = workers.complete(handle, worker)

        // The socket may already exist while bind is returning. Only the successful
        // startup caller opens admission; cancellation revokes it without waiting for close.
        fun publish(): File? {
            if (cancelled.count == 0L) return null
            val file = socket?.file ?: return null
            if (!canPublish()) return null
            synchronized(lock) {
                if (current !== this || detached || cancelled.count == 0L) return null
                published = true
                return file
            }
        }

        // The attempt is already visible to stop/detach, but no session thread will
        // run its finally block. Seal the empty worker set and wake those waiters.
        fun failedToStart() {
            cancel()
            runCatching { workers.beginRetirement() }
            finish(Retirement.Uncertain)
        }

        private fun finish(result: Retirement) {
            retirement = result
            try {
                if (result !== Retirement.Confirmed) backend.abandon()
            } catch (_: Throwable) {
                // Failure to abandon an already uncertain attempt cannot permit reuse.
            } finally {
                done.countDown()
            }
        }

        fun run() {
            var session: String? = null
            var remoteClean = true
            var needsSocket = false
            try {
                if (!starting()) return
                remoteClean = false // A lost open reply may have created an unknown session.
                val result = backend.open()
                if (result.statusCode != Status.OK.ordinal) {
                    remoteClean = result.sessionId.isEmpty()
                    return
                }
                val id = result.sessionId.takeIf(Limits::id) ?: return
                session = id
                if (result.callerUid != backend.uid || !starting()) return
                val approval = backend.read(id) ?: return
                if (!starting() || !approval.validFor(id, backend.elapsed())) return
                expires = approval.expiresAtElapsed
                val model = ApprovedModel(approval.modelId, approval.contextWindow, approval.maxTokens, approval.grantId)
                // A failed bind can leave a listener behind without returning its handle.
                // Only explicit proof of clean failure discharges that obligation.
                needsSocket = true
                try {
                    socket = backend.bind(id, model, expires, ::serving)
                } catch (_: CleanBindFailure) {
                    needsSocket = false
                    return
                }
                if (!canPublish()) return
                ready.countDown()
                while (!cancelled.await(100, TimeUnit.MILLISECONDS) && live()) { /* observe loss */ }
            } catch (_: Throwable) {
                // No exception text crosses the native boundary.
            } finally {
                cancel()
                val outcome = try {
                    val signalled = socket?.let { runCatching { it.close() }.isSuccess } ?: !needsSocket
                    // Admission is closed. Neither a blocked child nor a stalled Binder
                    // transaction may delay signalling the other side.
                    workers.beginRetirement()
                    if (session != null) remoteClean = runCatching { backend.retire(session) }.getOrDefault(false)
                    val stopped = runCatching {
                        while (socket?.awaitStopped() == false) Thread.sleep(100)
                    }.isSuccess
                    // This is the session's cleanup budget, independent of caller waits.
                    // A drain still incomplete at the deadline permanently forbids reuse.
                    val result = workers.retire(RETIREMENT_MILLIS)
                    if (result === Retirement.Confirmed && signalled && stopped &&
                        (remoteClean || !backend.alive)) Retirement.Confirmed else Retirement.Uncertain
                } catch (_: Throwable) {
                    Retirement.Uncertain
                }
                finish(outcome)
            }
        }
    }
}
