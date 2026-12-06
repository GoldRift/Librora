package com.goldrift.librora.data.sources

/**
 * One source occurrence to resolve. S4 rebuilds it from an AssetSource (sourceRef plus the page
 * URL); the page URL is needed because a bare hash does not identify a fetchable document.
 */
data class SourceResolutionTarget(
    val sourceRef: String,
    val sourceUrl: String,
) {
    init {
        require(sourceRef.isNotBlank()) { "A resolution source reference must not be blank" }
        require(sourceUrl.isNotBlank()) { "A resolution page URL must not be blank" }
    }
}

/** Typed payload of [SourceResult.Resolved]. */
sealed interface SourceResolution {
    data class Download(val url: String, val fileName: String? = null) : SourceResolution

    data class Torrent(val infoHash: String, val magnetUri: String) : SourceResolution
}
