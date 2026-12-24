package cz.trety.seed.fixture.server

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import cz.trety.seed.broker.*
import cz.trety.seed.ipc.*

/** This service and its synthetic grant policy exist only in the disposable server APK. */
class BrokerService : Service() {
    private lateinit var endpoint: ProviderInferenceEndpoint
    override fun onCreate() {
        super.onCreate()
        val identity = AndroidCallerIdentity(this, "cz.trety.seed.fixture.client", "$packageName.INFER")
        endpoint = ProviderInferenceEndpoint.withTransport(identity::verify, ::FixtureHandler)
    }
    override fun onBind(intent: Intent): IBinder = endpoint
    override fun onDestroy() {
        try { endpoint.close() } finally { super.onDestroy() }
    }
}

private class FixtureHandler(private val live: (Int, String) -> Boolean) : InferenceHandler {
    private val grants = InferenceGrantStore(SystemClock::elapsedRealtime)
    private val issued = mutableMapOf<Pair<Int, String>, String>()
    private var upstream: FixtureUpstream? = null
    private var handler: BrokerInferenceHandler? = null
    private var closed = false

    @Synchronized override fun submit(uid: Int, request: InferenceRequest): InferenceChannel {
        val session = request.sessionId
        if (closed || !live(uid, session) || request.grantId != "fixture") return InferenceChannel(Status.DENIED)
        issued.keys.removeAll { !live(it.first, it.second) }
        val grant = issued.getOrPut(uid to session) {
            grants.issue(uid, session, "openrouter", "test-model", SystemClock.elapsedRealtime() + 60000,
                requests = 12, maxTokens = 8, tokens = 96, concurrency = 2) ?: return InferenceChannel(Status.DENIED)
        }
        // Initialize only for verified calls on a Binder thread, never the main thread.
        val peer = upstream ?: FixtureUpstream().also { upstream = it }
        val real = handler ?: BrokerInferenceHandler(ProviderBroker(grants, live, peer.client(),
            clock = SystemClock::elapsedRealtime)).also { handler = it }
        return real.submit(uid, with(request) {
            InferenceRequest(version, session, requestId, grant, providerId, modelId, inputBytes, outputBytes, timeoutMillis)
        })
    }

    @Synchronized override fun cancel(uid: Int, session: String, request: String) {
        handler?.cancel(uid, session, request)
    }

    @Synchronized override fun close() {
        closed = true
        try { handler?.close() } finally { upstream?.close() }
    }
}
