package com.goldrift.librora.data.torbox

sealed interface TorBoxKeyTestResult {
    data object Ok : TorBoxKeyTestResult

    data class Refused(val message: String) : TorBoxKeyTestResult
}

interface TorBoxKeyTester {
    suspend fun test(candidate: String): TorBoxKeyTestResult
}

/**
 * Tests a candidate key with one list call and never persists it: the client built here holds
 * the candidate only for that call, like the saved-key client in TorBoxModule.
 */
class DefaultTorBoxKeyTester(
    private val clientFactory: (String) -> TorBoxClient = { candidate -> TorBoxClient(apiKey = { candidate }) },
) : TorBoxKeyTester {
    override suspend fun test(candidate: String): TorBoxKeyTestResult {
        if (candidate.isBlank()) return TorBoxKeyTestResult.Refused(BLANK)
        return when (val result = clientFactory(candidate).listTorrents()) {
            is TorBoxApiResult.Ok -> TorBoxKeyTestResult.Ok
            is TorBoxApiResult.Refused ->
                TorBoxKeyTestResult.Refused(redactTorBoxText(result.message, candidate))
            is TorBoxApiResult.RateLimited ->
                TorBoxKeyTestResult.Refused("TorBox is rate limiting requests. Try again later.")
            is TorBoxApiResult.PaymentRequired ->
                TorBoxKeyTestResult.Refused("TorBox requires a paid plan for this account")
            is TorBoxApiResult.Queued -> TorBoxKeyTestResult.Refused("TorBox request failed")
        }
    }

    private companion object {
        const val BLANK = "TorBox API key is blank"
    }
}
