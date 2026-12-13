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
import org.junit.Assert.assertNull
import org.junit.Test

class InstallStatusTest {

    @Test
    fun pendingUserActionMapsFromLiteralMinusOne() {
        assertEquals(InstallStatusOutcome.PendingUserAction, mapInstallStatus(-1, null))
    }

    @Test
    fun successMapsFromLiteralZero() {
        assertEquals(InstallStatusOutcome.Success, mapInstallStatus(0, null))
    }

    @Test
    fun failureMapsFromLiteralOneWithRedactedMessage() {
        assertEquals(
            InstallStatusOutcome.Failure("Install failed https://x.example/app.apk?token=[redacted]"),
            mapInstallStatus(1, "Install failed https://x.example/app.apk?token=SECRET"),
        )
    }

    @Test
    fun incompatibleMapsFromLiteralSevenWithGenericMessage() {
        assertEquals(
            InstallStatusOutcome.Failure("Installation failed"),
            mapInstallStatus(7, null),
        )
    }

    @Test
    fun unknownStatusIsGenericFailureWithoutRawMessage() {
        assertEquals(
            InstallStatusOutcome.Failure("Installation failed"),
            mapInstallStatus(999, "weird https://x.example/app.apk?token=SECRET"),
        )
    }

    @Test
    fun successApplicationClearsPendingAndSetsSeenVersionCode() = runTest {
        val settings = LibroraSettings(FakePreferencesDataStore())
        val manifest = UpdateManifest(
            version = "1.2.4",
            versionCode = 10204,
            notes = "Bug fixes",
            apkUrl = "https://github.com/GoldRift/Librora/releases/download/v1.2.4/librora.apk",
            apkSize = 12345678L,
            apkSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        )
        settings.setPendingUpdateManifestJson(UpdateManifestParser.toJson(manifest))

        applyInstallStatusOutcome(InstallStatusOutcome.Success, settings)

        assertNull(settings.pendingUpdateManifestJson.first())
        assertEquals(10204, settings.updateSeenVersionCode.first())
    }

    @Test
    fun failureApplicationLeavesPendingIntact() = runTest {
        val settings = LibroraSettings(FakePreferencesDataStore())
        val seed = seedJson()
        settings.setPendingUpdateManifestJson(seed)

        applyInstallStatusOutcome(InstallStatusOutcome.Failure("Installation failed"), settings)

        assertEquals(seed, settings.pendingUpdateManifestJson.first())
        assertNull(settings.updateSeenVersionCode.first())
    }

    @Test
    fun pendingApplicationLeavesPendingIntact() = runTest {
        val settings = LibroraSettings(FakePreferencesDataStore())
        val seed = seedJson()
        settings.setPendingUpdateManifestJson(seed)

        applyInstallStatusOutcome(InstallStatusOutcome.PendingUserAction, settings)

        assertEquals(seed, settings.pendingUpdateManifestJson.first())
        assertNull(settings.updateSeenVersionCode.first())
    }

    private fun seedJson(): String = UpdateManifestParser.toJson(
        UpdateManifest(
            version = "1.2.4",
            versionCode = 10204,
            notes = "Bug fixes",
            apkUrl = "https://github.com/GoldRift/Librora/releases/download/v1.2.4/librora.apk",
            apkSize = 12345678L,
            apkSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        ),
    )

    private class FakePreferencesDataStore : DataStore<Preferences> {
        private val flow = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = flow
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val updated = transform(flow.value)
            flow.value = updated
            return updated
        }
    }
}
