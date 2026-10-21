package cz.trety.seed.security

/** Settings capabilities deliberately provide no secret readback. */
interface CredentialSettings {
    /** Caller retains ownership; the vault copies, and never mutates, [secret]. */
    fun save(providerId: String, secret: ByteArray): CredentialResult
    fun delete(providerId: String): CredentialResult
    fun status(providerId: String): CredentialStatus
}

/** Trusted native use only. This public callback is NOT a process/UID security boundary. */
interface TrustedCredentialUse {
    /** Borrowed bytes are cleared on exit, including exceptional exit; never retain the buffer.
     * A short trusted native callback may derive scoped authentication-header copies needed by
     * the private provider client. No network/streaming IO inside this callback (vault lock held).
     * Do not log, persist, expose to worker/UI, or retain copies beyond the request lifecycle.
     * JVM/client internal immutable copies cannot be guaranteed erased.
     */
    fun use(providerId: String, block: (ByteArray) -> Unit): CredentialResult
}
enum class CredentialResult { OK, INVALID_PROVIDER, INVALID_SECRET, EMPTY, UNAVAILABLE }
enum class CredentialStatus { EMPTY, CONFIGURED, INVALID_PROVIDER, UNAVAILABLE }

/** All vault instances sharing a storage/key domain must use the same process lock. */
interface RecordStore {
    val lock: Any
    fun hasArtifacts(): Boolean
    fun read(provider: ProtectedProvider): ByteArray?
    fun write(provider: ProtectedProvider, record: ByteArray)
    fun delete(provider: ProtectedProvider)
}
/** Cipher takes borrowed input; returned plaintext belongs to the vault and is cleared. */
interface CredentialCipher {
    fun encrypt(plaintext: ByteArray, aad: ByteArray, allowCreate: Boolean): EncryptedCredential
    fun decrypt(record: EncryptedCredential, aad: ByteArray): ByteArray
}
class EncryptedCredential(val iv: ByteArray, val ciphertext: ByteArray) {
    override fun toString() = "ENCRYPTED_CREDENTIAL"
}
