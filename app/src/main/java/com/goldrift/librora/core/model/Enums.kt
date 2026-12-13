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

@JvmInline
value class SourceId(val value: String) {
    init {
        require(value.isNotBlank()) { "A source id must not be blank" }
        require(value.length <= 64) { "A source id must be at most 64 characters" }
        require(PATTERN.matches(value)) { "Invalid source id: $value" }
    }

    companion object {
        private val PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")

        val LIBGEN = SourceId("LIBGEN")
        val ZLIBRARY = SourceId("ZLIBRARY")
        val ABB = SourceId("ABB")
        val ANNAS = SourceId("ANNAS")
        val WELIB = SourceId("WELIB")

        val SEED_IDS: List<SourceId> = listOf(LIBGEN, ZLIBRARY, ABB)

        /** Registry order: seed ids first in SEED_IDS order, then the rest sorted by value. */
        fun orderedIds(ids: Collection<SourceId>): List<SourceId> {
            val distinct = ids.distinct()
            val seeds = SEED_IDS.filter { it in distinct }
            val rest = distinct.filter { it !in SEED_IDS }.sortedBy { it.value }
            return seeds + rest
        }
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
