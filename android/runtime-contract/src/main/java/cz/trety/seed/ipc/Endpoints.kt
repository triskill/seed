package cz.trety.seed.ipc

import android.os.IBinder
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Each method invokes verify synchronously. These foundations never launch runtime/provider work. */
private class Sessions : Closeable {
    val registry = SessionRegistry(clock = { android.os.SystemClock.elapsedRealtime() })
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

/** No grant default exists. Even authenticated well-formed requests are UNAVAILABLE until Task 4. */
class ProviderInferenceEndpoint(private val verify: () -> Int) : IProviderInference.Stub(), Closeable {
    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean =
        StrictTransactions.provider(this, code, data, reply, flags) ?: super.onTransact(code, data, reply, flags)
    private val sessions = Sessions()
    override fun openSession(version: Int, owner: IBinder?) = authenticated(verify) { sessions.open(it, version, owner) }
    override fun submit(request: InferenceRequest?, input: ParcelFileDescriptor?, output: ParcelFileDescriptor?): IpcResult {
        try {
            return authenticated(verify) { uid ->
                val validation = request?.validate() ?: Status.MALFORMED
                val status = when {
                    validation != Status.OK -> validation
                    input == null || output == null -> Status.MALFORMED
                    else -> sessions.check(uid, request!!.version, request.sessionId)
                }
                IpcResult(if (status == Status.OK) Status.UNAVAILABLE else status)
            }
        } finally {
            // Received descriptor copies are ALWAYS owned here, including denied/malformed calls.
            try { input?.close() } finally { output?.close() }
        }
    }
    override fun cancel(version: Int, sessionId: String?, requestId: String?) = authenticated(verify) { uid ->
        val status = sessions.check(uid, version, sessionId)
        IpcResult(if (!Limits.id(requestId)) Status.MALFORMED else if (status == Status.OK) Status.UNAVAILABLE else status)
    }
    override fun closeSession(version: Int, sessionId: String?) = authenticated(verify) { sessions.close(it, version, sessionId) }
    override fun close() = sessions.close()
}
