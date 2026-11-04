package cz.trety.seed.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Process
import android.system.Os
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.KeyStore
import java.util.UUID

/** ONLY synthetic files/aliases belonging to the probe UID are touched. */
class CredentialVaultDeviceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun root(n: String) = File(context.noBackupFilesDir, "provider-vault-probe-$n")
    private fun alias(n: String) = "cz.trety.seed.provider-vault.probe.$n.v1"
    private fun vault(n: String) = AndroidCredentialVault.createSyntheticProbe(context, n)
    private fun scenario(block: (String) -> Unit) {
        assertEquals("cz.trety.seed.credentialprobe", context.packageName)
        val n = UUID.randomUUID().toString().replace("-", "")
        try { block(n) } finally {
            // Never follow symlinks during cleanup.
            val r = root(n)
            if (java.nio.file.Files.isSymbolicLink(r.toPath())) r.delete()
            else { r.listFiles()?.forEach { it.delete() }; r.delete() }
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias(n)) }
        }
    }
    @Test fun distinctUidAndNoNetworkOrBackup() {
        assertNotEquals(context.packageManager.getApplicationInfo("cz.trety.seed", 0).uid, Process.myUid())
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        val permissions = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse(permissions.contains("android.permission.INTERNET"))
    }
    @Test fun realKeystoreLifecyclePersistenceAndFreshIv() = scenario { n ->
        val v = vault(n); val key = "synthetic-probe-secret-only".toByteArray()
        assertEquals(CredentialStatus.EMPTY, v.status("openrouter"))
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias(n)))
        assertEquals(CredentialResult.OK, v.save("openrouter", key))
        val file = File(root(n), "openrouter.record"); val first = file.readBytes()
        assertFalse(String(first, Charsets.ISO_8859_1).contains(String(key)))
        assertEquals(context.noBackupFilesDir.canonicalFile, root(n).canonicalFile.parentFile)
        assertEquals(0, Os.stat(file.path).st_mode and 63)
        assertEquals(0, Os.stat(root(n).path).st_mode and 63)
        assertEquals(CredentialStatus.CONFIGURED, vault(n).status("openrouter"))
        assertEquals(CredentialResult.OK, vault(n).use("openrouter") { assertArrayEquals(key, it) })
        assertEquals(CredentialResult.OK, v.save("openrouter", key))
        assertFalse(first.contentEquals(file.readBytes()))
        assertEquals(CredentialResult.OK, v.save("openrouter", "synthetic-replaced".toByteArray()))
        assertEquals(CredentialResult.OK, v.delete("openrouter"))
        assertEquals(CredentialStatus.EMPTY, v.status("openrouter"))
        assertTrue(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias(n)))
    }
    @Test fun corruptionTruncationVersionAndMissingAliasFailClosed() = scenario { n ->
        val v = vault(n)
        assertEquals(CredentialResult.OK, v.save("openrouter", "synthetic".toByteArray()))
        val f = File(root(n), "openrouter.record"); val good = f.readBytes()
        for (bad in listOf(good.copyOf(10), good.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }, good.copyOf().also { it[4] = 2 })) {
            f.writeBytes(bad); assertEquals(CredentialStatus.UNAVAILABLE, v.status("openrouter"))
        }
        f.writeBytes(good)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias(n)) }
        assertEquals(CredentialStatus.UNAVAILABLE, v.status("openrouter"))
        assertEquals(CredentialResult.UNAVAILABLE, v.save("openrouter", "replacement".toByteArray()))
        assertArrayEquals(good, f.readBytes())
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias(n)))
    }
    @Test fun actualKeystoreRejectsWrongProviderAad() = scenario { n ->
        val v = vault(n)
        assertEquals(CredentialResult.OK, v.save("openrouter", "synthetic".toByteArray()))
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias(n), null)
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD("seed:provider-vault:1:other-provider".toByteArray(Charsets.US_ASCII))
        val ciphertext = cipher.doFinal("synthetic".toByteArray())
        val envelope = java.nio.ByteBuffer.allocate(24 + ciphertext.size).putInt(0x53435631)
            .put(1.toByte()).put(12.toByte()).putShort(0.toShort()).putInt(ciphertext.size)
            .put(cipher.iv).put(ciphertext).array()
        File(root(n), "openrouter.record").writeBytes(envelope)
        assertEquals(CredentialStatus.UNAVAILABLE, v.status("openrouter"))
    }
    @Test fun orphanArtifactsNeverAuthorizeKeyCreation() = scenario { n ->
        root(n).mkdir()
        val artifact = File(root(n), "openrouter.record.new")
        artifact.writeBytes(byteArrayOf(1))
        assertEquals(CredentialStatus.UNAVAILABLE, vault(n).status("openrouter"))
        assertEquals(CredentialResult.UNAVAILABLE, vault(n).save("openrouter", "synthetic".toByteArray()))
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias(n)))
        artifact.delete()
        File(root(n), "future-provider.record").writeBytes(byteArrayOf(1))
        assertEquals(CredentialResult.UNAVAILABLE, vault(n).save("openrouter", "synthetic".toByteArray()))
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias(n)))
    }
    @Test fun concurrentVaultInstancesSerialize() = scenario { n ->
        val errors = java.util.concurrent.ConcurrentLinkedQueue<CredentialResult>()
        val threads = (1..4).map { index -> Thread {
            val v = vault(n)
            repeat(8) { errors.add(v.save("openrouter", "synthetic-$index".toByteArray())) }
        }.also { it.start() } }
        threads.forEach { it.join() }
        assertEquals(32, errors.size); assertTrue(errors.all { it == CredentialResult.OK })
        assertEquals(CredentialStatus.CONFIGURED, vault(n).status("openrouter"))
    }
    @Test fun crossNamespaceReplayFails() = scenario { a -> scenario { b ->
        assertEquals(CredentialResult.OK, vault(a).save("openrouter", "synthetic-a".toByteArray()))
        assertEquals(CredentialResult.OK, vault(b).save("openrouter", "synthetic-b".toByteArray()))
        File(root(b), "openrouter.record").writeBytes(File(root(a), "openrouter.record").readBytes())
        assertEquals(CredentialStatus.UNAVAILABLE, vault(b).status("openrouter"))
    } }
    @Test fun symlinksAndAtomicArtifactFailurePreserveOldRecord() = scenario { n ->
        val v = vault(n)
        assertEquals(CredentialResult.OK, v.save("openrouter", "synthetic".toByteArray()))
        val file = File(root(n), "openrouter.record"); val old = file.readBytes()
        for (suffix in listOf(".new", ".bak")) {
            val link = File(root(n), "openrouter.record$suffix")
            Os.symlink(file.path, link.path)
            assertEquals(CredentialResult.UNAVAILABLE, v.save("openrouter", "replacement".toByteArray()))
            assertEquals(CredentialStatus.UNAVAILABLE, v.status("openrouter"))
            assertArrayEquals(old, file.readBytes()); link.delete()
        }
        val blocked = File(root(n), "openrouter.record.new"); blocked.mkdir()
        assertEquals(CredentialResult.UNAVAILABLE, v.save("openrouter", "replacement".toByteArray()))
        assertArrayEquals(old, file.readBytes()); blocked.delete()
        file.delete(); Os.symlink(File(root(n), "absent").path, file.path)
        assertEquals(CredentialStatus.UNAVAILABLE, v.status("openrouter")); file.delete()
        root(n).delete(); Os.symlink(context.noBackupFilesDir.path, root(n).path)
        assertEquals(CredentialResult.UNAVAILABLE, v.save("openrouter", "replacement".toByteArray()))
    }
}
