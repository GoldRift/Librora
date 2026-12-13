package com.goldrift.librora.data.extensions

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.goldrift.librora.core.network.DnsResolver
import java.io.File
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepoTrustStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun addPreservesOrderDedupesAndRefusesInvalid() = runTest {
        withStore { store, _ ->
            assertTrue(store.addRepo("https://example.com/repo/index.json"))
            assertTrue(store.addRepo("https://other.example/index.json"))
            assertFalse(store.addRepo("https://example.com/repo/index.json"))
            assertEquals(
                listOf("https://example.com/repo/index.json", "https://other.example/index.json"),
                store.repos(),
            )
            for (bad in listOf(
                "http://example.com/index.json",
                "https://user@example.com/index.json",
                "https://example.com:8443/index.json",
                "https://127.0.0.1/index.json",
                "https://192.168.1.1/index.json",
                "https://169.254.169.254/index.json",
                "not a url",
                "",
            )) {
                assertFalse(store.addRepo(bad))
            }
            assertEquals(2, store.repos().size)
        }
    }

    @Test
    fun addWorksOfflineForHostnameWithoutDns() = runTest {
        withStore { store, _ ->
            assertTrue(store.addRepo("https://unresolvable.example/index.json"))
            assertEquals(listOf("https://unresolvable.example/index.json"), store.repos())
        }
    }

    @Test
    fun removeDropsRepoAndLastCheckButKeepsPinnedKeys() = runTest {
        withStore { store, _ ->
            val kp = generateEcKeyPair()
            val der = kp.public.encoded
            assertTrue(store.addRepo("https://example.com/index.json"))
            store.recordCheckAt("https://example.com/index.json", 123456789L)
            store.pinKey("key-1", der)
            store.removeRepo("https://example.com/index.json")
            assertEquals(emptyList<String>(), store.repos())
            assertNull(store.lastCheckAt("https://example.com/index.json"))
            assertEquals("key-1", store.pinnedKey("key-1")?.keyId)
        }
    }

    @Test
    fun lastCheckRoundTrips() = runTest {
        withStore { store, _ ->
            assertNull(store.lastCheckAt("https://example.com/index.json"))
            store.recordCheckAt("https://example.com/index.json", 42000L)
            assertEquals(42000L, store.lastCheckAt("https://example.com/index.json"))
            store.recordCheckAt("https://example.com/index.json", 43000L)
            assertEquals(43000L, store.lastCheckAt("https://example.com/index.json"))
            assertNull(store.lastCheckAt("https://other.example/index.json"))
        }
    }

    @Test
    fun pinKeyRoundTripsWithIndependentFingerprint() = runTest {
        withStore { store, _ ->
            val kp = generateEcKeyPair()
            val der = kp.public.encoded
            val expectedFingerprint = sha256Hex(der)
            val pinned = store.pinKey("key-1", der)
            assertEquals("key-1", pinned.keyId)
            assertEquals(expectedFingerprint, pinned.fingerprint)
            assertArrayEquals(der, pinned.publicKeyDer)
            assertEquals(expectedFingerprint, RepoTrustStore.fingerprintOf(der))
            val read = store.pinnedKey("key-1")
            assertTrue(read != null)
            assertEquals(expectedFingerprint, read!!.fingerprint)
            assertArrayEquals(der, read.publicKeyDer)
            assertNull(store.pinnedKey("unknown"))
        }
    }

    @Test
    fun pinKeyRefusesBlankKeyIdGarbageAndNonEc() = runTest {
        withStore { store, _ ->
            val kp = generateEcKeyPair()
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { store.pinKey("", kp.public.encoded) }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { store.pinKey("k", byteArrayOf(1, 2, 3)) }
            }
            val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { store.pinKey("rsa", rsa.public.encoded) }
            }
            assertNull(store.pinnedKey("k"))
            assertNull(store.pinnedKey("rsa"))
        }
    }

    @Test
    fun corruptStoredDerReadsAsNull() = runTest {
        withStore { store, dataStore ->
            val kp = generateEcKeyPair()
            store.pinKey("key-1", kp.public.encoded)
            val pinnedKeys = dataStore.data.first().asMap().keys
                .filter { it.name.startsWith("repo.pinned_key.") }
            assertEquals(1, pinnedKeys.size)
            val garbage = Base64.getEncoder().encodeToString(byteArrayOf(9, 9, 9, 9))
            for (key in pinnedKeys) {
                dataStore.edit { it[stringPreferencesKey(key.name)] = garbage }
            }
            assertNull(store.pinnedKey("key-1"))
            store.pinKey("key-1", kp.public.encoded)
            for (key in pinnedKeys) {
                dataStore.edit { it[stringPreferencesKey(key.name)] = "!!!not-base64!!!" }
            }
            assertNull(store.pinnedKey("key-1"))
        }
    }

    private suspend fun withStore(
        block: suspend (RepoTrustStore, DataStore<Preferences>) -> Unit,
    ) {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temporaryFolder.root, "repo_trust.preferences_pb") },
            )
            val failingDns = DnsResolver { throw java.net.UnknownHostException(it) }
            block(RepoTrustStore(dataStore, RepoUrlPolicy(failingDns)), dataStore)
        } finally {
            scope.cancel()
            scope.coroutineContext.job.join()
        }
    }

    companion object {
        fun generateEcKeyPair(): java.security.KeyPair =
            KeyPairGenerator.getInstance("EC").apply {
                initialize(ECGenParameterSpec("secp256r1"))
            }.generateKeyPair()

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}
