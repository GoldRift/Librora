package com.goldrift.librora.data.torbox

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorBoxClientTest {
    @Test
    fun aCreatedTorrentComesBackAsOk() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, successEnvelope("""{"hash":"$BOOK_HASH","torrent_id":42}"""))
        }

        val result = torBoxClient(transport).createTorrent(BOOK_MAGNET)

        assertEquals(
            TorBoxApiResult.Ok(TorBoxCreateResult(torrentId = 42L, infoHash = BOOK_HASH)),
            result,
        )
    }

    @Test
    fun aQueuedCreateIsItsOwnOutcome() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                successEnvelope(
                    """{"queued_id":7,"hash":"$BOOK_HASH",""" +
                        """"current_active_downloads":3,"active_limit":3}""",
                ),
            )
        }

        val result = torBoxClient(transport).createTorrent(BOOK_MAGNET)

        assertEquals(
            TorBoxApiResult.Queued(
                TorBoxCreateResult(
                    torrentId = null,
                    infoHash = BOOK_HASH,
                    queuedId = 7L,
                    currentActiveDownloads = 3,
                    activeLimit = 3,
                ),
            ),
            result,
        )
    }

    @Test
    fun aRateLimitKeepsItsRetryAfter() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, "", status = 429, headers = mapOf("Retry-After" to "90"))
        }

        val result = torBoxClient(transport).createTorrent(BOOK_MAGNET)

        assertEquals(TorBoxApiResult.RateLimited(90_000L), result)
    }

    @Test
    fun paymentRequiredIsItsOwnOutcome() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                failureEnvelope("This torrent needs a bigger plan"),
                status = 402,
            )
        }

        val result = torBoxClient(transport).createTorrent(BOOK_MAGNET)

        assertEquals(TorBoxApiResult.PaymentRequired, result)
    }

    @Test
    fun everyOtherFailureIsRefusedWithItsDetail() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, failureEnvelope("API key is invalid"), status = 401)
        }

        val result = torBoxClient(transport).createTorrent(BOOK_MAGNET)

        assertEquals(TorBoxApiResult.Refused("API key is invalid"), result)
    }

    @Test
    fun anUnreachableTorBoxIsRefusedWithoutLeakingTheKey() = runBlocking {
        val transport = TorBoxTransport {
            val url = "https://api.torbox.app/v1/api/torrents/mylist?token=$TORBOX_KEY"
            throw IOException("connect failed for $url")
        }

        val result = torBoxClient(transport).listTorrents()

        assertEquals(TorBoxApiResult.Refused("TorBox could not be reached"), result)
    }

    @Test
    fun aMissingKeyIsRefusedWithoutCallingTorBox() = runBlocking {
        val transport = TorBoxTransport {
            throw AssertionError("TorBox must not be called without a key")
        }
        val client = torBoxClient(transport, apiKey = null)

        assertEquals(
            TorBoxApiResult.Refused("TorBox API key is not set"),
            client.createTorrent(BOOK_MAGNET),
        )
        assertEquals(
            TorBoxApiResult.Refused("TorBox API key is not set"),
            torBoxClient(transport, apiKey = "   ").requestDownloadLink(torrentId = 42),
        )
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun aMissingTorrentComesBackAsOkWithNull() = runBlocking {
        val transport = TorBoxTransport { request -> torBoxResponse(request, torrentPage(1)) }

        val result = torBoxClient(transport).findByHash(BOOK_HASH)

        assertEquals(TorBoxApiResult.Ok(null), result)
    }

    @Test
    fun aDeletedTorrentComesBackAsOkUnit() = runBlocking {
        val transport = TorBoxTransport { request -> torBoxResponse(request, successEnvelope("{}")) }

        val result = torBoxClient(transport).deleteTorrent(42)

        assertEquals(TorBoxApiResult.Ok(Unit), result)
        assertFalse(transport.requests.isEmpty())
    }
}
