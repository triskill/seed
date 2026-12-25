package cz.trety.seed.ipc

import android.os.IBinder
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Verification always runs synchronously on the Binder thread. */
private class Sessions(val registry: SessionRegistry = SessionRegistry(clock = { android.os.SystemClock.elapsedRealtime() })) : Closeable {
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "ipc-session-expiry").apply { isDaemon = true } }
    init { timer.scheduleWithFixedDelay({ registry.reap() }, 1, 1, TimeUnit.SECONDS) }
    fun open(uid: Int, version: Int, owner: IBinder?): IpcResult {
        if (version != Limits.VERSION) return IpcResult(Status.VERSION_MISMATCH)
        if (owner == null) return IpcResult(Status.MALFORMED)
        val id = registry.open(uid, { callback ->
            val recipient = IBinder.DeathRecipient { callback() }
            owner.linkToDeath(recipient, 0)
            ({ owner.unlinkToDeath(recipient, 0); Unit })
        }) ?: return IpcResult(Status.LIMIT_EXCEEDED)
        return IpcResult(Status.OK, id, uid)
    }
    fun check(uid: Int, version: Int, id: String?): Status = when {
        version != Limits.VERSION -> Status.VERSION_MISMATCH
        !Limits.id(id) -> Status.MALFORMED
        !registry.owns(uid, id!!) -> Status.SESSION_EXPIRED
        else -> Status.OK
    }
    fun close(uid: Int, version: Int, id: String?): IpcResult {
        val status = check(uid, version, id)
        if (status == Status.OK) registry.close(uid, id!!)
        return IpcResult(status)
    }
    override fun close() { timer.shutdownNow(); registry.shutdown() }
}
private inline fun authenticated(verify: () -> Int, operation: (Int) -> IpcResult): IpcResult {
    val uid = try { verify() } catch (_: SecurityException) { return IpcResult(Status.DENIED) }
    return operation(uid)
}

class RuntimeControlEndpoint(private val verify: () -> Int) : IRuntimeControl.Stub(), Closeable {
    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean =
        StrictTransactions.runtime(this, code, data, reply, flags) ?: super.onTransact(code, data, reply, flags)
    private val sessions = Sessions()
    override fun openSession(version: Int, owner: IBinder?) = authenticated(verify) { sessions.open(it, version, owner) }
    override fun execute(request: RuntimeRequest?) = authenticated(verify) { uid ->
        val validation = request?.validate() ?: Status.MALFORMED
        val status = if (validation != Status.OK) validation else sessions.check(uid, request!!.version, request.sessionId)
        IpcResult(if (status == Status.OK) Status.UNAVAILABLE else status)
    }
    override fun closeSession(version: Int, sessionId: String?) = authenticated(verify) { sessions.close(it, version, sessionId) }
    override fun close() = sessions.close()
}

/** Native-only integration point. Neither handler nor liveness authority is parcelled. */
interface InferenceHandler : Closeable {
    /** Native notification, outside registry locks. No default spending authority. */
    fun opened(uid: Int, session: String, expiresAtElapsed: Long,
        attach: (SessionApproval, revoke: () -> Unit) -> Boolean) = Unit
    fun submit(uid: Int, request: InferenceRequest): InferenceChannel
    fun cancel(uid: Int, session: String, request: String)
}

class ProviderInferenceEndpoint private constructor(
    private val verify: () -> Int,
    private val sessions: Sessions,
    private val handler: InferenceHandler?,
) : IProviderInference.Stub(), Closeable {
    /** Existing services never allocate pipes or dispatch inference. */
    constructor(verify: () -> Int) : this(verify, Sessions(), null)

    companion object {
        fun withTransport(verify: () -> Int, create: (live: (Int, String) -> Boolean) -> InferenceHandler): ProviderInferenceEndpoint {
            val registry = SessionRegistry.forInference { android.os.SystemClock.elapsedRealtime() }
            // Avoid a registry -> broker lock edge. Owner death synchronously removes
            // authority; the broker checks it on every IO boundary and watchdog tick.
            val handler = create(registry::owns)
            return ProviderInferenceEndpoint(verify, Sessions(registry), handler)
        }
    }

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean =
        StrictTransactions.provider(this, code, data, reply, flags) ?: super.onTransact(code, data, reply, flags)
    override fun openSession(version: Int, owner: IBinder?) = authenticated(verify) { uid ->
        val result = sessions.open(uid, version, owner)
        if (result.statusCode != Status.OK.ordinal || handler == null) return@authenticated result
        val id = result.sessionId
        val expires = sessions.registry.expiry(uid, id) ?: return@authenticated IpcResult(Status.SESSION_EXPIRED)
        try {
            handler.opened(uid, id, expires) { value, revoke ->
                value.sessionId == id && sessions.registry.attach(uid, value, revoke)
            }
            if (sessions.registry.owns(uid, id)) result else IpcResult(Status.SESSION_EXPIRED)
        } catch (_: Exception) {
            sessions.registry.close(uid, id)
            IpcResult(Status.UNAVAILABLE)
        }
    }
    override fun readApproval(version: Int, sessionId: String?): SessionApproval? {
        val uid = try { verify() } catch (_: SecurityException) { return null }
        if (handler == null || version != Limits.VERSION || !Limits.id(sessionId)) return null
        return sessions.registry.approval(uid, sessionId!!)
    }
    override fun submit(request: InferenceRequest?): InferenceChannel {
        val uid = try { verify() } catch (_: SecurityException) { return InferenceChannel(Status.DENIED) }
        if (request == null) return InferenceChannel(Status.MALFORMED)
        val validation = if (handler == null) request.validate() else request.validateInference()
        if (validation != Status.OK) return InferenceChannel(validation)
        val status = sessions.check(uid, request.version, request.sessionId)
        if (status != Status.OK) return InferenceChannel(status)
        return handler?.submit(uid, request) ?: InferenceChannel(Status.UNAVAILABLE)
    }
    override fun cancel(version: Int, sessionId: String?, requestId: String?) = authenticated(verify) { uid ->
        val status = sessions.check(uid, version, sessionId)
        when {
            !Limits.id(requestId) -> IpcResult(Status.MALFORMED)
            status != Status.OK -> IpcResult(status)
            handler == null -> IpcResult(Status.UNAVAILABLE)
            else -> {
                handler.cancel(uid, sessionId!!, requestId!!)
                IpcResult(Status.OK) // Idempotent; never reveal which requests exist.
            }
        }
    }
    override fun closeSession(version: Int, sessionId: String?) = authenticated(verify) { sessions.close(it, version, sessionId) }
    override fun close() {
        try { sessions.close() } finally { handler?.close() }
    }
}
