package cz.trety.seed.bridge

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

/** Serialized by the session owner. Requires exclusive native control of directory writes:
 * identity checks detect stale replacements, not a concurrent same-UID rename attack. */
internal class RuntimeDirectory(parent: File) {
    val directory = File(parent, "pb-" + UUID.randomUUID().toString().take(18))
    private val socket = File(directory, "bridge.sock")
    private val privateMode = PosixFilePermissions.fromString("rwx------")
    // Keep the directory inode pinned against reuse even if the name is removed.
    private val pin: java.nio.file.DirectoryStream<java.nio.file.Path>
    @Volatile private var abandoned = false
    private val directoryKey: Any
    private var socketKey: Any? = null

    init {
        require(parent.isAbsolute && parent.canonicalFile == parent)
        require(socket.path.toByteArray().size <= 107)
        Files.createDirectory(directory.toPath(), PosixFilePermissions.asFileAttribute(privateMode))
        directoryKey = key(directory)
        check(empty())
        pin = Files.newDirectoryStream(directory.toPath())
    }

    private fun key(file: File): Any {
        val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        check(if (file == directory) attributes.isDirectory else attributes.isOther && !attributes.isSymbolicLink)
        return checkNotNull(attributes.fileKey())
    }

    private fun owned() = !abandoned && key(directory) == directoryKey &&
        Files.getPosixFilePermissions(directory.toPath(), NOFOLLOW_LINKS) == privateMode

    fun empty() = runCatching { owned() && directory.list()?.isEmpty() == true }.getOrDefault(false)

    fun prepare(): File {
        check(socketKey == null && empty())
        return socket
    }

    /** Only after successful filesystem bind, never after an address conflict. */
    fun claim() {
        check(socketKey == null && owned())
        socketKey = key(socket)
    }

    fun intact() = runCatching { owned() && socketKey != null && key(socket) == socketKey }.getOrDefault(false)

    fun release() = runCatching {
        check(intact())
        Files.delete(socket.toPath())
        socketKey = null
        empty()
    }.getOrDefault(false)

    /** Terminal failure: drop only the pin, never touch uncertain filesystem entries. */
    fun abandon() {
        abandoned = true
        pin.close()
    }

    fun destroy() = runCatching {
        check(socketKey == null)
        pin.use {
            check(empty())
            Files.delete(directory.toPath())
        }
        true
    }.getOrDefault(false)
}
