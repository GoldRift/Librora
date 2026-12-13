package com.goldrift.librora.data.extensions

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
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

private val LEGACY_ABB_BASE_URL_KEY = stringPreferencesKey("sources.abb_base_url")

private fun abbManifest() = ExtensionManifest(
    id = SourceId.ABB,
    name = "AudiobookBay",
    version = SemVer(1, 0, 0),
    apiVersion = 1,
    mediaTypes = listOf(MediaType.AUDIOBOOK),
    hosts = listOf("audiobookbay.lu", "www.audiobookbay.lu"),
    capabilities = setOf(ExtensionCapability.SEARCH),
    pagination = ExtensionPagination.PAGE,
    filters = emptySet(),
    settings = listOf(
        ExtensionSettingField.Url(
            key = "baseUrl",
            label = "Base URL",
            default = "https://audiobookbay.lu",
            allowedHosts = listOf("audiobookbay.lu", "www.audiobookbay.lu"),
        ),
        ExtensionSettingField.Text(key = "apiKey", label = "API key", default = ""),
        ExtensionSettingField.Select(
            key = "sort",
            label = "Sort",
            default = "newest",
            options = listOf("newest", "title"),
        ),
        ExtensionSettingField.Bool(key = "enabled", label = "Enabled", default = true),
        ExtensionSettingField.Number(key = "pageSize", label = "Page size", default = 25.0),
    ),
)

private fun otherManifest() = ExtensionManifest(
    id = SourceId("com.example.books"),
    name = "Example Books",
    version = SemVer(2, 1, 0),
    apiVersion = 1,
    mediaTypes = listOf(MediaType.EBOOK),
    hosts = listOf("books.example"),
    capabilities = setOf(ExtensionCapability.SEARCH),
    pagination = ExtensionPagination.NONE,
    filters = emptySet(),
    settings = listOf(
        ExtensionSettingField.Url(
            key = "baseUrl",
            label = "Base URL",
            default = "https://books.example",
            allowedHosts = listOf("books.example"),
        ),
    ),
)

class ExtensionSettingsRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun validUrlRoundTripsUnderAbbOnly() = runTest {
        withRepo { repo, _ ->
            val result = repo.setValues(
                SourceId.ABB,
                abbManifest(),
                mapOf("baseUrl" to "https://www.audiobookbay.lu"),
            )
            assertTrue(result is ExtensionSettingsWriteResult.Written)
            assertEquals("https://www.audiobookbay.lu", repo.values(SourceId.ABB, abbManifest())["baseUrl"])
            assertEquals("https://www.audiobookbay.lu", repo.getValue(SourceId.ABB, abbManifest(), "baseUrl"))
            assertEquals("https://books.example", repo.values(SourceId("com.example.books"), otherManifest())["baseUrl"])
        }
    }

    @Test
    fun defaultsAndUnknownKeyRead() = runTest {
        withRepo { repo, dataStore ->
            val values = repo.values(SourceId.ABB, abbManifest())
            assertEquals("https://audiobookbay.lu", values["baseUrl"])
            assertEquals("", values["apiKey"])
            assertEquals("newest", values["sort"])
            assertEquals(true, values["enabled"])
            assertEquals(25.0, values["pageSize"])
            assertNull(repo.getValue(SourceId.ABB, abbManifest(), "nope"))
            dataStore.edit {
                it[stringPreferencesKey("extension_settings.ABB.unknown")] = "x"
                it[stringPreferencesKey("extension_settings.ABB.baseUrl")] = "https://www.audiobookbay.lu"
            }
            val after = repo.values(SourceId.ABB, abbManifest())
            assertFalse(after.containsKey("unknown"))
            assertEquals("https://www.audiobookbay.lu", after["baseUrl"])
        }
    }

    @Test
    fun httpUrlRefusedAndNothingWritten() = runTest {
        withRepo { repo, dataStore ->
            val before = dataStore.data.first().asMap()
            val result = repo.setValues(SourceId.ABB, abbManifest(), mapOf("baseUrl" to "http://audiobookbay.lu"))
            assertTrue(result is ExtensionSettingsWriteResult.Refused)
            assertEquals(before, dataStore.data.first().asMap())
            assertEquals("https://audiobookbay.lu", repo.values(SourceId.ABB, abbManifest())["baseUrl"])
        }
    }

    @Test
    fun foreignUserinfoAndNonStandardPortUrlsRefused() = runTest {
        withRepo { repo, dataStore ->
            for (bad in listOf("https://evil.example", "https://user@audiobookbay.lu", "https://audiobookbay.lu:8443")) {
                val before = dataStore.data.first().asMap()
                val result = repo.setValues(SourceId.ABB, abbManifest(), mapOf("baseUrl" to bad))
                assertTrue("expected refusal for $bad, got $result", result is ExtensionSettingsWriteResult.Refused)
                assertEquals(before, dataStore.data.first().asMap())
            }
        }
    }

    @Test
    fun unknownKeyWriteRefusedAndNothingWritten() = runTest {
        withRepo { repo, dataStore ->
            val before = dataStore.data.first().asMap()
            val result = repo.setValues(
                SourceId.ABB,
                abbManifest(),
                mapOf("baseUrl" to "https://www.audiobookbay.lu", "nope" to "x"),
            )
            assertTrue(result is ExtensionSettingsWriteResult.Refused)
            assertEquals(before, dataStore.data.first().asMap())
            assertEquals("https://audiobookbay.lu", repo.values(SourceId.ABB, abbManifest())["baseUrl"])
        }
    }

    @Test
    fun invalidStoredValuesFallBackToDefaults() = runTest {
        withRepo { repo, dataStore ->
            dataStore.edit {
                it[stringPreferencesKey("extension_settings.ABB.baseUrl")] = "https://evil.example"
                it[stringPreferencesKey("extension_settings.ABB.sort")] = "bogus"
                it[stringPreferencesKey("extension_settings.ABB.enabled")] = "yes"
                it[stringPreferencesKey("extension_settings.ABB.pageSize")] = "big"
            }
            val values = repo.values(SourceId.ABB, abbManifest())
            assertEquals("https://audiobookbay.lu", values["baseUrl"])
            assertEquals("newest", values["sort"])
            assertEquals(true, values["enabled"])
            assertEquals(25.0, values["pageSize"])
        }
    }

    @Test
    fun numberBoolSelectRoundTripAndWrongTypesRefused() = runTest {
        withRepo { repo, dataStore ->
            val written = repo.setValues(
                SourceId.ABB,
                abbManifest(),
                mapOf("sort" to "title", "enabled" to false, "pageSize" to 10, "apiKey" to "secret"),
            )
            assertTrue(written is ExtensionSettingsWriteResult.Written)
            val applied = (written as ExtensionSettingsWriteResult.Written).values
            assertEquals(10.0, applied["pageSize"])
            val values = repo.values(SourceId.ABB, abbManifest())
            assertEquals("title", values["sort"])
            assertEquals(false, values["enabled"])
            assertEquals(10.0, values["pageSize"])
            assertEquals("secret", values["apiKey"])
            for (badWrite in listOf<Map<String, Any?>>(
                mapOf("enabled" to "yes"),
                mapOf("pageSize" to Double.NaN),
                mapOf("pageSize" to "10"),
                mapOf("sort" to "bogus"),
                mapOf("sort" to 3),
                mapOf("apiKey" to null),
                mapOf("apiKey" to 42),
            )) {
                val before = dataStore.data.first().asMap()
                val result = repo.setValues(SourceId.ABB, abbManifest(), badWrite)
                assertTrue("expected refusal for $badWrite, got $result", result is ExtensionSettingsWriteResult.Refused)
                assertEquals(before, dataStore.data.first().asMap())
            }
        }
    }

    @Test
    fun legacyMigrationCopiesValidValueAndClearsKey() = runTest {
        withRepo { repo, dataStore ->
            dataStore.edit { it[LEGACY_ABB_BASE_URL_KEY] = "https://www.audiobookbay.lu" }
            repo.migrateLegacyAbbBaseUrl(abbManifest())
            assertEquals("https://www.audiobookbay.lu", repo.values(SourceId.ABB, abbManifest())["baseUrl"])
            assertTrue(dataStore.data.first().asMap().keys.none { it.name == "sources.abb_base_url" })
            repo.setValues(SourceId.ABB, abbManifest(), mapOf("baseUrl" to "https://audiobookbay.lu"))
            repo.migrateLegacyAbbBaseUrl(abbManifest())
            assertEquals("https://audiobookbay.lu", repo.values(SourceId.ABB, abbManifest())["baseUrl"])
        }
    }

    @Test
    fun legacyMigrationInvalidValueNotCopiedButCleared() = runTest {
        withRepo { repo, dataStore ->
            dataStore.edit { it[LEGACY_ABB_BASE_URL_KEY] = "http://audiobookbay.lu" }
            repo.migrateLegacyAbbBaseUrl(abbManifest())
            assertEquals("https://audiobookbay.lu", repo.values(SourceId.ABB, abbManifest())["baseUrl"])
            assertTrue(dataStore.data.first().asMap().keys.none { it.name == "sources.abb_base_url" })
        }
    }

    @Test
    fun legacyMigrationNonAbbManifestLeavesLegacyUntouched() = runTest {
        withRepo { repo, dataStore ->
            dataStore.edit { it[LEGACY_ABB_BASE_URL_KEY] = "https://www.audiobookbay.lu" }
            repo.migrateLegacyAbbBaseUrl(otherManifest())
            assertEquals("https://www.audiobookbay.lu", dataStore.data.first().asMap()[LEGACY_ABB_BASE_URL_KEY])
            assertEquals("https://audiobookbay.lu", repo.values(SourceId.ABB, abbManifest())["baseUrl"])
        }
    }

    @Test
    fun legacyMigrationNonStringValueClearedWithoutCopy() = runTest {
        withRepo { repo, dataStore ->
            dataStore.edit { it[booleanPreferencesKey("sources.abb_base_url")] = true }
            repo.migrateLegacyAbbBaseUrl(abbManifest())
            assertTrue(dataStore.data.first().asMap().keys.none { it.name == "sources.abb_base_url" })
            assertEquals("https://audiobookbay.lu", repo.values(SourceId.ABB, abbManifest())["baseUrl"])
        }
    }

    @Test
    fun legacyMigrationAbsentIsNoOp() = runTest {
        withRepo { repo, dataStore ->
            val before = dataStore.data.first().asMap()
            repo.migrateLegacyAbbBaseUrl(abbManifest())
            assertEquals(before, dataStore.data.first().asMap())
        }
    }

    @Test
    fun setLegacyAbbBaseUrlValidatesAndWritesRaw() = runTest {
        withRepo { repo, dataStore ->
            val written = repo.setLegacyAbbBaseUrl("https://www.audiobookbay.lu")
            assertTrue(written is ExtensionSettingsWriteResult.Written)
            assertEquals("https://www.audiobookbay.lu", repo.rawValue(SourceId.ABB, "baseUrl"))
            assertEquals("https://www.audiobookbay.lu", repo.getValue(SourceId.ABB, abbManifest(), "baseUrl"))
            for (bad in listOf("", "https://evil.example", "http://audiobookbay.lu", "https://audiobookbay.lu:8443")) {
                val before = dataStore.data.first().asMap()
                val result = repo.setLegacyAbbBaseUrl(bad)
                assertTrue("expected refusal for '$bad', got $result", result is ExtensionSettingsWriteResult.Refused)
                assertEquals(before, dataStore.data.first().asMap())
            }
            assertEquals("https://www.audiobookbay.lu", repo.rawValue(SourceId.ABB, "baseUrl"))
        }
    }

    @Test
    fun rawValueAbsentOrNonStringIsNull() = runTest {
        withRepo { repo, dataStore ->
            assertNull(repo.rawValue(SourceId.ABB, "baseUrl"))
            dataStore.edit { it[booleanPreferencesKey("extension_settings.ABB.baseUrl")] = true }
            assertNull(repo.rawValue(SourceId.ABB, "baseUrl"))
        }
    }

    private suspend fun withRepo(
        block: suspend (ExtensionSettingsRepository, DataStore<Preferences>) -> Unit,
    ) {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temporaryFolder.root, "extension_settings.preferences_pb") },
            )
            block(ExtensionSettingsRepository(dataStore), dataStore)
        } finally {
            scope.cancel()
            scope.coroutineContext.job.join()
        }
    }
}
