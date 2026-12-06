package com.goldrift.librora.core.model

import java.util.Locale

/**
 * Asset identity. Hashes are normalized to lowercase; parsing accepts uppercase hex but rejects
 * malformed keys instead of repairing them. BTIH accepts the 40-character hexadecimal form only,
 * not the 32-character base32 form.
 */
sealed interface ContentKey {
    val mediaType: MediaType
    val value: String

    fun hashFragment(): String = when (this) {
        is Md5 -> md5.take(8)
        is Btih -> infoHash.take(8)
        is Provisional -> sourceRef.take(8)
    }

    @ConsistentCopyVisibility
    data class Md5 internal constructor(
        override val mediaType: MediaType,
        val md5: String,
    ) : ContentKey {
        init {
            require(MD5_PATTERN.matches(md5)) { "MD5 must be 32 lowercase hexadecimal characters" }
        }

        override val value: String
            get() = "${mediaType.storageValue}:MD5:$md5"
    }

    @ConsistentCopyVisibility
    data class Btih internal constructor(
        override val mediaType: MediaType,
        val infoHash: String,
        val fileId: String? = null,
    ) : ContentKey {
        init {
            require(BTIH_PATTERN.matches(infoHash)) {
                "BTIH must be 40 lowercase hexadecimal characters"
            }
            require(fileId == null || fileId.isNotBlank()) { "A selected file id must not be blank" }
            require(fileId == null || fileId.none { it == ':' || it.isWhitespace() }) {
                "A selected file id must not contain a colon or whitespace"
            }
        }

        override val value: String
            get() = buildString {
                append(mediaType.storageValue).append(":BTIH:").append(infoHash)
                if (fileId != null) append(':').append(fileId)
            }
    }

    @ConsistentCopyVisibility
    data class Provisional internal constructor(
        override val mediaType: MediaType,
        val source: SourceId,
        val sourceRef: String,
    ) : ContentKey {
        init {
            require(sourceRef.isNotBlank()) { "A provisional source reference must not be blank" }
            require(sourceRef.none { it == ':' || it.isWhitespace() }) {
                "A provisional source reference must not contain a colon or whitespace"
            }
        }

        override val value: String
            get() = "${mediaType.storageValue}:SOURCE:${source.storageValue}:$sourceRef"
    }

    companion object {
        fun md5(mediaType: MediaType, md5: String): Md5 {
            val normalized = md5.lowercase(Locale.ROOT)
            require(MD5_PATTERN.matches(normalized)) { "MD5 must be 32 hexadecimal characters" }
            return Md5(mediaType, normalized)
        }

        fun btih(mediaType: MediaType, infoHash: String, fileId: String? = null): Btih {
            val normalized = infoHash.lowercase(Locale.ROOT)
            require(BTIH_PATTERN.matches(normalized)) { "BTIH must be 40 hexadecimal characters" }
            return Btih(mediaType, normalized, fileId)
        }

        fun provisional(mediaType: MediaType, source: SourceId, sourceRef: String): Provisional =
            Provisional(mediaType, source, sourceRef)

        fun parse(value: String): ContentKey {
            val parts = value.split(':')
            require(parts.size >= 3) { "Malformed content key: $value" }
            val mediaType = MediaType.fromStorageValue(parts[0])

            return when (parts[1]) {
                "MD5" -> {
                    require(parts.size == 3) { "Malformed MD5 content key: $value" }
                    md5(mediaType, parts[2])
                }

                "BTIH" -> {
                    require(parts.size == 3 || parts.size == 4) { "Malformed BTIH content key: $value" }
                    btih(mediaType, parts[2], parts.getOrNull(3))
                }

                "SOURCE" -> {
                    require(parts.size == 4) { "Malformed provisional content key: $value" }
                    provisional(mediaType, SourceId.fromStorageValue(parts[2]), parts[3])
                }

                else -> throw IllegalArgumentException("Unknown content key hash type: ${parts[1]}")
            }
        }
    }
}

private val MD5_PATTERN = Regex("^[0-9a-f]{32}$")
private val BTIH_PATTERN = Regex("^[0-9a-f]{40}$")
