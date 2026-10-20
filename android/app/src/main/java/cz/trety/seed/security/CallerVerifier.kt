package cz.trety.seed.security

import android.content.Context
import cz.trety.seed.ipc.AndroidCallerIdentity

/** Call synchronously in EVERY Binder entry before async dispatch or clearing identity. */
class CallerVerifier(context: Context) {
    private val identity = AndroidCallerIdentity(context, "cz.trety.seed.runtime", "cz.trety.seed.permission.PROVIDER_INFERENCE")
    fun verify(): Int = identity.verify()
}
