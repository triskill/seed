package cz.trety.seed.broker

import android.content.Context
import android.os.Build
import android.os.SystemClock
import cz.trety.seed.ipc.InferenceChannel
import cz.trety.seed.ipc.InferenceHandler
import cz.trety.seed.ipc.InferenceRequest
import cz.trety.seed.ipc.ProviderInferenceEndpoint
import cz.trety.seed.ipc.ServerInferencePipe
import cz.trety.seed.ipc.Status
import cz.trety.seed.security.CallerVerifier
import cz.trety.seed.security.TrustedCredentialUse
import java.io.Closeable

/** Inactive composition, not a registered service. A future trusted owner must keep ONE
 * instance, issue native grants explicitly and never expose the grant store via Binder. */
internal class BrokerTransport(context: Context, keys: TrustedCredentialUse) : Closeable {
    val grants = InferenceGrantStore(SystemClock::elapsedRealtime)
    val endpoint = ProviderInferenceEndpoint.withTransport(CallerVerifier(context)::verify) { live ->
        val broker = ProviderBroker(grants, live, OpenRouterClient(keys), clock = SystemClock::elapsedRealtime)
        object : InferenceHandler {
            override fun submit(uid: Int, request: InferenceRequest): InferenceChannel {
                if (Build.VERSION.SDK_INT < 30) return InferenceChannel(Status.UNAVAILABLE)
                // The endpoint has already bounded both lengths before narrowing to Int.
                val metadata = with(request) {
                    BrokerRequest(sessionId, requestId, grantId, providerId, modelId,
                        inputBytes.toInt(), outputBytes.toInt(), timeoutMillis)
                }
                val pipe = broker.open(uid, metadata, ServerInferencePipe::create)
                return pipe?.client ?: InferenceChannel(Status.DENIED)
            }

            override fun cancel(uid: Int, session: String, request: String) = broker.cancel(uid, session, request)
            override fun close() = broker.close()
        }
    }

    override fun close() = endpoint.close()
}
