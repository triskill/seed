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
    val uid: Int
    val alive: Boolean
    fun elapsed(): Long
    fun open(): IpcResult
    fun read(id: String): SessionApproval?
    fun bind(id: String, model: ApprovedModel, expires: Long): OwnedSocket
    fun retire(id: String): Boolean
}

internal interface OwnedSocket {
    val file: File
    val listening: Boolean
    fun close()
    fun awaitStopped(): Boolean
}

private class AndroidBackend(private val context: Context, private val api: IProviderInference) : SessionBackend {
    private val token = Binder()
    override val uid = Process.myUid()
    override val alive get() = api.asBinder().isBinderAlive
    override fun elapsed() = SystemClock.elapsedRealtime()
    override fun open(): IpcResult = api.openSession(Limits.VERSION, token)
    override fun read(id: String): SessionApproval? = api.readApproval(Limits.VERSION, id)
    override fun bind(id: String, model: ApprovedModel, expires: Long): OwnedSocket {
        val bridge = CompanionBridge.start(context, api, id, listOf(model), expires)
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
    constructor(context: Context, api: IProviderInference) : this(AndroidBackend(context.applicationContext, api))

    private val lock = Any()
    private var current: Generation? = null

    fun start(timeoutMillis: Long): File? {
        require(timeoutMillis in 1..30000)
        val started = backend.elapsed()
        val generation = synchronized(lock) {
            if (current != null) return null
            Generation(started, timeoutMillis).also { current = it }
        }
        thread(name = "companion-session", isDaemon = true) { generation.run() }
        val remaining = timeoutMillis - (backend.elapsed() - started)
        if (remaining > 0 && generation.ready.waitFor(remaining) && generation.canPublish()) return generation.socket?.file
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
        var socket: OwnedSocket? = null
        private var expires = 0L

        fun cancel() {
            cancelled.countDown()
            ready.countDown()
        }

        private fun active() = cancelled.count != 0L && backend.alive
        private fun starting() = active() && backend.elapsed() - started in 0 until timeout
        private fun live() = active() && backend.elapsed() < expires && socket?.listening == true
        fun canPublish() = live() && starting()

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
                    socket = backend.bind(id, model, expires)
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
                    done.countDown()
                }
            }
        }
    }
}
