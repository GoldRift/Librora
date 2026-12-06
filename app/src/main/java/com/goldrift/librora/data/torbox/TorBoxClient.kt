package com.goldrift.librora.data.torbox

import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.OkHttpTransport
import com.goldrift.librora.core.network.ResponseClassifier
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.SourceUrlValidator
import kotlinx.coroutines.delay

/**
 * What one TorBox call means to the caller. Expected failures are values, so the download engine
 * can queue a create, back off on a rate limit and prompt for a plan without parsing messages.
 */
sealed interface TorBoxApiResult<out T> {
    data class Ok<T>(val value: T) : TorBoxApiResult<T>

    /** The slot limit is full; TorBox starts the torrent itself, so a retry only duplicates it. */
    data class Queued(val create: TorBoxCreateResult) : TorBoxApiResult<Nothing>

    data class RateLimited(val retryAfterMillis: Long?) : TorBoxApiResult<Nothing>

    data object PaymentRequired : TorBoxApiResult<Nothing>

    /** Every other expected failure, with a message that carries no key, token or presigned URL. */
    data class Refused(val message: String) : TorBoxApiResult<Nothing>
}

/**
 * The TorBox entry point the download pipeline uses. It reads the key at call time because the
 * user can clear it in Settings at any moment, and with no key TorBox is not offered at all.
 */
class TorBoxClient(
    private val apiKey: () -> String?,
    transport: HttpTransport = OkHttpTransport(),
    validator: SourceUrlValidator = SourceUrlValidator(),
    rateLimiter: HostRateLimiter = HostRateLimiter(),
    classifier: ResponseClassifier = ResponseClassifier(),
    sleep: suspend (Long) -> Unit = { delay(it) },
) {
    /** With no key TorBox is not offered at all, so the caller offers the magnet instead. */
    val hasApiKey: Boolean
        get() = !apiKey().isNullOrBlank()

    private val http: SourceHttpClient = SourceHttpClient(
        validator = validator,
        rateLimiter = rateLimiter,
        classifier = classifier,
        transport = transport,
        sleep = sleep,
    )

    suspend fun createTorrent(magnet: String): TorBoxApiResult<TorBoxCreateResult> =
        when (val result = call { api -> api.createTorrent(magnet) }) {
            is TorBoxApiResult.Ok ->
                if (result.value.queued) TorBoxApiResult.Queued(result.value) else result
            else -> result
        }

    suspend fun listTorrents(
        files: Boolean = false,
        stop: (List<TorBoxTorrent>) -> Boolean = { false },
    ): TorBoxApiResult<List<TorBoxTorrent>> =
        call { api -> api.listTorrents(files = files, stop = stop) }

    suspend fun findByHash(
        infoHash: String,
        files: Boolean = false,
    ): TorBoxApiResult<TorBoxTorrent?> = call { api -> api.findByHash(infoHash, files) }

    /** One mylist walk that stops at [torrentId]; a torrent TorBox no longer lists reads as absent. */
    suspend fun findByTorrentId(
        torrentId: Long,
        files: Boolean = false,
    ): TorBoxApiResult<TorBoxTorrent?> = call { api ->
        api.listTorrents(files = files) { page -> page.any { it.id == torrentId } }
            .firstOrNull { it.id == torrentId }
    }

    suspend fun requestDownloadLink(
        torrentId: Long,
        fileId: Long? = null,
    ): TorBoxApiResult<TorBoxDownloadLink> =
        call { api -> api.requestDownloadLink(torrentId, fileId) }

    suspend fun deleteTorrent(torrentId: Long): TorBoxApiResult<Unit> =
        call { api -> api.deleteTorrent(torrentId) }

    private suspend fun <T> call(block: suspend (TorBoxApi) -> T): TorBoxApiResult<T> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return TorBoxApiResult.Refused(NO_API_KEY)
        return try {
            TorBoxApiResult.Ok(block(TorBoxApi(http, key)))
        } catch (error: TorBoxError) {
            error.toResult()
        }
    }

    private fun TorBoxError.toResult(): TorBoxApiResult<Nothing> = when (this) {
        is TorBoxError.RateLimited -> TorBoxApiResult.RateLimited(retryAfterMillis)
        is TorBoxError.PaymentRequired -> TorBoxApiResult.PaymentRequired
        else -> TorBoxApiResult.Refused(message ?: "TorBox request failed")
    }

    private companion object {
        const val NO_API_KEY = "TorBox API key is not set"
    }
}
