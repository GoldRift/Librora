package com.goldrift.librora.data.torbox

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorBoxApiTest {
    @Test
    fun createTorrentPostsOneFormEncodedMagnetField() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, successEnvelope("""{"hash":"$BOOK_HASH","torrent_id":42}"""))
        }
        val api = torBoxApi(transport)

        api.createTorrent("magnet:?xt=urn:btih:$BOOK_HASH&dn=The Cookbook + More")
        api.createTorrent("magnet:?xt=urn:btih:$BOOK_HASH&dn=100%")

        val request = transport.requests.first()
        assertEquals("https://api.torbox.app/v1/api/torrents/createtorrent", request.url)
        assertEquals("POST", request.method)
        assertEquals("Bearer $TORBOX_KEY", request.headers["Authorization"])
        assertEquals("application/x-www-form-urlencoded", request.contentType)
        assertEquals(
            "magnet=magnet%3A%3Fxt%3Durn%3Abtih%3A0123456789abcdef0123456789abcdef01234567" +
                "%26dn%3DThe%20Cookbook%20%2B%20More",
            request.body,
        )
        assertEquals(
            "magnet=magnet%3A%3Fxt%3Durn%3Abtih%3A0123456789abcdef0123456789abcdef01234567" +
                "%26dn%3D100%25",
            transport.requests[1].body,
        )
    }

    @Test
    fun createTorrentLowercasesTheHashOfAnAlreadyCachedTorrent() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                """{"success":true,"detail":"Found Cached Torrent. Using Cached Torrent.",""" +
                    """"data":{"hash":"${BOOK_HASH.uppercase()}","torrent_id":42}}""",
            )
        }

        val create = torBoxApi(transport).createTorrent(BOOK_MAGNET)

        assertEquals(
            TorBoxCreateResult(torrentId = 42L, infoHash = BOOK_HASH),
            create,
        )
        assertFalse(create.queued)
    }

    @Test
    fun aQueuedCreateCarriesTheSlotCounts() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                successEnvelope(
                    """{"queued_id":7,"hash":"$BOOK_HASH","active_limit":3,""" +
                        """"current_active_downloads":3}""",
                ),
            )
        }

        val create = torBoxApi(transport).createTorrent(BOOK_MAGNET)

        assertEquals(
            TorBoxCreateResult(
                torrentId = null,
                infoHash = BOOK_HASH,
                queuedId = 7L,
                currentActiveDownloads = 3,
                activeLimit = 3,
            ),
            create,
        )
        assertTrue(create.queued)
    }

    @Test
    fun aQueuedCreateWithoutSlotCountsIsStillQueued() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, successEnvelope("""{"queued_id":7,"hash":"$BOOK_HASH"}"""))
        }

        val create = torBoxApi(transport).createTorrent(BOOK_MAGNET)

        assertEquals(TorBoxCreateResult(null, BOOK_HASH, queuedId = 7L), create)
        assertTrue(create.queued)
        assertNull(create.currentActiveDownloads)
        assertNull(create.activeLimit)
    }

    @Test
    fun aCreateWithoutAnyIdIsMalformed() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, successEnvelope("""{"hash":"$BOOK_HASH"}"""))
        }

        val error = torBoxError { torBoxApi(transport).createTorrent(BOOK_MAGNET) }

        assertTrue(error is TorBoxError.Malformed)
        assertEquals("TorBox accepted the magnet but returned no id", error.message)
    }

    @Test
    fun aCreateWithListDataIsAWrongPayload() = runBlocking {
        val transport = TorBoxTransport { request -> torBoxResponse(request, successEnvelope("[]")) }

        val error = torBoxError { torBoxApi(transport).createTorrent(BOOK_MAGNET) }

        assertTrue(error is TorBoxError.WrongPayload)
        assertEquals("TorBox sent an unexpected reply", error.message)
    }

    @Test
    fun aFailureEnvelopeUsesDetailThenErrorThenTheStatus() = runBlocking {
        val withDetail = TorBoxTransport { request ->
            torBoxResponse(request, failureEnvelope("API key is invalid"))
        }
        assertEquals(
            "API key is invalid",
            torBoxError { torBoxApi(withDetail).createTorrent(BOOK_MAGNET) }.message,
        )

        val withError = TorBoxTransport { request ->
            torBoxResponse(request, """{"success":false,"error":"BAD_TOKEN","detail":null}""")
        }
        assertEquals(
            "BAD_TOKEN",
            torBoxError { torBoxApi(withError).createTorrent(BOOK_MAGNET) }.message,
        )

        val bare = TorBoxTransport { request -> torBoxResponse(request, """{"success":false}""") }
        val error = torBoxError { torBoxApi(bare).createTorrent(BOOK_MAGNET) }
        assertTrue(error is TorBoxError.Rejected)
        assertEquals("HTTP 200", error.message)
    }

    @Test
    fun aBodyThatIsNotAJsonEnvelopeIsMalformed() = runBlocking {
        val transport = TorBoxTransport { request -> torBoxResponse(request, "<html>") }

        val error = torBoxError { torBoxApi(transport).listTorrents() }

        assertTrue(error is TorBoxError.Malformed)
        assertEquals("TorBox sent an unexpected reply", error.message)
    }

    @Test
    fun listTorrentsWalksPagesWithTheCacheAndFileFlags() = runBlocking {
        val transport = TorBoxTransport { request ->
            when (request.query("offset")) {
                "0" -> torBoxResponse(request, torrentPage(100))
                else -> torBoxResponse(request, torrentPage(3, firstId = 100))
            }
        }

        val torrents = torBoxApi(transport).listTorrents(files = true)

        assertEquals(103, torrents.size)
        val first = transport.requests.first()
        assertEquals("https://api.torbox.app/v1/api/torrents/mylist", first.url.substringBefore('?'))
        assertEquals("Bearer $TORBOX_KEY", first.headers["Authorization"])
        assertEquals("100", first.query("limit"))
        assertEquals("0", first.query("offset"))
        assertEquals("true", first.query("bypass_cache"))
        assertEquals("true", first.query("files"))
        assertEquals(2, transport.requests.size)
        assertEquals("100", transport.requests[1].query("offset"))
    }

    @Test
    fun listTorrentsStopsOnAShortPage() = runBlocking {
        val transport = TorBoxTransport { request -> torBoxResponse(request, torrentPage(2)) }

        val torrents = torBoxApi(transport).listTorrents()

        assertEquals(2, torrents.size)
        assertEquals(1, transport.requests.size)
        assertNull(transport.requests.first().query("files"))
    }

    @Test
    fun listTorrentsStopsAsSoonAsTheCallerHasEnough() = runBlocking {
        val transport = TorBoxTransport { request -> torBoxResponse(request, torrentPage(100)) }

        val torrents = torBoxApi(transport).listTorrents { kept -> kept.any { it.id == 5L } }

        assertEquals(100, torrents.size)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun listTorrentsMapsFilesProgressAndTheDoneAndFailedFlags() = runBlocking {
        val page = torrentArray(
            torrentJson(
                id = 1,
                state = "completed",
                downloadFinished = true,
                progress = "1",
                size = 900L,
                files = """[{"id":3,"name":"part1.m4b","size":700},""" +
                    """{"id":4,"name":"part2.m4b","size":200}]""",
            ),
            torrentJson(id = 2, state = "cached", cached = true),
            torrentJson(id = 3, state = "downloading", progress = "0.42"),
            torrentJson(id = 4, state = "metaDL"),
            torrentJson(id = 5, state = "error"),
            torrentJson(id = 6, state = "Stalled (no seeds)"),
        )
        val transport = TorBoxTransport { request -> torBoxResponse(request, page) }

        val torrents = torBoxApi(transport).listTorrents(files = true).associateBy { it.id }

        val completed = torrents.getValue(1L)
        assertTrue(completed.done)
        assertFalse(completed.failed)
        assertEquals(900L, completed.size)
        assertEquals(1.0f, completed.progress, 0.0001f)
        assertEquals(
            listOf(TorBoxFile(3L, "part1.m4b", 700L), TorBoxFile(4L, "part2.m4b", 200L)),
            completed.files,
        )

        assertTrue(torrents.getValue(2L).done)
        assertEquals(0.42f, torrents.getValue(3L).progress, 0.0001f)
        assertFalse(torrents.getValue(3L).done)
        assertFalse(torrents.getValue(4L).failed)
        assertTrue(torrents.getValue(5L).failed)
        assertTrue(torrents.getValue(6L).failed)
        assertFalse(torrents.getValue(6L).done)
    }

    @Test
    fun aTorrentListThatIsNotAnArrayIsAWrongPayload() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, successEnvelope("""{"not":"a list"}"""))
        }

        val error = torBoxError { torBoxApi(transport).listTorrents() }

        assertTrue(error is TorBoxError.WrongPayload)
        assertEquals("TorBox sent an unexpected torrent list", error.message)
    }

    @Test
    fun aTorrentWithoutAnIdIsMalformed() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, successEnvelope("""[{"name":"no id"}]"""))
        }

        val error = torBoxError { torBoxApi(transport).listTorrents() }

        assertTrue(error is TorBoxError.Malformed)
    }

    @Test
    fun aTorrentWhoseFilesAreNotAListIsMalformed() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                successEnvelope("""[{"id":1,"files":{"id":2,"name":"a.mp3"}}]"""),
            )
        }

        val error = torBoxError { torBoxApi(transport).listTorrents() }

        assertTrue(error is TorBoxError.Malformed)
    }

    @Test
    fun findByHashReturnsACompletedTorrent() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                torrentArray(
                    torrentJson(
                        id = 9,
                        hash = BOOK_HASH.uppercase(),
                        state = "completed",
                        downloadFinished = true,
                    ),
                ),
            )
        }

        val torrent = torBoxApi(transport).findByHash(BOOK_HASH)

        assertEquals(9L, torrent?.id)
        assertTrue(torrent!!.done)
    }

    @Test
    fun findByHashReturnsACachedTorrent() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                torrentArray(
                    torrentJson(id = 4, hash = BOOK_HASH, state = "cached", cached = true),
                ),
            )
        }

        val torrent = torBoxApi(transport).findByHash(BOOK_HASH)

        assertEquals(4L, torrent?.id)
        assertTrue(torrent!!.done)
    }

    @Test
    fun findByHashSkipsAFailedTorrentOfTheSameHash() = runBlocking {
        val page = torrentArray(
            torrentJson(id = 1, hash = BOOK_HASH, state = "error"),
            torrentJson(id = 2, hash = BOOK_HASH, state = "completed", downloadFinished = true),
        )
        val transport = TorBoxTransport { request -> torBoxResponse(request, page) }

        val torrent = torBoxApi(transport).findByHash(BOOK_HASH)

        assertEquals(2L, torrent?.id)
    }

    @Test
    fun findByHashReturnsNullWhenOnlyFailedTorrentsExist() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                torrentArray(torrentJson(id = 1, hash = BOOK_HASH, state = "stalled")),
            )
        }

        assertNull(torBoxApi(transport).findByHash(BOOK_HASH))
    }

    @Test
    fun findByHashDoesNotFetchASecondPageWhenTheFirstPageMatches() = runBlocking {
        val page = torrentArray(
            *Array(100) { index ->
                val hash = if (index == 50) BOOK_HASH else "%040x".format(index)
                torrentJson(
                    id = index.toLong(),
                    hash = hash,
                    state = "completed",
                    downloadFinished = true,
                )
            },
        )
        val transport = TorBoxTransport { request -> torBoxResponse(request, page) }

        val torrent = torBoxApi(transport).findByHash(BOOK_HASH)

        assertEquals(50L, torrent?.id)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun findByHashWalksToTheSecondPage() = runBlocking {
        val transport = TorBoxTransport { request ->
            when (request.query("offset")) {
                "0" -> torBoxResponse(request, torrentPage(100))
                else -> torBoxResponse(
                    request,
                    torrentArray(torrentJson(id = 100, hash = BOOK_HASH, downloadFinished = true)),
                )
            }
        }

        val torrent = torBoxApi(transport).findByHash(BOOK_HASH)

        assertEquals(100L, torrent?.id)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun requestDownloadLinkSendsTheTokenAndTheTorrentId() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                successEnvelope("\"https://store-1.torbox.app/presigned/one.mp3\""),
            )
        }

        val link = torBoxApi(transport).requestDownloadLink(torrentId = 42, fileId = 3)

        val request = transport.requests.first()
        val url = request.url.toHttpUrl()
        assertEquals(
            "https://api.torbox.app/v1/api/torrents/requestdl",
            request.url.substringBefore('?'),
        )
        assertEquals("GET", request.method)
        assertEquals("Bearer $TORBOX_KEY", request.headers["Authorization"])
        assertEquals(TORBOX_KEY, url.queryParameter("token"))
        assertEquals("42", url.queryParameter("torrent_id"))
        assertEquals("3", url.queryParameter("file_id"))
        assertEquals("https://store-1.torbox.app/presigned/one.mp3", link.url)
    }

    @Test
    fun requestDownloadLinkOmitsTheFileIdWhenItIsNotGiven() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                successEnvelope("""{"url":"https://store-1.torbox.app/whole.m4b"}"""),
            )
        }

        val link = torBoxApi(transport).requestDownloadLink(torrentId = 42)

        assertNull(transport.requests.first().url.toHttpUrl().queryParameter("file_id"))
        assertEquals("https://store-1.torbox.app/whole.m4b", link.url)
    }

    @Test
    fun aDownloadReplyWithoutALinkIsAWrongPayload() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, successEnvelope("""{"nope":1}"""))
        }

        val error = torBoxError { torBoxApi(transport).requestDownloadLink(torrentId = 42) }

        assertTrue(error is TorBoxError.WrongPayload)
        assertEquals("TorBox did not return a download link", error.message)
    }

    @Test
    fun aRateLimitKeepsItsRetryAfter() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, "", status = 429, headers = mapOf("Retry-After" to "90"))
        }

        val error = torBoxError { torBoxApi(transport).createTorrent(BOOK_MAGNET) }

        assertEquals(90_000L, (error as TorBoxError.RateLimited).retryAfterMillis)
    }

    @Test
    fun paymentRequiredIsItsOwnError() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                failureEnvelope("This torrent needs a bigger plan"),
                status = 402,
            )
        }

        val error = torBoxError { torBoxApi(transport).createTorrent(BOOK_MAGNET) }

        assertTrue(error is TorBoxError.PaymentRequired)
        assertEquals("This torrent needs a bigger plan", error.message)
    }

    @Test
    fun aRejectedRequestReportsTheEnvelopeDetail() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, failureEnvelope("API key is invalid"), status = 401)
        }

        val error = torBoxError { torBoxApi(transport).listTorrents() }

        assertEquals(401, (error as TorBoxError.Http).status)
        assertEquals("API key is invalid", error.message)
    }

    @Test
    fun aPermanentFailureWithoutAnEnvelopeReportsTheStatus() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, "unauthorized", status = 401)
        }

        val error = torBoxError { torBoxApi(transport).listTorrents() }

        assertEquals(401, (error as TorBoxError.Http).status)
        assertEquals("HTTP 401", error.message)
    }

    @Test
    fun deleteTorrentPostsTheControlOperationAsJson() = runBlocking {
        val transport = TorBoxTransport { request -> torBoxResponse(request, successEnvelope("{}")) }

        torBoxApi(transport).deleteTorrent(42)

        val request = transport.requests.first()
        assertEquals("https://api.torbox.app/v1/api/torrents/controltorrent", request.url)
        assertEquals("POST", request.method)
        assertEquals("application/json", request.contentType)
        assertEquals("""{"torrent_id":42,"operation":"delete"}""", request.body)
        assertEquals("Bearer $TORBOX_KEY", request.headers["Authorization"])
    }

    @Test
    fun aRejectedReplyNeverCarriesTheKeyOrAPresignedUrl() = runBlocking {
        val presigned = "https://store-1.torbox.app/presigned/one.mp3?token=SECRET-LINK-TOKEN"
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                failureEnvelope("The link $presigned expired for key $TORBOX_KEY"),
            )
        }

        val message = torBoxError { torBoxApi(transport).requestDownloadLink(42) }.message.orEmpty()

        assertFalse(message.contains("SECRET-LINK-TOKEN"))
        assertFalse(message.contains(TORBOX_KEY))
        assertFalse(message.contains(presigned))
    }

    @Test
    fun aDownloadLinkNeverPrintsItsUrl() {
        val link = TorBoxDownloadLink(
            "https://store-1.torbox.app/presigned/one.mp3?token=SECRET-LINK-TOKEN",
        )

        assertFalse(link.toString().contains("SECRET-LINK-TOKEN"))
        assertFalse(link.toString().contains("store-1"))
    }
}
