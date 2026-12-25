package cz.trety.seed.fixture.client

import android.app.Service
import android.content.Intent
import android.os.*
import cz.trety.seed.ipc.IProviderInference

/** Even with a forwarded endpoint and session ID the isolated UID must receive no approval. */
class IsolatedCallerService : Service() {
    companion object { const val TRY_OPEN = IBinder.FIRST_CALL_TRANSACTION }
    override fun onBind(intent: Intent): IBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != TRY_OPEN) return super.onTransact(code, data, reply, flags)
            check(Process.isIsolated() && reply != null)
            val api = IProviderInference.Stub.asInterface(data.readStrongBinder())
            val id = data.readString()
            val result = api.openSession(1, Binder())
            val approval = api.readApproval(1, id)
            reply.writeNoException()
            reply.writeInt(Process.myUid())
            reply.writeInt(result.statusCode)
            reply.writeInt(if (approval == null) 0 else 1)
            return true
        }
    }
}
