package com.goldrift.librora.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LibroraSettings(private val dataStore: DataStore<Preferences>) {
    val snapshot: Flow<LibroraSettingsSnapshot> = dataStore.data.map { it.toSnapshot() }

    val downloadConcurrency: Flow<Int> = snapshot.map { it.downloadConcurrency }
    val downloadWifiOnly: Flow<Boolean> = snapshot.map { it.downloadWifiOnly }
    val downloadNotificationsEnabled: Flow<Boolean> = snapshot.map { it.downloadNotificationsEnabled }
    val downloadFolderUri: Flow<String?> = snapshot.map { it.downloadFolderUri }

    val einkMode: Flow<EinkMode> = snapshot.map { it.einkMode }
    val einkEnabled: Flow<Boolean> = snapshot.map { it.einkEnabled }
    val einkAlwaysOn: Flow<Boolean> = snapshot.map { it.einkAlwaysOn }
    val einkGrayscaleCovers: Flow<Boolean> = snapshot.map { it.einkGrayscaleCovers }

    val appearanceMode: Flow<AppearanceMode> = snapshot.map { it.appearanceMode }
    val dynamicColor: Flow<Boolean> = snapshot.map { it.dynamicColor }
    val accentColor: Flow<String?> = snapshot.map { it.accentColor }

    val automaticUpdateCheck: Flow<Boolean> = snapshot.map { it.automaticUpdateCheck }

    val abbBaseUrl: Flow<String?> = snapshot.map { it.abbBaseUrl }
    val mirrorOrder: Flow<List<String>> = snapshot.map { it.mirrorOrder }

    val backupIncludeFiles: Flow<Boolean> = snapshot.map { it.backupIncludeFiles }

    val requestTimeoutSeconds: Flow<Int> = snapshot.map { it.requestTimeoutSeconds }
    val retryCount: Flow<Int> = snapshot.map { it.retryCount }

    val legalNoticeAccepted: Flow<Boolean> = snapshot.map { it.legalNoticeAccepted }

    suspend fun setDownloadConcurrency(value: Int) {
        dataStore.edit { preferences ->
            preferences[DOWNLOAD_CONCURRENCY_KEY] = value.coerceIn(
                SettingsDefaults.DOWNLOAD_CONCURRENCY_MIN,
                SettingsDefaults.DOWNLOAD_CONCURRENCY_MAX,
            )
        }
    }

    suspend fun setDownloadWifiOnly(value: Boolean) {
        dataStore.edit { it[DOWNLOAD_WIFI_ONLY_KEY] = value }
    }

    suspend fun setDownloadNotificationsEnabled(value: Boolean) {
        dataStore.edit { it[DOWNLOAD_NOTIFICATIONS_KEY] = value }
    }

    suspend fun setDownloadFolderUri(value: String?) {
        dataStore.edit { preferences ->
            val normalized = value?.takeIf { it.isNotBlank() }
            if (normalized == null) {
                preferences.remove(DOWNLOAD_FOLDER_URI_KEY)
            } else {
                preferences[DOWNLOAD_FOLDER_URI_KEY] = normalized
            }
        }
    }

    suspend fun setEinkMode(mode: EinkMode) {
        dataStore.edit { it[EINK_MODE_KEY] = mode.storageValue }
    }

    suspend fun setEinkEnabled(enabled: Boolean) {
        setEinkMode(if (enabled) EinkMode.ON else EinkMode.OFF)
    }

    suspend fun setEinkAlwaysOn(value: Boolean) {
        dataStore.edit { it[EINK_ALWAYS_ON_KEY] = value }
    }

    suspend fun setEinkGrayscaleCovers(value: Boolean) {
        dataStore.edit { it[EINK_GRAYSCALE_COVERS_KEY] = value }
    }

    suspend fun setAppearanceMode(mode: AppearanceMode) {
        dataStore.edit { it[APPEARANCE_MODE_KEY] = mode.storageValue }
    }

    suspend fun setDynamicColor(value: Boolean) {
        dataStore.edit { it[DYNAMIC_COLOR_KEY] = value }
    }

    suspend fun setAccentColor(value: String?) {
        dataStore.edit { preferences ->
            val normalized = value?.takeIf { it.isNotBlank() }
            if (normalized == null) {
                preferences.remove(ACCENT_COLOR_KEY)
            } else {
                preferences[ACCENT_COLOR_KEY] = normalized
            }
        }
    }

    suspend fun setAutomaticUpdateCheck(value: Boolean) {
        dataStore.edit { it[AUTOMATIC_UPDATE_CHECK_KEY] = value }
    }

    suspend fun setAbbBaseUrl(value: String?) {
        dataStore.edit { preferences ->
            val normalized = value?.takeIf { it.isNotBlank() }
            if (normalized == null) {
                preferences.remove(ABB_BASE_URL_KEY)
            } else {
                preferences[ABB_BASE_URL_KEY] = normalized
            }
        }
    }

    suspend fun setMirrorOrder(value: List<String>) {
        dataStore.edit { it[MIRROR_ORDER_KEY] = encodeMirrorOrder(value) }
    }

    suspend fun setBackupIncludeFiles(value: Boolean) {
        dataStore.edit { it[BACKUP_INCLUDE_FILES_KEY] = value }
    }

    suspend fun setRequestTimeoutSeconds(value: Int) {
        dataStore.edit { preferences ->
            preferences[REQUEST_TIMEOUT_SECONDS_KEY] = value.coerceIn(
                SettingsDefaults.REQUEST_TIMEOUT_SECONDS_MIN,
                SettingsDefaults.REQUEST_TIMEOUT_SECONDS_MAX,
            )
        }
    }

    suspend fun setRetryCount(value: Int) {
        dataStore.edit { preferences ->
            preferences[RETRY_COUNT_KEY] = value.coerceIn(
                SettingsDefaults.RETRY_COUNT_MIN,
                SettingsDefaults.RETRY_COUNT_MAX,
            )
        }
    }

    suspend fun acceptLegalNotice() {
        dataStore.edit { it[LEGAL_NOTICE_ACCEPTED_KEY] = true }
    }
}

