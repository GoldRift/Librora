package com.goldrift.librora.data.extensions

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.goldrift.librora.core.network.UrlValidation
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.flow.first
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

data class PinnedRepoKey(
    val keyId: String,
    val publicKeyDer: ByteArray,
    val fingerprint: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PinnedRepoKey) return false
        return keyId == other.keyId &&
            fingerprint == other.fingerprint &&
            publicKeyDer.contentEquals(other.publicKeyDer)
    }

    override fun hashCode(): Int {
        var result = keyId.hashCode()
        result = 31 * result + publicKeyDer.contentHashCode()
        result = 31 * result + fingerprint.hashCode()
        return result
    }
}

class RepoTrustStore(
    private val dataStore: DataStore<Preferences>,
    private val urlPolicy: RepoUrlPolicy = RepoUrlPolicy(),
) {

    suspend fun repos(): List<String> {
        val raw = dataStore.data.first()[REPOS_KEY] as? String ?: return emptyList()
        return try {
            val parsed = JsonParser.parseString(raw)
            if (!parsed.isJsonArray) return emptyList()
            parsed.asJsonArray.filter { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                .map { it.asString }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Structural validation only (HTTPS, no userinfo, port 443, literal-address checks);
     * DNS is not resolved so offline adds work. Fetch-time validation in the transport
     * re-checks resolved addresses before any request.
     */
    suspend fun addRepo(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val canonical = when (val validation = urlPolicy.validateStructure(trimmed)) {
            is UrlValidation.Valid -> validation.url.toString()
            is UrlValidation.Refused -> return false
        }
        if (canonical in repos()) return false
        dataStore.edit { prefs ->
            val current = readRepos(prefs)
            prefs[REPOS_KEY] = writeRepos(current + canonical)
        }
        return true
    }

    suspend fun removeRepo(url: String) {
        val canonical = canonicalOrRaw(url)
        dataStore.edit { prefs ->
            val current = readRepos(prefs)
            prefs[REPOS_KEY] = writeRepos(current.filter { it != canonical && it != url.trim() })
            prefs.remove(lastCheckKey(canonical))
            prefs.remove(lastCheckKey(url.trim()))
        }
    }

    suspend fun lastCheckAt(url: String): Long? {
        val prefs = dataStore.data.first()
        return (prefs[lastCheckKey(canonicalOrRaw(url))] as? Long)
            ?: (prefs[lastCheckKey(url.trim())] as? Long)
    }

    suspend fun recordCheckAt(url: String, atMillis: Long) {
        dataStore.edit { it[lastCheckKey(canonicalOrRaw(url))] = atMillis }
    }

    suspend fun pinnedKey(keyId: String): PinnedRepoKey? {
        if (keyId.isBlank()) return null
        val raw = dataStore.data.first()[pinnedKeyPrefKey(keyId)] as? String ?: return null
        val der = try {
            decodeBase64(raw)
        } catch (_: Exception) {
            return null
        } ?: return null
        parseEcPublicKey(der) ?: return null
        return PinnedRepoKey(keyId, der.copyOf(), fingerprintOf(der))
    }

    /**
     * Pins [publicKeyDer] under [keyId]. Throws IllegalArgumentException for a blank
     * keyId or a DER blob that is not a decodable EC public key (X509 SPKI).
     */
    suspend fun pinKey(keyId: String, publicKeyDer: ByteArray): PinnedRepoKey {
        require(keyId.isNotBlank()) { "keyId must not be blank" }
        parseEcPublicKey(publicKeyDer)
            ?: throw IllegalArgumentException("invalid public key")
        val stored = publicKeyDer.copyOf()
        dataStore.edit { it[pinnedKeyPrefKey(keyId)] = Base64.getEncoder().encodeToString(stored) }
        return PinnedRepoKey(keyId, stored, fingerprintOf(stored))
    }

    private fun canonicalOrRaw(url: String): String {
        val trimmed = url.trim()
        return when (val validation = urlPolicy.validateStructure(trimmed)) {
            is UrlValidation.Valid -> validation.url.toString()
            is UrlValidation.Refused -> trimmed
        }
    }

    private fun readRepos(prefs: Preferences): List<String> {
        val raw = prefs[REPOS_KEY] as? String ?: return emptyList()
        return try {
            val parsed = JsonParser.parseString(raw)
            if (!parsed.isJsonArray) return emptyList()
            parsed.asJsonArray.filter { it.isJsonPrimitive && (it.asJsonPrimitive as JsonPrimitive).isString }
                .map { it.asString }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeRepos(repos: List<String>): String {
        val array = com.google.gson.JsonArray()
        for (repo in repos) array.add(JsonPrimitive(repo))
        return array.toString()
    }

    private fun lastCheckKey(url: String) = longPreferencesKey("repo.last_check." + sha256Hex(url.toByteArray(Charsets.UTF_8)))

    private fun pinnedKeyPrefKey(keyId: String) =
        stringPreferencesKey("repo.pinned_key." + sha256Hex(keyId.toByteArray(Charsets.UTF_8)))

    companion object {
        // Pinned in S11.7 to the official extensions repo key (keyId "official-1").
        // First use still returns NeedsConfirmation; the user confirms, then confirmKey pins it.
        const val OFFICIAL_REPO_FINGERPRINT: String = "6eeaa14df14864525fd9327b5351e0a925c710188501459a6decc5b84d2842b7"

        private val REPOS_KEY = stringPreferencesKey("repo.repos")

        fun fingerprintOf(der: ByteArray): String = sha256Hex(der)

        internal fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        internal fun parseEcPublicKey(der: ByteArray): PublicKey? {
            if (der.isEmpty()) return null
            val key = try {
                KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
            } catch (_: Exception) {
                return null
            }
            return if (key.algorithm == "EC") key else null
        }

        internal fun decodeBase64(value: String): ByteArray? {
            return try {
                Base64.getDecoder().decode(value)
            } catch (_: Exception) {
                try {
                    Base64.getUrlDecoder().decode(value)
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
}
