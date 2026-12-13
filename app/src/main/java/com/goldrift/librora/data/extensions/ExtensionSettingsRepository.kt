package com.goldrift.librora.data.extensions

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.core.network.UrlValidation
import java.util.Locale
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

sealed interface ExtensionSettingsWriteResult {
    data class Written(val values: Map<String, Any?>) : ExtensionSettingsWriteResult

    data class Refused(val reason: String) : ExtensionSettingsWriteResult
}

/**
 * Per-source settings validated against the manifest schema.
 * Keys are "extension_settings.<sourceId>.<fieldKey>"; keys are only ever
 * constructed from (sourceId, manifest field key) pairs, so dotted reverse-DNS
 * ids are unambiguous in practice.
 */
class ExtensionSettingsRepository(private val dataStore: DataStore<Preferences>) {

    // validateStructure never resolves DNS, so value checks stay offline.
    private val urlValidator = SourceUrlValidator { emptyList() }

    suspend fun values(sourceId: SourceId, manifest: ExtensionManifest): Map<String, Any?> {
        val stored = dataStore.data.first().asMap()
        val result = LinkedHashMap<String, Any?>()
        for (field in manifest.settings) {
            val raw = stored[stringKey(sourceId, field.key)]
            result[field.key] = when (field) {
                is ExtensionSettingField.Text -> raw as? String ?: field.default
                is ExtensionSettingField.Url -> (raw as? String)?.takeIf { validUrl(field, it) } ?: field.default
                is ExtensionSettingField.Select -> (raw as? String)?.takeIf { it in field.options } ?: field.default
                is ExtensionSettingField.Bool -> raw as? Boolean ?: field.default
                is ExtensionSettingField.Number ->
                    (raw as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: field.default
            }
        }
        return result
    }

    suspend fun getValue(sourceId: SourceId, manifest: ExtensionManifest, key: String): Any? =
        values(sourceId, manifest)[key]

    suspend fun setValues(
        sourceId: SourceId,
        manifest: ExtensionManifest,
        newValues: Map<String, Any?>,
    ): ExtensionSettingsWriteResult {
        val fields = manifest.settings.associateBy { it.key }
        val applied = LinkedHashMap<String, Any?>()
        for ((key, value) in newValues) {
            val field = fields[key]
                ?: return ExtensionSettingsWriteResult.Refused("unknown setting key: $key")
            val normalized = when (field) {
                is ExtensionSettingField.Text -> value as? String
                    ?: return ExtensionSettingsWriteResult.Refused("$key: text value must be a string")
                is ExtensionSettingField.Url -> (value as? String)?.takeIf { validUrl(field, it) }
                    ?: return ExtensionSettingsWriteResult.Refused("$key: invalid url value")
                is ExtensionSettingField.Select -> (value as? String)?.takeIf { it in field.options }
                    ?: return ExtensionSettingsWriteResult.Refused("$key: value must be one of ${field.options}")
                is ExtensionSettingField.Bool -> value as? Boolean
                    ?: return ExtensionSettingsWriteResult.Refused("$key: bool value must be a boolean")
                is ExtensionSettingField.Number -> (value as? Number)?.toDouble()?.takeIf { it.isFinite() }
                    ?: return ExtensionSettingsWriteResult.Refused("$key: number value must be finite")
            }
            applied[key] = normalized
        }
        dataStore.edit { prefs ->
            for ((key, value) in applied) {
                when (value) {
                    is String -> prefs[stringKey(sourceId, key)] = value
                    is Boolean -> prefs[booleanKey(sourceId, key)] = value
                    is Double -> prefs[doubleKey(sourceId, key)] = value
                    else -> Unit
                }
            }
        }
        return ExtensionSettingsWriteResult.Written(applied)
    }

    /** Unvalidated stored string (backup/legacy read path). */
    suspend fun rawValue(sourceId: SourceId, fieldKey: String): String? =
        dataStore.data.first().asMap()[stringKey(sourceId, fieldKey)] as? String

    /**
     * One-way migration of the legacy sources.abb_base_url value: a present value
     * is validated against the ABB manifest's baseUrl field and copied if valid,
     * then the legacy key is always cleared. Absent legacy key is a no-op, so a
     * second call never overwrites a user-changed baseUrl. Runs from the store's
     * onInstalled hook (S11.4 subtask 5).
     */
    suspend fun migrateLegacyAbbBaseUrl(manifest: ExtensionManifest) {
        if (manifest.id != SourceId.ABB) return
        val stored = dataStore.data.first().asMap()
        if (!stored.containsKey(LEGACY_ABB_BASE_URL_KEY)) return
        val raw = stored[LEGACY_ABB_BASE_URL_KEY] as? String
        if (raw == null) {
            // Corrupt non-String value under the legacy key: clear it so migration does not retry forever.
            dataStore.edit { it.remove(LEGACY_ABB_BASE_URL_KEY) }
            return
        }
        val field = manifest.settings.filterIsInstance<ExtensionSettingField.Url>()
            .firstOrNull { it.key == ABB_BASE_URL_FIELD_KEY }
        val copy = if (field != null && validUrl(field, raw)) raw else null
        dataStore.edit { prefs ->
            prefs.remove(LEGACY_ABB_BASE_URL_KEY)
            if (copy != null) prefs[stringKey(SourceId.ABB, ABB_BASE_URL_FIELD_KEY)] = copy
        }
    }

    /**
     * Backup-import path (S11.4 subtask 5): validates against the legacy ABB host
     * policy (HTTPS, standard port, no userinfo, allowlisted audiobookbay hosts)
     * and writes the ABB baseUrl extension setting, so a v1 backup restores even
     * before the ABB extension is installed. Blank is refused.
     */
    suspend fun setLegacyAbbBaseUrl(value: String): ExtensionSettingsWriteResult {
        if (value.isBlank()) {
            return ExtensionSettingsWriteResult.Refused("baseUrl: must not be blank")
        }
        val refusal = legacyAbbBaseUrlRefusal(value.trim())
        if (refusal != null) {
            return ExtensionSettingsWriteResult.Refused("baseUrl: invalid ABB base url ($refusal)")
        }
        val stored = value.trim()
        dataStore.edit { it[stringKey(SourceId.ABB, ABB_BASE_URL_FIELD_KEY)] = stored }
        return ExtensionSettingsWriteResult.Written(mapOf(ABB_BASE_URL_FIELD_KEY to stored))
    }

    // Legacy ABB base-URL policy, kept for backup compatibility after the Kotlin
    // ABB adapter was deleted in the S11.7 cutover. Returns the refusal reason name.
    private fun legacyAbbBaseUrlRefusal(candidate: String): String? {
        if (hasUserInfo(candidate)) return "USERINFO_PRESENT"
        val url = candidate.toHttpUrlOrNull() ?: return "MALFORMED_URL"
        if (!url.isHttps) return "NOT_HTTPS"
        if (url.port != HTTPS_PORT) return "NON_STANDARD_PORT"
        if (url.host.isEmpty()) return "EMPTY_HOST"
        if (url.host.lowercase(Locale.ROOT) !in LEGACY_ABB_ALLOWED_HOSTS) return "HOST_NOT_ALLOWED"
        return null
    }

    private fun hasUserInfo(rawUrl: String): Boolean {
        val schemeEnd = rawUrl.indexOf("://")
        if (schemeEnd < 0) return false
        val authorityStart = schemeEnd + 3
        var authorityEnd = authorityStart
        while (authorityEnd < rawUrl.length && rawUrl[authorityEnd] !in AUTHORITY_TERMINATORS) {
            authorityEnd++
        }
        return '@' in rawUrl.substring(authorityStart, authorityEnd)
    }

    private fun validUrl(field: ExtensionSettingField.Url, raw: String): Boolean {
        val validation = urlValidator.validateStructure(raw)
        if (validation !is UrlValidation.Valid) return false
        if (numericHostBlocked(raw, validation.url.host)) return false
        if (field.allowedHosts.isNotEmpty()) {
            val host = validation.url.host.lowercase(Locale.ROOT)
            val allowed = field.allowedHosts.map { it.lowercase(Locale.ROOT) }.toSet()
            if (host !in allowed) return false
        }
        return true
    }

    // Mirrors the manifest parser: abbreviated numeric hosts and trailing-dot
    // dotted quads must not slip past the validator's literal checks.
    private fun numericHostBlocked(raw: String, canonicalHost: String): Boolean {
        val hosts = listOfNotNull(canonicalHost, rawUrlHost(raw)).distinct()
        for (host in hosts) {
            val stripped = host.removeSuffix(".")
            if (stripped != host && IPV4_LITERAL.matches(stripped) &&
                urlValidator.validateStructure("https://$stripped/") !is UrlValidation.Valid
            ) {
                return true
            }
            if (isAbbreviatedNumericHost(stripped)) return true
        }
        return false
    }

    private fun isAbbreviatedNumericHost(host: String): Boolean {
        val labels = host.split('.')
        if (labels.isEmpty() || labels.any { it.isEmpty() }) return false
        val numeric = { label: String -> label.all { it in '0'..'9' } || HEX_LABEL.matches(label) }
        if (!labels.all(numeric)) return false
        val dottedQuad = labels.size == 4 && labels.all { label ->
            label.all { it in '0'..'9' } && (label == "0" || !label.startsWith("0")) &&
                label.toIntOrNull()?.let { it in 0..255 } == true
        }
        return !dottedQuad
    }

    private fun rawUrlHost(rawUrl: String): String? {
        val schemeEnd = rawUrl.indexOf("://")
        if (schemeEnd < 0) return null
        val authority = rawUrl.substring(schemeEnd + 3).takeWhile { it !in "/?#" }.substringAfterLast('@')
        if (authority.startsWith("[")) return null
        return authority.substringBefore(':')
    }

    private fun stringKey(sourceId: SourceId, fieldKey: String) =
        stringPreferencesKey(keyName(sourceId, fieldKey))

    private fun booleanKey(sourceId: SourceId, fieldKey: String) =
        booleanPreferencesKey(keyName(sourceId, fieldKey))

    private fun doubleKey(sourceId: SourceId, fieldKey: String) =
        doublePreferencesKey(keyName(sourceId, fieldKey))

    private fun keyName(sourceId: SourceId, fieldKey: String) =
        "extension_settings.${sourceId.value}.$fieldKey"

    private companion object {
        const val HTTPS_PORT = 443
        const val AUTHORITY_TERMINATORS = "/?#"
        val LEGACY_ABB_ALLOWED_HOSTS = setOf("audiobookbay.lu", "www.audiobookbay.lu")
        const val ABB_BASE_URL_FIELD_KEY = "baseUrl"
        val LEGACY_ABB_BASE_URL_KEY = stringPreferencesKey("sources.abb_base_url")
        val IPV4_LITERAL = Regex("""\d{1,3}(\.\d{1,3}){3}""")
        val HEX_LABEL = Regex("0[xX][0-9a-fA-F]+")
    }
}