package com.goldrift.librora.data.settings

data class LibroraSettingsSnapshot(
    val downloadConcurrency: Int = SettingsDefaults.DOWNLOAD_CONCURRENCY,
    val downloadWifiOnly: Boolean = false,
    val downloadFolderUri: String? = null,
    val einkMode: EinkMode = EinkMode.OFF,
    val einkGrayscaleCovers: Boolean = true,
    val appearanceMode: AppearanceMode = AppearanceMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val automaticUpdateCheck: Boolean = true,
    val pendingUpdateManifestJson: String? = null,
    val lastUpdateCheckAtMillis: Long? = null,
    val updateSeenVersionCode: Int? = null,
    val abbBaseUrl: String? = null,
    val backupMode: BackupMode = BackupMode.METADATA_ONLY,
    val legalNoticeAccepted: Boolean = false,
) {
    val einkEnabled: Boolean
        get() = einkMode == EinkMode.ON
}

internal object SettingsDefaults {
    const val DOWNLOAD_CONCURRENCY = 2
    const val DOWNLOAD_CONCURRENCY_MIN = 1
    const val DOWNLOAD_CONCURRENCY_MAX = 3

}
