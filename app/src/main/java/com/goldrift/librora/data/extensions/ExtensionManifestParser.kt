package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.core.network.UrlValidation
import com.goldrift.librora.data.sources.FilterDimension
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.net.InetAddress

object ExtensionManifestParser {
    val SUPPORTED_API_VERSIONS: Set<Int> = setOf(1)

    // validateStructure never resolves DNS; an empty resolver keeps any accidental DNS use offline-visible.
    private val urlValidator = SourceUrlValidator { emptyList<InetAddress>() }

    private val legacyIds: Set<String> = setOf(
        SourceId.LIBGEN.value,
        SourceId.ZLIBRARY.value,
        SourceId.ABB.value,
        SourceId.ANNAS.value,
        SourceId.WELIB.value,
    )
    private val reverseDnsId = Regex("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9]*)+$")
    private val ipv4Literal = Regex("""\d{1,3}(\.\d{1,3}){3}""")

    fun parse(json: String): ExtensionManifestResult {
        val root = try {
            JsonParser.parseString(json)
        } catch (_: Exception) {
            return refused(ManifestRefusalReason.MALFORMED_JSON, "manifest: malformed JSON")
        }
        if (root !is JsonObject) {
            return refused(ManifestRefusalReason.MALFORMED_JSON, "manifest: top level must be a JSON object")
        }
        return try {
            parseObject(root)
        } catch (_: Exception) {
            refused(ManifestRefusalReason.MALFORMED_JSON, "manifest: malformed JSON")
        }
    }

