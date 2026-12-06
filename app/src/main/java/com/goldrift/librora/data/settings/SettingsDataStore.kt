package com.goldrift.librora.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore

val Context.libroraSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "librora_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)