private fun Preferences.toSnapshot(): LibroraSettingsSnapshot {
    val einkMode = EinkMode.fromStorageValue(stringOrNull(EINK_MODE_KEY))
    return LibroraSettingsSnapshot(
        downloadConcurrency = (intOr(DOWNLOAD_CONCURRENCY_KEY, SettingsDefaults.DOWNLOAD_CONCURRENCY))
            .coerceIn(
                SettingsDefaults.DOWNLOAD_CONCURRENCY_MIN,
                SettingsDefaults.DOWNLOAD_CONCURRENCY_MAX,
            ),
        downloadWifiOnly = booleanOr(DOWNLOAD_WIFI_ONLY_KEY, false),
        downloadNotificationsEnabled = booleanOr(DOWNLOAD_NOTIFICATIONS_KEY, true),
        downloadFolderUri = stringOrNull(DOWNLOAD_FOLDER_URI_KEY),
        einkMode = einkMode,
        einkAlwaysOn = booleanOr(EINK_ALWAYS_ON_KEY, false),
        einkGrayscaleCovers = booleanOr(EINK_GRAYSCALE_COVERS_KEY, true),
        appearanceMode = AppearanceMode.fromStorageValue(stringOrNull(APPEARANCE_MODE_KEY)),
        dynamicColor = booleanOr(DYNAMIC_COLOR_KEY, true),
        accentColor = stringOrNull(ACCENT_COLOR_KEY),
        automaticUpdateCheck = booleanOr(AUTOMATIC_UPDATE_CHECK_KEY, true),
        abbBaseUrl = stringOrNull(ABB_BASE_URL_KEY),
        mirrorOrder = decodeMirrorOrder(stringOrNull(MIRROR_ORDER_KEY)),
        backupIncludeFiles = booleanOr(BACKUP_INCLUDE_FILES_KEY, false),
        requestTimeoutSeconds = (intOr(REQUEST_TIMEOUT_SECONDS_KEY, SettingsDefaults.REQUEST_TIMEOUT_SECONDS))
            .coerceIn(
                SettingsDefaults.REQUEST_TIMEOUT_SECONDS_MIN,
                SettingsDefaults.REQUEST_TIMEOUT_SECONDS_MAX,
            ),
        retryCount = (intOr(RETRY_COUNT_KEY, SettingsDefaults.RETRY_COUNT))
            .coerceIn(SettingsDefaults.RETRY_COUNT_MIN, SettingsDefaults.RETRY_COUNT_MAX),
        legalNoticeAccepted = booleanOr(LEGAL_NOTICE_ACCEPTED_KEY, false),
    )
}

