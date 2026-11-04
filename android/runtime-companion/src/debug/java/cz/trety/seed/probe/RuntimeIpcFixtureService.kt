package cz.trety.seed.probe

import android.app.Service
import android.content.Intent
import cz.trety.seed.ipc.AndroidCallerIdentity
import cz.trety.seed.ipc.RuntimeControlEndpoint

/** Debug-only. No launcher or terminal implementation. */
class RuntimeIpcFixtureService : Service() {
    private lateinit var endpoint: RuntimeControlEndpoint
    override fun onCreate() {
        super.onCreate()
        val verifier = AndroidCallerIdentity(this, "cz.trety.seed", "cz.trety.seed.permission.RUNTIME_CONTROL")
        endpoint = RuntimeControlEndpoint(verifier::verify)
    }
    override fun onBind(intent: Intent) = endpoint
    override fun onDestroy() { endpoint.close(); super.onDestroy() }
}
