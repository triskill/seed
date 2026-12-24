package cz.trety.seed.fixture.client

import android.app.Application
import android.app.Service
import android.content.Intent
import android.os.*

/** Only the disposable :owner process can exit. The instrumentation process retains both pipes. */
class OwnerService : Service() {
    companion object { const val EXIT = IBinder.FIRST_CALL_TRANSACTION }
    override fun onBind(intent: Intent): IBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != EXIT) return super.onTransact(code, data, reply, flags)
            check(getCallingUid() == Process.myUid() && Application.getProcessName() == "$packageName:owner")
            Process.killProcess(Process.myPid())
            return true
        }
    }
}
