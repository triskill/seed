package cz.trety.seed.ipc;
import cz.trety.seed.ipc.IpcResult;
import cz.trety.seed.ipc.InferenceRequest;
import android.os.ParcelFileDescriptor;
/** Companion -> trusted app. No credential administration or transport configuration. */
interface IProviderInference {
    // Stable transaction IDs; keep StrictTransactions in sync for future protocol versions.
    IpcResult openSession(int version, IBinder owner) = 0;
    IpcResult submit(in InferenceRequest request, in ParcelFileDescriptor input, in ParcelFileDescriptor output) = 1;
    IpcResult cancel(int version, String sessionId, String requestId) = 2;
    IpcResult closeSession(int version, String sessionId) = 3;
}
