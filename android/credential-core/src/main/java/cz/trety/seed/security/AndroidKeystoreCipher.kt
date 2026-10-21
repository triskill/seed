package cz.trety.seed.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Internal primitive: only the vault calls it under the domain's shared lock. */
internal class AndroidKeystoreCipher(private val alias: String) : CredentialCipher {
    private fun key(allowCreate: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(alias)) return store.getKey(alias, null) as? SecretKey ?: error("UNAVAILABLE")
        check(allowCreate) { "UNAVAILABLE" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
    override fun encrypt(plaintext: ByteArray, aad: ByteArray, allowCreate: Boolean): EncryptedCredential {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // Platform generates a fresh random IV; never accept a caller-selected encryption IV.
        cipher.init(Cipher.ENCRYPT_MODE, key(allowCreate))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        check(cipher.iv.size == 12 && (cipher.parameters.getParameterSpec(GCMParameterSpec::class.java)).tLen == 128) { "UNAVAILABLE" }
        return EncryptedCredential(cipher.iv, ciphertext)
    }
    override fun decrypt(record: EncryptedCredential, aad: ByteArray): ByteArray {
        require(record.iv.size == 12 && record.ciphertext.size in 17..4112) { "INVALID_RECORD" }
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, record.iv))
            updateAAD(aad)
            doFinal(record.ciphertext)
        }
    }
    override fun toString() = "KEYSTORE_CIPHER"
}
