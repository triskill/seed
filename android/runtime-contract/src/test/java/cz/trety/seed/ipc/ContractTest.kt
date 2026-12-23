package cz.trety.seed.ipc

import org.junit.Assert.*
import org.junit.Test

class ContractTest {
    @Test fun rejectsUnknownVersionMalformedIdsAndOversize() {
        fun request(version: Int = 1, model: String = "model", bytes: Long = 1) = InferenceRequest(version, "session", "request", "grant", "provider", model, bytes, 32, 1000)
        assertEquals(Status.VERSION_MISMATCH, request(version = 2).validate())
        assertEquals(Status.OK, request(model = "org/model:revision-1.2").validate())
        assertEquals(Status.OK, request(model = "x".repeat(256)).validate())
        assertEquals(Status.MALFORMED, request(model = "x".repeat(257)).validate())
        assertEquals(Status.MALFORMED, request(model = "org/model\n").validate())
        assertEquals(Status.MALFORMED, request(model = "org/model name").validate())
        assertEquals(Status.MALFORMED, InferenceRequest(1, "s".repeat(65), "r", "g", "p", "org/m:v", 1, 32, 1000).validate())
        assertEquals(Status.LIMIT_EXCEEDED, request(bytes = Limits.INPUT_BYTES + 1).validate())
        assertEquals(Status.MALFORMED, request(bytes = -1).validate())
        assertEquals(Status.OK, request().validate())
        assertEquals(Status.MALFORMED, RuntimeRequest(1, "session", 999).validate())
    }
    @Test fun inferenceLimitsDoNotExpandEchoOrDefaultSessions() {
        fun request(bytes: Long = 262144, timeout: Long = 180000, output: Long = 1048576) =
            InferenceRequest(1, "s", "r", "g", "openrouter", "org/model", bytes, output, timeout)
        assertEquals(Status.LIMIT_EXCEEDED, request().validate())
        assertEquals(Status.OK, request().validateInference())
        assertEquals(Status.MALFORMED, request(bytes = 0).validateInference())
        assertEquals(Status.LIMIT_EXCEEDED, request(bytes = 262145).validateInference())
        assertEquals(Status.LIMIT_EXCEEDED, request(output = 1048577).validateInference())
        assertEquals(Status.LIMIT_EXCEEDED, request(timeout = 180001).validateInference())
        assertEquals(Status.MALFORMED, request(timeout = -1).validateInference())
        assertEquals(Status.LIMIT_EXCEEDED, request(timeout = 10001).validate())
        assertEquals(Status.OK, request(bytes = 0, timeout = 10000).validate())
        var now = 0L
        val probe = SessionRegistry(clock = { now })
        val inference = SessionRegistry.forInference { now }
        val first = probe.open(10, { {} })!!
        val second = inference.open(10, { {} })!!
        now = 60000
        assertFalse(probe.owns(10, first))
        assertFalse(inference.owns(11, second))
        assertTrue(inference.owns(10, second))
        now = 179999
        assertTrue(inference.owns(10, second))
        now++
        assertFalse(inference.owns(10, second))
    }

