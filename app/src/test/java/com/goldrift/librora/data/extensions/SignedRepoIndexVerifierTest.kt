package com.goldrift.librora.data.extensions

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.goldrift.librora.core.model.SourceId
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SignedRepoIndexVerifierTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val sha = "a".repeat(64)

    private fun payloadJson(
        generatedAt: Long = 1700000000000L,
        sourceId: String = "com.example.books",
        version: String = "1.2.3",
        size: Long = 12345L,
        sha256: String = sha,
    ): String {
        val file = JsonObject()
        file.addProperty("url", "https://example.com/pkg.zip")
        file.addProperty("size", size)
        file.addProperty("sha256", sha256)
        val src = JsonObject()
        src.addProperty("id", sourceId)
        src.addProperty("version", version)
        src.add("file", file)
        val sources = JsonArray()
        sources.add(src)
        val root = JsonObject()
        root.addProperty("generatedAt", generatedAt)
        root.add("sources", sources)
        val disabled = JsonArray()
        disabled.add("com.example.old")
        root.add("disabled", disabled)
        return root.toString()
    }

    private fun envelope(
        kp: KeyPair,
        payload: String,
        keyId: String = "key-1",
        includePublicKey: Boolean = true,
        signPayload: ByteArray = payload.toByteArray(Charsets.UTF_8),
    ): String {
        val sig = Signature.getInstance("SHA256withECDSA").apply {
            initSign(kp.private); update(signPayload)
        }.sign()
        val obj = JsonObject()
        obj.addProperty("payload", Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8)))
        obj.addProperty("keyId", keyId)
        obj.addProperty("signature", Base64.getEncoder().encodeToString(sig))
        if (includePublicKey) {
            obj.addProperty("publicKey", Base64.getEncoder().encodeToString(kp.public.encoded))
        }
        return obj.toString()
    }

    @Test
    fun unpinnedWithPublicKeyNeedsConfirmationAndPinsNothing() = runTest {
        withSetup { store, verifier, _ ->
            val kp = generateEcKeyPair()
            val outcome = verifier.verify(envelope(kp, payloadJson()))
            assertTrue(outcome is RepoIndexVerification.NeedsConfirmation)
            val nc = outcome as RepoIndexVerification.NeedsConfirmation
            assertEquals("key-1", nc.keyId)
            assertEquals(sha256Hex(kp.public.encoded), nc.fingerprint)
            assertArrayEquals(kp.public.encoded, nc.publicKeyDer)
            assertEquals(null, store.pinnedKey("key-1"))
        }
    }

    @Test
    fun pinnedVerifiesAndParsesIndexLiterally() = runTest {
        withSetup { store, verifier, _ ->
            val kp = generateEcKeyPair()
            store.pinKey("key-1", kp.public.encoded)
            val outcome = verifier.verify(envelope(kp, payloadJson()))
            assertTrue(outcome is RepoIndexVerification.Verified)
            val v = outcome as RepoIndexVerification.Verified
            assertEquals("key-1", v.keyId)
            assertEquals(sha256Hex(kp.public.encoded), v.fingerprint)
            assertArrayEquals(kp.public.encoded, v.publicKeyDer)
            assertEquals(1700000000000L, v.index.generatedAt)
            assertEquals(1, v.index.sources.size)
            val src = v.index.sources[0]
            assertEquals(SourceId("com.example.books"), src.id)
            assertEquals(SemVer(1, 2, 3), src.version)
            assertEquals("https://example.com/pkg.zip", src.fileUrl)
            assertEquals(12345L, src.size)
            assertEquals(sha, src.sha256)
            assertEquals(listOf(SourceId("com.example.old")), v.index.disabled)
        }
    }

    @Test
    fun tamperedPayloadRefusedBadSignature() = runTest {
        withSetup { store, verifier, _ ->
            val kp = generateEcKeyPair()
            store.pinKey("key-1", kp.public.encoded)
            val signed = payloadJson()
            val tampered = payloadJson(version = "9.9.9")
            val env = envelope(kp, tampered, signPayload = signed.toByteArray(Charsets.UTF_8))
            val outcome = verifier.verify(env)
            assertTrue(outcome is RepoIndexVerification.Refused)
            assertEquals(RepoIndexRefusalReason.BAD_SIGNATURE, (outcome as RepoIndexVerification.Refused).reason)
        }
    }

    @Test
    fun badSignatureBytesRefused() = runTest {
        withSetup { store, verifier, _ ->
            val kp = generateEcKeyPair()
            store.pinKey("key-1", kp.public.encoded)
            val obj = JsonObject()
            obj.addProperty("payload", Base64.getEncoder().encodeToString(payloadJson().toByteArray(Charsets.UTF_8)))
            obj.addProperty("keyId", "key-1")
            obj.addProperty("signature", Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)))
            obj.addProperty("publicKey", Base64.getEncoder().encodeToString(kp.public.encoded))
            val outcome = verifier.verify(obj.toString())
            assertTrue(outcome is RepoIndexVerification.Refused)
            assertEquals(RepoIndexRefusalReason.BAD_SIGNATURE, (outcome as RepoIndexVerification.Refused).reason)
        }
    }

    @Test
    fun unpinnedWithoutPublicKeyRefusedMissingMaterial() = runTest {
        withSetup { _, verifier, _ ->
            val kp = generateEcKeyPair()
            val outcome = verifier.verify(envelope(kp, payloadJson(), includePublicKey = false))
            assertTrue(outcome is RepoIndexVerification.Refused)
            assertEquals(RepoIndexRefusalReason.MISSING_KEY_MATERIAL, (outcome as RepoIndexVerification.Refused).reason)
        }
    }

    @Test
    fun malformedEnvelopeAndBase64Refused() = runTest {
        withSetup { store, verifier, _ ->
            val kp = generateEcKeyPair()
            store.pinKey("key-1", kp.public.encoded)
            val badKeyId = JsonObject()
            badKeyId.addProperty("payload", "AAAA")
            badKeyId.addProperty("keyId", "")
            badKeyId.addProperty("signature", "AAAA")
            val missing = JsonObject()
            missing.addProperty("keyId", "key-1")
            for (bad in listOf(
                "not json",
                "[]",
                missing.toString(),
                badKeyId.toString(),
                "{\"payload\":\"!!!\",\"keyId\":\"key-1\",\"signature\":\"AAAA\"}",
                "{\"payload\":\"AAAA\",\"keyId\":\"key-1\",\"signature\":\"!!!\"}",
            )) {
                val outcome = verifier.verify(bad)
                assertTrue(outcome is RepoIndexVerification.Refused)
            }
        }
    }

    @Test
    fun malformedPayloadAfterValidSignatureRefused() = runTest {
        withSetup { store, verifier, _ ->
            val kp = generateEcKeyPair()
            store.pinKey("key-1", kp.public.encoded)
            val badGenerated = JsonObject()
            badGenerated.addProperty("generatedAt", "oops")
            badGenerated.add("sources", JsonArray())
            badGenerated.add("disabled", JsonArray())
            val cases = listOf(
                "not json at all",
                badGenerated.toString(),
                payloadJson(version = "1.2"),
                payloadJson(sourceId = "bad id!"),
                payloadJson(size = -1L),
                payloadJson(sha256 = "xyz"),
                payloadJson(sha256 = "a".repeat(63)),
            )
            for (payload in cases) {
                val outcome = verifier.verify(envelope(kp, payload))
                assertTrue(outcome is RepoIndexVerification.Refused)
                if (outcome is RepoIndexVerification.Refused && payload == "not json at all") {
                    assertEquals(RepoIndexRefusalReason.MALFORMED_INDEX, outcome.reason)
                }
            }
        }
    }

    @Test
    fun duplicateSourceIdsRefused() = runTest {
        withSetup { store, verifier, _ ->
            val kp = generateEcKeyPair()
            store.pinKey("key-1", kp.public.encoded)
            val file = JsonObject()
            file.addProperty("url", "https://example.com/pkg.zip")
            file.addProperty("size", 1L)
            file.addProperty("sha256", sha)
            val src = JsonObject()
            src.addProperty("id", "com.example.books")
            src.addProperty("version", "1.2.3")
            src.add("file", file)
            val sources = JsonArray()
            sources.add(src)
            sources.add(src)
            val payloadObj = JsonObject()
            payloadObj.addProperty("generatedAt", 1L)
            payloadObj.add("sources", sources)
            payloadObj.add("disabled", JsonArray())
            val outcome = verifier.verify(envelope(kp, payloadObj.toString()))
            assertTrue(outcome is RepoIndexVerification.Refused)
        }
    }

    @Test
    fun pinnedIgnoresDifferentEnvelopePublicKey() = runTest {
        withSetup { store, verifier, _ ->
            val kp = generateEcKeyPair()
            val other = generateEcKeyPair()
            store.pinKey("key-1", kp.public.encoded)
            val good = envelope(kp, payloadJson()).replace(
                Base64.getEncoder().encodeToString(kp.public.encoded),
                Base64.getEncoder().encodeToString(other.public.encoded),
            )
            val outcome = verifier.verify(good)
            assertTrue(outcome is RepoIndexVerification.Verified)
            assertEquals(sha256Hex(kp.public.encoded), (outcome as RepoIndexVerification.Verified).fingerprint)
            val outcome2 = verifier.verify(envelope(other, payloadJson()))
            assertTrue(outcome2 is RepoIndexVerification.Refused)
            assertEquals(RepoIndexRefusalReason.BAD_SIGNATURE, (outcome2 as RepoIndexVerification.Refused).reason)
        }
    }

    @Test
    fun generatedAtNumericStringAndUppercaseShaNormalizedAndAbsentDisabled() = runTest {
        withSetup { store, verifier, _ ->
            val kp = generateEcKeyPair()
            store.pinKey("key-1", kp.public.encoded)
            val payload = payloadJson(sha256 = "A".repeat(64)).replace("1700000000000", "\"1700000000000\"")
            val noDisabled = com.google.gson.JsonParser.parseString(payload).asJsonObject
            noDisabled.remove("disabled")
            val outcome = verifier.verify(envelope(kp, noDisabled.toString()))
            assertTrue(outcome is RepoIndexVerification.Verified)
            val v = outcome as RepoIndexVerification.Verified
            assertEquals(1700000000000L, v.index.generatedAt)
            assertEquals("a".repeat(64), v.index.sources[0].sha256)
            assertEquals(emptyList<SourceId>(), v.index.disabled)
        }
    }

    private suspend fun withSetup(
        block: suspend (RepoTrustStore, SignedRepoIndexVerifier, DataStore<Preferences>) -> Unit,
    ) {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temporaryFolder.root, "repo_trust.preferences_pb") },
            )
            val store = RepoTrustStore(dataStore)
            block(store, SignedRepoIndexVerifier(store), dataStore)
        } finally {
            scope.cancel()
            scope.coroutineContext.job.join()
        }
    }

    companion object {
        fun generateEcKeyPair(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}
