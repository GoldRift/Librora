package com.goldrift.librora.data.settings

data class LibroraSettingsSnapshot(
    val downloadConcurrency: Int = SettingsDefaults.DOWNLOAD_CONCURRENCY,
    val downloadWifiOnly: Boolean = false,
    val downloadNotificationsEnabled: Boolean = true,
    val downloadFolderUri: String? = null,
    val einkMode: EinkMode = EinkMode.OFF,
    val einkAlwaysOn: Boolean = false,
    val einkGrayscaleCovers: Boolean = true,
    val appearanceMode: AppearanceMode = AppearanceMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val accentColor: String? = null,
    val automaticUpdateCheck: Boolean = true,
    val abbBaseUrl: String? = null,
    val mirrorOrder: List<String> = emptyList(),
    val backupIncludeFiles: Boolean = false,
    val requestTimeoutSeconds: Int = SettingsDefaults.REQUEST_TIMEOUT_SECONDS,
    val retryCount: Int = SettingsDefaults.RETRY_COUNT,
    val legalNoticeAccepted: Boolean = false,
) {
    val einkEnabled: Boolean
        get() = einkMode == EinkMode.ON
}

internal object SettingsDefaults {
    const val DOWNLOAD_CONCURRENCY = 2
    const val DOWNLOAD_CONCURRENCY_MIN = 1
    const val DOWNLOAD_CONCURRENCY_MAX = 3

    const val REQUEST_TIMEOUT_SECONDS = 30
    const val REQUEST_TIMEOUT_SECONDS_MIN = 5
    const val REQUEST_TIMEOUT_SECONDS_MAX = 120

    const val RETRY_COUNT = 3
    const val RETRY_COUNT_MIN = 0
    const val RETRY_COUNT_MAX = 5
}
