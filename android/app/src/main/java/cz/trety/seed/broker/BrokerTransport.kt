package cz.trety.seed.broker

import android.content.Context
import android.os.SystemClock
import cz.trety.seed.ipc.ProviderInferenceEndpoint
import cz.trety.seed.security.CallerVerifier
import cz.trety.seed.security.TrustedCredentialUse
import java.io.Closeable

/** Inactive composition, not a registered service. A future trusted owner must keep ONE
 * instance, issue native grants explicitly and never expose the grant store via Binder. */
internal class BrokerTransport(context: Context, keys: TrustedCredentialUse) : Closeable {
    val grants = InferenceGrantStore(SystemClock::elapsedRealtime)
    val endpoint = ProviderInferenceEndpoint.withTransport(CallerVerifier(context)::verify) { live ->
        val broker = ProviderBroker(grants, live, OpenRouterClient(keys), clock = SystemClock::elapsedRealtime)
        BrokerInferenceHandler(broker)
    }

    override fun close() = endpoint.close()
}
