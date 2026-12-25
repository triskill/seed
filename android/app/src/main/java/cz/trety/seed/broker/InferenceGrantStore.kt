package cz.trety.seed.broker

import cz.trety.seed.ipc.Limits
import cz.trety.seed.ipc.SessionApproval
import cz.trety.seed.security.ProviderRegistry
import java.io.Closeable
import java.util.UUID

/** Native-only authority; bounded ledger, no implicit grants and no administrative IPC. */
class InferenceGrantStore(private val clock: () -> Long, private val maxGrants: Int = 64) {
    private class Grant(val uid: Int, val session: String, val provider: String, val model: String,
        val expires: Long, val requests: Int, val maxTokens: Int, val tokens: Long, val concurrency: Int) {
        var revoked = false; var active = 0; var chargedRequests = 0; var chargedTokens = 0L
    }
    class Lease internal constructor(val maxTokens: Int, private val alive: () -> Boolean, private val release: () -> Unit) : Closeable {
        fun valid() = alive()
        override fun close() = release()
        override fun toString() = "INFERENCE_LEASE"
    }
    private val grants = linkedMapOf<String, Grant>()
    private val replays = HashMap<Triple<Int, String, String>, Long>()
    private val inflight = HashSet<Triple<Int, String, String>>()
    private var active = 0
    var denied: Long = 0; private set
    init { require(maxGrants in 1..64) }
    private fun reap() {
        val now = clock()
        grants.entries.removeAll { it.value.expires <= now && it.value.active == 0 }
        replays.entries.removeAll { it.value <= now }
    }
    /** Native policy only. Never hold the ledger lock across the registry handoff. */
    internal fun approve(uid: Int, session: String, model: String, contextWindow: Int, expires: Long,
        requests: Int, maxTokens: Int, tokens: Long, concurrency: Int,
        attach: (SessionApproval, () -> Unit) -> Boolean): Boolean {
        val grant = issue(uid, session, "openrouter", model, expires, requests, maxTokens, tokens, concurrency)
            ?: return false
        var attached = false
        try {
            val value = SessionApproval(Limits.VERSION, session, grant, model, contextWindow, maxTokens, expires)
            attached = value.validFor(session, clock()) && attach(value) { revoke(grant) }
            return attached
        } catch (_: Exception) {
            return false
        } finally {
            if (!attached) revoke(grant)
        }
    }

    @Synchronized fun issue(uid: Int, session: String, provider: String, model: String, expires: Long,
        requests: Int, maxTokens: Int, tokens: Long, concurrency: Int): String? {
        reap()
        if (uid < 0 || !id(session) || ProviderRegistry.resolve(provider) == null || !model(model) ||
            expires <= clock() || expires - clock() > 3_600_000 || requests !in 1..256 || maxTokens !in 1..32768 ||
            tokens !in maxTokens.toLong()..8_388_608L || concurrency !in 1..2 || grants.size >= maxGrants) return null
        val id = UUID.randomUUID().toString()
        grants[id] = Grant(uid, session, provider, model, expires, requests, maxTokens, tokens, concurrency)
        return id
    }
    @Synchronized fun reserve(uid: Int, session: String, grant: String, request: String, provider: String, model: String): Lease? {
        reap()
        val g = grants[grant]
        val key = Triple(uid, session, request)
        if (g == null || g.revoked || g.expires <= clock() || g.uid != uid || g.session != session ||
            g.provider != provider || g.model != model || !id(request) || replays.containsKey(key) || inflight.contains(key) ||
            replays.size >= 4096 || active >= 2 || g.active >= g.concurrency ||
            g.chargedRequests >= g.requests || g.chargedTokens + g.maxTokens > g.tokens) {
            if (denied < Long.MAX_VALUE) denied++
            return null
        }
        g.chargedRequests++; g.chargedTokens += g.maxTokens; g.active++; active++
        replays[key] = g.expires; inflight.add(key)
        var released = false
        return Lease(g.maxTokens, { synchronized(this) { !g.revoked && clock() < g.expires } }, {
            synchronized(this) { if (!released) { released = true; g.active--; active--; inflight.remove(key) } }
        })
    }
    @Synchronized fun revoke(grant: String) {
        val entry = grants[grant] ?: return
        entry.revoked = true
        // Unused grants (including lost attachments) have no active work or accounting
        // to preserve. Keep charged grants and replay protection until normal expiry.
        if (entry.chargedRequests == 0) grants.remove(grant)
    }
    @Synchronized fun chargedRequests(grant: String) = grants[grant]?.chargedRequests ?: 0
    @Synchronized fun chargedTokens(grant: String) = grants[grant]?.chargedTokens ?: 0L
    override fun toString() = "INFERENCE_GRANT_STORE"
    companion object {
        internal fun id(value: String) = value.length in 1..64 && value.all { it.isLetterOrDigit() && it.code < 128 || it in "._-" }
        private fun model(value: String) = value.length in 1..256 && value.all { it.isLetterOrDigit() && it.code < 128 || it in "._:/-" }
    }
}
