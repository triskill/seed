package cz.trety.seed.fixture.server

import cz.trety.seed.broker.InferenceGrantStore
import cz.trety.seed.ipc.SessionRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/** Exercise the real registry/ledger handoff without Android Binder or a network. */
class SessionGrantTest {
    private var now = 100L
    private val sessions = SessionRegistry(clock = { now })
    private val grants = InferenceGrantStore(clock = { now })
    private fun reserve(id: String, grant: String, request: String) =
        grants.reserve(42, id, grant, request, "openrouter", "test-model")

    @Test fun attachmentLosesToDeathWithoutStrandingSpendingAuthority() {
        lateinit var death: () -> Unit
        val id = sessions.open(42, { callback -> death = callback; {} })!!
        lateinit var grant: String
        assertFalse(grants.approve(42, id, "test-model", 32768, 900, 2, 8, 16, 1) { value, revoke ->
            grant = value.grantId
            death()
            sessions.attach(42, value, revoke)
        })
        assertNull(sessions.approval(42, id))
        assertNull(reserve(id, grant, "late"))
    }

    @Test fun shutdownRevokesAllLeasesBeforeFirstBinderUnlink() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val leases = List(2) {
            val id = sessions.open(42, { { entered.countDown(); release.await(5, TimeUnit.SECONDS); Unit } })!!
            assertTrue(grants.approve(42, id, "test-model", 32768, 900, 2, 8, 16, 1) { value, revoke ->
                sessions.attach(42, value, revoke)
            })
            reserve(id, sessions.approval(42, id)!!.grantId, "active")!!
        }
        val pool = Executors.newSingleThreadExecutor()
        try {
            assertTrue(leases.all { it.valid() })
            val stopped = pool.submit { sessions.shutdown() }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertTrue(leases.none { it.valid() })
            release.countDown()
            stopped.get(2, TimeUnit.SECONDS)
        } finally {
            release.countDown(); leases.forEach { it.close() }; pool.shutdownNow()
        }
    }

    @Test fun retirementDirectlyRevokesEvenBeforeBrokerObservesLostSession() {
        for (cause in listOf("death", "close", "expiry")) {
            now += 1000
            lateinit var death: () -> Unit
            val id = sessions.open(42, { callback -> death = callback; {} })!!
            assertTrue(grants.approve(42, id, "test-model", 32768, now + 900, 2, 8, 16, 1) { value, revoke ->
                sessions.attach(42, value, revoke)
            })
            val grant = sessions.approval(42, id)!!.grantId
            val lease = reserve(id, grant, "first")!!
            assertTrue(lease.valid())
            when (cause) {
                "death" -> death()
                "close" -> assertTrue(sessions.close(42, id))
                "expiry" -> { now += 900; sessions.reap() }
            }
            assertFalse(lease.valid())
            lease.close()
            assertNull(reserve(id, grant, "second"))
            assertNull(sessions.approval(42, id))
        }
    }
}