    @Test fun sessionsRetireOnDeathTimeoutCloseAndNeverReconnect() {
        var now = 0L
        val sessions = SessionRegistry(clock = { now }, capacity = 1, ttlMillis = 100)
        var death: (() -> Unit)? = null
        var removed = 0
        val first = sessions.open(10, { callback -> death = callback; {} }, { removed++ })!!
        assertNull(sessions.open(10, { {} }))
        assertFalse(sessions.owns(11, first))
        death!!()
        assertFalse(sessions.owns(10, first))
        assertEquals(1, removed)
        val second = sessions.open(10, { {} })!!
        assertNotEquals(first, second)
        now = 101
        assertFalse(sessions.owns(10, second))
        val third = sessions.open(10, { {} })!!
        assertFalse(sessions.close(11, third))
        assertTrue(sessions.close(10, third))
        assertFalse(sessions.owns(10, third))
        // Already-dead Binder may call the recipient while registering.
        assertNull(sessions.open(10, { callback -> callback(); {} }))
        sessions.shutdown()
    }
    @Test fun shutdownIsolatesBothHooksAndRetiresEverySessionExactlyOnce() {
        val sessions = SessionRegistry()
        val deaths = mutableListOf<() -> Unit>()
        val retired = IntArray(3)
        val unlinked = IntArray(3)
        repeat(3) { index ->
            sessions.open(10, { death ->
                deaths += death
                ({ unlinked[index]++; if (index == 0) throw IllegalStateException("unlink") })
            }, { retired[index]++; if (index == 0) throw IllegalStateException("retired") })!!
        }
        sessions.shutdown()
        sessions.shutdown()
        deaths.forEach { it() }
        assertArrayEquals(intArrayOf(1, 1, 1), retired)
        assertArrayEquals(intArrayOf(1, 1, 1), unlinked)
        assertNull(sessions.open(10, { {} }))
    }
    @Test fun throwingRetiredHookDoesNotAbortExpiryBatch() {
        var now = 0L
        val sessions = SessionRegistry(clock = { now }, ttlMillis = 10)
        var retired = 0
        repeat(3) { index -> sessions.open(10, { {} }, {
            retired++; if (index == 0) throw IllegalStateException("retired")
        })!! }
        now = 11
        sessions.reap()
        assertEquals(3, retired)
    }
    @Test fun scheduledExpirySurvivesThrowingHooksAndReapsFutureSessions() {
        val now = java.util.concurrent.atomic.AtomicLong(0)
        val sessions = SessionRegistry(clock = now::get, ttlMillis = 10)
        val first = java.util.concurrent.CountDownLatch(1)
        val second = java.util.concurrent.CountDownLatch(1)
        val timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
        sessions.open(10, { { throw IllegalStateException("unlink") } }, {
            first.countDown(); throw IllegalStateException("retired")
        })!!
        try {
            now.set(11)
            timer.scheduleWithFixedDelay({ sessions.reap() }, 0, 5, java.util.concurrent.TimeUnit.MILLISECONDS)
            assertTrue(first.await(2, java.util.concurrent.TimeUnit.SECONDS))
            sessions.open(10, { {} }, { second.countDown() })!!
            now.set(22)
            assertTrue("future scheduled reap must still run", second.await(2, java.util.concurrent.TimeUnit.SECONDS))
        } finally { timer.shutdownNow(); sessions.shutdown() }
    }
    @Test fun deathAndCloseIsolateHooksAndFatalErrorsStillEscape() {
        val sessions = SessionRegistry()
        var death: (() -> Unit)? = null
        var retired = 0
        sessions.open(10, { callback -> death = callback; { throw IllegalStateException() } }, { retired++ })!!
        death!!(); death!!()
        val next = sessions.open(10, { {} }, { retired++; throw IllegalStateException() })!!
        assertTrue(sessions.close(10, next))
        assertFalse(sessions.close(10, next))
        assertEquals(2, retired)
        val fatal = object : VirtualMachineError() {}
        val id = sessions.open(10, { { throw fatal } }, { retired++ })!!
        try { sessions.close(10, id); fail("fatal error swallowed") } catch (error: VirtualMachineError) { assertSame(fatal, error) }
        assertEquals(3, retired)
        sessions.shutdown()
    }
    @Test fun concurrentDeathCloseAndShutdownRetireExactlyOnceWithReentrantHook() {
        val sessions = SessionRegistry()
        var death: (() -> Unit)? = null
        val retired = java.util.concurrent.atomic.AtomicInteger()
        val unlinked = java.util.concurrent.atomic.AtomicInteger()
        val id = sessions.open(10, { callback ->
            death = callback
            ({ unlinked.incrementAndGet(); callback(); throw IllegalStateException() })
        }, { retired.incrementAndGet(); sessions.shutdown(); throw IllegalStateException() })!!
        val start = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(3)
        try {
            val tasks = listOf<() -> Unit>({ death!!() }, { sessions.close(10, id); Unit }, { sessions.shutdown() })
                .map { action -> pool.submit { start.await(); action() } }
            start.countDown()
            tasks.forEach { it.get(2, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1, retired.get())
            assertEquals(1, unlinked.get())
        } finally { pool.shutdownNow(); sessions.shutdown() }
    }
    @Test fun fatalRetiredHookIsNotSwallowed() {
        val sessions = SessionRegistry()
        val fatal = object : VirtualMachineError() {}
        val id = sessions.open(10, { {} }, { throw fatal })!!
        try { sessions.close(10, id); fail("fatal error swallowed") }
        catch (error: VirtualMachineError) { assertSame(fatal, error) }
        assertFalse(sessions.close(10, id))
        sessions.shutdown()
    }
    @Test fun metadataNeverAppearsInToString() {
        val request = InferenceRequest(1, "sensitive", "sensitive", "sensitive", "sensitive", "sensitive", 1, 1, 100)
        assertFalse(request.toString().contains("sensitive"))
    }
}