private fun Preferences.booleanOr(key: Preferences.Key<Boolean>, default: Boolean): Boolean =
    asMap()[key] as? Boolean ?: default

private fun Preferences.intOr(key: Preferences.Key<Int>, default: Int): Int =
    asMap()[key] as? Int ?: default

private fun Preferences.stringOrNull(key: Preferences.Key<String>): String? =
    (asMap()[key] as? String)?.takeIf { it.isNotBlank() }

// Mirrors keep their order in one string: entries joined by newline, with backslash and newline escaped.
private fun encodeMirrorOrder(mirrors: List<String>): String =
    mirrors
        .filter { it.isNotEmpty() }
        .joinToString("\n") { it.replace("\\", "\\\\").replace("\n", "\\n") }

private fun decodeMirrorOrder(value: String?): List<String> {
    if (value.isNullOrEmpty()) return emptyList()
    return value.split("\n").mapNotNull { entry -> unescapeMirror(entry).takeIf { it.isNotEmpty() } }
}

private fun unescapeMirror(value: String): String {
    val result = StringBuilder(value.length)
    var escaped = false
    for (character in value) {
        if (escaped) {
            when (character) {
                'n' -> result.append('\n')
                '\\' -> result.append('\\')
                else -> result.append('\\').append(character)
            }
            escaped = false
        } else if (character == '\\') {
            escaped = true
        } else {
            result.append(character)
        }
    }
    if (escaped) result.append('\\')
    return result.toString()
}

private val DOWNLOAD_CONCURRENCY_KEY = intPreferencesKey("downloads.concurrency")
private val DOWNLOAD_WIFI_ONLY_KEY = booleanPreferencesKey("downloads.wifi_only")
private val DOWNLOAD_NOTIFICATIONS_KEY = booleanPreferencesKey("downloads.notifications")
private val DOWNLOAD_FOLDER_URI_KEY = stringPreferencesKey("downloads.folder_uri")

private val EINK_MODE_KEY = stringPreferencesKey("eink_mode")
private val EINK_ALWAYS_ON_KEY = booleanPreferencesKey("eink.always_on")
private val EINK_GRAYSCALE_COVERS_KEY = booleanPreferencesKey("eink.grayscale_covers")

private val APPEARANCE_MODE_KEY = stringPreferencesKey("appearance.mode")
private val DYNAMIC_COLOR_KEY = booleanPreferencesKey("appearance.dynamic_color")
private val ACCENT_COLOR_KEY = stringPreferencesKey("appearance.accent")

private val AUTOMATIC_UPDATE_CHECK_KEY = booleanPreferencesKey("updates.automatic_daily_check")

private val ABB_BASE_URL_KEY = stringPreferencesKey("sources.abb_base_url")
private val MIRROR_ORDER_KEY = stringPreferencesKey("sources.mirror_order")

private val BACKUP_INCLUDE_FILES_KEY = booleanPreferencesKey("backup.include_files")

private val REQUEST_TIMEOUT_SECONDS_KEY = intPreferencesKey("advanced.request_timeout_seconds")
private val RETRY_COUNT_KEY = intPreferencesKey("advanced.retry_count")

private val LEGAL_NOTICE_ACCEPTED_KEY = booleanPreferencesKey("legal_notice_accepted")
