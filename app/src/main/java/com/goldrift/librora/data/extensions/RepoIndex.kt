package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.model.SourceId
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.security.Signature
import java.util.Base64
import java.util.Locale

data class RepoIndex(
    val generatedAt: Long,
    val sources: List<RepoIndexSource>,
    val disabled: List<SourceId>,
)

data class RepoIndexSource(
    val id: SourceId,
    val version: SemVer,
    val fileUrl: String,
    val size: Long,
    val sha256: String,
)

enum class RepoIndexRefusalReason {
    MALFORMED_ENVELOPE,
    MALFORMED_INDEX,
    BAD_SIGNATURE,
    MISSING_KEY_MATERIAL,
}

sealed interface RepoIndexVerification {
    class Verified(
        val index: RepoIndex,
        val keyId: String,
        val fingerprint: String,
        val publicKeyDer: ByteArray,
    ) : RepoIndexVerification {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Verified) return false
            return index == other.index && keyId == other.keyId &&
                fingerprint == other.fingerprint && publicKeyDer.contentEquals(other.publicKeyDer)
        }

        override fun hashCode(): Int {
            var result = index.hashCode()
            result = 31 * result + keyId.hashCode()
            result = 31 * result + fingerprint.hashCode()
            result = 31 * result + publicKeyDer.contentHashCode()
            return result
        }
    }

    class NeedsConfirmation(
        val keyId: String,
        val fingerprint: String,
        val publicKeyDer: ByteArray,
    ) : RepoIndexVerification {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is NeedsConfirmation) return false
            return keyId == other.keyId && fingerprint == other.fingerprint &&
                publicKeyDer.contentEquals(other.publicKeyDer)
        }

        override fun hashCode(): Int {
            var result = keyId.hashCode()
            result = 31 * result + fingerprint.hashCode()
            result = 31 * result + publicKeyDer.contentHashCode()
            return result
        }
    }

    data class Refused(
        val reason: RepoIndexRefusalReason,
        val message: String,
    ) : RepoIndexVerification
}

/**
 * Wire format (for the S11.7 publisher):
 * Envelope JSON: {"payload":"<base64>","keyId":"...","signature":"<base64>","publicKey":"<optional base64 DER SPKI>"}.
 * The signature is JCA SHA256withECDSA over the DECODED payload bytes; signature bytes are the
 * JCA DER-encoded ECDSA signature (ASN.1). Base64 is the standard alphabet; URL-safe is also accepted.
 * "publicKey" is OPTIONAL and is used ONLY to derive the first-use fingerprint shown for
 * confirmation. Verification NEVER trusts it unless that exact DER is pinned. If unpinned and
 * publicKey is absent (or is not a decodable EC key), the outcome is Refused(MISSING_KEY_MATERIAL).
 * Payload JSON: {"generatedAt":<millis number or numeric string>,"sources":[{"id","version","file":{"url","size","sha256"}}],"disabled":["<sourceId>",...]}.
 * A missing "disabled" field is treated as an empty list (forward-compatible); a non-array
 * "disabled" is refused. Duplicate disabled ids are de-duplicated preserving order.
 * Signatures, payloads, and key bytes are never logged or stored by this verifier.
 */
