package com.goldrift.librora.core.updater

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class UpdateManifest(
    val version: String,
    val versionCode: Int,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    val apkSha256: String,
)

object UpdateManifestParser {

    fun parse(json: String): UpdateManifest? = try {
        parseOrNull(json)
    } catch (_: Exception) {
        null
    }

    fun toJson(manifest: UpdateManifest): String {
        val apk = JsonObject()
        apk.addProperty("url", manifest.apkUrl)
        apk.addProperty("size", manifest.apkSize)
        apk.addProperty("sha256", manifest.apkSha256)
        val root = JsonObject()
        root.addProperty("version", manifest.version)
        root.addProperty("versionCode", manifest.versionCode)
        root.addProperty("notes", manifest.notes)
        root.add("apk", apk)
        return GsonBuilder().disableHtmlEscaping().create().toJson(root)
    }

    private fun parseOrNull(json: String): UpdateManifest? {
        val root = JsonParser.parseString(json).asJsonObject
        val version = root.reqString("version") ?: return null
        val versionCode = root.reqLong("versionCode") ?: return null
        val notes = if (root.has("notes")) root.reqString("notes") ?: return null else ""
        val apk = root.getAsJsonObject("apk") ?: return null
        val url = apk.reqString("url") ?: return null
        val size = apk.reqLong("size") ?: return null
        val sha256 = apk.reqString("sha256") ?: return null

        if (!isValidApkUrl(url) || size <= 0) return null
        if (sha256.length != 64 || !sha256.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        if (versionCode <= 0) return null

        val parts = version.split('.')
        if (parts.size != 3 || parts.any { it.isEmpty() || !it.all { c -> c in '0'..'9' } }) return null
        val major = parts[0].toLongOrNull() ?: return null
        val minor = parts[1].toLongOrNull() ?: return null
        val patch = parts[2].toLongOrNull() ?: return null
        if (minor >= 100 || patch >= 100) return null
        // versionCode formula (section 3.12); must fit Int and equal the manifest field.
        val computed = major * 10000 + minor * 100 + patch
        if (computed > Int.MAX_VALUE || computed != versionCode) return null

        return UpdateManifest(version, computed.toInt(), notes, url, size, sha256.lowercase())
    }

    private fun isValidApkUrl(rawUrl: String): Boolean {
        val url = rawUrl.toHttpUrlOrNull() ?: return false
        if (!url.isHttps || url.host != "github.com") return false
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.port != 443) return false
        return url.encodedPath.startsWith(APK_PATH_PREFIX)
    }

    private fun JsonObject.reqString(name: String): String? {
        val element = get(name) ?: return null
        val primitive = element as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.asString else null
    }

    private fun JsonObject.reqLong(name: String): Long? {
        val element = get(name) ?: return null
        val primitive = element as? JsonPrimitive ?: return null
        if (!primitive.isNumber) return null
        // longValueExact rejects fractional and out-of-Long values Gson would otherwise truncate.
        return try {
            primitive.asBigDecimal.longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
    }

    private const val APK_PATH_PREFIX = "/GoldRift/Librora/releases/download/"
}
