package cz.trety.seed.ipc

import java.util.UUID

/** Session-bound metadata only. The native ledger, never this registry, issues grants. */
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

    private class Entry(val uid: Int, var expires: Long, val retired: () -> Unit) {
        var unlink: (() -> Unit)? = null // Opening entries count towards capacity but authorize nothing.
        var approval: SessionApproval? = null
        var revoke: () -> Unit = {}
    }
    private val entries = mutableMapOf<String, Entry>()
    private var stopped = false
    init { require(capacity in 1..Limits.SESSIONS && ttlMillis in 1..maxTtl) }

    /** Reserve capacity before linking. Never hold the registry lock across a Binder call. */
    fun open(uid: Int, link: ((() -> Unit) -> (() -> Unit)), retired: () -> Unit = {}): String? {
        reap()
        val id = UUID.randomUUID().toString()
        val entry = synchronized(this) {
            if (stopped || entries.size >= capacity) return null
            Entry(uid, clock() + ttlMillis, retired).also { entries[id] = it }
        }
        val unlink = try { link { retire(id) } } catch (_: Exception) { retire(id); return null }
        synchronized(this) {
            if (entries[id] === entry && clock() < entry.expires) {
                entry.unlink = unlink
                return id
            }
        }
        // Death, shutdown or expiry during link: nobody else received this unlink action.
        try { retire(id) } finally { try { unlink() } catch (_: Exception) { } }
        return null
    }

    /** Local ledger handoff only. The caller must revoke on failure. Reads never renew authority. */
    fun attach(uid: Int, value: SessionApproval, revoke: () -> Unit): Boolean =
        live(uid, value.sessionId) { entry ->
            if (entry.approval != null || value.expiresAtElapsed > entry.expires ||
                !value.validFor(value.sessionId, clock())) return@live false
            entry.expires = value.expiresAtElapsed
            entry.approval = value
            entry.revoke = revoke
            true
        } == true

    fun approval(uid: Int, id: String): SessionApproval? = live(uid, id) { it.approval }
    internal fun expiry(uid: Int, id: String): Long? = live(uid, id) { it.expires }
    fun owns(uid: Int, id: String) = live(uid, id) { true } == true

    private fun <T> live(uid: Int, id: String, action: (Entry) -> T): T? {
        val expired = synchronized(this) {
            val entry = entries[id] ?: return null
            if (entry.uid != uid || entry.unlink == null) return null
            if (clock() < entry.expires) return action(entry)
            entries.remove(id)
        }
        expired?.finish()
        return null
    }

    fun close(uid: Int, id: String): Boolean {
        val entry = synchronized(this) {
            val current = entries[id] ?: return false
            if (current.uid != uid || current.unlink == null) return false
            entries.remove(id)!!
        }
        val wasLive = clock() < entry.expires
        entry.finish()
        return wasLive
    }

    private fun retire(id: String) = synchronized(this) { entries.remove(id) }?.finish()

    // Removal owns cleanup exactly once. In a batch, revoke *all* authority before
    // touching any remote owner. An ordinary hook failure must not stop scheduled reaps.
    private fun Entry.finish() { revokeGrant(); unlinkOwner() }
    private fun Entry.revokeGrant() { try { revoke() } catch (_: Exception) { } }
    private fun Entry.unlinkOwner() {
        try {
            try { unlink?.invoke() } catch (_: Exception) { }
        } finally {
            try { retired() } catch (_: Exception) { }
        }
    }

    fun reap() = drain(false)
    fun shutdown() = drain(true)
    private fun drain(all: Boolean) {
        val removed = synchronized(this) {
            if (all) stopped = true
            val now = clock()
            val ids = entries.filterValues { all || it.expires <= now }.keys
            ids.mapNotNull { entries.remove(it) }
        }
        removed.forEach { it.revokeGrant() }
        removed.forEach { it.unlinkOwner() }
    }
}
