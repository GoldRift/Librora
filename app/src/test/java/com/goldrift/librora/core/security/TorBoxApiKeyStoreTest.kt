package com.goldrift.librora.core.security

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorBoxApiKeyStoreTest {
    private val storage = InMemorySecretStorage()
    private val store = TorBoxApiKeyStore(XorSecretCipher, storage)

    @Test
    fun savedKeyRoundTripsAndClearRemovesPresence() {
        val key = "tbx_live_51H8s2Kq9Vw3Zx7Nc4Ab6"

        assertFalse(store.hasKey.value)

        store.save(key)

        assertTrue(store.hasKey.value)
        assertEquals(key, store.read())

        val payload = storage.payload
        assertNotNull(payload)
        assertFalse(payload!!.contains(key))
        assertFalse(String(Base64.getDecoder().decode(payload), Charsets.ISO_8859_1).contains(key))

        store.clear()

        assertNull(storage.payload)
        assertFalse(store.hasKey.value)
        assertNull(store.read())
    }

    @Test
    fun sentinelKeyDoesNotAppearInTheStoredPayload() {
        val key = "tbx_SENTINELapiKEY1234567890"

        store.save(key)

        val payload = storage.payload
        assertNotNull(payload)
        assertFalse(payload!!.contains(key))
        assertFalse(String(Base64.getDecoder().decode(payload), Charsets.ISO_8859_1).contains(key))
        assertEquals(key, store.read())
    }

    @Test
    fun decryptionFailureClearsThePayloadAndReportsNoKey() {
        storage.payload = Base64.getEncoder().encodeToString(byteArrayOf(0x11, 0x22, 0x33))
        val failingStore = TorBoxApiKeyStore(FailingSecretCipher, storage)

        assertTrue(failingStore.hasKey.value)
        assertNull(failingStore.read())
        assertNull(storage.payload)
        assertFalse(failingStore.hasKey.value)
    }

    private class InMemorySecretStorage(var payload: String? = null) : SecretStorage {
        override fun read(): String? = payload

        override fun write(payload: String) {
            this.payload = payload
        }

        override fun clear() {
            payload = null
        }
    }

    private object XorSecretCipher : SecretCipher {
        override fun encrypt(plaintext: String): ByteArray =
            plaintext.map { (it.code xor 0x5A).toChar() }.joinToString("").toByteArray(Charsets.UTF_8)

        override fun decrypt(ciphertext: ByteArray): String =
            String(ciphertext, Charsets.UTF_8)
                .map { (it.code xor 0x5A).toChar() }
                .joinToString("")
    }

    private object FailingSecretCipher : SecretCipher {
        override fun encrypt(plaintext: String): ByteArray =
            throw UnsupportedOperationException("encrypt is not used in this test")

        override fun decrypt(ciphertext: ByteArray): String =
            throw IllegalStateException("ciphertext cannot be decrypted")
    }
}
