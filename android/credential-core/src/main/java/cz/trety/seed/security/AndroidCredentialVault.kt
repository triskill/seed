package cz.trety.seed.security

import android.content.Context
import java.io.File

/** No legacy stores are opened and no key is created by construction. */
object AndroidCredentialVault {
    fun create(context: Context): CredentialVault = build(context, "provider-vault-v1", "cz.trety.seed.provider-vault.v1")

    /** Synthetic probe only, not a Settings path/alias selection API. */
    fun createSyntheticProbe(context: Context, namespace: String): CredentialVault {
        require(context.packageName == "cz.trety.seed.credentialprobe" && namespace.matches(Regex("[a-f0-9]{32}"))) { "INVALID_PROBE" }
        return build(context, "provider-vault-probe-$namespace", "cz.trety.seed.provider-vault.probe.$namespace.v1")
    }
    private fun build(context: Context, directory: String, alias: String): CredentialVault {
        // Canonicalize only the trusted system parent, not the vault root (whose symlink must be rejected).
        return try {
            val parent = context.applicationContext.noBackupFilesDir.canonicalFile
            val records = AtomicCredentialRecords(File(parent, directory))
            CredentialVault(records, AndroidKeystoreCipher(alias))
        } catch (_: Exception) { throw IllegalStateException("UNAVAILABLE") }
    }
}