class SignedRepoIndexVerifier(
    private val trustStore: RepoTrustStore,
) {

    suspend fun verify(envelopeJson: String): RepoIndexVerification =
        verify(envelopeJson.toByteArray(Charsets.UTF_8))

    suspend fun verify(envelopeJson: ByteArray): RepoIndexVerification {
        val envelope = parseEnvelope(envelopeJson)
            ?: return refused(RepoIndexRefusalReason.MALFORMED_ENVELOPE, "repo index: malformed envelope")
        val payloadBytes = decodeBase64(envelope.payload)
            ?: return refused(RepoIndexRefusalReason.MALFORMED_ENVELOPE, "repo index: malformed envelope")
        val signatureBytes = decodeBase64(envelope.signature)
            ?: return refused(RepoIndexRefusalReason.MALFORMED_ENVELOPE, "repo index: malformed envelope")

        val pinned = trustStore.pinnedKey(envelope.keyId)
        if (pinned != null) {
            val publicKey = RepoTrustStore.parseEcPublicKey(pinned.publicKeyDer)
                ?: return refused(RepoIndexRefusalReason.MISSING_KEY_MATERIAL, "repo index: missing key material")
            val valid = try {
                val verifier = Signature.getInstance("SHA256withECDSA")
                verifier.initVerify(publicKey)
                verifier.update(payloadBytes)
                verifier.verify(signatureBytes)
            } catch (_: Exception) {
                false
            }
            if (!valid) {
                return refused(RepoIndexRefusalReason.BAD_SIGNATURE, "repo index: signature verification failed")
            }
            val index = parsePayload(payloadBytes)
                ?: return refused(RepoIndexRefusalReason.MALFORMED_INDEX, "repo index: malformed index")
            return RepoIndexVerification.Verified(
                index = index,
                keyId = envelope.keyId,
                fingerprint = pinned.fingerprint,
                publicKeyDer = pinned.publicKeyDer.copyOf(),
            )
        }

        val presented = envelope.publicKey ?: return refused(
            RepoIndexRefusalReason.MISSING_KEY_MATERIAL,
            "repo index: missing key material",
        )
        val der = decodeBase64(presented) ?: return refused(
            RepoIndexRefusalReason.MISSING_KEY_MATERIAL,
            "repo index: missing key material",
        )
        RepoTrustStore.parseEcPublicKey(der) ?: return refused(
            RepoIndexRefusalReason.MISSING_KEY_MATERIAL,
            "repo index: missing key material",
        )
        return RepoIndexVerification.NeedsConfirmation(
            keyId = envelope.keyId,
            fingerprint = RepoTrustStore.fingerprintOf(der),
            publicKeyDer = der.copyOf(),
        )
    }

    private data class Envelope(
        val payload: String,
        val keyId: String,
        val signature: String,
        val publicKey: String?,
    )

    private fun parseEnvelope(bytes: ByteArray): Envelope? {
        val root = try {
            JsonParser.parseString(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            return null
        }
        if (root !is JsonObject) return null
        val payload = stringField(root, "payload") ?: return null
        val keyId = stringField(root, "keyId") ?: return null
        if (keyId.isBlank()) return null
        val signature = stringField(root, "signature") ?: return null
        val publicKey = if (root.has("publicKey")) {
            stringField(root, "publicKey") ?: return null
        } else {
            null
        }
        return Envelope(payload, keyId, signature, publicKey)
    }

    private fun parsePayload(bytes: ByteArray): RepoIndex? {
        val root = try {
            JsonParser.parseString(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            return null
        }
        if (root !is JsonObject) return null
        val generatedAt = parseGeneratedAt(root.get("generatedAt")) ?: return null
        val sourcesElement = root.get("sources") as? JsonArray ?: return null
        val sources = mutableListOf<RepoIndexSource>()
        val seenIds = mutableSetOf<SourceId>()
        for (element in sourcesElement) {
            val source = parseSource(element) ?: return null
            if (!seenIds.add(source.id)) return null
            sources.add(source)
        }
        val disabled: List<SourceId> = if (!root.has("disabled")) {
            emptyList()
        } else {
            val array = root.get("disabled") as? JsonArray ?: return null
            val parsed = mutableListOf<SourceId>()
            for (item in array) {
                val raw = stringOrNull(item) ?: return null
                val id = try {
                    SourceId(raw)
                } catch (_: IllegalArgumentException) {
                    return null
                }
                if (id !in parsed) parsed.add(id)
            }
            parsed
        }
        return RepoIndex(generatedAt, sources, disabled)
    }

    private fun parseSource(element: JsonElement): RepoIndexSource? {
        val obj = element as? JsonObject ?: return null
        val idRaw = stringField(obj, "id") ?: return null
        val id = try {
            SourceId(idRaw)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val versionRaw = stringField(obj, "version") ?: return null
        val version = SemVer.parse(versionRaw) ?: return null
        val file = obj.get("file") as? JsonObject ?: return null
        val url = stringField(file, "url") ?: return null
        if (url.isBlank()) return null
        val size = integralLong(file.get("size")) ?: return null
        if (size < 0) return null
        val shaRaw = stringField(file, "sha256") ?: return null
        if (shaRaw.length != 64 || !shaRaw.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return RepoIndexSource(id, version, url, size, shaRaw.lowercase(Locale.ROOT))
    }

    private fun parseGeneratedAt(element: JsonElement?): Long? {
        if (element == null) return null
        val primitive = element as? JsonPrimitive ?: return null
        return when {
            primitive.isNumber -> try {
                primitive.asBigDecimal.longValueExact()
            } catch (_: Exception) {
                null
            }
            primitive.isString -> primitive.asString.toLongOrNull()
            else -> null
        }
    }

    private fun integralLong(element: JsonElement?): Long? {
        val primitive = element as? JsonPrimitive ?: return null
        if (!primitive.isNumber) return null
        return try {
            primitive.asBigDecimal.longValueExact()
        } catch (_: Exception) {
            null
        }
    }

    private fun stringField(obj: JsonObject, name: String): String? {
        val element = obj.get(name) ?: return null
        return stringOrNull(element)
    }

    private fun stringOrNull(element: JsonElement?): String? {
        val primitive = element as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.asString else null
    }

    private fun decodeBase64(value: String): ByteArray? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        return try {
            Base64.getDecoder().decode(trimmed)
        } catch (_: Exception) {
            try {
                Base64.getUrlDecoder().decode(trimmed)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun refused(reason: RepoIndexRefusalReason, message: String): RepoIndexVerification.Refused =
        RepoIndexVerification.Refused(reason, message)
}
