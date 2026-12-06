package com.goldrift.librora.data.settings

enum class EinkMode(val storageValue: String) {
    AUTO("auto"),
    ON("on"),
    OFF("off"),
    ;

    companion object {
        fun fromStorageValue(value: String?): EinkMode =
            entries.firstOrNull { it.storageValue == value } ?: OFF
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
