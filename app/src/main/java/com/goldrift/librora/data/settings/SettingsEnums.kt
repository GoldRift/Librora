package com.goldrift.librora.data.settings

enum class EinkMode(val storageValue: String) {
    ON("on"),
    OFF("off"),
    ;

    companion object {
        fun fromStorageValue(value: String?): EinkMode =
            entries.firstOrNull { it.storageValue == value } ?: OFF
    }
}

// Settings storage only; backup metadata files use the enum name for the mode field.
enum class BackupMode(val storageValue: String) {
    METADATA_ONLY("metadata_only"),
    FILES_ONLY("files_only"),
    BOTH("both"),
    ;

    companion object {
        fun fromStorageValue(value: String?): BackupMode =
            entries.firstOrNull { it.storageValue == value } ?: METADATA_ONLY
    }
}

enum class AppearanceMode(val storageValue: String) {
    LIGHT("light"),
    DARK("dark"),
    SYSTEM("system"),
    ;

    companion object {
        fun fromStorageValue(value: String?): AppearanceMode =
            entries.firstOrNull { it.storageValue == value } ?: SYSTEM
    }
}
