package cz.trety.seed.fixture.client

import android.app.Service
import android.content.Intent
import android.os.*
import cz.trety.seed.ipc.IProviderInference

/** Receives a forwarded endpoint, not the client's UID, permission, session or grant. */
class IsolatedCallerService : Service() {
    companion object { const val TRY_OPEN = IBinder.FIRST_CALL_TRANSACTION }
    override fun onBind(intent: Intent): IBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != TRY_OPEN) return super.onTransact(code, data, reply, flags)
            check(Process.isIsolated() && reply != null)
            val api = IProviderInference.Stub.asInterface(data.readStrongBinder())
            val result = api.openSession(1, Binder())
            reply.writeNoException()
            reply.writeInt(Process.myUid())
            reply.writeInt(result.statusCode)
            return true
        }
    }
}
