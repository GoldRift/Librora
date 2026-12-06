package com.goldrift.librora.data.torbox

import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpTransport
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * A TorBox stand-in that answers by endpoint, records every request and lets each test replace
 * only the reply it cares about. No network, no key and no DNS are involved.
 */
internal class TorBoxServer(
    var torrents: String = torrentArray(),
    var createReply: String = successEnvelope("""{"hash":"$BOOK_HASH","torrent_id":42}"""),
    var createStatus: Int = 200,
    var createHeaders: Map<String, String> = emptyMap(),
    var deleteReply: String = successEnvelope("{}"),
    var linkReply: String = successEnvelope("\"https://dl.test/book.m4b\""),
) : HttpTransport {
    val requests: MutableList<HttpRequest> = mutableListOf()

    override suspend fun execute(request: HttpRequest): HttpResponse {
        requests += request
        return when (request.endpoint()) {
            "mylist" -> torBoxResponse(request, torrents)
            "createtorrent" -> torBoxResponse(
                request,
                createReply,
                status = createStatus,
                headers = createHeaders,
            )

            "requestdl" -> torBoxResponse(request, linkReply)
            "controltorrent" -> torBoxResponse(request, deleteReply)
            else -> torBoxResponse(request, failureEnvelope("unexpected TorBox call"), status = 500)
        }
    }

    fun calls(endpoint: String): Int = requests.count { it.endpoint() == endpoint }

    fun call(endpoint: String): HttpRequest = requests.first { it.endpoint() == endpoint }
}

internal fun HttpRequest.endpoint(): String = url.toHttpUrl().pathSegments.last()

internal fun fileJson(id: Long, name: String, size: Long): String =
    """{"id":$id,"name":"$name","size":$size}"""

internal fun filesJson(vararg files: String): String = files.joinToString(",", "[", "]")
