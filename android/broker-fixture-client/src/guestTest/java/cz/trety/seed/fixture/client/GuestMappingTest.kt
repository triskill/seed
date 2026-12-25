package cz.trety.seed.fixture.client

import androidx.test.platform.app.InstrumentationRegistry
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

/** Fixed Python/Node callers in one shell, not a managed-worker retirement test.
 * No command, path or credentials from the caller. */
class GuestMappingTest {
    @Test fun oneGuestSeesBothSessionsAndTheGap() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        check(context.packageName == "cz.trety.seed.fixture.client")
        val runner = ProbeProcessRunner()
        val runtime = Files.createTempDirectory(context.cacheDir.toPath(), "mapping-").toFile()
        try {
            runBlocking {
                withTimeout(180_000) { RuntimeExtractor(AndroidAssetSource(context.assets)).extract(runtime).collect() }
            }
            BrokerPairTest().verified(canDestroy = { runner.safeToDelete }) { binding ->
                val owner = binding.owner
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
                    // Markers only pace the fixed scripts. Neither marker retires the
                    // native runner or authorizes another session by itself.
                    if (phase != "second" && File(guest.home, "$phase.done").isFile) {
                        check(!runner.safeToDelete)
                        if (phase == "first") check(owner.stop(5000) && !endpoint.exists())
                        // Both denials must be observed with no current session.
                        check(owner.directory.isDirectory && !endpoint.exists())
                        check(owner.start(100) == null)
                        if (phase == "gap") {
                            val restarted = checkNotNull(owner.restartFixedProbeWithoutManagedWorkers())
                            check(restarted == endpoint)
                        }
                        check(File(guest.home, "$phase.resume").createNewFile())
                        phase = if (phase == "first") "gap" else "second"
                    }
                }
                check(phase == "second" && File(guest.home, "second.done").isFile && output.trim() == "MAPPING_OK")
                check(runner.safeToDelete)
            }
        } finally {
            // Never follow guest symlinks or remove a runtime while process cleanup is uncertain.
            if (runner.safeToDelete) ProtectedGuest.discardFixture(context.cacheDir, runtime)
        }
    }
}
