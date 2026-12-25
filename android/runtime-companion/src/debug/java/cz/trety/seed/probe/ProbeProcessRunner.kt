package cz.trety.seed.probe

import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Internal debug helper, never a Binder command API. One instance per probe. */
internal class ProbeProcessRunner {
    @Volatile var safeToDelete = true
        private set

    internal data class Identity(val pid: Int, val ticks: Long, val uid: Int)
    internal data class State(val identity: Identity, val parent: Int, val zombie: Boolean, val catchesQuit: Boolean)

    companion object {
        /** Null means kernel reports gone, not an unreadable/uncertain identity. */
        internal fun inspect(pid: Int): State? {
            fun stat() = File("/proc/$pid/stat").readText().substringAfterLast(") ").trim().split(Regex("\\s+"))
            try {
                val a = stat()
                val status = File("/proc/$pid/status").readText()
                val b = stat()
                check(a[19] == b[19]) { "PID identity changed during inspection" }
                val uids = status.lineSequence().first { it.startsWith("Uid:") }.substringAfter(':').trim().split(Regex("\\s+")).map { it.toInt() }
                check(uids.size == 4 && uids.distinct().size == 1)
                val caught = status.lineSequence().first { it.startsWith("SigCgt:") }.substringAfter(':').trim().toULong(16)
                return State(Identity(pid, b[19].toLong(), uids.first()), b[1].toInt(), b[0] == "Z", caught and 4uL != 0uL)
            } catch (failure: Exception) {
                try { Os.stat("/proc/$pid") } catch (gone: ErrnoException) {
                    if (gone.errno == OsConstants.ENOENT || gone.errno == OsConstants.ESRCH) return null
                }
                throw IllegalStateException("uncertain kernel identity for PID $pid", failure)
            }
        }
    }

