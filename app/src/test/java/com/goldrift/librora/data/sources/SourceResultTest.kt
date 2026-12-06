package com.goldrift.librora.data.sources

import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.network.ChallengeSignal
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SourceResultTest {
    private val item = SourceItem(
        sourceId = SourceId.LIBGEN,
        sourceRef = "libgen-1",
        sourceUrl = "https://libgen.example/book/1",
        title = "A Book",
        mediaType = MediaType.EBOOK,
        hashType = HashType.NONE,
    )

    @Test
    fun eachResultVariantKeepsItsPayload() {
        val challenge = ChallengeSignal(ChallengeProvider.CLOUDFLARE, "cf-mitigated")
        val cause = IllegalStateException("boom")

        assertEquals(
            listOf(item),
            (SourceResult.Success(listOf(item), page = 3) as SourceResult.Success).items,
        )
        assertEquals(3, (SourceResult.Success(listOf(item), page = 3) as SourceResult.Success).page)
        assertSame(SourceResult.Empty, SourceResult.Empty)
        assertEquals(challenge, (SourceResult.Blocked(challenge) as SourceResult.Blocked).challenge)
        assertEquals(
            Duration.ofSeconds(30),
            (SourceResult.RateLimited(Duration.ofSeconds(30)) as SourceResult.RateLimited).retryAfter,
        )
        assertEquals("not supported", (SourceResult.Refused("not supported") as SourceResult.Refused).reason)
        assertSame(cause, (SourceResult.Error(cause) as SourceResult.Error).cause)
    }
}
