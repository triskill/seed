package cz.trety.seed.security

import android.app.Service
import android.content.Intent
import cz.trety.seed.ipc.AndroidCallerIdentity
import cz.trety.seed.ipc.ProviderInferenceEndpoint

/** Public only in debug. Exact outsider package still fails real installed signer + permission checks. */
class VerifierIpcFixtureService : Service() {
    private lateinit var endpoint: ProviderInferenceEndpoint
    override fun onCreate() {
        super.onCreate()
        val verifier = AndroidCallerIdentity(this, "cz.trety.seed.probe.outsider", "cz.trety.seed.permission.PROVIDER_INFERENCE")
        endpoint = ProviderInferenceEndpoint(verifier::verify)
    }
    override fun onBind(intent: Intent) = endpoint
    override fun onDestroy() { endpoint.close(); super.onDestroy() }
}
