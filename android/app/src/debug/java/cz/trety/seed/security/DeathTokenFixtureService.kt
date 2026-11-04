package cz.trety.seed.security

import android.app.Service
import android.content.Intent
import android.os.*

/** Dedicated debug process solely for real Binder death tests. No external command or PID input. */
class DeathTokenFixtureService : Service() {
    private val token = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            if (getCallingUid() != Process.myUid()) throw SecurityException("fixture caller denied")
            Process.killProcess(Process.myPid())
            return true
        }
    }
    override fun onBind(intent: Intent) = token
}
