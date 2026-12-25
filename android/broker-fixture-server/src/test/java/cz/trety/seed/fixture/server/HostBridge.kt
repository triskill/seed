package cz.trety.seed.fixture.server

import cz.trety.seed.bridge.*
import cz.trety.seed.broker.*
import cz.trety.seed.ipc.InferenceRequest
import cz.trety.seed.ipc.InferenceStream
import cz.trety.seed.ipc.SessionRegistry
import java.io.File
import java.net.ProtocolFamily
import java.net.SocketAddress
import java.net.StandardProtocolFamily
import java.nio.ByteBuffer
import java.nio.channels.Pipe
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*

/** Host analog of the two server-owned Android pipes. No client-selected descriptors. */
private class HostPipes : NativeCall {
    private val request = Pipe.open()
    private val response = Pipe.open()
    init {
        request.sink().configureBlocking(false)
        response.source().configureBlocking(false)
    }
    val worker = object : InferenceStream {
        override fun connected() = response.source().isOpen
        override fun read(buffer: ByteArray) = request.source().read(ByteBuffer.wrap(buffer))
        override fun write(bytes: ByteArray) {
            val buf = ByteBuffer.wrap(bytes)
            while (buf.hasRemaining()) response.sink().write(buf)
        }
        override fun cancel() = close()
        override fun close() { request.source().close(); response.sink().close() }
    }
    override fun read(buffer: ByteArray, start: Int, length: Int) = response.source().read(ByteBuffer.wrap(buffer, start, length))
    override fun write(buffer: ByteArray, start: Int, length: Int) = request.sink().write(ByteBuffer.wrap(buffer, start, length))
    override fun finishInput() = request.sink().close()
    override fun close() { finishInput(); response.source().close() }
}

private class Guest(private val socket: SocketChannel) : Duplex {
    init { socket.configureBlocking(false) }
    override fun read(buffer: ByteArray, start: Int, length: Int) = socket.read(ByteBuffer.wrap(buffer, start, length))
    override fun write(buffer: ByteArray, start: Int, length: Int) = socket.write(ByteBuffer.wrap(buffer, start, length))
}

// Android's compile-time java.* stubs omit JDK 17's Unix server and ProcessHandle APIs.
// This helper is confined to the opt-in host test; it is never packaged in either APK.
private fun unixListener(path: String): ServerSocketChannel {
    val address = Class.forName("java.net.UnixDomainSocketAddress").getMethod("of", String::class.java)
        .invoke(null, path) as SocketAddress
    val channel = ServerSocketChannel::class.java.getMethod("open", ProtocolFamily::class.java)
        .invoke(null, StandardProtocolFamily.valueOf("UNIX")) as ServerSocketChannel
    try { return channel.bind(address) } catch (e: Exception) { channel.close(); throw e }
}

private fun cleanup(child: Process) {
    try {
        if (child.isAlive) {
            val kill = Class.forName("java.lang.ProcessHandle").getMethod("destroyForcibly")
            val descendants = Process::class.java.getMethod("descendants").invoke(child) as java.util.stream.Stream<*>
            descendants.use { stream -> stream.forEach { kill.invoke(it) } }
        }
    } finally { child.destroyForcibly(); child.waitFor(2, TimeUnit.SECONDS) }
}

/** Run LIST and CALL from the real pinned CLI through the same bridge engine as Android. */
internal fun hostBridgeExchange() {
    val home = Files.createTempDirectory("seed-unix").toFile()
    val socket = File(home, "bridge.sock")
    val clock = { System.nanoTime() / 1000000 }
    val deadline = clock() + 20000
    val store = InferenceGrantStore(clock)
    val sessions = SessionRegistry(clock)
    try {
        val id = checkNotNull(sessions.open(42, { {} }))
        assertNull(sessions.approval(42, id))
        assertTrue(store.approve(42, id, "test-model", 32768, deadline, 1, 8, 8, 1) { value, revoke ->
            sessions.attach(42, value, revoke)
        })
        val approval = checkNotNull(sessions.approval(42, id))
        assertTrue(approval.validFor(id, clock()))
        unixListener(socket.path).use { listener ->
            listener.configureBlocking(false)
            FixtureUpstream().use { upstream ->
                ProviderBroker(store, sessions::owns, upstream.client(), clock = clock).use { broker ->
                    fun submit(r: InferenceRequest): NativeCall? {
                        val req = BrokerRequest(r.sessionId, r.requestId, r.grantId, r.providerId, r.modelId,
                            r.inputBytes.toInt(), r.outputBytes.toInt(), r.timeoutMillis)
                        lateinit var pipes: HostPipes
                        if (broker.open(42, req) { HostPipes().also { pipes = it }.worker } == null) return null
                        return pipes
                    }
                    val builder = ProcessBuilder(System.getenv("SEED_TEST_NODE"),
                        File(System.getProperty("seed.adapter"), "bridge-cli.mjs").absolutePath, socket.path).directory(home)
                    builder.environment().apply {
                        clear()
                        put("SEED_PI_PACKAGE", System.getenv("SEED_PI_PACKAGE"))
                        put("HOME", home.path); put("TMPDIR", home.path); put("PATH", "/usr/bin:/bin")
                    }
                    val child = builder.start()
                    try {
                        val model = with(approval) { ApprovedModel(modelId, contextWindow, maxTokens, grantId) }
                        val engine = BridgeEngine(id, listOf(model), approval.expiresAtElapsed, clock,
                            child::isAlive, ::submit, { broker.cancel(42, it.sessionId, it.requestId) })
                        var served = 0
                        while (child.isAlive && clock() < deadline) {
                            val peer = listener.accept()
                            if (peer == null) Thread.sleep(5) else peer.use {
                                assertTrue("bridge rejected connection", engine.serve(Guest(it)))
                                served++
                            }
                        }
                        assertTrue("CLI timeout", child.waitFor(1, TimeUnit.SECONDS))
                        assertEquals("CLI failed after $served connections", 0, child.exitValue())
                        assertEquals(2, served)
                        assertEquals(1, store.chargedRequests(approval.grantId))
                        assertTrue(sessions.close(42, id))
                        assertNull(sessions.approval(42, id))
                    } finally {
                        cleanup(child)
                    }
                }
            }
        }
    } finally { sessions.shutdown(); home.deleteRecursively() }
}
