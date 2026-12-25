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
 * ownership, even after failed startup. A stuck Binder transaction pins its generation. */
class CompanionSessionOwner internal constructor(private val backend: SessionBackend) {
    internal constructor(context: Context, api: IProviderInference, bound: () -> Boolean) :
        this(AndroidBackend(context.applicationContext, api, bound))

    private val lock = Any()
    private var current: Generation? = null

    val directory: File get() = backend.directory
    private var finished = false
    private var used = false
    private var detached = false

    /** Binding worker only. Block new sessions before awaiting actual retirement.
     * A stalled worker pins the binding; stop callers keep their own deadlines. */
    internal fun detach(): Boolean {
        val generation = synchronized(lock) {
            detached = true
            current ?: return true
        }
        generation.cancel()
        generation.done.await()
        if (!generation.clean) return false
        synchronized(lock) { current = null }
        return true
    }

    /** Final runtime teardown, never session retirement. Failure also forbids reuse. */
    internal fun destroy(): Boolean = synchronized(lock) {
        if (finished || current != null) return false
        finished = true
        backend.destroy()
    }

    /** The trusted runtime must reap all previous guest callers before rebinding:
     * same-UID peers can reconnect to a fixed address regardless of grant generation. */
    fun start(timeoutMillis: Long, previousWorkersStopped: Boolean = false): File? {
        require(timeoutMillis in 1..30000)
        val started = backend.elapsed()
        val generation = synchronized(lock) {
            if (finished || detached || current != null || (used && !previousWorkersStopped)) return null
            used = true
            Generation(started, timeoutMillis).also { current = it }
        }
        thread(name = "companion-session", isDaemon = true) { generation.run() }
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
        if (!generation.done.waitFor(timeoutMillis) || !generation.clean) return false
        synchronized(lock) { if (current === generation) current = null }
        return true
    }

    private fun CountDownLatch.waitFor(millis: Long) = try {
        await(millis, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    private inner class Generation(private val started: Long, private val timeout: Long) {
        val ready = CountDownLatch(1)
        val done = CountDownLatch(1)
        private val cancelled = CountDownLatch(1)
        var clean = false
        @Volatile private var published = false
        private var socket: OwnedSocket? = null
        private var expires = 0L

        fun cancel() {
            cancelled.countDown()
            ready.countDown()
        }

        private fun active() = cancelled.count != 0L && backend.authorized && backend.alive
        private fun starting() = active() && backend.elapsed() - started in 0 until timeout
        private fun live() = active() && backend.elapsed() < expires && socket?.listening == true
        private fun canPublish() = live() && starting()

        // The socket may already exist while bind is returning. Only the successful
        // startup caller opens admission; cancellation revokes it without waiting for close.
        fun publish(): File? {
            val file = socket?.file ?: return null
            if (!canPublish()) return null
            published = true
            return file
        }

        fun run() {
            var session: String? = null
            var remoteClean = true
            var localKnown = true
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
                try {
                    socket = backend.bind(id, model, expires) { published && live() }
                } catch (e: Exception) {
                    localKnown = e is CleanBindFailure
                    return
                }
                if (!canPublish()) return
                ready.countDown()
                while (!cancelled.await(100, TimeUnit.MILLISECONDS) && live()) { /* observe loss */ }
            } catch (_: Exception) {
                // No exception text crosses the native boundary.
            } finally {
                cancel()
                try {
                    val signalled = runCatching { socket?.close() }.isSuccess
                    if (session != null) remoteClean = runCatching { backend.retire(session) }.getOrDefault(false)
                    // A slow worker can still exit. Permanent cleanup failure throws instead.
                    while (socket?.awaitStopped() == false) Thread.sleep(100)
                    clean = localKnown && signalled && (remoteClean || !backend.alive)
                } catch (_: Exception) {
                    // Unconfirmed cleanup permanently prevents replacement.
                } finally {
                    if (!clean) runCatching { backend.abandon() }
                    done.countDown()
                }
            }
        }
    }
}
