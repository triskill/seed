package cz.trety.seed.security

import android.app.Service
import android.content.Intent
import cz.trety.seed.ipc.ProviderInferenceEndpoint

/** Fixture only. Production has NO exported inference service until Task 4. */
class InferenceIpcFixtureService : Service() {
    private lateinit var endpoint: ProviderInferenceEndpoint
    override fun onCreate() { super.onCreate(); endpoint = ProviderInferenceEndpoint(CallerVerifier(this)::verify) }
    override fun onBind(intent: Intent) = endpoint
    override fun onDestroy() { endpoint.close(); super.onDestroy() }
}
