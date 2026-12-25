package cz.trety.seed.bridge

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class InferenceBindingTest {
    private class Fake : ServiceConnector<String> {
        override val policy = ServicePolicy("client", "server", "server.Broker", "server.INFER", 1)
        private val installed = ServiceEvidence("client", 101, "server", "server.Broker", 102, 102,
            setOf("server"), 1, 123, 456, setOf("certificate"), true, "server.INFER", "server",
            true, true, true, true, false)
        var snapshot: ServiceEvidence? = installed
        var now = 100L
        var binds = 0
        var watches = 0
        var unbinds = 0
        var retired = 0
        val entered = CountDownLatch(1)
        val unbound = CountDownLatch(1)
        var onBind: () -> Boolean = { events.connected("remote"); true }
        var onWatch: () -> Boolean = { true }
        var onRetire: () -> Boolean = { true }
        var onUnbind: () -> Unit = {}
        lateinit var events: BindingEvents<String>
        val binding = InferenceBinding(this)
        override fun elapsed() = now
        override fun inspect() = snapshot
        override fun bind(events: BindingEvents<String>): Boolean {
            this.events = events
            binds++
            entered.countDown()
            return onBind()
        }
        override fun watch(peer: String): Boolean { watches++; return peer == "remote" && onWatch() }
        override fun retire(): Boolean { retired++; return onRetire() }
        override fun unbind() { unbinds++; unbound.countDown(); onUnbind() }
    }

    @Test fun synchronousCallbackWaitsForRegistrationAndExplicitStopIsFinal() = with(Fake()) {
        onBind = { events.connected("remote"); assertNull(binding.peer); true }
        assertTrue(binding.connect(2000)); assertEquals("remote", binding.peer)
        assertFalse(binding.connect(2000)); assertTrue(binding.stop(2000))
        events.connected("remote"); assertNull(binding.peer); assertFalse(binding.connect(100))
        assertTrue(binding.stop(100)); assertEquals(1, binds); assertEquals(1, unbinds); assertEquals(1, retired)
    }

    @Test fun noRegistrationForMissingOrUntrustedInstall() {
        for (missing in listOf(true, false)) with(Fake()) {
            snapshot = if (missing) null else snapshot!!.copy(compatible = false)
            assertFalse(binding.connect(2000)); assertTrue(binding.stop(2000)); assertNull(binding.peer)
            assertEquals(0, binds); assertEquals(0, unbinds)
        }
    }

    @Test fun rejectsLateOrChangedInstallAndInvalidCallbacks() {
        for (invalid in listOf<Fake.() -> Unit>(
            { events.connected(null) }, { events.connected("wrong-interface") },
            { events.connected("remote"); events.connected("remote") },
            { events.connected("remote"); snapshot = snapshot!!.copy(updatedAt = 999) },
            { events.connected("remote"); now = 2100 }, { events.lost() },
            { events.connected("remote"); onWatch = { now = 2100; true } },
            { events.connected("remote"); onWatch = { events.lost(); true } },
            { events.connected("remote"); onWatch = { snapshot = null; true } },
        )) with(Fake()) {
            onBind = { invalid(); true }
            assertFalse(binding.connect(2000)); assertTrue(binding.stop(2000)); assertNull(binding.peer)
            assertEquals(1, unbinds)
        }
    }

    @Test fun registrationFailureStillNeedsExactlyOneUnbind() {
        for (throws in listOf(false, true)) with(Fake()) {
            onBind = { events.connected("remote"); if (throws) error("failed registration") else false }
            assertFalse(binding.connect(2000)); assertTrue(binding.stop(2000)); assertEquals(0, watches)
            assertEquals(1, unbinds)
        }
    }

    @Test fun stalledRegistrationPinsUntilLateCleanup() = with(Fake()) {
        val release = CountDownLatch(1)
        onBind = { release.await(); events.connected("remote"); true }
        var result: Boolean? = null
        val starter = thread { result = binding.connect(3000) }
        assertTrue(entered.await(2, TimeUnit.SECONDS)); assertFalse(binding.connect(100))
        assertFalse(binding.stop(30)); starter.join(1000); assertFalse(starter.isAlive); assertEquals(false, result)
        assertNull(binding.peer); release.countDown(); assertTrue(binding.stop(2000))
        assertEquals(1, binds); assertEquals(1, unbinds); assertEquals(0, watches)
    }

    @Test fun callbackTimeoutRevokesPendingConnection() = with(Fake()) {
        onBind = { true }
        assertFalse(binding.connect(100)); assertTrue(binding.stop(2000))
        events.connected("remote"); assertNull(binding.peer); assertEquals(0, watches); assertEquals(1, unbinds)
    }

    @Test fun lossSignalsImmediatelyAndDrainPrecedesUnbind() = with(Fake()) {
        val release = CountDownLatch(1)
        onRetire = { release.await(); true }
        assertTrue(binding.connect(2000)); events.lost(); events.connected("remote")
        assertNull(binding.peer); assertFalse(binding.stop(30)); assertEquals(0, unbinds)
        release.countDown(); assertTrue(unbound.await(2, TimeUnit.SECONDS)); assertTrue(binding.stop(2000))
        assertEquals(1, watches); assertEquals(1, unbinds); assertEquals(1, retired)
    }

    @Test fun duplicateCallbackAfterPublicationCannotReplaceEndpoint() = with(Fake()) {
        assertTrue(binding.connect(2000)); events.connected("other")
        assertNull(binding.peer); assertTrue(binding.stop(2000)); assertEquals(1, watches)
    }

    @Test fun lossBeforeConnectAndStalledUnbindAreTerminal() {
        with(Fake()) {
            assertTrue(binding.stop(100)); assertFalse(binding.connect(100)); assertEquals(0, binds)
        }
        with(Fake()) {
            val release = CountDownLatch(1)
            onUnbind = { release.await() }
            assertTrue(binding.connect(2000)); events.lost()
            assertTrue(unbound.await(2, TimeUnit.SECONDS)); assertFalse(binding.stop(20))
            assertNull(binding.peer); assertFalse(binding.connect(2000))
            release.countDown(); assertTrue(binding.stop(2000)); assertEquals(1, unbinds)
        }
    }

    @Test fun uncertainCleanupPermanentlyBlocksReplacement() {
        for (failure in listOf<Fake.() -> Unit>({ onRetire = { false } }, { onUnbind = { error("unknown") } })) with(Fake()) {
            failure(); assertTrue(binding.connect(2000)); assertFalse(binding.stop(2000)); assertFalse(binding.stop(50))
            assertNull(binding.peer); assertFalse(binding.connect(100)); assertEquals(1, unbinds)
        }
    }
}
