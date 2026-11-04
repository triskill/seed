package cz.trety.seed.probe

import android.os.Process
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import cz.trety.seed.runtime.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.collect
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ProbeProcessCleanupTest {
    private data class Identity(val pid: Int, val ticks: String)
    private fun identity(pid: Int): Identity? {
        val state = ProbeProcessRunner.inspect(pid) ?: return null
        check(state.identity.uid == Process.myUid())
        return if (state.zombie) null else Identity(pid, state.identity.ticks.toString())
    }

    @Test fun successAndFailureReapAndJoin() {
        val runner = ProbeProcessRunner()
        assertEquals("SUCCESS\n", runner.run(listOf("/system/bin/sh", "-c", "printf 'SUCCESS\\n'")))
        assertTrue(runner.safeToDelete)
        try {
            runner.run(listOf("/system/bin/sh", "-c", "printf 'EXPECTED_FAILURE\\n' >&2; exit 7"))
            fail("nonzero exit must fail")
        } catch (failure: IllegalStateException) {
            assertTrue(failure.toString(), failure.message!!.contains("EXPECTED_FAILURE"))
        }
        assertTrue(runner.safeToDelete)
        assertTrue(Thread.getAllStackTraces().keys.none { it.name.startsWith("probe-stdout-") || it.name.startsWith("probe-stderr-") })
    }

    @Test fun timeoutStopsStuckGuestAndForkBeforeDeletingRoot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "stuck-guest-").toFile()
        val runner = ProbeProcessRunner()
        val workers = Executors.newSingleThreadExecutor()
        val owned = mutableListOf<Identity>()
        try {
            runBlocking { withTimeout(120_000) { RuntimeExtractor(AndroidAssetSource(context.assets)).extract(runtime).collect() } }
            val native = NativeProot.resolve(context.applicationInfo.nativeLibraryDir)
            val script = """
                import os, signal, time
                from pathlib import Path
                def kernel_pid():
                    with open('/proc/self/status') as f:
                        return int(next(x for x in f if x.startswith('Pid:')).split()[1])
                signal.signal(signal.SIGTERM, signal.SIG_IGN)
                signal.signal(signal.SIGQUIT, signal.SIG_IGN)
                Path('/probe/parent').write_text(str(kernel_pid()))
                if os.fork() == 0:
                    Path('/probe/child').write_text(str(kernel_pid()))
                while True:
                    time.sleep(1)
            """.trimIndent()
            val future = workers.submit<Throwable?> {
                try {
                    runner.run(ProotCommand.base(native.executable, File(runtime, "rootfs")) + listOf("-b", "${runtime.path}:/probe", "/usr/bin/python3", "-c", script), ProotEnvironment.createBackend(File(runtime, "tmp"), native), timeoutMillis = 3000)
                    null
                } catch (failure: Exception) { failure }
            }
            val parent = File(runtime, "parent")
            val child = File(runtime, "child")
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while ((!parent.exists() || !child.exists() || child.length() == 0L) && System.nanoTime() < deadline) Thread.sleep(20)
            owned += requireNotNull(identity(parent.readText().trim().toInt()))
            owned += requireNotNull(identity(child.readText().trim().toInt()))
            val failure = future.get(30, TimeUnit.SECONDS)
            assertTrue("expected timeout, got $failure", failure is java.util.concurrent.TimeoutException)
            assertTrue("do not delete root while cleanup is uncertain", runner.safeToDelete)
            for (pid in owned) assertNotEquals("guest still active: $pid", pid, identity(pid.pid))
            assertTrue(Thread.getAllStackTraces().keys.none { it.name.startsWith("probe-stdout-") || it.name.startsWith("probe-stderr-") })
            android.util.Log.i("ProbeCleanupTest", "stuck guest timeout cleaned known kernel identities $owned")
        } finally {
            for (pid in owned) if (identity(pid.pid) == pid) Os.kill(pid.pid, OsConstants.SIGKILL)
            workers.shutdownNow()
            check(workers.awaitTermination(15, TimeUnit.SECONDS))
            check(runner.safeToDelete) { "unsafe guest root retained at $runtime" }
            check(rootGone(owned)) { "active known guest; root retained at $runtime" }
            check(runtime.deleteRecursively() && !runtime.exists())
        }
    }

    private fun rootGone(owned: List<Identity>): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (owned.any { identity(it.pid) == it } && System.nanoTime() < deadline) Thread.sleep(20)
        return owned.none { identity(it.pid) == it }
    }

    @Test fun timeoutReapsHostAndStopsKnownDescendant() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "timeout-test-${java.util.UUID.randomUUID()}")
        check(root.mkdir())
        val parentFile = File(root, "parent")
        val childFile = File(root, "child")
        val workers = Executors.newSingleThreadExecutor()
        val owned = mutableListOf<Identity>()
        val runner = ProbeProcessRunner()
        val drainsBefore = Thread.getAllStackTraces().keys.filter { it.name.startsWith("probe-stdout-") || it.name.startsWith("probe-stderr-") }.toSet()
        try {
            val future = workers.submit<Throwable?> {
                try {
                    runner.run(listOf("/system/bin/sh", "-c", "trap '' TERM QUIT; echo ${'$'}${'$'} > '${parentFile.path}'; /system/bin/sleep 180 & echo ${'$'}! > '${childFile.path}'; wait"), timeoutMillis = 1000)
                    null
                } catch (e: Exception) { e }
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while ((!parentFile.exists() || !childFile.exists() || childFile.length() == 0L) && System.nanoTime() < deadline) Thread.sleep(20)
            owned += requireNotNull(identity(parentFile.readText().trim().toInt()))
            owned += requireNotNull(identity(childFile.readText().trim().toInt()))
            val failure = future.get(90, TimeUnit.SECONDS)
            assertNotNull("fixed command must time out", failure)
            assertTrue(failure.toString(), failure!!.message!!.contains("timeout"))
            for (pid in owned) assertNotEquals("timeout returned with owned PID still active: $pid", pid, identity(pid.pid))
            assertTrue("cleanup must be confirmed", runner.safeToDelete)
            assertTrue("output drains must be joined", Thread.getAllStackTraces().keys.none { it !in drainsBefore && (it.name.startsWith("probe-stdout-") || it.name.startsWith("probe-stderr-")) })
            android.util.Log.i("ProbeCleanupTest", "host timeout cleaned known kernel identities $owned")
        } finally {
            // Only exact kernel UID/start-time identities created by this test, never pkill.
            for (pid in owned) if (identity(pid.pid) == pid) Os.kill(pid.pid, OsConstants.SIGKILL)
            workers.shutdownNow()
            check(workers.awaitTermination(10, TimeUnit.SECONDS))
            check(rootGone(owned)) { "known host processes still active; test root retained" }
            check(runner.safeToDelete) { "host cleanup unconfirmed; test root retained" }
            check(root.deleteRecursively() && !root.exists())
        }
    }
}
