package com.goldrift.librora.data.extensions

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.UrlValidation
import com.goldrift.librora.data.sources.SourceHealth
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.data.sources.healthStatus
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ExtensionUpdaterTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var rootDir: File
    private lateinit var tempDir: File
    private lateinit var scope: CoroutineScope
    private lateinit var trustStore: RepoTrustStore
    private lateinit var store: FileExtensionStore
    private lateinit var sourceStates: SourceStateRepository
    private lateinit var transport: FakeRepoTransport
    private lateinit var updater: ExtensionUpdater
    private lateinit var keyPair: KeyPair
    private lateinit var fingerprint: String

    private var nowMs = T0

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
        rootDir = temp.newFolder("extensions")
        tempDir = File(temp.root, "extension-updates")
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(temp.root, "repo_trust.preferences_pb") },
        )
        trustStore = RepoTrustStore(dataStore)
        val runtime = QuickJsRuntime()
        val probe = ExtensionProbe { manifest, script ->
            runtime.probe(
                JsExtensionContext(
                    manifest,
                    script,
                    ExtensionSourceAdapter.defaultSettingsValues(manifest),
                    ExtensionCookieJar(),
                ),
            )
        }
        store = FileExtensionStore(
            rootDir,
            database.installedExtensionDao(),
            probe,
            clock = { nowMs },
        )
        sourceStates = SourceStateRepository(
            database.sourceStateDao(),
            remotelyDisabledIds = {
                store.list().filter { it.entity.remotelyDisabled }.map { it.entity.sourceId }.toSet()
            },
            installedSourceIds = { store.list().map { it.entity.sourceId } },
        )
        val policy = RepoUrlPolicy(DnsResolver { listOf(PUBLIC_ADDRESS) })
        transport = FakeRepoTransport(policy)
        updater = ExtensionUpdater(
            store = store,
            trustStore = trustStore,
            verifier = SignedRepoIndexVerifier(trustStore),
            transport = transport,
            sourceStates = sourceStates,
            tempDir = tempDir,
            clock = { nowMs },
        )
        keyPair = generateEcKeyPair()
        fingerprint = sha256Hex(keyPair.public.encoded)
    }

    @After
    fun tearDown() {
        scope.cancel()
        database.close()
    }

    @Test
    fun unpinnedNeedsConfirmationThenConfirmKeyInstallsV1() = runBlocking {
        serveIndex(listOf(indexSource("1.0.0", packageBytes("1.0.0"))))

        val first = updater.checkRepo(INDEX_URL, manual = true)

        assertTrue(first is RepoCheckOutcome.NeedsConfirmation)
        val needs = first as RepoCheckOutcome.NeedsConfirmation
        assertEquals(INDEX_URL, needs.repoUrl)
        assertEquals("key-1", needs.keyId)
        assertEquals(fingerprint, needs.fingerprint)
        assertTrue(keyPair.public.encoded.contentEquals(needs.publicKeyDer))
        assertEquals(fingerprint, sha256Hex(needs.publicKeyDer))
        assertTrue(store.list().isEmpty())
        assertNull(trustStore.lastCheckAt(INDEX_URL))

        val pinned = updater.confirmKey("key-1", keyPair.public.encoded)
        assertEquals(fingerprint, pinned.fingerprint)

        val second = updater.checkRepo(INDEX_URL, manual = true)

        assertTrue(second is RepoCheckOutcome.Checked)
        assertEquals(listOf(FIXTURE), (second as RepoCheckOutcome.Checked).installedIds)
        val installed = store.installed(FIXTURE)
        assertNotNull(installed)
        assertEquals("1.0.0", installed!!.entity.version)
        assertEquals(INDEX_URL, installed.entity.origin)
        assertEquals(fingerprint, installed.entity.signerFingerprint)
        assertTempEmpty()
    }

    @Test
    fun tamperedPayloadFailsAndLeavesInstalledBytesIdentical() = runBlocking {
        pinAndInstallV1()
        val before = snapshot()
        serveIndex(
            listOf(indexSource("2.0.0", packageBytes("2.0.0"))),
            tamperSignature = true,
        )

        val outcome = updater.checkRepo(INDEX_URL, manual = true)

        assertTrue(outcome is RepoCheckOutcome.Failed)
        val failed = outcome as RepoCheckOutcome.Failed
        assertEquals("repository check failed", failed.message)
        assertFalse(failed.message.contains(fingerprint))
        assertFalse(failed.message.contains("example.com"))
        assertEquals(before, snapshot())
        assertTempEmpty()
    }

    @Test
    fun sizeMismatchSkipsSourceAndLeavesV1Untouched() = runBlocking {
        pinAndInstallV1()
        val before = snapshot()
        val v2 = packageBytes("2.0.0")
        serveIndex(listOf(indexSource("2.0.0", v2, declaredSize = v2.size + 1L)))

        val outcome = updater.checkRepo(INDEX_URL, manual = true)

        assertTrue(outcome is RepoCheckOutcome.Checked)
        assertEquals(emptyList<SourceId>(), (outcome as RepoCheckOutcome.Checked).installedIds)
        assertEquals(before, snapshot())
        assertTempEmpty()
    }

    @Test
    fun shaMismatchSkipsSourceAndLeavesV1Untouched() = runBlocking {
        pinAndInstallV1()
        val before = snapshot()
        val v2 = packageBytes("2.0.0")
        serveIndex(listOf(indexSource("2.0.0", v2, declaredSha = "0".repeat(64))))

        val outcome = updater.checkRepo(INDEX_URL, manual = true)

        assertTrue(outcome is RepoCheckOutcome.Checked)
        assertEquals(emptyList<SourceId>(), (outcome as RepoCheckOutcome.Checked).installedIds)
        assertEquals(before, snapshot())
        assertTempEmpty()
    }

    @Test
    fun equalAndDowngradeVersionsSkipWithoutFetchingPackage() = runBlocking {
        pinAndInstallV1()
        val fileFetchesBefore = transport.fetchCount(FILE_URL)

        serveIndex(listOf(indexSource("1.0.0", packageBytes("1.0.0"))))
        val equal = updater.checkRepo(INDEX_URL, manual = true)
        assertTrue(equal is RepoCheckOutcome.Checked)
        assertEquals(emptyList<SourceId>(), (equal as RepoCheckOutcome.Checked).installedIds)
        assertEquals(fileFetchesBefore, transport.fetchCount(FILE_URL))

        serveIndex(listOf(indexSource("0.9.0", packageBytes("0.9.0"))))
        val downgrade = updater.checkRepo(INDEX_URL, manual = true)
        assertTrue(downgrade is RepoCheckOutcome.Checked)
        assertEquals(emptyList<SourceId>(), (downgrade as RepoCheckOutcome.Checked).installedIds)
        assertEquals(fileFetchesBefore, transport.fetchCount(FILE_URL))
        assertEquals("1.0.0", store.installed(FIXTURE)?.entity?.version)
        assertTempEmpty()
    }

    @Test
    fun unsupportedApiVersionLeavesV1AndRecordsRedactedHealth() = runBlocking {
        pinAndInstallV1()
        val before = snapshot()
        serveIndex(listOf(indexSource("2.0.0", packageBytes("2.0.0", apiVersion = 99))))

        val outcome = updater.checkRepo(INDEX_URL, manual = true)

        assertTrue(outcome is RepoCheckOutcome.Checked)
        assertEquals(emptyList<SourceId>(), (outcome as RepoCheckOutcome.Checked).installedIds)
        assertEquals(before, snapshot())
        assertTempEmpty()
        val state = sourceStates.getAll().first { it.sourceId == FIXTURE }
        assertEquals(SourceHealth.DEGRADED, state.healthStatus)
        val error = state.lastError
        assertNotNull(error)
        assertFalse(error!!.contains(INDEX_URL))
        assertFalse(error.contains(fingerprint))
        assertFalse(error.contains("SECRET"))
    }

    @Test
    fun probeFailingUpdateKeepsV1ThenGoodV2SwapsAndRollbackRestoresV1() = runBlocking {
        pinAndInstallV1()
        val before = snapshot()
        val exploding = "throw new Error(\"boom token=SECRET\");"
        serveIndex(listOf(indexSource("2.0.0", packageBytes("2.0.0", script = exploding))))

        val failedUpdate = updater.checkRepo(INDEX_URL, manual = true)

        assertTrue(failedUpdate is RepoCheckOutcome.Checked)
        assertEquals(emptyList<SourceId>(), (failedUpdate as RepoCheckOutcome.Checked).installedIds)
        assertEquals(before, snapshot())
        assertTempEmpty()
        val stateAfterProbeFail = sourceStates.getAll().first { it.sourceId == FIXTURE }
        val probeError = stateAfterProbeFail.lastError
        assertNotNull(probeError)
        assertFalse(probeError!!.contains("SECRET"))
        assertFalse(probeError.contains(INDEX_URL))
        assertFalse(probeError.contains(fingerprint))

        serveIndex(listOf(indexSource("2.0.0", packageBytes("2.0.0", script = GOOD_SCRIPT + "\n// v2"))))
        val goodUpdate = updater.checkRepo(INDEX_URL, manual = true)
        assertTrue(goodUpdate is RepoCheckOutcome.Checked)
        assertEquals(listOf(FIXTURE), (goodUpdate as RepoCheckOutcome.Checked).installedIds)
        assertEquals("2.0.0", store.installed(FIXTURE)?.entity?.version)
        assertEquals("2.0.0", File(sourceDir(), "current.txt").readText())

        val rolled = store.rollback(FIXTURE)
        assertTrue(rolled is ExtensionRollbackResult.RolledBack)
        assertEquals("1.0.0", (rolled as ExtensionRollbackResult.RolledBack).installedPackage.entity.version)
        assertEquals("1.0.0", store.installed(FIXTURE)?.entity?.version)
        assertEquals("1.0.0", File(sourceDir(), "current.txt").readText())
    }

    @Test
    fun killSwitchDisablesRefusesManualReenableAndAutoReenablesWhenDropped() = runBlocking {
        pinAndInstallV1()
        sourceStates.setEnabled(FIXTURE, false)
        assertFalse(sourceStates.getAll().first { it.sourceId == FIXTURE }.enabled)

        serveIndex(listOf(indexSource("1.0.0", packageBytes("1.0.0"))), disabled = listOf(FIXTURE.value))
        val disabledOutcome = updater.checkRepo(INDEX_URL, manual = true)
        assertTrue(disabledOutcome is RepoCheckOutcome.Checked)
        assertEquals(listOf(FIXTURE), (disabledOutcome as RepoCheckOutcome.Checked).disabledIds)
        assertEquals(true, store.installed(FIXTURE)?.entity?.remotelyDisabled)

        sourceStates.setEnabled(FIXTURE, true)
        assertFalse(sourceStates.getAll().first { it.sourceId == FIXTURE }.enabled)

        serveIndex(listOf(indexSource("1.0.0", packageBytes("1.0.0"))), disabled = emptyList())
        val reenabledOutcome = updater.checkRepo(INDEX_URL, manual = true)
        assertTrue(reenabledOutcome is RepoCheckOutcome.Checked)
        assertEquals(false, store.installed(FIXTURE)?.entity?.remotelyDisabled)

        sourceStates.setEnabled(FIXTURE, true)
        assertTrue(sourceStates.getAll().first { it.sourceId == FIXTURE }.enabled)
        assertTempEmpty()
    }

    @Test
    fun automaticCheckThrottlesForSixHoursAndManualBypasses() = runBlocking {
        trustStore.pinKey("key-1", keyPair.public.encoded)
        serveIndex(listOf(indexSource("1.0.0", packageBytes("1.0.0"))))
        nowMs = T0

        val first = updater.checkRepo(INDEX_URL, manual = false)
        assertTrue(first is RepoCheckOutcome.Checked)
        assertEquals(1, transport.fetchCount(INDEX_URL))

        nowMs = T0 + SIX_HOURS - 1L
        val throttled = updater.checkRepo(INDEX_URL, manual = false)
        assertTrue(throttled is RepoCheckOutcome.SkippedThrottled)
        assertEquals(1, transport.fetchCount(INDEX_URL))

        nowMs = T0 + SIX_HOURS
        val atBoundary = updater.checkRepo(INDEX_URL, manual = false)
        assertTrue(atBoundary is RepoCheckOutcome.Checked)
        assertEquals(2, transport.fetchCount(INDEX_URL))

        nowMs = T0 + SIX_HOURS + 1_000L
        val manual = updater.checkRepo(INDEX_URL, manual = true)
        assertTrue(manual is RepoCheckOutcome.Checked)
        assertEquals(3, transport.fetchCount(INDEX_URL))
    }

    @Test
    fun redirectToLoopbackIsRefusedAndTargetNeverFetched() = runBlocking {
        trustStore.pinKey("key-1", keyPair.public.encoded)
        val privateUrl = "https://127.0.0.1/index.json"
        transport.bodies[privateUrl] = envelopeBytes(payloadJson(listOf(indexSource("1.0.0", packageBytes("1.0.0"))), emptyList()))
        transport.redirects[INDEX_URL] = privateUrl

        val outcome = updater.checkRepo(INDEX_URL, manual = true)

        assertTrue(outcome is RepoCheckOutcome.Failed)
        assertEquals("repository check failed", (outcome as RepoCheckOutcome.Failed).message)
        assertEquals(0, transport.fetchCount(privateUrl))
        assertTrue(store.list().isEmpty())
        assertNull(trustStore.lastCheckAt(INDEX_URL))
        assertTempEmpty()
    }

    @Test
    fun checkAllEmptyIsEmptyAndOneBadRepoDoesNotAbortOthers() = runBlocking {
        assertEquals(emptyList<RepoCheckOutcome>(), updater.checkAll(manual = true))

        trustStore.pinKey("key-1", keyPair.public.encoded)
        assertTrue(trustStore.addRepo(INDEX2_URL))
        assertTrue(trustStore.addRepo(INDEX_URL))
        val bytes = packageBytes("1.0.0")
        transport.bodies[FILE_URL] = bytes
        transport.bodies[INDEX_URL] = envelopeBytes(payloadJson(listOf(indexSource("1.0.0", bytes)), emptyList()))
        transport.bodies[INDEX2_URL] = envelopeBytes(
            payloadJson(listOf(indexSource("2.0.0", bytes)), emptyList()),
            tamperSignature = true,
        )

        val outcomes = updater.checkAll(manual = true)

        assertEquals(2, outcomes.size)
        assertTrue(outcomes[0] is RepoCheckOutcome.Failed)
        assertTrue(outcomes[1] is RepoCheckOutcome.Checked)
        assertEquals(listOf(FIXTURE), (outcomes[1] as RepoCheckOutcome.Checked).installedIds)
        assertTempEmpty()
    }

    private suspend fun pinAndInstallV1(): ByteArray {
        trustStore.pinKey("key-1", keyPair.public.encoded)
        val bytes = packageBytes("1.0.0")
        serveIndex(listOf(indexSource("1.0.0", bytes)))
        val outcome = updater.checkRepo(INDEX_URL, manual = true)
        assertTrue(outcome is RepoCheckOutcome.Checked)
        assertEquals(listOf(FIXTURE), (outcome as RepoCheckOutcome.Checked).installedIds)
        return bytes
    }

    private fun sourceDir(): File = File(rootDir, FIXTURE.value)

    private fun snapshot(): Map<String, String> =
        rootDir.walkTopDown().filter { it.isFile }
            .associate { it.relativeTo(rootDir).path to it.readText() }

    private fun assertTempEmpty() {
        val children = tempDir.listFiles().orEmpty()
        assertTrue("temp staging leftovers: " + children.map { it.name }, children.isEmpty())
    }

    private data class IndexSourceSpec(
        val version: String,
        val bytes: ByteArray,
        val declaredSize: Long = bytes.size.toLong(),
        val declaredSha: String = sha256Hex(bytes),
    ) {
        override fun equals(other: Any?): Boolean =
            other is IndexSourceSpec && version == other.version && bytes.contentEquals(other.bytes) &&
                declaredSize == other.declaredSize && declaredSha == other.declaredSha

        override fun hashCode(): Int =
            31 * version.hashCode() + bytes.contentHashCode() + declaredSize.hashCode() + declaredSha.hashCode()
    }

    private fun indexSource(
        version: String,
        bytes: ByteArray,
        declaredSize: Long = bytes.size.toLong(),
        declaredSha: String = sha256Hex(bytes),
    ): IndexSourceSpec = IndexSourceSpec(version, bytes, declaredSize, declaredSha)

    private fun payloadJson(sources: List<IndexSourceSpec>, disabled: List<String>): String {
        val sourcesArray = JsonArray()
        for (spec in sources) {
            transport.bodies[FILE_URL] = spec.bytes
            val file = JsonObject()
            file.addProperty("url", FILE_URL)
            file.addProperty("size", spec.declaredSize)
            file.addProperty("sha256", spec.declaredSha)
            val src = JsonObject()
            src.addProperty("id", FIXTURE.value)
            src.addProperty("version", spec.version)
            src.add("file", file)
            sourcesArray.add(src)
        }
        val disabledArray = JsonArray()
        disabled.forEach { disabledArray.add(it) }
        val root = JsonObject()
        root.addProperty("generatedAt", nowMs)
        root.add("sources", sourcesArray)
        root.add("disabled", disabledArray)
        return root.toString()
    }

    private fun envelopeBytes(payload: String, tamperSignature: Boolean = false): ByteArray {
        val signBytes = if (tamperSignature) {
            payload.replace("\"2.0.0\"", "\"9.9.9\"").toByteArray(Charsets.UTF_8)
        } else {
            payload.toByteArray(Charsets.UTF_8)
        }
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(keyPair.private)
            update(signBytes)
        }.sign()
        val envelope = JsonObject()
        envelope.addProperty("payload", Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8)))
        envelope.addProperty("keyId", "key-1")
        envelope.addProperty("signature", Base64.getEncoder().encodeToString(signature))
        envelope.addProperty("publicKey", Base64.getEncoder().encodeToString(keyPair.public.encoded))
        return envelope.toString().toByteArray(Charsets.UTF_8)
    }

    private fun serveIndex(
        sources: List<IndexSourceSpec>,
        disabled: List<String> = emptyList(),
        tamperSignature: Boolean = false,
    ) {
        transport.bodies[INDEX_URL] = envelopeBytes(payloadJson(sources, disabled), tamperSignature)
    }

    private fun packageBytes(
        version: String,
        script: String = GOOD_SCRIPT,
        apiVersion: Int = 1,
        id: String = FIXTURE.value,
    ): ByteArray {
        val manifestJson = """
            {
              "id": "$id",
              "name": "Example Books",
              "version": "$version",
              "apiVersion": $apiVersion,
              "mediaTypes": ["ebook"],
              "hosts": ["example.com"],
              "capabilities": ["search"],
              "pagination": "page"
            }
        """.trimIndent()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifestJson.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("main.js"))
            zip.write(script.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private class FakeRepoTransport(
        private val policy: RepoUrlPolicy,
    ) : RepoTransport {
        val bodies = mutableMapOf<String, ByteArray>()
        val redirects = mutableMapOf<String, String>()
        private val fetchCounts = mutableMapOf<String, Int>()

        fun fetchCount(url: String): Int = fetchCounts[url] ?: 0

        override suspend fun open(url: String): RepoResponse {
            val redirectTarget = redirects[url]
            if (redirectTarget != null) {
                when (policy.validate(redirectTarget)) {
                    is UrlValidation.Refused -> throw IOException("Repository request refused")
                    is UrlValidation.Valid -> return open(redirectTarget)
                }
            }
            when (policy.validate(url)) {
                is UrlValidation.Refused -> throw IOException("Repository request refused")
                is UrlValidation.Valid -> Unit
            }
            val body = bodies[url] ?: throw IOException("Repository request refused")
            fetchCounts[url] = (fetchCounts[url] ?: 0) + 1
            return object : RepoResponse {
                override val stream: InputStream = ByteArrayInputStream(body)
                override fun close() = Unit
            }
        }
    }

    private companion object {
        const val INDEX_URL = "https://example.com/repo/index.json"
        const val INDEX2_URL = "https://example.com/repo2/index.json"
        const val FILE_URL = "https://example.com/repo/fixture.zip"
        const val GOOD_SCRIPT = "async function search(req) { return []; }"
        const val T0 = 1_700_000_000_000L
        const val SIX_HOURS = 6L * 3600L * 1000L
        val FIXTURE: SourceId = SourceId("com.example.books")
        val PUBLIC_ADDRESS: InetAddress = InetAddress.getByName("93.184.216.34")

        fun generateEcKeyPair(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}
