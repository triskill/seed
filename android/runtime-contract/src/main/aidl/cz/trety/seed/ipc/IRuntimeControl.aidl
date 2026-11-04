package cz.trety.seed.ipc;
import cz.trety.seed.ipc.IpcResult;
import cz.trety.seed.ipc.RuntimeRequest;
/** Trusted application -> companion. No commands, paths or environment. */
interface IRuntimeControl {
    // Stable transaction IDs; keep StrictTransactions in sync for future protocol versions.
    IpcResult openSession(int version, IBinder owner) = 0;
    IpcResult execute(in RuntimeRequest request) = 1;
    IpcResult closeSession(int version, String sessionId) = 2;
}
