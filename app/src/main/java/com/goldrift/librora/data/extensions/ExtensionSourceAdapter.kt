package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.network.ChallengeSignal
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.sources.FilterDimension
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import java.math.BigDecimal
import java.time.Duration
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Host-side adapter for a JS source. Every JS return value is untrusted: items are rebuilt
// through SourceItem invariants, outcomes map onto the SourceResult taxonomy without echoing
// untrusted values into reasons, and resolved download URLs are revalidated structurally.
class ExtensionSourceAdapter(
    val manifest: ExtensionManifest,
    private val script: String,
    private val runtime: JsRuntime,
    private val cookieJar: ExtensionCookieJar = ExtensionCookieJar(),
    private val settingsValues: Map<String, Any?> = defaultSettingsValues(manifest),
) : SourceAdapter {

    override val sourceId = manifest.id
    override val capabilities = manifest.capabilities.mapNotNull { it.toSourceCapability() }.toSet()
    override val searchFilterDimensions: Set<FilterDimension> = manifest.filters

    private suspend fun invoke(entry: String, request: Map<String, Any?>): Any? =
        runtime.call(JsExtensionContext(manifest, script, settingsValues, cookieJar), entry, request)

    // Single exception boundary: timeouts surface as typed Error causes, cancellation always
    // propagates, and any other JS failure becomes an Error with a redacted message.
    private suspend fun call(
        entry: String,
        request: Map<String, Any?>,
        handle: (Any?) -> SourceResult,
    ): SourceResult = try {
        handle(invoke(entry, request))
    } catch (e: TimeoutCancellationException) {
        SourceResult.Error(e)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SourceResult.Error(IllegalStateException(Redactor.redactText(e.message ?: "JS source error")))
    }

    override suspend fun search(request: SourceSearchRequest): SourceResult {
        if (!supports(SourceCapability.SEARCH)) {
            return SourceResult.Refused(manifest.id.value + " does not declare search")
        }
        val filtersMap = buildMap<String, Any?> {
            if (FilterDimension.MEDIA_TYPE in manifest.filters) {
                put("mediaTypes", request.filters.mediaTypes.map { it.storageValue })
            }
            if (FilterDimension.FORMAT in manifest.filters) {
                put("formats", request.filters.formats.map { it.storageValue })
            }
            if (FilterDimension.LANGUAGE in manifest.filters) {
                put("languages", request.filters.languages.toList())
            }
            if (FilterDimension.YEAR in manifest.filters) {
                put("years", request.filters.years.toList())
            }
            if (FilterDimension.SOURCE in manifest.filters) {
                put("sourceIds", request.filters.sourceIds.map { it.value })
            }
        }
        val jsRequest = mapOf<String, Any?>(
            "query" to request.query,
            "page" to request.page,
            "filters" to filtersMap,
        )
        return call("search", jsRequest) { raw ->
            when (raw) {
                is List<*> -> if (raw.isEmpty()) SourceResult.Empty else buildItemsResult(raw, request.page)
                // A page that arrived but yielded no readable cards is degraded, not empty:
                // SearchOrchestrator turns Success(empty) into SourceDegraded.
                is Map<*, *> -> if ((raw as? Map<*, *>)?.get("outcome") == "degraded") {
                    SourceResult.Success(emptyList(), request.page)
                } else outcomeResult(raw)
                    ?: SourceResult.Error(IllegalStateException("JS search must return an array or outcome object"))
                else -> noUsableResult()
            }
        }
    }

    override suspend fun detail(item: SourceItem): SourceResult {
        if (!supports(SourceCapability.DETAIL)) {
            return SourceResult.Refused(manifest.id.value + " does not declare detail")
        }
        // Null-valued optionals are omitted from the request; scalars present on the item are sent.
        val jsRequest = buildMap<String, Any?> {
            put("sourceRef", item.sourceRef)
            put("sourceUrl", item.sourceUrl)
            put("title", item.title)
            item.author?.let { put("author", it) }
            item.description?.let { put("description", it) }
            item.coverUrl?.let { put("coverUrl", it) }
            item.language?.let { put("language", it) }
            item.year?.let { put("year", it) }
            item.publisher?.let { put("publisher", it) }
            put("mediaType", item.mediaType.storageValue)
            item.format?.let { put("format", it.storageValue) }
            item.sizeBytes?.let { put("sizeBytes", it) }
            put("hashType", item.hashType.storageValue)
            item.hashValue?.let { put("hashValue", it) }
        }
        return call("detail", jsRequest) { raw ->
            when (raw) {
                is List<*> -> if (raw.isEmpty()) SourceResult.Refused("JS detail returned no item") else buildItemsResult(raw, 1)
                is Map<*, *> -> outcomeResult(raw) ?: when (val built = buildItem(raw)) {
                    is BuiltItem.Ok -> SourceResult.Success(listOf(built.item), 1)
                    is BuiltItem.Invalid -> SourceResult.Refused(built.reason)
                }
                else -> noUsableResult()
            }
        }
    }

    override suspend fun resolveDownload(target: SourceResolutionTarget): SourceResult {
        if (!supports(SourceCapability.DOWNLOAD)) {
            return SourceResult.Refused(manifest.id.value + " does not declare resolveDownload")
        }
        val jsRequest = mapOf<String, Any?>(
            "sourceRef" to target.sourceRef,
            "sourceUrl" to target.sourceUrl,
        )
        return call("resolveDownload", jsRequest) { raw ->
            when (raw) {
                is Map<*, *> -> outcomeResult(raw) ?: resolveDownloadMap(raw)
                else -> noUsableResult()
            }
        }
    }

    override suspend fun resolveTorrent(target: SourceResolutionTarget): SourceResult {
        if (!supports(SourceCapability.TORRENT)) {
            return SourceResult.Refused(manifest.id.value + " does not declare resolveTorrent")
        }
        val jsRequest = mapOf<String, Any?>(
            "sourceRef" to target.sourceRef,
            "sourceUrl" to target.sourceUrl,
        )
        return call("resolveTorrent", jsRequest) { raw ->
            when (raw) {
                is Map<*, *> -> outcomeResult(raw) ?: resolveTorrentMap(raw)
                else -> noUsableResult()
            }
        }
    }

    private fun noUsableResult(): SourceResult =
        SourceResult.Error(IllegalStateException("JS entry returned no usable result"))

    private fun buildItemsResult(list: List<*>, page: Int): SourceResult {
        val items = mutableListOf<SourceItem>()
        for (element in list) {
            when (val built = buildItem(element)) {
                is BuiltItem.Ok -> items += built.item
                is BuiltItem.Invalid -> return SourceResult.Refused(built.reason)
            }
        }
        return SourceResult.Success(items, page)
    }

    private fun resolveDownloadMap(map: Map<*, *>): SourceResult {
        val m = map.stringKeys()
        val urlRaw = m["url"] ?: return SourceResult.Refused("resolved download URL refused: missing")
        if (urlRaw !is String) return SourceResult.Refused("resolved download URL refused: malformed")
        val parsed = urlRaw.toHttpUrlOrNull() ?: return SourceResult.Refused("resolved download URL refused: malformed")
        if (hasUserInfo(urlRaw)) return SourceResult.Refused("resolved download URL refused: userinfo not allowed")
        if (!parsed.isHttps) return SourceResult.Refused("resolved download URL refused: not HTTPS")
        if (parsed.port != 443) return SourceResult.Refused("resolved download URL refused: port must be 443")
        val allowedHosts = manifest.hosts.map { it.lowercase(Locale.ROOT) }.toSet()
        if (parsed.host.lowercase(Locale.ROOT) !in allowedHosts) {
            return SourceResult.Refused("resolved download URL refused: host not in manifest")
        }
        val fileName = when (val raw = m["fileName"]) {
            null -> null
            is String -> raw.takeIf { it.isNotBlank() }
            else -> return SourceResult.Refused("resolved download fileName malformed")
        }
        val sizeBytes = when (val raw = m["sizeBytes"]) {
            null -> null
            is Number -> raw.integralLong()?.takeIf { it >= 0 }
                ?: return SourceResult.Refused("resolved download sizeBytes malformed")
            else -> return SourceResult.Refused("resolved download sizeBytes malformed")
        }
        val headers = when (val raw = m["headers"]) {
            null -> emptyMap()
            is Map<*, *> -> {
                val out = LinkedHashMap<String, String>()
                for ((key, value) in raw) {
                    if (key !is String || value !is String) {
                        return SourceResult.Refused("resolved download headers malformed")
                    }
                    out[key] = value
                }
                out
            }
            else -> return SourceResult.Refused("resolved download headers malformed")
        }
        return SourceResult.Resolved(SourceResolution.Download(urlRaw, fileName, sizeBytes, headers))
    }

    private fun resolveTorrentMap(map: Map<*, *>): SourceResult {
        val m = map.stringKeys()
        val infoHashRaw = m["infoHash"]
        val magnetRaw = m["magnetUri"]
        if (infoHashRaw == null && magnetRaw == null) {
            return SourceResult.Refused("resolved torrent hash missing")
        }
        val mediaForValidation = if (MediaType.AUDIOBOOK in manifest.mediaTypes) MediaType.AUDIOBOOK else MediaType.EBOOK
        fun validated(hash: String): String? = try {
            ContentKey.btih(mediaForValidation, hash).infoHash
        } catch (e: IllegalArgumentException) {
            null
        }
        val fromInfoHash: String? = if (infoHashRaw == null) null else {
            if (infoHashRaw !is String) return SourceResult.Refused("resolved torrent info hash invalid")
            validated(infoHashRaw) ?: return SourceResult.Refused("resolved torrent info hash invalid")
        }
        val fromMagnet: String? = if (magnetRaw == null) null else {
            if (magnetRaw !is String) return SourceResult.Refused("resolved torrent magnet URI invalid")
            val match = MAGNET_HEX.find(magnetRaw) ?: return SourceResult.Refused("resolved torrent magnet URI invalid")
            validated(match.groupValues[1]) ?: return SourceResult.Refused("resolved torrent magnet URI invalid")
        }
        if (fromInfoHash != null && fromMagnet != null && fromInfoHash != fromMagnet) {
            return SourceResult.Refused("resolved torrent hashes disagree")
        }
        val hash = fromInfoHash ?: fromMagnet ?: return SourceResult.Refused("resolved torrent hash missing")
        // Preserve the source's display name: rebuild via MagnetUri from the dn parameter the
        // source supplied (validated above against the hash), dropping any other parameters.
        val dn = (magnetRaw as? String)?.split("&")?.firstOrNull { it.startsWith("dn=") }?.substring(3)
            ?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8.name()) }
        val magnet = dn?.let { com.goldrift.librora.core.model.MagnetUri.btih(hash, it) }
            ?: "magnet:?xt=urn:btih:" + hash
        return SourceResult.Resolved(SourceResolution.Torrent(hash, magnet))
    }

    // Outcome keys are checked before item/download interpretation, in bridge-then-outcome order.
    private fun outcomeResult(rawMap: Map<*, *>): SourceResult? {
        val m = rawMap.stringKeys()
        if (m.containsKey("challenge")) {
            return parseChallenge(m["challenge"])?.let { SourceResult.Blocked(it) }
                ?: SourceResult.Error(IllegalStateException("JS challenge invalid"))
        }
        if (m.containsKey("outcome")) {
            val outcome = m["outcome"]
            if (outcome !is String) return SourceResult.Error(IllegalStateException("JS outcome must be a string"))
            return when (outcome) {
                "empty" -> SourceResult.Empty
                "blocked" -> parseChallenge(m["challenge"])?.let { SourceResult.Blocked(it) }
                    ?: SourceResult.Error(IllegalStateException("JS blocked outcome missing challenge"))
                "rateLimited" -> rateLimitedResult(m)
                "refused" -> SourceResult.Refused(redactedReason(m, manifest.id.value + " refused"))
                "error" -> SourceResult.Error(IllegalStateException(redactedMessage(m)))
                else -> SourceResult.Refused("JS source returned unknown outcome")
            }
        }
        if (m.containsKey("rateLimited")) return rateLimitedResult(m)
        if (m.containsKey("refused")) return SourceResult.Refused(redactedReason(m, "refused"))
        if (m.containsKey("error")) return SourceResult.Error(IllegalStateException(redactedMessage(m)))
        return null
    }

    private fun parseChallenge(raw: Any?): ChallengeSignal? {
        val m = (raw as? Map<*, *>)?.stringKeys() ?: return null
        val providerName = m["provider"] as? String ?: return null
        val provider = ChallengeProvider.entries.firstOrNull { it.name.equals(providerName, ignoreCase = true) } ?: return null
        val marker = (m["marker"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val solvable = when (val v = m["solvable"]) {
            null -> false
            is Boolean -> v
            else -> return null
        }
        return ChallengeSignal(provider, marker, solvable)
    }

    private fun rateLimitedResult(m: Map<String, Any?>): SourceResult {
        val nested = m["rateLimited"]
        val millisRaw: Any? = when (nested) {
            is Map<*, *> -> nested.stringKeys()["retryAfterMillis"] ?: m["retryAfterMillis"]
            is Number -> nested
            else -> m["retryAfterMillis"]
        }
        if (millisRaw == null) return SourceResult.RateLimited(null)
        if (millisRaw !is Number) return SourceResult.Error(IllegalStateException("JS rateLimited retryAfterMillis invalid"))
        val millis = millisRaw.integralLong()
            ?: return SourceResult.Error(IllegalStateException("JS rateLimited retryAfterMillis invalid"))
        return SourceResult.RateLimited(Duration.ofMillis(millis))
    }

    private fun redactedReason(m: Map<String, Any?>, defaultReason: String): String {
        val reason = when (val direct = m["reason"]) {
            is String -> direct
            else -> when (val refused = m["refused"]) {
                is Map<*, *> -> refused.stringKeys()["reason"] as? String
                is String -> refused
                else -> null
            }
        } ?: defaultReason
        return Redactor.redactText(reason)
    }

    private fun redactedMessage(m: Map<String, Any?>): String {
        val message = (m["message"] as? String)
            ?: (m["error"] as? Map<*, *>)?.stringKeys()?.get("message") as? String
            ?: (m["error"] as? String)
            ?: "JS source error"
        return Redactor.redactText(message)
    }

    private sealed interface BuiltItem {
        data class Ok(val item: SourceItem) : BuiltItem
        data class Invalid(val reason: String) : BuiltItem
    }

    private class InvalidItemException(val reason: String) : Exception(reason)

    private fun buildItem(raw: Any?): BuiltItem {
        if (raw !is Map<*, *>) return BuiltItem.Invalid("JS item invalid: item must be an object")
        val m = raw.stringKeys()
        fun invalid(reason: String): Nothing = throw InvalidItemException("JS item invalid: " + reason)
        fun requiredString(name: String, blankReason: String): String {
            val v = m[name] ?: invalid("missing " + name)
            if (v !is String) invalid(name + " must be a string")
            if (v.isBlank()) invalid(blankReason)
            return v
        }
        fun optionalString(name: String): String? {
            val v = m[name] ?: return null
            if (v !is String) invalid(name + " must be a string")
            return v.takeIf { it.isNotBlank() }
        }
        return try {
            val sourceRef = requiredString("sourceRef", "invalid sourceRef")
            if (sourceRef.any { it == ':' || it.isWhitespace() }) invalid("invalid sourceRef")
            val sourceUrl = requiredString("sourceUrl", "blank sourceUrl")
            val title = requiredString("title", "blank title")

            val author = optionalString("author")
            val description = optionalString("description")
            val coverUrl = optionalString("coverUrl")
            val language = optionalString("language")
            val publisher = optionalString("publisher")

            val year: Int? = when (val v = m["year"]) {
                null -> null
                is Number -> {
                    val n = v.integralLong() ?: invalid("invalid year")
                    if (n <= 0 || n > Int.MAX_VALUE) invalid("invalid year")
                    n.toInt()
                }
                else -> invalid("invalid year")
            }
            val sizeBytes: Long? = when (val v = m["sizeBytes"]) {
                null -> null
                is Number -> {
                    val n = v.integralLong() ?: invalid("invalid sizeBytes")
                    if (n < 0) invalid("invalid sizeBytes")
                    n
                }
                else -> invalid("invalid sizeBytes")
            }
            val mediaType: MediaType = when (val v = m["mediaType"]) {
                null -> manifest.mediaTypes.singleOrNull()
                    ?: if (MediaType.EBOOK in manifest.mediaTypes) MediaType.EBOOK else manifest.mediaTypes.first()
                is String -> MediaType.entries.firstOrNull {
                    it.storageValue.equals(v, ignoreCase = true) || it.name.equals(v, ignoreCase = true)
                } ?: invalid("unknown mediaType")
                else -> invalid("invalid mediaType")
            }
            val format: AssetFormat? = when (val v = m["format"]) {
                null -> null
                is String -> AssetFormat.entries.firstOrNull {
                    it.storageValue.equals(v, ignoreCase = true) || it.name.equals(v, ignoreCase = true)
                } ?: invalid("unknown format")
                else -> invalid("invalid format")
            }

            val parsedHashType: HashType? = when (val v = m["hashType"]) {
                null -> null
                is String -> HashType.entries.firstOrNull {
                    it.storageValue.equals(v, ignoreCase = true) || it.name.equals(v, ignoreCase = true)
                } ?: invalid("unknown hashType")
                else -> invalid("invalid hashType")
            }
            val hashValueRaw: String? = when (val v = m["hashValue"]) {
                null -> null
                is String -> v.takeIf { it.isNotBlank() }
                else -> invalid("invalid hashValue")
            }
            val hashType: HashType
            val hashValue: String?
            when (parsedHashType) {
                HashType.MD5 -> {
                    val hv = hashValueRaw ?: invalid("missing hash for MD5")
                    if (!MD5_HEX.matches(hv)) invalid("invalid hashValue")
                    hashType = HashType.MD5; hashValue = hv.lowercase(Locale.ROOT)
                }
                HashType.BTIH -> {
                    val hv = hashValueRaw ?: invalid("missing hash for BTIH")
                    if (!BTIH_HEX.matches(hv)) invalid("invalid hashValue")
                    hashType = HashType.BTIH; hashValue = hv.lowercase(Locale.ROOT)
                }
                HashType.NONE -> {
                    if (hashValueRaw != null) invalid("hashValue present for NONE")
                    hashType = HashType.NONE; hashValue = null
                }
                null -> {
                    val hv = hashValueRaw
                    if (hv == null) {
                        hashType = HashType.NONE; hashValue = null
                    } else if (MD5_HEX.matches(hv)) {
                        hashType = HashType.MD5; hashValue = hv.lowercase(Locale.ROOT)
                    } else if (BTIH_HEX.matches(hv)) {
                        hashType = HashType.BTIH; hashValue = hv.lowercase(Locale.ROOT)
                    } else {
                        invalid("invalid hashValue")
                    }
                }
            }
            BuiltItem.Ok(
                SourceItem(
                    sourceId = manifest.id,
                    sourceRef = sourceRef,
                    sourceUrl = sourceUrl,
                    title = title,
                    author = author,
                    description = description,
                    coverUrl = coverUrl,
                    language = language,
                    year = year,
                    publisher = publisher,
                    mediaType = mediaType,
                    format = format,
                    sizeBytes = sizeBytes,
                    hashType = hashType,
                    hashValue = hashValue,
                ),
            )
        } catch (e: InvalidItemException) {
            BuiltItem.Invalid(e.reason)
        } catch (e: IllegalArgumentException) {
            BuiltItem.Invalid("JS item invalid: invalid hashValue")
        }
    }

    private fun Map<*, *>.stringKeys(): Map<String, Any?> = entries.associate { it.key.toString() to it.value }

    private fun Number.integralLong(): Long? = try {
        BigDecimal(toString()).longValueExact()
    } catch (e: Exception) {
        null
    }

    private fun hasUserInfo(rawUrl: String): Boolean {
        val schemeEnd = rawUrl.indexOf("://")
        val authorityStart = when {
            schemeEnd >= 0 -> schemeEnd + 3
            rawUrl.startsWith("//") -> 2
            else -> return false
        }
        val authority = rawUrl.substring(authorityStart).takeWhile { it !in "/?#" }
        return '@' in authority
    }

    companion object {
        fun defaultSettingsValues(manifest: ExtensionManifest): Map<String, Any?> =
            manifest.settings.associate { field ->
                field.key to when (field) {
                    is ExtensionSettingField.Text -> field.default
                    is ExtensionSettingField.Url -> field.default
                    is ExtensionSettingField.Select -> field.default
                    is ExtensionSettingField.Bool -> field.default
                    is ExtensionSettingField.Number -> field.default
                }
            }

        private val MD5_HEX = Regex("^[0-9a-fA-F]{32}$")
        private val BTIH_HEX = Regex("^[0-9a-fA-F]{40}$")
        private val MAGNET_HEX = Regex("urn:btih:([0-9a-fA-F]{40})")
    }
}