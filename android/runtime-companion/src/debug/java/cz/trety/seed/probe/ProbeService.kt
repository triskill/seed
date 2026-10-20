package cz.trety.seed.probe

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.*
import android.system.*
import cz.trety.seed.runtime.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.collect
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** No caller supplied commands, paths or environment. Debug manifest only. */
class ProbeService : Service() {
    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(ProbeProtocol.TOKEN)
            enforceCallingPermission(ProbeProtocol.PERMISSION, "signature probe permission")
            val caller = getCallingUid()
            val trusted = packageManager.getApplicationInfo(ProbeProtocol.TRUSTED, 0)
            check(caller == trusted.uid && packageManager.getPackagesForUid(caller)?.toSet() == setOf(ProbeProtocol.TRUSTED)) { "unexpected caller UID/package" }
            check(packageManager.checkSignatures(caller, Process.myUid()) == PackageManager.SIGNATURE_MATCH) { "unexpected signer" }
            val result = probe(caller, File(trusted.dataDir, "files/${ProbeProtocol.CANARY}"))
            reply!!.writeNoException()
            reply.writeBundle(result)
            return true
        }
    }
    override fun onBind(intent: Intent) = binder

    private fun probe(caller: Int, canary: File): Bundle {
        val result = Bundle()
        result.putInt("callerUid", caller)
        result.putInt("serviceUid", Process.myUid())
        result.putString("canaryPath", canary.path)
        val denied = try {
            val fd = Os.open(canary.path, OsConstants.O_RDONLY, 0)
            Os.close(fd)
            false
        } catch (e: ErrnoException) {
            result.putInt("canaryErrno", e.errno)
            e.errno == OsConstants.EACCES || e.errno == OsConstants.EPERM || e.errno == OsConstants.ENOENT
        }
        result.putBoolean("canaryDenied", denied)
        // A real host child and grandchild, not shell id (PRoot may spoof IDs).
        val child = execute(listOf("/system/bin/sh", "-c", "(if /system/bin/cat '${canary.path}' 2>&1; then exit 1; fi; /system/bin/cat /proc/self/status)"))
        result.putBoolean("childOk", kernelUid(child) == Process.myUid() && (child.contains("Permission denied") || child.contains("No such file")))
        if (Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
            val runtime = File(cacheDir, "isolation-probe")
            try {
                runBlocking { RuntimeExtractor(AndroidAssetSource(assets)).extract(runtime).collect() }
                val native = NativeProot.resolve(applicationInfo.nativeLibraryDir)
                val script = """
                    import os, errno, socket, pty, termios
                    expected = ${Process.myUid()}
                    def kernel_uid():
                        with open('/proc/self/status') as f:
                            return int(next(x for x in f if x.startswith('Uid:')).split()[1])
                    assert kernel_uid() == expected
                    def denied():
                        try:
                            open('${canary.path}', 'rb')
                        except OSError as e:
                            # PRoot path translation may hide inaccessible host paths as ENOENT.
                            # Android app-data mount isolation also hides other apps' private paths.
                            assert e.errno in (errno.EACCES, errno.EPERM, errno.ENOENT), e
                        else:
                            raise AssertionError('canary readable')
                    denied()
                    pid = os.fork()
                    if pid == 0:
                        try:
                            assert kernel_uid() == expected
                            denied()
                        except BaseException:
                            os._exit(1)
                        os._exit(0)
                    assert os.waitpid(pid, 0)[1] == 0
                    master, slave = pty.openpty()
                    try:
                        assert os.isatty(slave)
                        os.write(slave, b'PTY_OK\n')
                        import select
                        assert select.select([master], [], [], 5)[0]
                        assert b'PTY_OK' in os.read(master, 128)
                    finally:
                        os.close(master); os.close(slave)
                    server = socket.socket()
                    server.settimeout(5)
                    server.bind(('127.0.0.1', 0)); server.listen(1)
                    client = socket.create_connection(server.getsockname(), timeout=5)
                    peer, _ = server.accept()
                    peer.settimeout(5)
                    client.sendall(b'NETWORK_OK')
                    assert peer.recv(32) == b'NETWORK_OK'
                    peer.close(); client.close(); server.close()
                    print('GUEST_UID_DENIAL_FORK_PTY_NETWORK_OK')
                """.trimIndent()
                val output = execute(ProotCommand.base(native.executable, File(runtime, "rootfs")) + listOf("-b", "/data", "/usr/bin/python3", "-c", script), ProotEnvironment.createBackend(File(runtime, "tmp"), native))
                result.putBoolean("guestOk", output.trim() == "GUEST_UID_DENIAL_FORK_PTY_NETWORK_OK")
            } finally { runtime.deleteRecursively() }
        }
        return result
    }

    private fun kernelUid(status: String): Int = status.lineSequence().first { it.startsWith("Uid:") }.split(Regex("\\s+"))[1].toInt()

    private fun execute(command: List<String>, env: Map<String, String> = emptyMap()): String {
        val process = ProcessBuilder(command).apply { environment().clear(); environment().putAll(env) }.start()
        val out = StringBuilder()
        val err = StringBuilder()
        val stdout = thread { process.inputStream.bufferedReader().use { out.append(it.readText()) } }
        val stderr = thread { process.errorStream.bufferedReader().use { err.append(it.readText()) } }
        try {
            check(process.waitFor(60, TimeUnit.SECONDS)) { "fixed probe timeout" }
            stdout.join(5000); stderr.join(5000)
            check(!stdout.isAlive && !stderr.isAlive && process.exitValue() == 0) { "fixed probe failed: $err" }
            return out.toString()
        } finally {
            if (process.isAlive) process.destroyForcibly()
            process.inputStream.close(); process.errorStream.close(); process.outputStream.close()
        }
    }
}
