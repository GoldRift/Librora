package com.goldrift.librora.core.updater

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.goldrift.librora.data.settings.LibroraSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class UpdateCheckerTest {

    @Test
    fun newerManifestPersistsPendingBadgesAndRecordsTime() = runTest {
        val f = Fixture()
        f.transport.bytes = manifestJson("1.2.4", 10204, "v1.2.4").toByteArray(Charsets.UTF_8)

        val result = f.checker.check(manual = false)

        val available = result as UpdateCheckResult.UpdateAvailable
        assertEquals("1.2.4", available.manifest.version)
        assertEquals(10204, available.manifest.versionCode)
        assertEquals("Bug fixes", available.manifest.notes)
        assertEquals(
            "https://github.com/GoldRift/Librora/releases/download/v1.2.4/librora.apk",
            available.manifest.apkUrl,
        )
        assertEquals(12345678L, available.manifest.apkSize)
        assertEquals(SHA256, available.manifest.apkSha256)
        assertEquals(
            "https://github.com/GoldRift/Librora/releases/latest/download/latest.json",
            f.transport.lastUrl,
        )
        assertEquals(1, f.transport.fetchCount)
        assertEquals(
            UpdateManifest(
                version = "1.2.4",
                versionCode = 10204,
                notes = "Bug fixes",
                apkUrl = "https://github.com/GoldRift/Librora/releases/download/v1.2.4/librora.apk",
                apkSize = 12345678L,
                apkSha256 = SHA256,
            ),
            UpdateManifestParser.parse(f.settings.pendingUpdateManifestJson.first()!!),
        )
        assertTrue(f.checker.updateAvailable.first())
        assertEquals(NOW, f.settings.lastUpdateCheckAtMillis.first())
    }

    @Test
    fun equalManifestClearsPending() = runTest {
        val f = Fixture()
        f.settings.setPendingUpdateManifestJson(manifestJson("1.2.4", 10204, "v1.2.4"))
        f.transport.bytes = manifestJson("1.2.3", 10203, "v1.2.3").toByteArray(Charsets.UTF_8)

        val result = f.checker.check(manual = false)

        assertEquals(UpdateCheckResult.UpToDate, result)
        assertNull(f.settings.pendingUpdateManifestJson.first())
        assertFalse(f.checker.updateAvailable.first())
        assertEquals(NOW, f.settings.lastUpdateCheckAtMillis.first())
    }

    @Test
    fun olderManifestClearsPending() = runTest {
        val f = Fixture()
        f.settings.setPendingUpdateManifestJson(manifestJson("1.2.4", 10204, "v1.2.4"))
        f.transport.bytes = manifestJson("1.2.2", 10202, "v1.2.2").toByteArray(Charsets.UTF_8)

        val result = f.checker.check(manual = false)

        assertEquals(UpdateCheckResult.UpToDate, result)
        assertNull(f.settings.pendingUpdateManifestJson.first())
        assertFalse(f.checker.updateAvailable.first())
    }

    @Test
    fun automaticInside24HoursUsesPersistedWithoutFetching() = runTest {
        val f = Fixture()
        f.transport.bytes = manifestJson("1.2.4", 10204, "v1.2.4").toByteArray(Charsets.UTF_8)
        f.checker.check(manual = false)
        f.clock.nowMillis = NOW + 3600000L

        val result = f.checker.check(manual = false)

        assertEquals(1, f.transport.fetchCount)
        val available = result as UpdateCheckResult.UpdateAvailable
        assertEquals(10204, available.manifest.versionCode)
        assertEquals(NOW, f.settings.lastUpdateCheckAtMillis.first())
    }

    @Test
    fun automaticAtExactly24HoursFetchesAgain() = runTest {
        val f = Fixture()
        f.transport.bytes = manifestJson("1.2.4", 10204, "v1.2.4").toByteArray(Charsets.UTF_8)
        f.checker.check(manual = false)
        f.clock.nowMillis = NOW + 86400000L

        val result = f.checker.check(manual = false)

        assertEquals(2, f.transport.fetchCount)
        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        assertEquals(NOW + 86400000L, f.settings.lastUpdateCheckAtMillis.first())
    }

    @Test
    fun manualInsideWindowFetches() = runTest {
        val f = Fixture()
        f.transport.bytes = manifestJson("1.2.4", 10204, "v1.2.4").toByteArray(Charsets.UTF_8)
        f.checker.check(manual = false)
        f.clock.nowMillis = NOW + 3600000L

        f.checker.check(manual = true)

        assertEquals(2, f.transport.fetchCount)
        assertEquals(NOW + 3600000L, f.settings.lastUpdateCheckAtMillis.first())
    }

    @Test
    fun automaticFailureKeepsOldPending() = runTest {
        val f = Fixture()
        val seed = manifestJson("1.2.4", 10204, "v1.2.4")
        f.settings.setPendingUpdateManifestJson(seed)
        f.transport.failure = IOException("boom https://x.example/?token=SECRET")

        val result = f.checker.check(manual = false)

        val available = result as UpdateCheckResult.UpdateAvailable
        assertEquals(10204, available.manifest.versionCode)
        assertEquals(seed, f.settings.pendingUpdateManifestJson.first())
        assertEquals(NOW, f.settings.lastUpdateCheckAtMillis.first())
    }

    @Test
    fun manualFailureSurfacesRedactedMessage() = runTest {
        val f = Fixture()
        f.transport.failure = IOException("boom https://x.example/?token=SECRET")

        val result = f.checker.check(manual = true)

        assertEquals(UpdateCheckResult.Failed("boom https://x.example/?token=[redacted]"), result)
        assertEquals(NOW, f.settings.lastUpdateCheckAtMillis.first())
    }

    @Test
    fun malformedFetchedJsonManualFails() = runTest {
        val f = Fixture()
        f.transport.bytes = "{\"nope\":true}".toByteArray(Charsets.UTF_8)

        val result = f.checker.check(manual = true)

        assertEquals(UpdateCheckResult.Failed("Malformed update manifest"), result)
        assertEquals(NOW, f.settings.lastUpdateCheckAtMillis.first())
    }

    @Test
    fun malformedFetchedJsonAutomaticKeepsPending() = runTest {
        val f = Fixture()
        val seed = manifestJson("1.2.4", 10204, "v1.2.4")
        f.settings.setPendingUpdateManifestJson(seed)
        f.transport.bytes = "{\"nope\":true}".toByteArray(Charsets.UTF_8)

        val result = f.checker.check(manual = false)

        val available = result as UpdateCheckResult.UpdateAvailable
        assertEquals(10204, available.manifest.versionCode)
        assertEquals(seed, f.settings.pendingUpdateManifestJson.first())
        assertEquals(NOW, f.settings.lastUpdateCheckAtMillis.first())
    }

    @Test
    fun unsupportedBuildDoesNothing() = runTest {
        val f = Fixture()
        f.provider.installed = InstalledVersion("1.2.3", 10203, canSelfUpdate = false)
        f.transport.bytes = manifestJson("1.2.4", 10204, "v1.2.4").toByteArray(Charsets.UTF_8)

        val result = f.checker.check(manual = true)

        assertEquals(UpdateCheckResult.Unsupported, result)
        assertEquals(0, f.transport.fetchCount)
        assertNull(f.settings.lastUpdateCheckAtMillis.first())
        assertNull(f.settings.pendingUpdateManifestJson.first())
    }

    @Test
    fun badgeSeenVersionSuppressesBadge() = runTest {
        val f = Fixture()
        f.settings.setPendingUpdateManifestJson(manifestJson("1.2.4", 10204, "v1.2.4"))

        f.settings.setUpdateSeenVersionCode(10204)
        assertFalse(f.checker.updateAvailable.first())

        f.settings.setUpdateSeenVersionCode(10203)
        assertTrue(f.checker.updateAvailable.first())

        f.settings.setUpdateSeenVersionCode(null)
        assertTrue(f.checker.updateAvailable.first())
    }

    @Test
    fun fetchedManifestSecretsAreRedactedInTheStoredPendingJson() = runTest {
        val f = Fixture()
        val json = """{"version":"1.2.4","versionCode":10204,"notes":"Bearer SECRETB c_token=SECRETC","apk":{"url":"https://github.com/GoldRift/Librora/releases/download/v1.2.4/librora.apk?token=SECRET1","size":12345678,"sha256":"$SHA256"}}"""
        f.transport.bytes = json.toByteArray(Charsets.UTF_8)

        val result = f.checker.check(manual = true)

        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        val parsed = UpdateManifestParser.parse(f.settings.pendingUpdateManifestJson.first()!!)!!
        assertEquals("Bearer [redacted] c_token=[redacted]", parsed.notes)
        assertEquals(
            "https://github.com/GoldRift/Librora/releases/download/v1.2.4/librora.apk?token=[redacted]",
            parsed.apkUrl,
        )
    }

    private fun manifestJson(version: String, versionCode: Int, tag: String): String =
        """{"version":"$version","versionCode":$versionCode,"notes":"Bug fixes","apk":{"url":"https://github.com/GoldRift/Librora/releases/download/$tag/librora.apk","size":12345678,"sha256":"$SHA256"}}"""

    private class FakeTransport : UpdaterTransport {
        var bytes: ByteArray = ByteArray(0)
        var failure: Throwable? = null
        var fetchCount = 0
        var lastUrl: String? = null

        override suspend fun fetch(url: String): UpdaterFetch {
            fetchCount++
            lastUrl = url
            failure?.let { throw it }
            return UpdaterFetch(bytes, bytes.size.toLong())
        }
    }

    private class FakeInstalledVersionProvider(
        var installed: InstalledVersion = InstalledVersion("1.2.3", 10203, canSelfUpdate = true),
    ) : InstalledVersionProvider {
        override fun get(): InstalledVersion = installed
    }

    private class FakeClock(var nowMillis: Long) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(nowMillis)
    }

    private class FakePreferencesDataStore : DataStore<Preferences> {
        private val flow = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = flow
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val updated = transform(flow.value)
            flow.value = updated
            return updated
        }
    }

    private inner class Fixture {
        val settings = LibroraSettings(FakePreferencesDataStore())
        val transport = FakeTransport()
        val provider = FakeInstalledVersionProvider()
        val clock = FakeClock(NOW)
        val checker = UpdateChecker(settings, transport, provider, clock)
    }

    private companion object {
        const val NOW = 1760000000000L
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
