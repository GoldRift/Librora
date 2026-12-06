package com.goldrift.librora.data.sources

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId

/**
 * One search or detail result with the provenance the adapter actually observed.
 *
 * [sourceUrl] is the human page URL, never a presigned download URL. [hashValue] is only set
 * when the source published it; [contentKey] derives the canonical identity from that hash and
 * falls back to a provisional source key when there is none.
 */
data class SourceItem(
    val sourceId: SourceId,
    val sourceRef: String,
    val sourceUrl: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val coverUrl: String? = null,
    val language: String? = null,
    val year: Int? = null,
    val publisher: String? = null,
    val mediaType: MediaType,
    val format: AssetFormat? = null,
    val sizeBytes: Long? = null,
    val hashType: HashType,
    val hashValue: String? = null,
) {
    init {
        require(sourceRef.isNotBlank()) { "A source reference must not be blank" }
        require(sourceRef.none { it == ':' || it.isWhitespace() }) {
            "A source reference must not contain a colon or whitespace"
        }
        require(sourceUrl.isNotBlank()) { "A source page URL must not be blank" }
        require(title.isNotBlank()) { "A source item title must not be blank" }
        require(year == null || year > 0) { "A source year must be positive" }
        require(sizeBytes == null || sizeBytes >= 0) { "A source size must not be negative" }

        when (hashType) {
            HashType.MD5 -> ContentKey.md5(
                mediaType,
                requireNotNull(hashValue) { "An MD5 item must carry its MD5 hash" },
            )

            HashType.BTIH -> ContentKey.btih(
                mediaType,
                requireNotNull(hashValue) { "A BTIH item must carry its info hash" },
            )

            HashType.NONE -> require(hashValue == null) {
                "An item without a hash type must not carry a hash value"
            }
        }
    }

    val contentKey: ContentKey = when (hashType) {
        HashType.MD5 -> ContentKey.md5(mediaType, checkNotNull(hashValue))
        HashType.BTIH -> ContentKey.btih(mediaType, checkNotNull(hashValue))
        HashType.NONE -> ContentKey.provisional(mediaType, sourceId, sourceRef)
    }
}
