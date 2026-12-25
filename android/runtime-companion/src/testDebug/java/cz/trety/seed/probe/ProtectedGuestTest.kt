package cz.trety.seed.probe

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class ProtectedGuestTest {
    @get:Rule val folder = TemporaryFolder()
    private val runtime get() = File(folder.root, "runtime")
    private val rootfs get() = File(runtime, "rootfs")
    private val native get() = File(folder.root, "native")
    private val noBackup get() = File(folder.root, "private")
    private val bridge get() = File(noBackup, "pb-12345")
    private fun prepare() = ProtectedGuest.prepare(runtime, native, noBackup, bridge)

    @Before fun layout() {
        assertTrue(native.mkdir()); assertTrue(bridge.mkdirs())
        for (name in listOf("libproot.so", "libproot-loader.so", "libtalloc.so", "libandroid-shmem.so")) {
            File(native, name).writeText("fixture")
        }
        for (dir in listOf("run/seed-broker", "home/seed-protected", "home/seed/backend/seed_backend",
            "opt/seed/provider-broker/src")) assertTrue(File(rootfs, dir).mkdirs())
        File(rootfs, "home/seed/backend/seed_backend/protected_pi.py").writeText("fixture")
        for (module in listOf("bridge.ts", "client.mjs", "request.mjs", "provider.mjs")) {
            File(rootfs, "opt/seed/provider-broker/src/$module").writeText("fixture")
        }
        File(rootfs, "opt/seed/provider-broker/package.json").writeText("{}")
    }

    @Test fun onlyPrivateRuntimeDirectoryAndFreshHomeAreBound() {
        val guest = prepare()
        assertEquals(listOf("$native/libproot.so", "-r", rootfs.path, "-b", "/dev", "-b", "/proc",
            "-b", "$bridge:/run/seed-broker", "-b", "${guest.home}:/home/seed-protected",
            "--kill-on-exit", "-w", "/home/seed/backend"), guest.prefix)
        assertEquals(mapOf("HOME" to "/home/seed-protected", "PI_CODING_AGENT_DIR" to "/home/seed-protected/.pi/agent",
            "LANG" to "C.UTF-8", "TERM" to "dumb", "PATH" to "/usr/local/bin:/usr/bin:/bin",
            "PROOT_LOADER" to "$native/libproot-loader.so", "LD_LIBRARY_PATH" to native.path,
            "PROOT_TMP_DIR" to "$runtime/protected-tmp", "PI_OFFLINE" to "1", "PI_SKIP_VERSION_CHECK" to "1"), guest.environment)
        assertTrue(File(guest.home, ".pi/agent").isDirectory)
        assertTrue(File(runtime, "protected-tmp").isDirectory)
        assertFalse(File(runtime, "pi-agent").exists())
        assertThrows(IllegalStateException::class.java) { prepare() } // never inherit prior state
    }

    @Test fun rejectsBroadOrAmbiguousHostBinds() {
        val wrong = listOf(folder.root, noBackup, native, runtime, rootfs, File(noBackup, "pb-x:escape"),
            File(noBackup, "pb-a!"), File(noBackup, "pb-" + "x".repeat(105)), File(bridge, "nested"))
        for (path in wrong) {
            path.mkdirs()
            assertThrows(IllegalArgumentException::class.java) { ProtectedGuest.prepare(runtime, native, noBackup, path) }
        }
        assertFalse(File(runtime, "protected-home").exists())
    }

    @Test fun rejectsMissingModuleAndNonemptyMount() {
        val module = File(rootfs, "opt/seed/provider-broker/src/client.mjs")
        assertTrue(module.delete())
        assertThrows(IllegalStateException::class.java) { prepare() }
        module.writeText("fixture")
        File(rootfs, "run/seed-broker/stale").writeText("fixture")
        assertThrows(IllegalStateException::class.java) { prepare() }
        assertFalse(File(runtime, "protected-home").exists())
    }

    @Test fun discardFixtureHandlesInaccessibleMountWithoutFollowingGuestLinks() {
        val disposable = folder.newFolder("mapping-test")
        val outside = folder.newFolder("outside")
        val sentinel = File(outside, "sentinel").apply { writeText("keep") }
        val mount = File(disposable, "host-rootfs").apply { mkdir() }
        Files.createSymbolicLink(File(mount, "link").toPath(), outside.toPath())
        Files.setPosixFilePermissions(mount.toPath(), emptySet())
        ProtectedGuest.discardFixture(folder.root, disposable)
        assertFalse(disposable.exists())
        assertThrows(IllegalArgumentException::class.java) { ProtectedGuest.discardFixture(folder.root, outside) }
        assertEquals("keep", sentinel.readText())
    }

    @Test fun refusesSymlinkedMountAncestorsBridgeOrState() {
        val outside = folder.newFolder("outside")
        for (target in listOf(File(rootfs, "run"), File(rootfs, "home/seed-protected"), bridge,
            File(rootfs, "opt/seed/provider-broker/src"), File(runtime, "protected-home"))) {
            val original = File(target.parentFile, "saved")
            val existed = target.exists()
            if (existed) assertTrue(target.renameTo(original))
            Files.createSymbolicLink(target.toPath(), (if (existed) original else outside).toPath())
            assertThrows(IllegalStateException::class.java) { prepare() }
            Files.delete(target.toPath())
            if (existed) assertTrue(original.renameTo(target))
        }
        assertTrue(outside.list()!!.isEmpty())
    }
}
