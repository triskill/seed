package cz.trety.seed.probe

import cz.trety.seed.runtime.NativeProot
import cz.trety.seed.runtime.RuntimeFilePermissions
import java.nio.file.Path
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.PosixFilePermissions

/** A single fresh disposable runtime, before guest execution. Not a Binder command or
 * a sandbox: the native owner supplies every path, and must own the runtime exclusively. */
internal class ProtectedGuest private constructor(
    val prefix: List<String>, val environment: Map<String, String>, val home: File,
) {
    companion object {
        private val mode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
        private fun checked(file: File, directory: Boolean = true) {
            require(file.isAbsolute && file.path.none { it == ':' || it == '!' || it.isISOControl() })
            check(file.canonicalFile == file)
            if (directory) check(Files.isDirectory(file.toPath(), NOFOLLOW_LINKS))
            else check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
        }

        /** Fixed mapping probe only, after confirmed process cleanup. Never the socket directory. */
        fun discardFixture(cache: File, runtime: File) {
            require(runtime.parentFile == cache && runtime.name.startsWith("mapping-"))
            checked(cache)
            checked(runtime)
            fun remove(path: Path) {
                if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
                    // PRoot may leave an inaccessible synthetic host-rootfs mount.
                    RuntimeFilePermissions.ownerDirectory(path)
                    Files.newDirectoryStream(path).use { it.forEach(::remove) }
                }
                Files.delete(path)
            }
            remove(runtime.toPath())
        }

        fun prepare(runtime: File, native: File, noBackup: File, bridge: File): ProtectedGuest {
            require(bridge.parentFile == noBackup && bridge.name.matches(Regex("pb-[a-zA-Z0-9-]+")))
            require(File(bridge, "bridge.sock").path.toByteArray().size <= 107)
            for (base in listOf(runtime, native, noBackup, bridge)) checked(base)
            val roots = listOf(runtime, native, noBackup).map { it.toPath() }
            require(roots.all { path -> roots.count { path.startsWith(it) } == 1 })
            val installation = NativeProot.resolve(native.path)
            for (file in listOf(installation.executable, installation.loader, installation.talloc, installation.androidShmem)) {
                checked(file, directory = false)
            }
            val rootfs = File(runtime, "rootfs")
            checked(rootfs)
            for (path in listOf("run/seed-broker", "home/seed-protected")) {
                val mount = File(rootfs, path)
                checked(mount)
                check(mount.list()?.isEmpty() == true)
            }
            val provider = File(rootfs, "opt/seed/provider-broker")
            for (name in listOf("package.json", "src/bridge.ts", "src/client.mjs", "src/provider.mjs", "src/request.mjs")) {
                checked(File(provider, name), directory = false)
            }
            checked(File(rootfs, "home/seed/backend/seed_backend/protected_pi.py"), directory = false)

            // Do not call ProotCommand.base or inherit its persistent legacy pi-agent bind.
            val home = File(runtime, "protected-home")
            val tmp = File(runtime, "protected-tmp")
            check(Files.notExists(home.toPath(), NOFOLLOW_LINKS) && Files.notExists(tmp.toPath(), NOFOLLOW_LINKS))
            for (dir in listOf(home, File(home, ".pi"), File(home, ".pi/agent"), tmp)) {
                Files.createDirectory(dir.toPath(), mode)
            }
            val prefix = listOf(installation.executable.path, "-r", rootfs.path, "-b", "/dev", "-b", "/proc",
                "-b", "$bridge:/run/seed-broker", "-b", "$home:/home/seed-protected",
                "--kill-on-exit", "-w", "/home/seed/backend")
            val environment = mapOf("HOME" to "/home/seed-protected", "PI_CODING_AGENT_DIR" to "/home/seed-protected/.pi/agent",
                "LANG" to "C.UTF-8", "TERM" to "dumb", "PATH" to "/usr/local/bin:/usr/bin:/bin",
                "PROOT_LOADER" to installation.loader.path, "LD_LIBRARY_PATH" to native.path,
                "PROOT_TMP_DIR" to tmp.path, "PI_OFFLINE" to "1", "PI_SKIP_VERSION_CHECK" to "1")
            return ProtectedGuest(prefix, environment, home)
        }
    }
}
