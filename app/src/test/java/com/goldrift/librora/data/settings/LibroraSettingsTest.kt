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
private val BACKUP_MODE_KEY = stringPreferencesKey("backup.mode")

class LibroraSettingsTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun defaultsMatchDocumentedValues() = runTest {
        withSettings { settings, _ ->
            assertEquals(2, settings.downloadConcurrency.first())
            assertFalse(settings.downloadWifiOnly.first())
            assertNull(settings.downloadFolderUri.first())

            assertEquals(EinkMode.OFF, settings.einkMode.first())
            assertFalse(settings.einkEnabled.first())
            assertTrue(settings.einkGrayscaleCovers.first())

            assertEquals(AppearanceMode.SYSTEM, settings.appearanceMode.first())
            assertTrue(settings.dynamicColor.first())

            assertTrue(settings.automaticUpdateCheck.first())

            assertEquals(BackupMode.METADATA_ONLY, settings.backupMode.first())


            assertFalse(settings.legalNoticeAccepted.first())
        }
    }

    @Test
    fun downloadSettingsRoundTrip() = runTest {
        withSettings { settings, _ ->
            settings.setDownloadConcurrency(3)
            settings.setDownloadWifiOnly(true)
            settings.setDownloadFolderUri("content://com.android.externalstorage.documents/tree/books")

            assertEquals(3, settings.downloadConcurrency.first())
            assertTrue(settings.downloadWifiOnly.first())
            assertEquals(
                "content://com.android.externalstorage.documents/tree/books",
                settings.downloadFolderUri.first(),
            )

            settings.setDownloadFolderUri(null)
            assertNull(settings.downloadFolderUri.first())
        }
    }

    @Test
    fun stringSettingsRedactSecrets() = runTest {
        withSettings { settings, _ ->
            settings.setDownloadFolderUri(
                "content://com.android.externalstorage.documents/tree/books?token=SECRET1",
            )
            settings.setPendingUpdateManifestJson("""{"notes":"Bearer SECRETB"}""")

            assertEquals(
                "content://com.android.externalstorage.documents/tree/books?token=[redacted]",
                settings.downloadFolderUri.first(),
            )
            assertEquals("""{"notes":"Bearer [redacted]"}""", settings.pendingUpdateManifestJson.first())
            assertEquals(
                "content://com.android.externalstorage.documents/tree/books?token=[redacted]",
                settings.snapshot.first().downloadFolderUri,
            )
        }
    }

    @Test
    fun einkSettingsRoundTrip() = runTest {
        withSettings { settings, _ ->
            settings.setEinkMode(EinkMode.ON)
            assertEquals(EinkMode.ON, settings.einkMode.first())
            assertTrue(settings.einkEnabled.first())

            settings.setEinkEnabled(false)
            assertEquals(EinkMode.OFF, settings.einkMode.first())
            assertFalse(settings.einkEnabled.first())

            settings.setEinkEnabled(true)
            assertEquals(EinkMode.ON, settings.einkMode.first())
            assertTrue(settings.einkEnabled.first())

            settings.setEinkGrayscaleCovers(false)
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
            assertEquals(EinkMode.OFF, settings.einkMode.first())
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

            assertEquals(AppearanceMode.DARK, settings.appearanceMode.first())
            assertFalse(settings.dynamicColor.first())

            settings.setAppearanceMode(AppearanceMode.LIGHT)
            assertEquals(AppearanceMode.LIGHT, settings.appearanceMode.first())
        }
    }

    @Test
    fun updateSettingsRoundTrip() = runTest {
        withSettings { settings, _ ->
            settings.setAutomaticUpdateCheck(false)

            assertFalse(settings.automaticUpdateCheck.first())
        }
    }

    @Test
    fun pendingUpdateSettingsRoundTrip() = runTest {
        withSettings { settings, _ ->
            assertNull(settings.pendingUpdateManifestJson.first())
            assertNull(settings.lastUpdateCheckAtMillis.first())
            assertNull(settings.updateSeenVersionCode.first())
            assertNull(settings.snapshot.first().pendingUpdateManifestJson)
            assertNull(settings.snapshot.first().lastUpdateCheckAtMillis)
            assertNull(settings.snapshot.first().updateSeenVersionCode)

            settings.setPendingUpdateManifestJson("{\"versionCode\":10203}")
            settings.setLastUpdateCheckAtMillis(1760000000000L)
            settings.setUpdateSeenVersionCode(10203)

            assertEquals("{\"versionCode\":10203}", settings.pendingUpdateManifestJson.first())
            assertEquals(1760000000000L, settings.lastUpdateCheckAtMillis.first())
            assertEquals(10203, settings.updateSeenVersionCode.first())
            assertEquals("{\"versionCode\":10203}", settings.snapshot.first().pendingUpdateManifestJson)
            assertEquals(1760000000000L, settings.snapshot.first().lastUpdateCheckAtMillis)
            assertEquals(10203, settings.snapshot.first().updateSeenVersionCode)

            settings.setPendingUpdateManifestJson(null)
            settings.setLastUpdateCheckAtMillis(null)
            settings.setUpdateSeenVersionCode(null)

            assertNull(settings.pendingUpdateManifestJson.first())
            assertNull(settings.lastUpdateCheckAtMillis.first())
            assertNull(settings.updateSeenVersionCode.first())
            assertNull(settings.snapshot.first().pendingUpdateManifestJson)
            assertNull(settings.snapshot.first().lastUpdateCheckAtMillis)
            assertNull(settings.snapshot.first().updateSeenVersionCode)
        }
    }

    @Test
    fun backupModeSettingsRoundTrip() = runTest {
        withSettings { settings, _ ->
            for (mode in BackupMode.entries) {
                settings.setBackupMode(mode)
                assertEquals(mode, settings.backupMode.first())
            }
        }
    }

    @Test
    fun unknownBackupModeFallsBackToMetadataOnly() = runTest {
        withSettings { settings, dataStore ->
            dataStore.edit { it[BACKUP_MODE_KEY] = "everything" }
            assertEquals(BackupMode.METADATA_ONLY, settings.backupMode.first())
        }
    }

    @Test
    fun downloadConcurrencyClampsOutOfRangeValues() = runTest {
        withSettings { settings, _ ->
            settings.setDownloadConcurrency(0)
            assertEquals(1, settings.downloadConcurrency.first())
            settings.setDownloadConcurrency(99)
            assertEquals(3, settings.downloadConcurrency.first())

        }
    }

    @Test
    fun storedOutOfRangeAndCorruptValuesFallBackWithoutThrowing() = runTest {
        withSettings { settings, dataStore ->
            dataStore.edit {
                it[DOWNLOAD_CONCURRENCY_KEY] = 42
            }

            assertEquals(3, settings.downloadConcurrency.first())

            dataStore.edit {
                it[APPEARANCE_MODE_KEY] = "ultraviolet"
                it[stringPreferencesKey("downloads.concurrency")] = "soon"
            }

            assertEquals(AppearanceMode.SYSTEM, settings.appearanceMode.first())
            assertEquals(2, settings.downloadConcurrency.first())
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
