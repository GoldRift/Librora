package com.goldrift.librora.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private val EINK_MODE_KEY = stringPreferencesKey("eink_mode")
private val APPEARANCE_MODE_KEY = stringPreferencesKey("appearance.mode")
private val DOWNLOAD_CONCURRENCY_KEY = intPreferencesKey("downloads.concurrency")
private val REQUEST_TIMEOUT_KEY = intPreferencesKey("advanced.request_timeout_seconds")
private val RETRY_COUNT_KEY = intPreferencesKey("advanced.retry_count")

class LibroraSettingsTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun defaultsMatchDocumentedValues() = runTest {
        withSettings { settings, _ ->
            assertEquals(2, settings.downloadConcurrency.first())
            assertFalse(settings.downloadWifiOnly.first())
            assertTrue(settings.downloadNotificationsEnabled.first())
            assertNull(settings.downloadFolderUri.first())

            assertEquals(EinkMode.OFF, settings.einkMode.first())
            assertFalse(settings.einkEnabled.first())
            assertFalse(settings.einkAlwaysOn.first())
            assertTrue(settings.einkGrayscaleCovers.first())

            assertEquals(AppearanceMode.SYSTEM, settings.appearanceMode.first())
            assertTrue(settings.dynamicColor.first())
            assertNull(settings.accentColor.first())

            assertTrue(settings.automaticUpdateCheck.first())

            assertNull(settings.abbBaseUrl.first())
            assertEquals(emptyList<String>(), settings.mirrorOrder.first())

            assertFalse(settings.backupIncludeFiles.first())

            assertEquals(30, settings.requestTimeoutSeconds.first())
            assertEquals(3, settings.retryCount.first())

            assertFalse(settings.legalNoticeAccepted.first())
        }
    }

    @Test
    fun downloadSettingsRoundTrip() = runTest {
        withSettings { settings, _ ->
            settings.setDownloadConcurrency(3)
            settings.setDownloadWifiOnly(true)
            settings.setDownloadNotificationsEnabled(false)
            settings.setDownloadFolderUri("content://com.android.externalstorage.documents/tree/books")

            assertEquals(3, settings.downloadConcurrency.first())
            assertTrue(settings.downloadWifiOnly.first())
            assertFalse(settings.downloadNotificationsEnabled.first())
            assertEquals(
                "content://com.android.externalstorage.documents/tree/books",
                settings.downloadFolderUri.first(),
            )

            settings.setDownloadFolderUri(null)
            assertNull(settings.downloadFolderUri.first())
        }
    }

    @Test
    fun einkSettingsRoundTrip() = runTest {
        withSettings { settings, _ ->
            settings.setEinkMode(EinkMode.AUTO)
            assertEquals(EinkMode.AUTO, settings.einkMode.first())
            assertFalse(settings.einkEnabled.first())

            settings.setEinkMode(EinkMode.ON)
            assertEquals(EinkMode.ON, settings.einkMode.first())
            assertTrue(settings.einkEnabled.first())

            settings.setEinkEnabled(false)
            assertEquals(EinkMode.OFF, settings.einkMode.first())
            assertFalse(settings.einkEnabled.first())

            settings.setEinkEnabled(true)
            assertEquals(EinkMode.ON, settings.einkMode.first())
            assertTrue(settings.einkEnabled.first())

            settings.setEinkAlwaysOn(true)
            settings.setEinkGrayscaleCovers(false)
            assertTrue(settings.einkAlwaysOn.first())
            assertFalse(settings.einkGrayscaleCovers.first())
        }
    }

    @Test
    fun legacyEinkModeValuesStillRead() = runTest {
        withSettings { settings, dataStore ->
            dataStore.edit { it[EINK_MODE_KEY] = "on" }
            assertEquals(EinkMode.ON, settings.einkMode.first())
            assertTrue(settings.einkEnabled.first())

            dataStore.edit { it[EINK_MODE_KEY] = "off" }
            assertEquals(EinkMode.OFF, settings.einkMode.first())
            assertFalse(settings.einkEnabled.first())

            dataStore.edit { it[EINK_MODE_KEY] = "auto" }
            assertEquals(EinkMode.AUTO, settings.einkMode.first())
            assertFalse(settings.einkEnabled.first())

            dataStore.edit { it[EINK_MODE_KEY] = "sepia" }
            assertEquals(EinkMode.OFF, settings.einkMode.first())
            assertFalse(settings.einkEnabled.first())

            dataStore.edit { it.remove(EINK_MODE_KEY) }
            assertEquals(EinkMode.OFF, settings.einkMode.first())
            assertFalse(settings.einkEnabled.first())
        }
    }

    @Test
    fun appearanceSettingsRoundTrip() = runTest {
        withSettings { settings, _ ->
            settings.setAppearanceMode(AppearanceMode.DARK)
            settings.setDynamicColor(false)
            settings.setAccentColor("#FF00AA")

            assertEquals(AppearanceMode.DARK, settings.appearanceMode.first())
            assertFalse(settings.dynamicColor.first())
            assertEquals("#FF00AA", settings.accentColor.first())

            settings.setAppearanceMode(AppearanceMode.LIGHT)
            settings.setAccentColor(null)
            assertEquals(AppearanceMode.LIGHT, settings.appearanceMode.first())
            assertNull(settings.accentColor.first())
        }
    }

    @Test
    fun updateAndBackupSettingsRoundTrip() = runTest {
        withSettings { settings, _ ->
            settings.setAutomaticUpdateCheck(false)
            settings.setBackupIncludeFiles(true)

            assertFalse(settings.automaticUpdateCheck.first())
            assertTrue(settings.backupIncludeFiles.first())
        }
    }

    @Test
    fun sourceSettingsRoundTrip() = runTest {
        withSettings { settings, _ ->
            settings.setAbbBaseUrl("https://abb.example.test")
            settings.setMirrorOrder(
                listOf(
                    "https://mirror-one.example.test",
                    "https://mirror-two.example.test",
                    "https://mirror-three.example.test",
                ),
            )

            assertEquals("https://abb.example.test", settings.abbBaseUrl.first())
            assertEquals(
                listOf(
                    "https://mirror-one.example.test",
                    "https://mirror-two.example.test",
                    "https://mirror-three.example.test",
                ),
                settings.mirrorOrder.first(),
            )

            settings.setAbbBaseUrl(null)
            settings.setMirrorOrder(emptyList())

            assertNull(settings.abbBaseUrl.first())
            assertEquals(emptyList<String>(), settings.mirrorOrder.first())
        }
    }

    @Test
    fun advancedSettingsClampOutOfRangeValues() = runTest {
        withSettings { settings, _ ->
            settings.setDownloadConcurrency(0)
            assertEquals(1, settings.downloadConcurrency.first())
            settings.setDownloadConcurrency(99)
            assertEquals(3, settings.downloadConcurrency.first())

            settings.setRequestTimeoutSeconds(1)
            assertEquals(5, settings.requestTimeoutSeconds.first())
            settings.setRequestTimeoutSeconds(999)
            assertEquals(120, settings.requestTimeoutSeconds.first())

            settings.setRetryCount(-1)
            assertEquals(0, settings.retryCount.first())
            settings.setRetryCount(99)
            assertEquals(5, settings.retryCount.first())
        }
    }

    @Test
    fun storedOutOfRangeAndCorruptValuesFallBackWithoutThrowing() = runTest {
        withSettings { settings, dataStore ->
            dataStore.edit {
                it[DOWNLOAD_CONCURRENCY_KEY] = 42
                it[REQUEST_TIMEOUT_KEY] = 2
                it[RETRY_COUNT_KEY] = 12
            }

            assertEquals(3, settings.downloadConcurrency.first())
            assertEquals(5, settings.requestTimeoutSeconds.first())
            assertEquals(5, settings.retryCount.first())

            dataStore.edit {
                it[APPEARANCE_MODE_KEY] = "ultraviolet"
                it[stringPreferencesKey("advanced.request_timeout_seconds")] = "soon"
            }

            assertEquals(AppearanceMode.SYSTEM, settings.appearanceMode.first())
            assertEquals(30, settings.requestTimeoutSeconds.first())
        }
    }

    @Test
    fun legalNoticeAcceptanceSurvivesAndDefaultsToFalse() = runTest {
        withSettings { settings, _ ->
            assertFalse(settings.legalNoticeAccepted.first())
            settings.acceptLegalNotice()
            assertTrue(settings.legalNoticeAccepted.first())
        }
    }

    @Test
    fun savedSettingsSurviveANewRepositoryInstance() = runTest {
        val file = File(temporaryFolder.root, "settings.preferences_pb")
        val firstScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val first = LibroraSettings(
            PreferenceDataStoreFactory.create(scope = firstScope, produceFile = { file }),
        )
        first.setDownloadConcurrency(3)
        first.setEinkMode(EinkMode.ON)
        first.setAppearanceMode(AppearanceMode.LIGHT)
        first.setMirrorOrder(listOf("https://mirror-one.example.test", "https://mirror-two.example.test"))
        first.acceptLegalNotice()
        firstScope.cancel()
        firstScope.coroutineContext.job.join()

        val secondScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val second = LibroraSettings(
                PreferenceDataStoreFactory.create(scope = secondScope, produceFile = { file }),
            )
            assertEquals(3, second.downloadConcurrency.first())
            assertEquals(EinkMode.ON, second.einkMode.first())
            assertTrue(second.einkEnabled.first())
            assertEquals(AppearanceMode.LIGHT, second.appearanceMode.first())
            assertEquals(
                listOf("https://mirror-one.example.test", "https://mirror-two.example.test"),
                second.mirrorOrder.first(),
            )
            assertTrue(second.legalNoticeAccepted.first())
        } finally {
            secondScope.cancel()
        }
    }

    private suspend fun withSettings(block: suspend (LibroraSettings, DataStore<Preferences>) -> Unit) {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temporaryFolder.root, "settings.preferences_pb") },
            )
            block(LibroraSettings(dataStore), dataStore)
        } finally {
            scope.cancel()
            scope.coroutineContext.job.join()
        }
    }
}
