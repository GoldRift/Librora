package com.goldrift.librora.data.sources.mirror

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MirrorPreferencesRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun defaultsLeaveEveryServiceInCatalogueOrderWithEveryHostEnabled() = runTest {
        withRepository { repository, _ ->
            val preferences = repository.preferences.first()

            assertEquals(MirrorPreferences(), preferences)
            for (service in MirrorService.entries) {
                assertEquals(emptyList<String>(), preferences.orderFor(service))
                assertEquals(emptySet<String>(), preferences.disabledFor(service))
            }
        }
    }

    @Test
    fun preferencesSurviveANewRepositoryInstance() = runTest {
        val file = File(temporaryFolder.root, "settings.preferences_pb")
        withRepository(file) { repository, _ ->
            repository.setHostOrder(
                MirrorService.ANNAS,
                listOf("annas-two.example", "annas-one.example"),
            )
            repository.setHostEnabled(MirrorService.LIBGEN, "libgen-two.example", false)
        }

        withRepository(file) { repository, _ ->
            val preferences = repository.preferences.first()

            assertEquals(
                listOf("annas-two.example", "annas-one.example"),
                preferences.orderFor(MirrorService.ANNAS),
            )
            assertEquals(
                setOf("libgen-two.example"),
                preferences.disabledFor(MirrorService.LIBGEN),
            )
        }
    }

    @Test
    fun changingOneServiceLeavesEveryOtherServiceAtItsDefaults() = runTest {
        withRepository { repository, _ ->
            repository.setHostOrder(MirrorService.ANNAS, listOf("annas-one.example"))
            repository.setHostEnabled(MirrorService.ZLIBRARY, "zlib-two.example", false)

            assertEquals(
                MirrorPreferences(
                    hostOrder = mapOf(
                        MirrorService.ANNAS to listOf("annas-one.example"),
                    ),
                    disabledHosts = mapOf(
                        MirrorService.ZLIBRARY to setOf("zlib-two.example"),
                    ),
                ),
                repository.preferences.first(),
            )
        }
    }

    @Test
    fun settingTheHostOrderReplacesThePreviousOrder() = runTest {
        withRepository { repository, _ ->
            repository.setHostOrder(MirrorService.WELIB, listOf("welib-one.example", "welib-two.example"))
            repository.setHostOrder(MirrorService.WELIB, listOf("welib-two.example", "welib-three.example"))

            assertEquals(
                listOf("welib-two.example", "welib-three.example"),
                repository.preferences.first().orderFor(MirrorService.WELIB),
            )
        }
    }

    @Test
    fun enablingAHostRemovesOnlyThatHostFromTheDisabledSet() = runTest {
        withRepository { repository, _ ->
            repository.setHostEnabled(MirrorService.WELIB, "welib-one.example", false)
            repository.setHostEnabled(MirrorService.WELIB, "welib-two.example", false)
            repository.setHostEnabled(MirrorService.WELIB, "welib-one.example", true)

            assertEquals(
                setOf("welib-two.example"),
                repository.preferences.first().disabledFor(MirrorService.WELIB),
            )
        }
    }

    @Test
    fun hostsAreStoredAndReadInLowercase() = runTest {
        withRepository { repository, dataStore ->
            repository.setHostOrder(MirrorService.ANNAS, listOf("ANNAS-TWO.EXAMPLE", "ANNAS-ONE.EXAMPLE"))
            repository.setHostEnabled(MirrorService.LIBGEN, "LIBGEN-TWO.EXAMPLE", false)

            val written = repository.preferences.first()

            assertEquals(
                listOf("annas-two.example", "annas-one.example"),
                written.orderFor(MirrorService.ANNAS),
            )
            assertEquals(setOf("libgen-two.example"), written.disabledFor(MirrorService.LIBGEN))

            dataStore.edit { preferences ->
                preferences[stringPreferencesKey("sources.mirrors.WELIB.order")] = "WELIB-ONE.EXAMPLE"
                preferences[stringPreferencesKey("sources.mirrors.WELIB.disabled")] = "WELIB-TWO.EXAMPLE"
            }
            val restored = repository.preferences.first()

            assertEquals(listOf("welib-one.example"), restored.orderFor(MirrorService.WELIB))
            assertEquals(setOf("welib-two.example"), restored.disabledFor(MirrorService.WELIB))
        }
    }

    @Test
    fun blankAndWhitespaceHostsAreRejected() = runTest {
        withRepository { repository, _ ->
            repository.setHostOrder(
                MirrorService.ANNAS,
                listOf("", " ", "\t", "annas one.example", "annas-one.example"),
            )
            repository.setHostEnabled(MirrorService.WELIB, "   ", false)

            val preferences = repository.preferences.first()
            assertEquals(listOf("annas-one.example"), preferences.orderFor(MirrorService.ANNAS))
            assertEquals(emptySet<String>(), preferences.disabledFor(MirrorService.WELIB))
        }
    }

    private suspend fun withRepository(
        file: File = File(temporaryFolder.root, "settings.preferences_pb"),
        block: suspend (MirrorPreferencesRepository, DataStore<Preferences>) -> Unit,
    ) {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { file },
            )
            block(MirrorPreferencesRepository(dataStore), dataStore)
        } finally {
            scope.cancel()
            scope.coroutineContext.job.join()
        }
    }
}
