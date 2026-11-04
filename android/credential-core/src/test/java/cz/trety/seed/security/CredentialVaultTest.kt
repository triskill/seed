package cz.trety.seed.security

import org.junit.Assert.*
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class CredentialVaultTest {
    private class MemoryStore : RecordStore {
        override val lock = Any()
        var record: ByteArray? = null
        var fail = false
        override fun hasArtifacts() = record != null
        override fun read(provider: ProtectedProvider): ByteArray? { if (fail) error("CANARY"); return record?.copyOf() }
        override fun write(provider: ProtectedProvider, record: ByteArray) { if (fail) error("CANARY"); this.record = record.copyOf() }
        override fun delete(provider: ProtectedProvider) { if (fail) error("CANARY"); record = null }
    }
    private class TestCipher : CredentialCipher {
        var fail = false
        override fun encrypt(plaintext: ByteArray, aad: ByteArray, allowCreate: Boolean): EncryptedCredential {
            if (fail) error("CANARY")
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(ByteArray(32) { 7 }, "AES"))
            c.updateAAD(aad)
            return EncryptedCredential(c.iv, c.doFinal(plaintext))
        }
        override fun decrypt(record: EncryptedCredential, aad: ByteArray): ByteArray {
            if (fail) error("CANARY")
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(ByteArray(32) { 7 }, "AES"), GCMParameterSpec(128, record.iv))
            c.updateAAD(aad)
            return c.doFinal(record.ciphertext)
        }
    }
    @Test fun lifecycleAndOwnership() {
        val store = MemoryStore(); val v = CredentialVault(store, TestCipher())
        val input = "synthetic-one".toByteArray()
        assertEquals(CredentialStatus.EMPTY, v.status("openrouter"))
        assertEquals(CredentialResult.OK, v.save("openrouter", input))
        assertEquals("synthetic-one", String(input))
        assertEquals(CredentialStatus.CONFIGURED, v.status("openrouter"))
        var borrowed: ByteArray? = null
        assertEquals(CredentialResult.OK, v.use("openrouter") { borrowed = it; assertEquals("synthetic-one", String(it)) })
        assertTrue(borrowed!!.all { it == 0.toByte() })
        assertEquals(CredentialResult.OK, v.save("openrouter", "replacement".toByteArray()))
        assertEquals(CredentialResult.OK, v.delete("openrouter"))
        assertEquals(CredentialStatus.EMPTY, v.status("openrouter"))
    }
    @Test fun invalidInputsAndRegistry() {
        val v = CredentialVault(MemoryStore(), TestCipher())
        for (id in listOf("", "OPENROUTER", "../openrouter", "https://openrouter.ai", "openrouter\r\n")) {
            assertEquals(CredentialResult.INVALID_PROVIDER, v.save(id, "key".toByteArray()))
        }
        for (key in listOf(byteArrayOf(), "x\r\ny".toByteArray(), "x y".toByteArray(), byteArrayOf(0), ByteArray(4097) { 65 }, byteArrayOf(127), byteArrayOf(-1))) {
            assertEquals(CredentialResult.INVALID_SECRET, v.save("openrouter", key))
        }
        assertEquals("https://openrouter.ai/api/v1/chat/completions", ProviderRegistry.resolve("openrouter")!!.chatUrl)
        assertEquals("https://openrouter.ai/api/v1/models", ProviderRegistry.resolve("openrouter")!!.modelsUrl)
    }
    @Test fun corruptAndTruncatedRecordsFailClosed() {
        val s = MemoryStore(); val v = CredentialVault(s, TestCipher())
        v.save("openrouter", "synthetic".toByteArray()); val good = s.record!!.copyOf()
        for (n in good.indices) { s.record = good.copyOf(n); assertEquals(CredentialStatus.UNAVAILABLE, v.status("openrouter")) }
        for (i in good.indices) { s.record = good.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }; assertEquals(CredentialStatus.UNAVAILABLE, v.status("openrouter")) }
    }
    @Test fun exceptionsNeverRetainSecretAndBuffersWiped() {
        val s = MemoryStore(); val c = TestCipher(); val v = CredentialVault(s, c)
        v.save("openrouter", "synthetic".toByteArray())
        var bytes: ByteArray? = null
        val result = v.use("openrouter") { bytes = it; error("CANARY") }
        assertEquals(CredentialResult.UNAVAILABLE, result)
        assertFalse(result.toString().contains("CANARY")); assertTrue(bytes!!.all { it == 0.toByte() })
        val old = s.record!!.copyOf(); s.fail = true
        assertEquals(CredentialResult.UNAVAILABLE, v.save("openrouter", "new".toByteArray()))
        assertArrayEquals(old, s.record); assertEquals(CredentialStatus.UNAVAILABLE, v.status("openrouter"))
        assertEquals(CredentialResult.UNAVAILABLE, v.delete("openrouter"))
        s.fail = false; c.fail = true
        assertEquals(CredentialResult.UNAVAILABLE, v.save("openrouter", "new".toByteArray()))
        assertEquals(CredentialStatus.UNAVAILABLE, v.status("openrouter"))
    }
    @Test fun cipherBorrowedBuffersAreClearedOnSuccessAndFailure() {
        val store = MemoryStore()
        var borrowed: ByteArray? = null
        var createAllowed: Boolean? = null
        var failEncryption = false
        val delegate = TestCipher()
        val cipher = object : CredentialCipher {
            override fun encrypt(plaintext: ByteArray, aad: ByteArray, allowCreate: Boolean): EncryptedCredential {
                borrowed = plaintext; createAllowed = allowCreate
                if (failEncryption) error("CANARY")
                return delegate.encrypt(plaintext, aad, allowCreate)
            }
            override fun decrypt(record: EncryptedCredential, aad: ByteArray) = delegate.decrypt(record, aad)
        }
        val v = CredentialVault(store, cipher)
        assertEquals(CredentialResult.OK, v.save("openrouter", "synthetic".toByteArray()))
        assertEquals(true, createAllowed); assertTrue(borrowed!!.all { it == 0.toByte() })
        failEncryption = true
        assertEquals(CredentialResult.UNAVAILABLE, v.save("openrouter", "synthetic".toByteArray()))
        assertEquals(false, createAllowed); assertTrue(borrowed!!.all { it == 0.toByte() })
        assertEquals(CredentialStatus.CONFIGURED, v.status("openrouter"))
    }
    @Test fun malformedEnvelopesNeverReachDecrypt() {
        val store = MemoryStore()
        var decryptCalls = 0
        val cipher = object : CredentialCipher {
            override fun encrypt(plaintext: ByteArray, aad: ByteArray, allowCreate: Boolean): EncryptedCredential = error("UNUSED")
            override fun decrypt(record: EncryptedCredential, aad: ByteArray): ByteArray { decryptCalls++; error("CANARY") }
        }
        val v = CredentialVault(store, cipher)
        for (size in listOf(0, 12, 40, 4137, 10000)) {
            store.record = ByteArray(size)
            assertEquals(CredentialStatus.UNAVAILABLE, v.status("openrouter"))
        }
        assertEquals(0, decryptCalls)
        assertEquals(CredentialStatus.INVALID_PROVIDER, v.status("other"))
        assertEquals(CredentialResult.INVALID_PROVIDER, v.delete("other"))
        assertEquals(CredentialResult.INVALID_PROVIDER, v.use("other") { fail("must not invoke") })
    }
    @Test fun aadBindsVersionAndProvider() {
        assertFalse(CredentialEnvelope.aad("openrouter", 1).contentEquals(CredentialEnvelope.aad("other", 1)))
        assertFalse(CredentialEnvelope.aad("openrouter", 1).contentEquals(CredentialEnvelope.aad("openrouter", 2)))
        val c = TestCipher(); val r = c.encrypt("synthetic".toByteArray(), CredentialEnvelope.aad("openrouter", 1), true)
        for (aad in listOf(CredentialEnvelope.aad("other", 1), CredentialEnvelope.aad("openrouter", 2))) {
            try { c.decrypt(r, aad); fail("authentication expected") } catch (_: javax.crypto.AEADBadTagException) { }
        }
    }
}
