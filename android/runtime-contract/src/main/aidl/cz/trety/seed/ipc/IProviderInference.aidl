package cz.trety.seed.ipc;
import cz.trety.seed.ipc.IpcResult;
import cz.trety.seed.ipc.InferenceRequest;
import cz.trety.seed.ipc.InferenceChannel;
import cz.trety.seed.ipc.SessionApproval;
/** Companion -> trusted app. No credential administration or transport configuration. */
interface IProviderInference {
    // Stable transaction IDs; keep StrictTransactions in sync for future protocol versions.
    IpcResult openSession(int version, IBinder owner) = 0;
    InferenceChannel submit(in InferenceRequest request) = 1;
    IpcResult cancel(int version, String sessionId, String requestId) = 2;
    IpcResult closeSession(int version, String sessionId) = 3;
    // Lookup only. No caller-supplied policy; null if unavailable or denied.
    @nullable SessionApproval readApproval(int version, String sessionId) = 4;
}
