package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.data.torbox.TorBoxTransport
import com.goldrift.librora.data.torbox.successEnvelope
import com.goldrift.librora.data.torbox.torBoxClient
import com.goldrift.librora.data.torbox.torBoxResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorBoxDownloadLinkRefresherTest {
    @Test
    fun aTorBoxJobGetsAFreshPresignedLink() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                successEnvelope("\"https://store-1.torbox.test/presigned/dune.m4b\""),
            )
        }

        val refresh = refresher(transport).refresh(torBoxJob())

        assertEquals(
            DownloadLinkRefresh.Refreshed("https://store-1.torbox.test/presigned/dune.m4b"),
            refresh,
        )
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun aJobWithoutATorrentIdHasNoLink() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, successEnvelope("\"https://store-1.torbox.test/presigned/dune.m4b\""))
        }

        val refresh = refresher(transport).refresh(torBoxJob(torrentId = null))

        assertTrue(refresh is DownloadLinkRefresh.Unavailable)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun aRefusedLinkCarriesNoKeyOrUrl() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(
                request,
                """{"success":false,"error":"BAD_REQUEST","detail":"no such torrent"}""",
                status = 400,
            )
        }

        val refresh = refresher(transport).refresh(torBoxJob())

        val message = (refresh as DownloadLinkRefresh.Unavailable).message
        assertFalse(message.contains("torbox-test-key"))
        assertEquals("no such torrent", message)
    }

    private fun refresher(transport: TorBoxTransport): TorBoxDownloadLinkRefresher =
        TorBoxDownloadLinkRefresher(torBoxClient(transport))

    private fun torBoxJob(
        torrentId: Long? = 42L,
        fileId: Long? = 3L,
    ): DownloadJob = DownloadJob(
        id = "job-1",
        assetId = "asset-1",
        kind = DownloadKind.TORBOX,
        createdAt = 1_000L,
        updatedAt = 1_000L,
        torboxTorrentId = torrentId,
        torboxFileId = fileId,
    )
}