    private fun parseObject(root: JsonObject): ExtensionManifestResult {
        val idRaw = reqString(root, "id")
            ?: return refused(ManifestRefusalReason.INVALID_ID, "id: missing or not a string")
        if (idRaw.length > 64 || (idRaw !in legacyIds && !reverseDnsId.matches(idRaw))) {
            return refused(ManifestRefusalReason.INVALID_ID, "id: must be a legacy constant or lowercase reverse-DNS, at most 64 characters")
        }
        val id = try {
            SourceId(idRaw)
        } catch (_: IllegalArgumentException) {
            return refused(ManifestRefusalReason.INVALID_ID, "id: must be a legacy constant or lowercase reverse-DNS, at most 64 characters")
        }

        val name = reqString(root, "name")
            ?: return refused(ManifestRefusalReason.INVALID_NAME, "name: missing or not a string")
        if (name.isBlank() || name.length > 128) {
            return refused(ManifestRefusalReason.INVALID_NAME, "name: must be non-blank and at most 128 characters")
        }

        val versionRaw = reqString(root, "version")
            ?: return refused(ManifestRefusalReason.INVALID_VERSION, "version: missing or not a string")
        val version = SemVer.parse(versionRaw)
            ?: return refused(ManifestRefusalReason.INVALID_VERSION, "version: must be MAJOR.MINOR.PATCH")

        val apiVersion = reqIntegral(root, "apiVersion")
            ?: return refused(ManifestRefusalReason.INVALID_API_VERSION, "apiVersion: missing or not an integer")
        if (apiVersion <= 0) {
            return refused(ManifestRefusalReason.INVALID_API_VERSION, "apiVersion: must be positive")
        }

        val mediaRaw = reqStringArray(root, "mediaTypes")
            ?: return refused(ManifestRefusalReason.INVALID_MEDIA_TYPE, "mediaTypes: missing or not an array of strings")
        if (mediaRaw.isEmpty() || mediaRaw.distinct().size != mediaRaw.size) {
            return refused(ManifestRefusalReason.INVALID_MEDIA_TYPE, "mediaTypes: must be non-empty without duplicates")
        }
        val mediaTypes = mutableListOf<MediaType>()
        for (raw in mediaRaw) {
            val mediaType = when (raw) {
                "ebook" -> MediaType.EBOOK
                "audiobook" -> MediaType.AUDIOBOOK
                else -> return refused(ManifestRefusalReason.INVALID_MEDIA_TYPE, "mediaTypes: unknown value '$raw'")
            }
            mediaTypes.add(mediaType)
        }

        val hosts = reqStringArray(root, "hosts")
            ?: return refused(ManifestRefusalReason.INVALID_HOST, "hosts: missing or not an array of strings")
        if (hosts.isEmpty() || hosts.distinct().size != hosts.size) {
            return refused(ManifestRefusalReason.INVALID_HOST, "hosts: must be non-empty without duplicates")
        }
        for (host in hosts) {
            bareHostProblem(host)?.let {
                return refused(ManifestRefusalReason.INVALID_HOST, "hosts: '$host' $it")
            }
        }

        val capabilityRaw = reqStringArray(root, "capabilities")
            ?: return refused(ManifestRefusalReason.INVALID_CAPABILITY, "capabilities: missing or not an array of strings")
        if (capabilityRaw.distinct().size != capabilityRaw.size) {
            return refused(ManifestRefusalReason.INVALID_CAPABILITY, "capabilities: duplicates are refused")
        }
        val capabilities = mutableSetOf<ExtensionCapability>()
        for (raw in capabilityRaw) {
            val capability = ExtensionCapability.fromWireValue(raw)
                ?: return refused(ManifestRefusalReason.INVALID_CAPABILITY, "capabilities: unknown value '$raw'")
            capabilities.add(capability)
        }
        if (ExtensionCapability.CHALLENGE_POW_SHA1 in capabilities && ExtensionCapability.SEARCH !in capabilities) {
            return refused(ManifestRefusalReason.INVALID_CAPABILITY, "capabilities: challenge.powSha1 requires search")
        }

        val paginationRaw = reqString(root, "pagination")
            ?: return refused(ManifestRefusalReason.INVALID_PAGINATION, "pagination: missing or not a string")
        val pagination = ExtensionPagination.fromWireValue(paginationRaw)
            ?: return refused(ManifestRefusalReason.INVALID_PAGINATION, "pagination: unknown value '$paginationRaw'")

        val filters: Set<FilterDimension> = if (!root.has("filters")) {
            emptySet()
        } else {
            val raw = stringArrayOrNull(root.get("filters"))
                ?: return refused(ManifestRefusalReason.INVALID_FILTER, "filters: must be an array of strings")
            if (raw.distinct().size != raw.size) {
                return refused(ManifestRefusalReason.INVALID_FILTER, "filters: duplicates are refused")
            }
            val parsed = mutableSetOf<FilterDimension>()
            for (value in raw) {
                val dimension = FilterDimension.entries.firstOrNull { it.name == value }
                    ?: return refused(ManifestRefusalReason.INVALID_FILTER, "filters: unknown value '$value'")
                parsed.add(dimension)
            }
            parsed
        }

        val settings: List<ExtensionSettingField> = if (!root.has("settings")) {
            emptyList()
        } else {
            val array = root.get("settings") as? JsonArray
                ?: return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings: must be an array")
            val parsedSettings = mutableListOf<ExtensionSettingField>()
            for (element in array) {
                parseSetting(element, parsedSettings)?.let { return it }
            }
            parsedSettings
        }

        // UnsupportedApi is checked last: it means an otherwise valid manifest on an unsupported apiVersion.
        if (apiVersion !in SUPPORTED_API_VERSIONS) {
            return ExtensionManifestResult.UnsupportedApi(apiVersion, SUPPORTED_API_VERSIONS)
        }

        val manifest = ExtensionManifest(
            id = id,
            name = name,
            version = version,
            apiVersion = apiVersion,
            mediaTypes = mediaTypes,
            hosts = hosts,
            capabilities = capabilities,
            pagination = pagination,
            filters = filters,
            settings = settings,
        )
        return ExtensionManifestResult.Valid(manifest)
    }

