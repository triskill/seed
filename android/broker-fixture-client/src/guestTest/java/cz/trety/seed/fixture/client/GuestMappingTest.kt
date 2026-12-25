package cz.trety.seed.fixture.client

import androidx.test.platform.app.InstrumentationRegistry
import cz.trety.seed.bridge.CompanionSessionOwner
import cz.trety.seed.probe.ProbeProcessRunner
import cz.trety.seed.probe.ProtectedGuest
import cz.trety.seed.runtime.AndroidAssetSource
import cz.trety.seed.runtime.RuntimeExtractor
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Opt-in disposable instrumentation only. No command, path or credentials from the caller. */
class GuestMappingTest {
    @Test fun oneGuestSeesBothSessionsAndTheGap() = BrokerPairTest().verified { api ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        check(context.packageName == "cz.trety.seed.fixture.client")
        val runner = ProbeProcessRunner()
        val runtime = Files.createTempDirectory(context.cacheDir.toPath(), "mapping-").toFile()
        try {
            runBlocking {
                withTimeout(180_000) { RuntimeExtractor(AndroidAssetSource(context.assets)).extract(runtime).collect() }
            }
            val owner = CompanionSessionOwner(context, api)
            val result = runCatching {
                val guest = ProtectedGuest.prepare(runtime, File(context.applicationInfo.nativeLibraryDir),
                    context.noBackupFilesDir, owner.directory)
                for (name in listOf("mapping.sh", "mapping.py", "mapping.mjs")) {
                    instrumentation.context.assets.open(name).use { input ->
                        File(guest.home, name).outputStream().use { input.copyTo(it) }
                    }
                }
                val endpoint = File(owner.directory, "bridge.sock")
                check(owner.start(5000) == endpoint)
                var phase = "first"
                val output = runner.run(guest.prefix + listOf("/bin/sh", "/home/seed-protected/mapping.sh"),
                    guest.environment, 90_000) {
                    if (phase != "second" && File(guest.home, "$phase.done").isFile) {
                        if (phase == "first") {
                            check(owner.stop(5000) && !endpoint.exists())
                        } else {
                            // Only the two fixed foreground programs can call the broker here.
                            // Their shell has waited for both. Never trust a marker from arbitrary code.
                            check(owner.start(5000, previousWorkersStopped = true) == endpoint)
                        }
                        check(File(guest.home, "$phase.resume").createNewFile())
                        phase = if (phase == "first") "gap" else "second"
                    }
                }
                check(phase == "second" && File(guest.home, "second.done").isFile && output.trim() == "MAPPING_OK")
            }
            val clean = owner.stop(5000) && runner.safeToDelete && owner.destroy()
            result.getOrThrow()
            check(clean)
        } finally {
            // Never follow guest symlinks or remove a runtime while process cleanup is uncertain.
            if (runner.safeToDelete) ProtectedGuest.discardFixture(context.cacheDir, runtime)
        }
    }
}
