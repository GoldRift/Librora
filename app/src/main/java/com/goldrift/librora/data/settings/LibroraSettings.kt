package com.goldrift.librora.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LibroraSettings(private val dataStore: DataStore<Preferences>) {
    val einkEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[EINK_ENABLED_KEY] == EINK_ON
    }

    val legalNoticeAccepted: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[LEGAL_NOTICE_ACCEPTED_KEY] ?: false
    }

    suspend fun setEinkEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[EINK_ENABLED_KEY] = if (enabled) EINK_ON else EINK_OFF
        }
    }

    suspend fun acceptLegalNotice() {
        dataStore.edit { preferences ->
            preferences[LEGAL_NOTICE_ACCEPTED_KEY] = true
        }
    }
}

private val EINK_ENABLED_KEY = stringPreferencesKey("eink_mode")
private val LEGAL_NOTICE_ACCEPTED_KEY = booleanPreferencesKey("legal_notice_accepted")

private const val EINK_ON = "on"
private const val EINK_OFF = "off"
