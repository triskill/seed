package cz.trety.seed.security

import android.system.Os
import android.util.AtomicFile
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.concurrent.ConcurrentHashMap

/** Fixed private paths, never supplied by Settings or worker input. Single trusted process only. */
internal class AtomicCredentialRecords(private val root: File) : RecordStore {
    override val lock: Any = locks.getOrPut(root.absolutePath) { Any() }
    private fun present(file: File) = Files.exists(file.toPath(), NOFOLLOW_LINKS)
    private fun validate() {
        check(!Files.isSymbolicLink(root.toPath())) { "UNAVAILABLE" }
        if (present(root)) {
            check(root.isDirectory) { "UNAVAILABLE" }
            val children = root.listFiles() ?: error("UNAVAILABLE")
            for (child in children) {
                check(!Files.isSymbolicLink(child.toPath()) && child.isFile) { "UNAVAILABLE" }
            }
        }
    }
    private fun file(provider: ProtectedProvider): File {
        check(ProviderRegistry.resolve(provider.id) === provider) { "INVALID_PROVIDER" }
        return File(root, provider.filename)
    }
    private fun artifacts(f: File) = listOf(f, File(f.path + ".new"), File(f.path + ".bak"))
    override fun hasArtifacts(): Boolean {
        validate()
        return if (!present(root)) false else (root.listFiles() ?: error("UNAVAILABLE")).isNotEmpty()
    }
    override fun read(provider: ProtectedProvider): ByteArray? {
        validate()
        val f = file(provider)
        if (artifacts(f).none { present(it) }) return null
        // A .new without a base/.bak is an incomplete record, not an empty store.
        check(present(f) || present(File(f.path + ".bak"))) { "UNAVAILABLE" }
        val atomic = AtomicFile(f)
        return atomic.openRead().use { input ->
            val length = input.channel.size()
            check(length in 41..CredentialEnvelope.MAX_SIZE.toLong()) { "INVALID_RECORD" }
            val bytes = ByteArray(length.toInt())
            var offset = 0
            while (offset < bytes.size) {
                val count = input.read(bytes, offset, bytes.size - offset)
                check(count > 0) { "INVALID_RECORD" }; offset += count
            }
            check(input.read() == -1) { "INVALID_RECORD" }
            CredentialEnvelope.decode(bytes)
            bytes
        }
    }
    override fun write(provider: ProtectedProvider, record: ByteArray) {
        CredentialEnvelope.decode(record)
        validate()
        if (!present(root)) { check(root.mkdir()) { "UNAVAILABLE" } }
        Os.chmod(root.path, 448) // 0700
        val f = file(provider)
        val atomic = AtomicFile(f)
        val output = atomic.startWrite()
        try {
            Os.fchmod(output.fd, 384) // 0600, before bytes are written
            output.write(record)
            output.fd.sync() // Propagate sync failure (AtomicFile itself can merely log it).
            atomic.finishWrite(output)
        } catch (failure: Exception) {
            atomic.failWrite(output)
            throw failure // Caught and discarded by the vault; no outward cause retention.
        }
        // finishWrite returns void and some platform failures are logged rather than thrown.
        check(!present(File(f.path + ".new"))) { "UNAVAILABLE" }
        check(read(provider)?.contentEquals(record) == true) { "UNAVAILABLE" }
    }
    override fun delete(provider: ProtectedProvider) {
        validate()
        val f = file(provider)
        AtomicFile(f).delete()
        check(artifacts(f).none { present(it) }) { "UNAVAILABLE" }
    }
    override fun toString() = "CREDENTIAL_RECORDS"
    private companion object { val locks = ConcurrentHashMap<String, Any>() }
}