    private fun parseSetting(element: JsonElement, out: MutableList<ExtensionSettingField>): ExtensionManifestResult.Refused? {
        val obj = element as? JsonObject
            ?: return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings: each entry must be an object")
        val key = reqString(obj, "key")
            ?: return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.key: missing or not a string")
        if (key.isBlank() || key.length > 64 || key.any { it.isWhitespace() }) {
            return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.key: must be non-blank, at most 64 characters, and contain no whitespace")
        }
        val label = reqString(obj, "label")
            ?: return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.label: missing or not a string")
        if (label.isBlank() || label.length > 128) {
            return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.label: must be non-blank and at most 128 characters")
        }
        val type = reqString(obj, "type")
            ?: return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.type: missing or not a string")
        if (!obj.has("default")) {
            return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: missing")
        }
        val defaultElement = obj.get("default")

        val field: ExtensionSettingField = when (type) {
            "text" -> {
                if (obj.has("allowedHosts")) return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.allowedHosts: only allowed on url fields")
                if (obj.has("options")) return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.options: only allowed on select fields")
                val default = stringOrNull(defaultElement)
                    ?: return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: text default must be a string")
                ExtensionSettingField.Text(key, label, default)
            }
            "url" -> {
                if (obj.has("options")) return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.options: only allowed on select fields")
                val default = stringOrNull(defaultElement)
                    ?: return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: url default must be a string")
                val validation = urlValidator.validateStructure(default)
                if (validation !is UrlValidation.Valid) {
                    return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: url default must be an HTTPS url on port 443 without userinfo")
                }
                // HttpUrl may canonicalize an abbreviated numeric host, so check the raw host too.
                if (numericHostProblem(validation.url.host) != null || rawUrlHost(default)?.let { numericHostProblem(it) } != null) {
                    return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: url default must not use an abbreviated or malformed numeric IP host")
                }
                // A trailing dot hides a dotted quad from the validator's literal check; range-check the stripped host.
                val strippedHosts = listOfNotNull(validation.url.host, rawUrlHost(default)).map { it.removeSuffix(".") }.distinct()
                if (strippedHosts.any { ipv4Literal.matches(it) && urlValidator.validateStructure("https://$it/") !is UrlValidation.Valid }) {
                    return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: url default must not use an IP literal in a blocked range")
                }
                val allowedHosts: List<String> = if (!obj.has("allowedHosts")) {
                    emptyList()
                } else {
                    val raw = stringArrayOrNull(obj.get("allowedHosts"))
                        ?: return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.allowedHosts: must be an array of strings")
                    if (raw.isEmpty() || raw.distinct().size != raw.size) {
                        return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.allowedHosts: must be non-empty without duplicates")
                    }
                    for (host in raw) {
                        bareHostProblem(host)?.let {
                            return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.allowedHosts: '$host' $it")
                        }
                    }
                    if (validation.url.host !in raw) {
                        return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: url host is not in allowedHosts")
                    }
                    raw
                }
                ExtensionSettingField.Url(key, label, default, allowedHosts)
            }
            "select" -> {
                if (obj.has("allowedHosts")) return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.allowedHosts: only allowed on url fields")
                val options = stringArrayOrNull(obj.get("options"))
                    ?: return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.options: missing or not an array of strings")
                if (options.isEmpty() || options.any { it.isBlank() || it.length > 128 } || options.distinct().size != options.size) {
                    return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.options: must be non-empty unique non-blank strings of at most 128 characters")
                }
                val default = stringOrNull(defaultElement)
                    ?: return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: select default must be a string")
                if (default !in options) {
                    return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: select default must be one of options")
                }
                ExtensionSettingField.Select(key, label, default, options)
            }
            "bool" -> {
                if (obj.has("allowedHosts")) return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.allowedHosts: only allowed on url fields")
                if (obj.has("options")) return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.options: only allowed on select fields")
                val primitive = defaultElement as? JsonPrimitive
                if (primitive == null || !primitive.isBoolean) {
                    return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: bool default must be a boolean")
                }
                ExtensionSettingField.Bool(key, label, primitive.asBoolean)
            }
            "number" -> {
                if (obj.has("allowedHosts")) return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.allowedHosts: only allowed on url fields")
                if (obj.has("options")) return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.options: only allowed on select fields")
                val primitive = defaultElement as? JsonPrimitive
                if (primitive == null || !primitive.isNumber) {
                    return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: number default must be a number")
                }
                val value = try {
                    primitive.asDouble
                } catch (_: Exception) {
                    return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: number default must be finite")
                }
                if (!value.isFinite()) {
                    return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.default: number default must be finite")
                }
                ExtensionSettingField.Number(key, label, value)
            }
            else -> return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings.type: unknown value '$type'")
        }
        if (out.any { it.key == field.key }) {
            return refused(ManifestRefusalReason.INVALID_SETTINGS, "settings: duplicate key '${field.key}'")
        }
        out.add(field)
        return null
    }

