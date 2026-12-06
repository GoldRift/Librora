package com.goldrift.librora.data.torbox

import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpResult
import com.goldrift.librora.core.network.SourceHttpClient
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * TorBox over [SourceHttpClient], so every call gets the shared classifier order: challenge, then
 * Retry-After, then jittered backoff, then permanent, then success.
 *
 * Every reply is wrapped in `{success, error, detail, data}`. Each call maps its own `data` shape
 * and throws a [TorBoxError] for an expected failure. Presigned links and the requestdl token are
 * secrets: they go into the request and never into a message.
 */
class TorBoxApi(
    private val http: SourceHttpClient,
    private val apiKey: String,
    private val baseUrl: String = BASE_URL,
) {
    /** Adds a magnet. A queued add is a reply, not a failure; see [TorBoxCreateResult.queued]. */
    suspend fun createTorrent(magnet: String): TorBoxCreateResult {
        val request = HttpRequest(
            url = endpoint(CREATE_TORRENT).toString(),
            method = "POST",
            headers = authorizationHeaders(),
            // createtorrent takes a form body with one magnet field: not multipart, not JSON.
            body = "magnet=${formEncode(magnet)}",
            contentType = FORM_CONTENT_TYPE,
        )
        val data = dataOf(request) as? JsonObject ?: throw TorBoxError.WrongPayload(UNEXPECTED_REPLY)

        val torrentId = data.longOrNull("torrent_id")
        val queuedId = data.longOrNull("queued_id")
        if (torrentId == null && queuedId == null) {
            throw TorBoxError.Malformed("TorBox accepted the magnet but returned no id")
        }
        return TorBoxCreateResult(
            torrentId = torrentId,
            infoHash = data.stringOrNull("hash").orEmpty().lowercase(Locale.ROOT),
            queuedId = queuedId,
            currentActiveDownloads = data.intOrNull("current_active_downloads"),
            activeLimit = data.intOrNull("active_limit"),
        )
    }

    /**
     * Walks mylist from the first page until a short page arrives or [stop] accepts what was kept.
     * The walk is capped so a misbehaving API cannot page forever.
     */
    suspend fun listTorrents(
        files: Boolean = false,
        stop: (List<TorBoxTorrent>) -> Boolean = { false },
    ): List<TorBoxTorrent> = scan(files = files, keep = { true }, stop = stop)

    /** One mylist walk for a single hash. A failed torrent is skipped, so it reads as absent. */
    suspend fun findByHash(infoHash: String, files: Boolean = false): TorBoxTorrent? {
        val wanted = infoHash.trim().lowercase(Locale.ROOT)
        return scan(
            files = files,
            keep = { torrent -> torrent.infoHash == wanted && !torrent.failed },
            stop = { kept -> kept.isNotEmpty() },
        ).firstOrNull()
    }

    /** Asks for a presigned link to one file, or to the whole torrent when [fileId] is absent. */
    suspend fun requestDownloadLink(torrentId: Long, fileId: Long? = null): TorBoxDownloadLink {
        // requestdl needs the key in the query as well as in the header.
        val url = endpoint(REQUEST_DOWNLOAD_LINK)
            .newBuilder()
            .addQueryParameter("token", apiKey)
            .addQueryParameter("torrent_id", torrentId.toString())
            .apply { if (fileId != null) addQueryParameter("file_id", fileId.toString()) }
            .build()
        val data = dataOf(HttpRequest(url = url.toString(), headers = authorizationHeaders()))
            ?: throw TorBoxError.WrongPayload(NO_DOWNLOAD_LINK)
        return TorBoxDownloadLink(linkOf(data) ?: throw TorBoxError.WrongPayload(NO_DOWNLOAD_LINK))
    }

    /** Deletes a dead torrent. Failed torrents keep holding a slot until they are removed. */
    suspend fun deleteTorrent(torrentId: Long) {
        dataOf(
            HttpRequest(
                url = endpoint(CONTROL_TORRENT).toString(),
                method = "POST",
                headers = authorizationHeaders(),
                // TorBox accepts the delete as a JSON body, which is the shape SignalBooks proved.
                body = """{"torrent_id":$torrentId,"operation":"delete"}""",
                contentType = JSON_CONTENT_TYPE,
            ),
        )
    }

    private suspend fun scan(
        files: Boolean,
        keep: (TorBoxTorrent) -> Boolean,
        stop: (List<TorBoxTorrent>) -> Boolean,
    ): List<TorBoxTorrent> {
        val kept = mutableListOf<TorBoxTorrent>()
        for (page in 0 until MAX_PAGES) {
            val items = listPage(offset = page * PAGE_SIZE, files = files)
            items.filterTo(kept, keep)
            if (items.size < PAGE_SIZE || stop(kept)) break
        }
        return kept
    }

    private suspend fun listPage(offset: Int, files: Boolean): List<TorBoxTorrent> {
        // mylist pages at 100 items and caches its reply, so a poll asks what it needs and bypasses.
        val url = endpoint(LIST_TORRENTS)
            .newBuilder()
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .addQueryParameter("offset", offset.toString())
            .addQueryParameter("bypass_cache", "true")
            .apply { if (files) addQueryParameter("files", "true") }
            .build()
        val data = dataOf(HttpRequest(url = url.toString(), headers = authorizationHeaders()))
            ?: return emptyList()
        val items = data as? JsonArray ?: throw TorBoxError.WrongPayload(UNEXPECTED_TORRENT_LIST)
        return items.map(::torrentOf)
    }

    /** Runs one request and returns the envelope's `data`, or throws the classified failure. */
    private suspend fun dataOf(request: HttpRequest): JsonElement? {
        val response = when (val result = http.execute(request)) {
            is HttpResult.Success -> result.response
            is HttpResult.Blocked -> throw TorBoxError.Http(result.response.status, CHALLENGE)
            is HttpResult.RateLimited ->
                throw TorBoxError.RateLimited(result.retryAfterMillis ?: result.hostCooldownMillis)
            is HttpResult.Refused -> throw TorBoxError.Http(TorBoxError.NO_RESPONSE, REFUSED)
            is HttpResult.Error -> throw errorOf(result)
        }
        val envelope = envelopeOf(response)
        if (!envelope.isTrue("success")) {
            throw TorBoxError.Rejected(detailOf(envelope, response.status))
        }
        return envelope.value("data")
    }

    private fun errorOf(result: HttpResult.Error): TorBoxError {
        val response = result.response
            ?: return TorBoxError.Http(TorBoxError.NO_RESPONSE, TorBoxError.UNREACHABLE)
        val envelope = runCatching { envelopeOf(response) }.getOrNull()
        val detail = envelope?.let { detailOf(it, response.status) }
        return if (response.status == HTTP_PAYMENT_REQUIRED) {
            TorBoxError.PaymentRequired(detail)
        } else {
            TorBoxError.Http(response.status, detail)
        }
    }

    private fun envelopeOf(response: HttpResponse): JsonObject {
        val parsed = try {
            JsonParser.parseString(response.body)
        } catch (_: JsonParseException) {
            throw TorBoxError.Malformed(UNEXPECTED_REPLY)
        }
        return parsed.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw TorBoxError.Malformed(UNEXPECTED_REPLY)
    }

    private fun detailOf(envelope: JsonObject, status: Int): String {
        val detail = envelope.stringOrNull("detail")
            ?: envelope.stringOrNull("error")
            ?: "HTTP $status"
        return redactTorBoxText(detail, apiKey)
    }

    private fun torrentOf(element: JsonElement): TorBoxTorrent {
        val item = element as? JsonObject ?: throw TorBoxError.Malformed(UNEXPECTED_REPLY)
        val id = item.longOrNull("id") ?: throw TorBoxError.Malformed(UNEXPECTED_REPLY)
        val files = when (val filesElement = item.value("files")) {
            null -> emptyList()
            is JsonArray -> filesElement.map(::fileOf)
            else -> throw TorBoxError.Malformed(UNEXPECTED_REPLY)
        }
        return TorBoxTorrent(
            id = id,
            infoHash = item.stringOrNull("hash").orEmpty().lowercase(Locale.ROOT),
            name = item.stringOrNull("name").orEmpty(),
            state = item.stringOrNull("download_state").orEmpty(),
            downloadFinished = item.isTrue("download_finished"),
            cached = item.isTrue("cached"),
            progress = item.floatOrNull("progress") ?: 0f,
            size = item.longOrNull("size") ?: 0L,
            files = files,
        )
    }

    private fun fileOf(element: JsonElement): TorBoxFile {
        val file = element as? JsonObject ?: throw TorBoxError.Malformed(UNEXPECTED_REPLY)
        return TorBoxFile(
            id = file.longOrNull("id") ?: throw TorBoxError.Malformed(UNEXPECTED_REPLY),
            name = file.stringOrNull("name").orEmpty(),
            size = file.longOrNull("size") ?: 0L,
        )
    }

    private fun linkOf(data: JsonElement): String? {
        val link = when {
            data.isJsonPrimitive && data.asJsonPrimitive.isString -> data.asString
            data.isJsonObject -> data.asJsonObject.stringOrNull("url")
            else -> null
        }
        return link?.trim()?.takeIf { it.startsWith("https://") }
    }

    private fun endpoint(path: String): HttpUrl = "$baseUrl/torrents/$path".toHttpUrl()

    private fun authorizationHeaders(): Map<String, String> =
        mapOf("Authorization" to "Bearer $apiKey")

    companion object {
        const val BASE_URL = "https://api.torbox.app/v1/api"

        /** TorBox pages mylist at 100 items. */
        const val PAGE_SIZE = 100

        /** Ten thousand torrents is far past a personal account; the cap only stops a loop. */
        const val MAX_PAGES = 100

        const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded"
        const val JSON_CONTENT_TYPE = "application/json"

        private const val CREATE_TORRENT = "createtorrent"
        private const val LIST_TORRENTS = "mylist"
        private const val REQUEST_DOWNLOAD_LINK = "requestdl"
        private const val CONTROL_TORRENT = "controltorrent"

        private const val HTTP_PAYMENT_REQUIRED = 402

        private const val UNEXPECTED_REPLY = "TorBox sent an unexpected reply"
        private const val UNEXPECTED_TORRENT_LIST = "TorBox sent an unexpected torrent list"
        private const val NO_DOWNLOAD_LINK = "TorBox did not return a download link"
        private const val CHALLENGE = "A challenge page blocked the TorBox request"
        private const val REFUSED = "The TorBox request was refused"
    }
}

