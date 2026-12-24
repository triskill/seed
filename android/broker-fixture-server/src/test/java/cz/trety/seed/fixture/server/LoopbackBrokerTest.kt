package cz.trety.seed.fixture.server

import cz.trety.seed.broker.*
import cz.trety.seed.ipc.InferenceStream
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Same upstream and broker used in the two APKs, with host memory instead of Binder/Os pipes. */
class LoopbackBrokerTest {
    private class Stream(prompt: String) : InferenceStream {
        private val input = """{"messages":[{"role":"user","content":"$prompt"}]}""".byteInputStream()
        private val output = ByteArrayOutputStream()
        val started = CountDownLatch(1)
        private val finished = CountDownLatch(1)
        override fun connected() = true
        override fun read(buffer: ByteArray) = input.read(buffer)
        override fun write(bytes: ByteArray) { output.write(bytes); started.countDown() }
        override fun cancel() = Unit
        override fun close() = finished.countDown()
        fun result(): String {
            assertTrue("worker cleanup", finished.await(5, TimeUnit.SECONDS))
            return output.toString("UTF-8")
        }
    }

    @Test fun slowUnauthenticatedHeadersCannotHoldSerialUpstreamOpen() {
        FixtureUpstream().use { upstream ->
            java.net.Socket(java.net.Proxy.NO_PROXY).use { socket ->
                socket.connect(java.net.InetSocketAddress(upstream.url.host, upstream.url.port), 1000)
                socket.soTimeout = 3500
                val writer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
                try {
                    writer.scheduleAtFixedRate({ socket.getOutputStream().write(65) }, 0, 250, TimeUnit.MILLISECONDS)
                    assertEquals(-1, socket.getInputStream().read())
                } finally { writer.shutdownNow() }
            }
        }
    }

    @Test fun loopbackRequiresSyntheticAuthorizationAndDetectsCancelledSocket() {
        FixtureUpstream().use { upstream ->
            assertEquals("127.0.0.1", upstream.url.host)
            val clock = { System.nanoTime() / 1000000 }
            val grants = InferenceGrantStore(clock)
            val grant = grants.issue(42, "s", "openrouter", "test-model", clock() + 30000, 4, 8, 32, 2)!!
            ProviderBroker(grants, { _, _ -> true }, upstream.client(), clock = clock).use { broker ->
                fun submit(prompt: String) = broker.open(42,
                    BrokerRequest("s", prompt, grant, "openrouter", "test-model", 512, 1048576, 15000)
                ) { Stream(prompt) }!!
                val success = "{\"type\":\"success\",\"finish_reason\":\"stop\"}\n"
                assertEquals("{\"type\":\"text\",\"text\":\"hello\"}\n$success", submit("hello").result())
                val stalled = submit("stall")
                assertTrue(stalled.started.await(5, TimeUnit.SECONDS))
                broker.cancel(42, "s", "stall")
                assertEquals("{\"type\":\"text\",\"text\":\"started\"}\n", stalled.result())
                assertEquals("{\"type\":\"text\",\"text\":\"closed\"}\n$success", submit("check").result())
            }
        }
    }
}
