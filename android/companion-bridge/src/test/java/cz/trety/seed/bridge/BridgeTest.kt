package cz.trety.seed.bridge

import cz.trety.seed.ipc.InferenceRequest
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class BridgeTest {
    private var now = 100L
    private var live = true
    private var cancelled = 0
    private val seen = mutableListOf<InferenceRequest>()
    private val first = ApprovedModel("group/model:free", 32768, 8, "private-grant")
    private val second = ApprovedModel("other", 8192, 1024, "grant-2")
    private val content = """{"x":"☃"}""".toByteArray()
    private val header = "SEED1 CALL group/model:free ${content.size}\n".toByteArray()
    private val frame = header + content
    private val reply = "{\"type\":\"success\",\"finish_reason\":\"stop\"}\n"

    private open class Peer(val bytes: ByteArray) : Duplex {
        var offset = 0
        var eof = false
        val out = ByteArrayOutputStream()
        override fun read(buffer: ByteArray, start: Int, length: Int): Int {
            if (offset >= bytes.size) return if (eof) -1 else 0
            buffer[start] = bytes[offset++]
            return 1
        }
        override fun write(buffer: ByteArray, start: Int, length: Int): Int {
            val n = minOf(length, 3)
            out.write(buffer, start, n)
            return n
        }
    }
    private open class Call(reply: String) : Peer(reply.toByteArray()), NativeCall {
        var finished = false
        var closed = false
        init { eof = true }
        override fun finishInput() { finished = true }
        override fun close() { closed = true }
    }
    private fun bridge(models: List<ApprovedModel> = listOf(first, second), open: () -> NativeCall? = { Call(reply) }) =
        BridgeEngine("session", models, 180100L, { now }, { live }, { seen.add(it); open() },
            { assertSame(seen.last(), it); cancelled++ }, { now += 10 })

    @Test fun listOnlyExposesPublicModelsAndDoesNotReserve() {
        val models = mutableListOf(first, second)
        val engine = bridge(models)
        models.clear()
        val peer = Peer("SEED1 LIST\n".toByteArray())
        assertTrue(engine.serve(peer))
        assertEquals("SEED1 MODELS\ngroup/model:free 32768 8\nother 8192 1024\n", peer.out.toString("UTF-8"))
        assertTrue(seen.isEmpty())
        assertFalse(first.toString().contains("private-grant"))
    }

    @Test fun invalidCatalogNeverStarts() {
        for (id in listOf("", "../test", "a//b", "http://host", "m/", "m:x:y", "a\nb", "m".repeat(257))) {
            assertThrows(IllegalArgumentException::class.java) { ApprovedModel(id, 8, 8, "g") }
        }
        assertThrows(IllegalArgumentException::class.java) { ApprovedModel("m", 7, 8, "g") }
        assertThrows(IllegalArgumentException::class.java) { ApprovedModel("m", 8, 8, "not valid") }
        assertThrows(IllegalArgumentException::class.java) { bridge(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { bridge(listOf(first, first)) }
        assertThrows(IllegalArgumentException::class.java) { bridge(List(33) { ApprovedModel("m$it", 8, 8, "g") }) }
    }

    @Test fun fragmentedCallUsesByteCountPrivateAuthorityAndRemainingTime() {
        val calls = mutableListOf<Call>()
        val engine = bridge { Call(reply).also { calls.add(it) } }
        now = 100100L
        repeat(2) {
            val peer = Peer(frame)
            assertTrue(engine.serve(peer))
            assertEquals(reply, peer.out.toString("UTF-8"))
            assertArrayEquals(content, calls.last().out.toByteArray())
            assertTrue(calls.last().finished && calls.last().closed)
            with(seen.last()) {
                assertEquals("openrouter", providerId); assertEquals(first.id, modelId)
                assertEquals("session", sessionId); assertEquals("private-grant", grantId)
                assertEquals(content.size.toLong(), inputBytes); assertEquals(1048576, outputBytes)
                assertEquals(80000, timeoutMillis)
            }
        }
        assertNotEquals(seen[0].requestId, seen[1].requestId)
        assertEquals(0, cancelled)
    }

    @Test fun rejectsBadFramingAndUnknownModelsBeforeBinder() {
        val engine = bridge()
        val bad = listOf("SEED2 LIST\n", "SEED1 LIST\r\n", "SEED1 LIST\nextra", "a".repeat(300) + "\n",
            "SEED1 CALL other 0\n", "SEED1 CALL other 01\nx", "SEED1 CALL other 262145\n",
            "SEED1 CALL other -1\n", "SEED1 CALL unknown 1\nx", "SEED1 CALL other 4 grant\n1234")
        for (line in bad) assertFalse(engine.serve(Peer(line.toByteArray())))
        for (raw in listOf(frame + 0, frame.dropLast(1).toByteArray(), header + ByteArray(content.size) { -1 })) {
            assertFalse(engine.serve(Peer(raw).apply { eof = true }))
        }
        assertTrue(seen.isEmpty())
    }

    @Test fun closedOrExpiredOwnerCannotListOrAdmit() {
        val engine = bridge()
        live = false
        assertFalse(engine.serve(Peer(frame)))
        live = true; now = 180100L
        assertFalse(engine.serve(Peer("SEED1 LIST\n".toByteArray())))
        assertFalse(engine.serve(Peer(frame)))
        assertTrue(seen.isEmpty())
    }

    @Test fun cancelOnPeerLossRetirementOrLateNativeReadWithoutReplaying() {
        for (cause in listOf("disconnect", "extra", "retire", "late", "stall", "overflow")) {
            now = 100; live = true
            val peer = Peer(if (cause == "extra") frame + 1 else frame)
            val call = object : Call(reply) {
                override fun read(buffer: ByteArray, start: Int, length: Int): Int {
                    when (cause) {
                        "disconnect" -> peer.eof = true
                        "retire" -> live = false
                        "late" -> now += 30000
                        "stall" -> return 0
                        "overflow" -> return length
                    }
                    return super.read(buffer, start, length)
                }
            }
            val count = cancelled
            assertFalse(cause, bridge { call }.serve(peer))
            if (cause == "extra") assertEquals(count, cancelled) else {
                assertEquals(count + 1, cancelled); assertTrue(call.closed)
                if (cause != "overflow") assertEquals(0, peer.out.size())
                assertTrue(peer.out.size() <= 1048576)
            }
        }
    }

    @Test fun neverCommitSuccessBeforeCleanNativeEof() {
        val text = "{\"type\":\"text\",\"text\":\"hello\"}\n"
        for (cause in listOf("error", "expiry", "trailing", "overflow")) {
            now = 100L
            val peer = Peer(frame)
            val call = object : Call(text + reply) {
                override fun read(buffer: ByteArray, start: Int, length: Int): Int {
                    if (offset == bytes.size) {
                        when (cause) {
                            "error" -> throw java.io.IOException()
                            "expiry" -> now = 180100L
                            "trailing" -> { buffer[start] = 123; return 1 }
                            "overflow" -> return length
                        }
                    }
                    return super.read(buffer, start, length)
                }
            }
            assertFalse(bridge { call }.serve(peer))
            assertEquals(cause, text, peer.out.toString("UTF-8"))
            assertTrue(call.closed)
        }
    }

    @Test fun stalledHandshakeAndFailedSubmissionAreBounded() {
        val engine = bridge { throw java.io.IOException("synthetic") }
        assertFalse(engine.serve(Peer(byteArrayOf())))
        assertTrue(now <= 5100L)
        assertTrue(seen.isEmpty())
        assertFalse(engine.serve(Peer(frame)))
        assertEquals(1, seen.size)
        assertEquals(1, cancelled)
    }
}
