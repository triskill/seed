package cz.trety.seed.ipc

import java.util.UUID

/** No grants are stored or minted here. All authority ends with this instance/session. */
class SessionRegistry private constructor(
    private val clock: () -> Long,
    private val capacity: Int,
    private val ttlMillis: Long,
    maxTtl: Long,
) {
    constructor(clock: () -> Long = { System.nanoTime() / 1_000_000 }, capacity: Int = Limits.SESSIONS,
        ttlMillis: Long = Limits.SESSION_MILLIS) : this(clock, capacity, ttlMillis, Limits.SESSION_MILLIS)

    companion object {
        internal fun forInference(clock: () -> Long) =
            SessionRegistry(clock, Limits.SESSIONS, Limits.INFERENCE_MILLIS, Limits.INFERENCE_MILLIS)
    }

    private class Entry(val uid: Int, val expires: Long, val retired: () -> Unit) { var unlink: () -> Unit = {} }
    private val entries = mutableMapOf<String, Entry>()
    private var stopped = false
    init { require(capacity in 1..Limits.SESSIONS && ttlMillis in 1..maxTtl) }

    /** link must register the supplied death recipient and return its unlink action. */
    @Synchronized fun open(uid: Int, link: ((() -> Unit) -> (() -> Unit)), retired: () -> Unit = {}): String? {
        reap()
        if (stopped || entries.size >= capacity) return null
        val id = UUID.randomUUID().toString()
        val entry = Entry(uid, clock() + ttlMillis, retired)
        entries[id] = entry
        try {
            val unlink = link { retire(id) }
            if (entries[id] !== entry) { unlink(); return null }
            entry.unlink = unlink
        } catch (_: Exception) { retire(id); return null }
        return id
    }
    @Synchronized fun owns(uid: Int, id: String): Boolean { reap(); return entries[id]?.uid == uid }
    @Synchronized fun close(uid: Int, id: String): Boolean {
        if (!owns(uid, id)) return false
        retire(id); return true
    }
    @Synchronized private fun retire(id: String) {
        val entry = entries.remove(id) ?: return
        // Removal owns retirement exactly once, including reentrant death/close callbacks.
        // A broken Binder unlink must not skip cancellation, nor may either ordinary
        // failure escape into shutdown's batch or suppress subsequent scheduled reaps.
        try {
            try { entry.unlink() } catch (_: Exception) { }
        } finally {
            try { entry.retired() } catch (_: Exception) { }
        }
    }
    @Synchronized fun reap() { entries.filterValues { it.expires <= clock() }.keys.toList().forEach(::retire) }
    @Synchronized fun shutdown() { stopped = true; entries.keys.toList().forEach(::retire) }
}
