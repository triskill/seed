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
    @Test fun metadataNeverAppearsInToString() {
        val request = InferenceRequest(1, "sensitive", "sensitive", "sensitive", "sensitive", "sensitive", 1, 1, 100)
        assertFalse(request.toString().contains("sensitive"))
    }
}
