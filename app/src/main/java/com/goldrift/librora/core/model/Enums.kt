package com.goldrift.librora.core.model

enum class MediaType(val storageValue: String) {
    EBOOK("EBOOK"),
    AUDIOBOOK("AUDIOBOOK"),
    ;

    companion object {
        fun fromStorageValue(value: String): MediaType =
            entries.firstOrNull { it.storageValue == value }
                ?: throw IllegalArgumentException("Unknown media type: $value")
    }
}

enum class AssetFormat(val storageValue: String) {
    EPUB("EPUB"),
    PDF("PDF"),
    M4B("M4B"),
    MP3("MP3"),
    M4A("M4A"),
    FLAC("FLAC"),
    OPUS("OPUS"),
    OGG("OGG"),
    WAV("WAV"),
    AAC("AAC"),
    ;

    companion object {
        fun fromStorageValue(value: String): AssetFormat =
            entries.firstOrNull { it.storageValue == value }
                ?: throw IllegalArgumentException("Unknown asset format: $value")
    }
}

enum class HashType(val storageValue: String) {
    MD5("MD5"),
    BTIH("BTIH"),
    NONE("NONE"),
    ;

    companion object {
        fun fromStorageValue(value: String): HashType =
            entries.firstOrNull { it.storageValue == value }
                ?: throw IllegalArgumentException("Unknown hash type: $value")
    }
}

enum class LocalState(val storageValue: String) {
    REMOTE("REMOTE"),
    QUEUED("QUEUED"),
    DOWNLOADING("DOWNLOADING"),
    READY("READY"),
    FAILED("FAILED"),
    MISSING("MISSING"),
    ;

    companion object {
        fun fromStorageValue(value: String): LocalState =
            entries.firstOrNull { it.storageValue == value }
                ?: throw IllegalArgumentException("Unknown local state: $value")
    }
}

enum class SourceId(val storageValue: String) {
    ANNAS("ANNAS"),
    LIBGEN("LIBGEN"),
    ZLIBRARY("ZLIBRARY"),
    WELIB("WELIB"),
    ABB("ABB"),
    ;

    companion object {
        fun fromStorageValue(value: String): SourceId =
            entries.firstOrNull { it.storageValue == value }
                ?: throw IllegalArgumentException("Unknown source id: $value")
    }
}

enum class DownloadKind(val storageValue: String) {
    HTTP("HTTP"),
    TORBOX("TORBOX"),
    ;

    companion object {
        fun fromStorageValue(value: String): DownloadKind =
            entries.firstOrNull { it.storageValue == value }
                ?: throw IllegalArgumentException("Unknown download kind: $value")
    }
}

enum class DownloadState(val storageValue: String) {
    QUEUED("QUEUED"),
    RESOLVING("RESOLVING"),
    TORBOX_CREATING("TORBOX_CREATING"),
    TORBOX_DOWNLOADING("TORBOX_DOWNLOADING"),
    READY("READY"),
    DEVICE_DOWNLOADING("DEVICE_DOWNLOADING"),
    VERIFYING("VERIFYING"),
    COMPLETE("COMPLETE"),
    PAUSED("PAUSED"),
    FAILED("FAILED"),
    CANCELLED("CANCELLED"),
    ;

    companion object {
        fun fromStorageValue(value: String): DownloadState =
            entries.firstOrNull { it.storageValue == value }
                ?: throw IllegalArgumentException("Unknown download state: $value")
    }
}
