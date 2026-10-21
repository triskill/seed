package cz.trety.seed.security

import java.nio.ByteBuffer

/** Additive native vault; exceptions never escape or retain backend/callback causes. */
class CredentialVault(private val store: RecordStore, private val cipher: CredentialCipher) : CredentialSettings, TrustedCredentialUse {
    override fun save(providerId: String, secret: ByteArray): CredentialResult {
        val provider = ProviderRegistry.resolve(providerId) ?: return CredentialResult.INVALID_PROVIDER
        if (!validSecret(secret)) return CredentialResult.INVALID_SECRET
        val owned = secret.copyOf()
        return try {
            synchronized(store.lock) {
                val record = cipher.encrypt(owned, CredentialEnvelope.aad(provider.id, 1), !store.hasArtifacts())
                store.write(provider, CredentialEnvelope.encode(record))
                CredentialResult.OK
            }
        } catch (_: Exception) { CredentialResult.UNAVAILABLE } finally { owned.fill(0) }
    }
    override fun delete(providerId: String): CredentialResult {
        val provider = ProviderRegistry.resolve(providerId) ?: return CredentialResult.INVALID_PROVIDER
        return try { synchronized(store.lock) { store.delete(provider); CredentialResult.OK } }
        catch (_: Exception) { CredentialResult.UNAVAILABLE }
    }
    override fun status(providerId: String): CredentialStatus {
        return when (use(providerId) { }) {
            CredentialResult.OK -> CredentialStatus.CONFIGURED
            CredentialResult.EMPTY -> CredentialStatus.EMPTY
            CredentialResult.INVALID_PROVIDER -> CredentialStatus.INVALID_PROVIDER
            else -> CredentialStatus.UNAVAILABLE
        }
    }
    override fun use(providerId: String, block: (ByteArray) -> Unit): CredentialResult {
        val provider = ProviderRegistry.resolve(providerId) ?: return CredentialResult.INVALID_PROVIDER
        return try {
            synchronized(store.lock) {
                val bytes = store.read(provider) ?: return@synchronized CredentialResult.EMPTY
                val plain = cipher.decrypt(CredentialEnvelope.decode(bytes), CredentialEnvelope.aad(provider.id, 1))
                try {
                    if (!validSecret(plain)) CredentialResult.UNAVAILABLE
                    else { block(plain); CredentialResult.OK }
                } finally { plain.fill(0) }
            }
        } catch (_: Exception) { CredentialResult.UNAVAILABLE }
    }
    override fun toString() = "CREDENTIAL_VAULT"
    private fun validSecret(bytes: ByteArray) = bytes.size in 1..4096 && bytes.all { it.toInt() in 33..126 }
}

/** Fixed binary envelope: magic/version/IV length/ciphertext length/IV/ciphertext+tag. */
internal object CredentialEnvelope {
    private const val MAGIC = 0x53435631
    const val MAX_SIZE = 12 + 12 + 4096 + 16
    fun aad(provider: String, version: Int) = "seed:provider-vault:$version:$provider".toByteArray(Charsets.US_ASCII)
    fun encode(record: EncryptedCredential): ByteArray {
        require(record.iv.size == 12 && record.ciphertext.size in 17..4112) { "INVALID_RECORD" }
        return ByteBuffer.allocate(12 + 12 + record.ciphertext.size)
            .putInt(MAGIC).put(1.toByte()).put(12.toByte()).putShort(0.toShort())
            .putInt(record.ciphertext.size).put(record.iv).put(record.ciphertext).array()
    }
    fun decode(bytes: ByteArray): EncryptedCredential {
        require(bytes.size in 41..MAX_SIZE) { "INVALID_RECORD" }
        val b = ByteBuffer.wrap(bytes)
        require(b.int == MAGIC && b.get().toInt() == 1 && b.get().toInt() == 12 && b.short.toInt() == 0) { "INVALID_RECORD" }
        val length = b.int
        require(length in 17..4112 && b.remaining() == 12 + length) { "INVALID_RECORD" }
        return EncryptedCredential(ByteArray(12).also { b.get(it) }, ByteArray(length).also { b.get(it) })
    }
}