/**
 * Percent-encodes the magnet once for the form body. `&`, `=`, `+`, `%` and the separators of the
 * magnet itself all have to arrive as data, so the value decodes back to the exact magnet.
 */
private fun formEncode(value: String): String {
    val encoded = StringBuilder()
    for (byte in value.toByteArray(Charsets.UTF_8)) {
        val character = byte.toInt() and 0xFF
        if (character < ASCII_LIMIT && character.toChar() in UNRESERVED) {
            encoded.append(character.toChar())
        } else {
            encoded.append('%')
                .append(PERCENT_ENCODING[character shr NIBBLE_BITS])
                .append(PERCENT_ENCODING[character and NIBBLE_MASK])
        }
    }
    return encoded.toString()
}

private val UNRESERVED = ('A'..'Z') + ('a'..'z') + ('0'..'9') + listOf('-', '.', '_', '~')
private val PERCENT_ENCODING = "0123456789ABCDEF".toCharArray()
private const val BYTE_MASK = 0xFF
private const val NIBBLE_BITS = 4
private const val NIBBLE_MASK = 0x0F
private const val ASCII_LIMIT = 0x80

private fun JsonObject.value(name: String): JsonElement? = get(name)?.takeIf { !it.isJsonNull }

private fun JsonObject.stringOrNull(name: String): String? =
    value(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.longOrNull(name: String): Long? =
    value(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.toLongOrNull()

private fun JsonObject.intOrNull(name: String): Int? = longOrNull(name)?.toInt()

private fun JsonObject.floatOrNull(name: String): Float? =
    value(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.toFloatOrNull()

private fun JsonObject.isTrue(name: String): Boolean {
    val value = value(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim() ?: return false
    return value.equals("true", ignoreCase = true) || value == "1"
}
