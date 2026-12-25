package cz.trety.seed.fixture.server

import cz.trety.seed.broker.*
import cz.trety.seed.ipc.InferenceStream
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Opt-in only. Neither host pipes nor the Unix bridge exercise Android Binder. */
class PinnedExchangeTest {
    @Test fun cliUsesNativeBridgeOverUnixSocket() = hostBridgeExchange()

    @Test fun realPiAdapterExchangesFramesWithNativeBroker() {
        val tests = File(requireNotNull(System.getProperty("seed.adapter")))
        val home = Files.createTempDirectory("seed-bridge").toFile()
        val timer = Executors.newSingleThreadScheduledExecutor()
        try {
            val builder = ProcessBuilder(System.getenv("SEED_TEST_NODE"), "--import",
                File(tests, "offline.mjs").absolutePath, File(tests, "exchange.mjs").absolutePath).directory(home)
            builder.environment().apply {
                clear()
                put("SEED_PI_PACKAGE", System.getenv("SEED_PI_PACKAGE"))
                put("HOME", home.absolutePath)
                put("TMPDIR", home.absolutePath)
                put("PI_CODING_AGENT_DIR", File(home, "agent").absolutePath)
                put("PI_OFFLINE", "1")
            }
            val child = builder.start()
            try {
                timer.schedule({ child.destroyForcibly() }, 15, TimeUnit.SECONDS)
                val clock = { System.nanoTime() / 1000000 }
                val grants = InferenceGrantStore(clock)
                val grant = grants.issue(42, "s", "openrouter", "test-model", clock() + 15000, 1, 8, 8, 1)!!
                FixtureUpstream().use { upstream ->
                    ProviderBroker(grants, { uid, id -> uid == 42 && id == "s" }, upstream.client(), clock = clock).use { broker ->
                        val request = BrokerRequest("s", "r", grant, "openrouter", "test-model", 4096, 4096, 10000)
                        val channel = broker.open(42, request) {
                            object : InferenceStream {
                                override fun connected() = child.isAlive
                                override fun read(buffer: ByteArray) = child.inputStream.read(buffer)
                                override fun write(bytes: ByteArray) {
                                    child.outputStream.write(bytes)
                                    child.outputStream.flush()
                                }
                                override fun cancel() { child.destroyForcibly() }
                                override fun close() { child.outputStream.close() }
                            }
                        }
                        assertNotNull(channel)
                        assertTrue(child.waitFor(16, TimeUnit.SECONDS))
                        assertEquals("Pi exchange failed", 0, child.exitValue())
                        assertEquals(1, grants.chargedRequests(grant))
                    }
                }
            } finally {
                child.destroyForcibly()
                child.waitFor(2, TimeUnit.SECONDS)
            }
        } finally {
            timer.shutdownNow()
            home.deleteRecursively()
        }
    }
}
