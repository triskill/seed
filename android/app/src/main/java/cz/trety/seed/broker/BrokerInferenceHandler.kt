package cz.trety.seed.broker

import android.os.Build
import cz.trety.seed.ipc.InferenceChannel
import cz.trety.seed.ipc.InferenceHandler
import cz.trety.seed.ipc.InferenceRequest
import cz.trety.seed.ipc.ServerInferencePipe
import cz.trety.seed.ipc.Status

/** Shared by the inactive composition and disposable APK. No grant creation here. */
internal class BrokerInferenceHandler(private val broker: ProviderBroker) : InferenceHandler {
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
