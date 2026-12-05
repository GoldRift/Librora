package com.goldrift.librora.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private val EINK_ENABLED_KEY = stringPreferencesKey("eink_mode")

class LibroraSettingsTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun firstRunDefaultsToOffAndAnUnacceptedNotice() = runBlocking {
        withSettings { settings ->
            assertFalse(settings.einkEnabled.first())
            assertFalse(settings.legalNoticeAccepted.first())
        }
    }

    @Test
    fun toggleOnAndOffAreSaved() = runBlocking {
        withSettings { settings ->
            settings.setEinkEnabled(true)
            assertTrue(settings.einkEnabled.first())

            settings.setEinkEnabled(false)
            assertFalse(settings.einkEnabled.first())
        }
    }

    @Test
    fun savedToggleSurvivesANewRepositoryInstance() = runBlocking {
        val file = File(temporaryFolder.root, "settings.preferences_pb")
        val firstScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val first = LibroraSettings(
            PreferenceDataStoreFactory.create(scope = firstScope, produceFile = { file }),
        )
        first.setEinkEnabled(true)
        first.acceptLegalNotice()
        firstScope.cancel()
        firstScope.coroutineContext.job.join()

        val secondScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val second = LibroraSettings(
                PreferenceDataStoreFactory.create(scope = secondScope, produceFile = { file }),
            )
            assertTrue(second.einkEnabled.first())
            assertTrue(second.legalNoticeAccepted.first())
        } finally {
            secondScope.cancel()
        }
    }

    @Test
    fun staleAutoAndUnknownValuesReadAsOff() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temporaryFolder.root, "settings.preferences_pb") },
            )
            val settings = LibroraSettings(dataStore)

            dataStore.edit { it[EINK_ENABLED_KEY] = "auto" }
            assertFalse(settings.einkEnabled.first())

            dataStore.edit { it[EINK_ENABLED_KEY] = "not-a-mode" }
            assertFalse(settings.einkEnabled.first())

            dataStore.edit { it[EINK_ENABLED_KEY] = "on" }
            assertTrue(settings.einkEnabled.first())
        } finally {
            scope.cancel()
        }
    }

    private suspend fun withSettings(block: suspend (LibroraSettings) -> Unit) {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temporaryFolder.root, "settings.preferences_pb") },
            )
            block(LibroraSettings(dataStore))
        } finally {
            scope.cancel()
        }
    }
}
