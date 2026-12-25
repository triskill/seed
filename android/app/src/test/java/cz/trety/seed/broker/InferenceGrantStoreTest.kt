package cz.trety.seed.broker

import cz.trety.seed.ipc.SessionApproval
import org.junit.Assert.*
import org.junit.Test

class InferenceGrantStoreTest {
    private var now = 100L
    private fun store() = InferenceGrantStore(clock = { now })
    private fun issue(s: InferenceGrantStore, requests: Int = 3, tokens: Long = 24, concurrency: Int = 1) =
        s.issue(42, "session", "openrouter", "approved/model", now + 900, requests, 8, tokens, concurrency)!!
    private fun take(s: InferenceGrantStore, g: String, id: String = "r", uid: Int = 42, session: String = "session", provider: String = "openrouter", model: String = "approved/model") =
        s.reserve(uid, session, g, id, provider, model)

    private fun provision(store: InferenceGrantStore, session: String = "session", context: Int = 32768,
        attach: (SessionApproval, () -> Unit) -> Boolean) = store.approve(42, session, "approved/model",
            context, now + 900, requests = 1, maxTokens = 8, tokens = 8, concurrency = 1, attach = attach)

    @Test fun nativeApprovalIsBoundToOneSessionAndRevocationInvalidatesActiveWork() {
        val ledger = store()
        lateinit var old: SessionApproval
        lateinit var retire: () -> Unit
        assertTrue(provision(ledger) { value, revoke -> old = value; retire = revoke; true })
        assertTrue(old.validFor("session", now))
        assertEquals(1000L, old.expiresAtElapsed)
        assertEquals("approved/model", old.modelId)
        assertEquals(8, old.maxTokens)
        assertNull(take(ledger, old.grantId, uid = 10))
        val lease = take(ledger, old.grantId)!!
        assertTrue(lease.valid())
        retire(); retire()
        assertFalse(lease.valid()); lease.close()
        assertEquals(8, ledger.chargedTokens(old.grantId))
        assertNull(take(ledger, old.grantId, "new"))
        lateinit var fresh: SessionApproval
        assertTrue(provision(ledger, "replacement") { value, _ -> fresh = value; true })
        assertNotEquals(old.grantId, fresh.grantId)
        assertNull(take(ledger, old.grantId, session = "replacement"))
        assertNull(take(ledger, fresh.grantId))
        take(ledger, fresh.grantId, session = "replacement")!!.close()
        assertNull(take(ledger, fresh.grantId, "second", session = "replacement"))
    }

    @Test fun failedAttachmentCannotConsumeTheLastSlotButChargedGrantsRemain() {
        val ledger = InferenceGrantStore(clock = { now }, maxGrants = 1)
        assertFalse(provision(ledger) { _, _ -> false })
        assertFalse(provision(ledger) { _, _ -> error("binder died") })
        lateinit var id: String
        assertTrue(provision(ledger) { value, _ -> id = value.grantId; true })
        take(ledger, id)!!.close()
        ledger.revoke(id)
        assertFalse(provision(ledger) { _, _ -> true })
        assertEquals(8, ledger.chargedTokens(id))
    }

    @Test fun refusalOrExceptionCannotLeaveIssuedAuthority() {
        val ledger = store()
        for (throws in listOf(false, true)) {
            var grant: String? = null
            assertFalse(provision(ledger) { value, _ ->
                assertFalse(Thread.holdsLock(ledger))
                grant = value.grantId
                if (throws) error("retired during attachment")
                false
            })
            assertNotNull(grant)
            assertNull(take(ledger, grant!!))
        }
        assertFalse(provision(ledger, context = 7) { _, _ -> fail("invalid policy exposed"); true })
    }

    @Test fun nativeGrantIsRandomBoundAndSingleUseRequestIds() {
        val s = store(); val g = issue(s)
        assertNotEquals(g, issue(s))
        assertNull(take(s,g,uid=7)); assertNull(take(s,g,session="other"))
        assertNull(take(s,g,provider="other")); assertNull(take(s,g,model="other"))
        val lease = take(s,g)!!; assertEquals(8, lease.maxTokens)
        lease.close(); assertNull(take(s,g)); assertNotNull(take(s,g,"r2"))
    }
    @Test fun reservesConservativeBudgetAndReleasesOnlyOnActualExit() {
        val s = store(); val g = issue(s, requests=2, tokens=16)
        val lease = take(s,g)!!
        assertNull(take(s,g,"busy")); lease.close(); lease.close()
        val second = take(s,g,"second")!!; second.close()
        assertNull(take(s,g,"third"))
        assertEquals(2, s.chargedRequests(g)); assertEquals(16, s.chargedTokens(g))
    }
    @Test fun expiryRevocationAndBoundedGlobalConcurrency() {
        val s = store(); val a = issue(s); val b = issue(s); val c = issue(s)
        val x = take(s,a,"a")!!; val y = take(s,b,"b")!!
        assertNull(take(s,c,"c")); x.close(); assertNotNull(take(s,c,"c"))
        s.revoke(b); assertFalse(y.valid()); y.close(); assertNull(take(s,b,"new"))
        now = 1000; assertNull(take(s,a,"late"))
    }
    @Test fun expiredReplayTombstoneCannotReplaceStillRunningGeneration() {
        val s=store(); val old=issue(s); val running=take(s,old)!!
        now=1001; val fresh=issue(s)
        assertNull(take(s,fresh)); running.close()
        assertNotNull(take(s,fresh))
    }
    @Test fun cumulativeTokenCapacityIsReservedEvenWithoutCompletion() {
        val s=store(); val g=issue(s,requests=10,tokens=9)
        take(s,g)!!.close(); assertNull(take(s,g,"next")); assertEquals(8,s.chargedTokens(g))
        assertTrue(s.denied>0)
    }
    @Test fun replayAcrossGrantsAndRevokeDoNotReleaseConcurrencyEarly() {
        val s=store(); val a=issue(s); val b=issue(s); val c=issue(s)
        val first=take(s,a)!!
        assertNull(take(s,b))
        val second=take(s,b,"second")!!; s.revoke(a)
        assertNull(take(s,c,"third")); first.close()
        take(s,c,"third")!!.close(); second.close()
    }
    @Test fun boundedStorageNeverEvictsReplayProtectionForLiveGrants() {
        val s = InferenceGrantStore(clock={now}, maxGrants=2)
        val g = issue(s); issue(s); assertNull(s.issue(42,"session","openrouter","approved/model",1000,1,8,8,1))
        val l = take(s,g)!!; l.close(); s.revoke(g)
        assertNull(take(s,g)); now=1001
        assertNotNull(issue(s))
        assertNull(s.issue(42,"session","https://evil","approved/model",2000,1,8,8,1))
    }
}
