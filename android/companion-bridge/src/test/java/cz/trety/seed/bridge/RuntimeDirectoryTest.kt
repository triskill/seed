package cz.trety.seed.bridge

import java.io.File
import java.net.StandardProtocolFamily
import java.net.SocketAddress
import java.nio.channels.ServerSocketChannel
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeDirectoryTest {
    @get:Rule val temp = TemporaryFolder()

    // JDK 17 APIs absent from the Android compile stubs.
    private fun listen(socket: File): ServerSocketChannel {
        val address = Class.forName("java.net.UnixDomainSocketAddress").getMethod("of", String::class.java)
            .invoke(null, socket.path) as SocketAddress
        val channel = ServerSocketChannel::class.java.getMethod("open", java.net.ProtocolFamily::class.java)
            .invoke(null, StandardProtocolFamily.valueOf("UNIX")) as ServerSocketChannel
        return channel.bind(address)
    }

    @Test fun threeGenerationsKeepDirectoryButNotSocket() {
        val runtime = RuntimeDirectory(temp.root)
        val dir = runtime.directory
        repeat(3) {
            val socket = runtime.prepare()
            assertEquals(File(dir, "bridge.sock"), socket)
            listen(socket).use {
                runtime.claim()
                assertFalse(runtime.destroy())
            }
            assertTrue(runtime.release())
            assertTrue(dir.isDirectory); assertFalse(socket.exists())
        }
        assertTrue(runtime.destroy()); assertFalse(dir.exists())
    }

    @Test fun staleFilesAndDanglingLinksAreNeverRemoved() {
        for (link in listOf(false, true)) {
            val runtime = RuntimeDirectory(temp.root)
            val socket = runtime.prepare()
            if (link) Files.createSymbolicLink(socket.toPath(), File("missing").toPath()) else socket.createNewFile()
            assertThrows(IllegalStateException::class.java) { runtime.prepare() }
            assertFalse(runtime.destroy()); assertTrue(socket.exists() || Files.isSymbolicLink(socket.toPath()))
        }
    }

    @Test fun replacedSocketIsNotOwned() {
        val runtime = RuntimeDirectory(temp.root)
        val socket = runtime.prepare()
        listen(socket).use {
            runtime.claim()
            assertTrue(socket.delete()); socket.writeText("foreign")
            assertFalse(runtime.release()); assertEquals("foreign", socket.readText())
        }
        runtime.abandon()
        assertFalse(runtime.intact())
    }

    @Test fun symlinkToOriginalDirectoryIsNotOwned() {
        val runtime = RuntimeDirectory(temp.root)
        val moved = File(temp.root, "moved")
        assertTrue(runtime.directory.renameTo(moved))
        Files.createSymbolicLink(runtime.directory.toPath(), moved.toPath())
        assertThrows(IllegalStateException::class.java) { runtime.prepare() }
        assertFalse(runtime.destroy()); assertTrue(Files.isSymbolicLink(runtime.directory.toPath()))
        assertTrue(moved.isDirectory)
    }

    @Test fun abandonmentClosesPinWithoutRemovingAnyEntries() {
        val runtime = RuntimeDirectory(temp.root)
        val socket = runtime.prepare()
        socket.writeText("foreign")
        runtime.abandon()
        assertEquals("foreign", socket.readText())
        assertTrue(socket.delete())
        assertThrows(IllegalStateException::class.java) { runtime.prepare() }
        assertFalse(runtime.destroy())
        assertTrue(runtime.directory.isDirectory)
    }

    @Test fun recreatedDirectoryIsNotTheOriginalEvenWhenInodesRecycle() {
        val runtime = RuntimeDirectory(temp.root)
        val path = runtime.directory.toPath()
        val permissions = Files.getPosixFilePermissions(path)
        Files.delete(path)
        Files.createDirectory(path)
        Files.setPosixFilePermissions(path, permissions)
        assertFalse(runtime.destroy())
        assertTrue(runtime.directory.exists())
    }

    @Test fun rejectsLongEncodedPaths() {
        val parent = temp.newFolder("é".repeat(55))
        assertThrows(IllegalArgumentException::class.java) { RuntimeDirectory(parent) }
        assertTrue(parent.list()!!.isEmpty())
    }
}
