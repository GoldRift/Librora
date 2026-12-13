package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.FilterDimension
import com.goldrift.librora.data.sources.SourceCapability

data class ExtensionManifest(
    val id: SourceId,
    val name: String,
    val version: SemVer,
    val apiVersion: Int,
    val mediaTypes: List<MediaType>,
    val hosts: List<String>,
    val capabilities: Set<ExtensionCapability>,
    val pagination: ExtensionPagination,
    val filters: Set<FilterDimension>,
    val settings: List<ExtensionSettingField>,
) {
    init {
        require(name.isNotBlank() && name.length <= 128) { "name must be non-blank and at most 128 characters" }
        require(apiVersion > 0) { "apiVersion must be positive" }
        require(mediaTypes.isNotEmpty() && mediaTypes.distinct().size == mediaTypes.size) {
            "mediaTypes must be non-empty without duplicates"
        }
        require(hosts.isNotEmpty() && hosts.distinct().size == hosts.size) {
            "hosts must be non-empty without duplicates"
        }
        if (ExtensionCapability.CHALLENGE_POW_SHA1 in capabilities) {
            require(ExtensionCapability.SEARCH in capabilities) { "challenge.powSha1 requires search" }
        }
        require(settings.map { it.key }.distinct().size == settings.size) { "settings keys must be unique" }
    }
}

data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    init {
        require(major >= 0 && minor >= 0 && patch >= 0) { "semver components must be non-negative" }
    }

    override fun compareTo(other: SemVer): Int =
        compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)

    companion object {
        fun parse(value: String): SemVer? {
            val parts = value.split('.')
            if (parts.size != 3) return null
            val numbers = parts.map { part ->
                if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
                if (part.length > 1 && part[0] == '0') return null
                part.toIntOrNull() ?: return null
            }
            return SemVer(numbers[0], numbers[1], numbers[2])
        }
    }
}

enum class ExtensionCapability(val wireValue: String) {
    SEARCH("search"),
    DETAIL("detail"),
    RESOLVE_DOWNLOAD("resolveDownload"),
    RESOLVE_TORRENT("resolveTorrent"),
    CHALLENGE_POW_SHA1("challenge.powSha1");

    fun toSourceCapability(): SourceCapability? = when (this) {
        SEARCH -> SourceCapability.SEARCH
        DETAIL -> SourceCapability.DETAIL
        RESOLVE_DOWNLOAD -> SourceCapability.DOWNLOAD
        RESOLVE_TORRENT -> SourceCapability.TORRENT
        CHALLENGE_POW_SHA1 -> null
    }

    companion object {
        fun fromWireValue(value: String): ExtensionCapability? = entries.firstOrNull { it.wireValue == value }
    }
}

enum class ExtensionPagination(val wireValue: String) {
    PAGE("page"),
    OFFSET("offset"),
    NONE("none");

    companion object {
        fun fromWireValue(value: String): ExtensionPagination? = entries.firstOrNull { it.wireValue == value }
    }
}

sealed interface ExtensionSettingField {
    val key: String
    val label: String

    data class Text(override val key: String, override val label: String, val default: String) :
        ExtensionSettingField {
        init { requireValidKeyAndLabel(key, label) }
    }

    data class Url(
        override val key: String,
        override val label: String,
        val default: String,
        val allowedHosts: List<String> = emptyList(),
    ) : ExtensionSettingField {
        init {
            requireValidKeyAndLabel(key, label)
            require(allowedHosts.distinct().size == allowedHosts.size) { "allowedHosts must not contain duplicates" }
        }
    }

    data class Select(
        override val key: String,
        override val label: String,
        val default: String,
        val options: List<String>,
    ) : ExtensionSettingField {
        init {
            requireValidKeyAndLabel(key, label)
            require(options.isNotEmpty() && options.all { it.isNotBlank() && it.length <= 128 }) {
                "options must be non-empty non-blank strings of at most 128 characters"
            }
            require(options.distinct().size == options.size) { "options must not contain duplicates" }
            require(default in options) { "default must be one of options" }
        }
    }

    data class Bool(override val key: String, override val label: String, val default: Boolean) :
        ExtensionSettingField {
        init { requireValidKeyAndLabel(key, label) }
    }

    data class Number(override val key: String, override val label: String, val default: Double) :
        ExtensionSettingField {
        init {
            requireValidKeyAndLabel(key, label)
            require(default.isFinite()) { "default must be finite" }
        }
    }
}

private fun requireValidKeyAndLabel(key: String, label: String) {
    require(key.isNotBlank() && key.length <= 64 && key.none { it.isWhitespace() }) {
        "key must be non-blank, at most 64 characters, and contain no whitespace"
    }
    require(label.isNotBlank() && label.length <= 128) { "label must be non-blank and at most 128 characters" }
}

enum class ManifestRefusalReason {
    MALFORMED_JSON,
    INVALID_ID,
    INVALID_NAME,
    INVALID_VERSION,
    INVALID_API_VERSION,
    INVALID_MEDIA_TYPE,
    INVALID_HOST,
    INVALID_CAPABILITY,
    INVALID_PAGINATION,
    INVALID_FILTER,
    INVALID_SETTINGS,
}

sealed interface ExtensionManifestResult {
    data class Valid(val manifest: ExtensionManifest) : ExtensionManifestResult

    data class UnsupportedApi(val apiVersion: Int, val supportedApiVersions: Set<Int>) : ExtensionManifestResult {
        val message: String get() = "Unsupported apiVersion $apiVersion; supported apiVersions: ${supportedApiVersions.sorted()}"
    }

    data class Refused(val reason: ManifestRefusalReason, val message: String) : ExtensionManifestResult
}