    fun run(command: List<String>, env: Map<String, String> = emptyMap(), timeoutMillis: Long = 60_000,
        onTick: () -> Unit = {}): String {
        require(timeoutMillis > 0)
        check(safeToDelete) { "previous process cleanup unconfirmed" }
        // Receipt + acknowledgement ensures identity is captured before exec can fork.
        val wrapper = "printf '%s\\n' \"${'$'}${'$'}\"; read -r ack; [ \"${'$'}ack\" = GO ] && exec \"${'$'}@\""
        val process = ProcessBuilder(listOf("/system/bin/sh", "-c", wrapper, "probe") + command).apply {
            environment().clear(); environment().putAll(env)
        }.start()
        safeToDelete = false
        val root = AtomicReference<Identity?>()
        val ready = CountDownLatch(1)
        val drainError = AtomicReference<Throwable?>()
        val out = StringBuilder()
        val err = StringBuilder()
        val known = linkedMapOf<Int, Identity>()
        val tag = java.util.UUID.randomUUID().toString()
        val closing = java.util.concurrent.atomic.AtomicBoolean(false)
        val stdout = thread(name = "probe-stdout-$tag") {
            try {
                process.inputStream.bufferedReader().use { reader ->
                    val pid = requireNotNull(reader.readLine()).toInt()
                    val state = requireNotNull(inspect(pid))
                    check(state.parent == Process.myPid() && state.identity.uid == Process.myUid())
                    root.set(state.identity)
                    ready.countDown()
                    reader.forEachLine { synchronized(out) { if (out.length < 1_048_576) out.append(it).append('\n') } }
                }
            } catch (e: Exception) { if (e !is IOException || !closing.get()) drainError.compareAndSet(null, e) }
            finally { ready.countDown() }
        }
        val stderr = thread(name = "probe-stderr-$tag") {
            try { process.errorStream.bufferedReader().use { reader -> reader.forEachLine { if (err.length < 1_048_576) err.append(it).append('\n') } } }
            catch (e: IOException) { if (!closing.get()) drainError.compareAndSet(null, e) }
        }
        fun collectDescendants() {
            val states = requireNotNull(File("/proc").listFiles()).mapNotNull { entry ->
                val pid = entry.name.toIntOrNull() ?: return@mapNotNull null
                // Other UIDs are not inspectable; never grant ownership from a failed read.
                runCatching { inspect(pid) }.getOrNull()?.takeIf { it.identity.uid == Process.myUid() }
            }
            var added: Boolean
            do {
                added = false
                for (state in states) {
                    if (state.identity.pid !in known && state.parent in known && inspect(state.parent)?.identity == known[state.parent]) {
                        known[state.identity.pid] = state.identity
                        added = true
                    }
                }
            } while (added)
        }
        fun signal(identity: Identity, signal: Int) {
            val current = inspect(identity.pid)
            if (current?.identity == identity && !current.zombie) {
                try { Os.kill(identity.pid, signal) }
                catch (e: ErrnoException) { if (e.errno != OsConstants.ESRCH) throw e }
            }
        }
        var primary: Throwable? = null
        var exitCode: Int? = null
        try {
            check(ready.await(5, TimeUnit.SECONDS)) { "process receipt timeout" }
            val identity = requireNotNull(root.get()) { "process receipt failed: ${drainError.get()}" }
            known[identity.pid] = identity
            process.outputStream.apply { write("GO\n".toByteArray()); flush(); close() }
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            while (true) {
                collectDescendants()
                if (process.waitFor(50, TimeUnit.MILLISECONDS)) break
                onTick()
                if (System.nanoTime() >= deadline) throw TimeoutException("fixed probe timeout")
            }
            exitCode = process.exitValue()
        } catch (failure: Throwable) { primary = failure }
        finally {
            // Android Process.destroy* may itself close pipes; these IO interruptions
            // are expected during teardown, but threads must still be joined.
            closing.set(true)
            try {
                collectDescendants()
                root.get()?.let { identity ->
                    val state = inspect(identity.pid)
                    if (state?.identity == identity) {
                        // PRoot's QUIT handler cleans tracees; TERM is not its cleanup contract.
                        signal(identity, if (state.catchesQuit) OsConstants.SIGQUIT else OsConstants.SIGTERM)
                        signal(identity, OsConstants.SIGCONT)
                    }
                }
                val graceful = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                while (process.isAlive && System.nanoTime() < graceful) {
                    collectDescendants()
                    process.waitFor(50, TimeUnit.MILLISECONDS)
                }
                // Exact observed UID/start-time identities only. No broad process-name kill.
                for (identity in known.values.toList().asReversed()) signal(identity, OsConstants.SIGKILL)
                if (process.isAlive) process.destroyForcibly()
                check(process.waitFor(5, TimeUnit.SECONDS) && !process.isAlive) { "immediate process termination/reap unconfirmed" }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                fun active() = known.values.any { identity -> inspect(identity.pid)?.let { it.identity == identity && !it.zombie } == true }
                while (active() && System.nanoTime() < deadline) Thread.sleep(20)
                check(!active()) { "known descendant termination unconfirmed" }
                stdout.join(1000); stderr.join(1000)
                closing.set(true)
                process.inputStream.close(); process.errorStream.close(); process.outputStream.close()
                stdout.join(5000); stderr.join(5000)
                check(!stdout.isAlive && !stderr.isAlive) { "output drains did not terminate" }
                check(root.get() != null) { "process receipt missing; descendant ownership uncertain" }
                safeToDelete = true
                android.util.Log.i("ProbeCleanup", "reaped immediate=${root.get()} stoppedKnown=${known.values} joinedDrains=true")
                drainError.get()?.let { throw IllegalStateException("output drain failed", it) }
            } catch (cleanup: Throwable) {
                // Best effort always closes and joins drains, even when termination is uncertain.
                closing.set(true)
                runCatching { if (process.isAlive) process.destroyForcibly(); check(process.waitFor(5, TimeUnit.SECONDS)) }
                    .onFailure { cleanup.addSuppressed(it) }
                runCatching { process.inputStream.close() }; runCatching { process.errorStream.close() }; runCatching { process.outputStream.close() }
                stdout.join(5000); stderr.join(5000)
                if (stdout.isAlive || stderr.isAlive) cleanup.addSuppressed(IllegalStateException("output drains still active after cleanup"))
                if (primary != null) cleanup.addSuppressed(primary)
                primary = cleanup
            }
        }
        primary?.let { throw it }
        check(exitCode == 0) { "fixed probe failed (exit=$exitCode): $err" }
        return out.toString()
    }
}