    private fun bareHostProblem(host: String): String? {
        if (host.isBlank()) return "must not be blank"
        if (host.length > 253) return "must be at most 253 characters"
        if (host.any { it.isWhitespace() }) return "must not contain whitespace"
        if ("://" in host) return "must be a bare hostname without a scheme"
        if (host.any { it in "/?#@:" }) return "must be a bare hostname without scheme, userinfo, port, or path"
        if (host.endsWith(".")) return "must not end with a dot"
        if (host == "localhost" || host.endsWith(".localhost")) return "must not be localhost"
        if (host.any { it in 'A'..'Z' }) return "must be lowercase"
        for (label in host.split('.')) {
            if (label.isEmpty()) return "must not contain empty labels"
            if (label.length > 63) return "labels must be at most 63 characters"
            if (label.startsWith("-") || label.endsWith("-")) return "labels must not start or end with '-'"
            if (!label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }) return "labels must contain only lowercase letters, digits, and '-'"
        }
        numericHostProblem(host)?.let { return it }
        if (ipv4Literal.matches(host)) {
            if (urlValidator.validateStructure("https://$host/") !is UrlValidation.Valid) {
                return "must not be an IP literal in a blocked range"
            }
        }
        return null
    }

    private val hexLabel = Regex("0[xX][0-9a-fA-F]+")

    // Syntactic only: resolvers interpret all-numeric hosts ("2130706433", "127.1", "0x7f000001") as IP literals.
    // A single trailing dot is dropped for analysis (OkHttp keeps it on URL hosts; bare hosts refuse it earlier).
    // Null for non-numeric hosts and for valid dotted quads, which the validator then range-checks.
    private fun numericHostProblem(host: String): String? {
        val labels = host.removeSuffix(".").split('.')
        if (labels.any { it.isEmpty() }) return null
        val isNumericLabel = { label: String -> label.all { it in '0'..'9' } || hexLabel.matches(label) }
        if (!labels.all(isNumericLabel)) return null
        val isDottedQuad = labels.size == 4 && labels.all { label ->
            label.all { it in '0'..'9' } && (label == "0" || !label.startsWith("0")) &&
                label.toIntOrNull()?.let { it in 0..255 } == true
        }
        return if (isDottedQuad) null else "must not be an abbreviated or malformed numeric IP literal"
    }

    private fun rawUrlHost(rawUrl: String): String? {
        val schemeEnd = rawUrl.indexOf("://")
        if (schemeEnd < 0) return null
        val authority = rawUrl.substring(schemeEnd + 3).takeWhile { it !in "/?#" }.substringAfterLast('@')
        if (authority.startsWith("[")) return null
        return authority.substringBefore(':')
    }

    private fun refused(reason: ManifestRefusalReason, message: String): ExtensionManifestResult.Refused =
        ExtensionManifestResult.Refused(reason, message)

    private fun reqString(obj: JsonObject, name: String): String? {
        val element = obj.get(name) ?: return null
        return stringOrNull(element)
    }

    private fun stringOrNull(element: JsonElement?): String? {
        val primitive = element as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.asString else null
    }

    private fun reqStringArray(obj: JsonObject, name: String): List<String>? {
        val element = obj.get(name) ?: return null
        return stringArrayOrNull(element)
    }

    private fun stringArrayOrNull(element: JsonElement?): List<String>? {
        val array = element as? JsonArray ?: return null
        val values = mutableListOf<String>()
        for (item in array) {
            values.add(stringOrNull(item) ?: return null)
        }
        return values
    }

    private fun reqIntegral(obj: JsonObject, name: String): Int? {
        val element = obj.get(name) as? JsonPrimitive ?: return null
        if (!element.isNumber) return null
        val long = try {
            element.asBigDecimal.longValueExact()
        } catch (_: ArithmeticException) {
            return null
        }
        if (long < Int.MIN_VALUE || long > Int.MAX_VALUE) return null
        return long.toInt()
    }
}