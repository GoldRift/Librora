package com.goldrift.librora.data.sources.abb

/**
 * Supplies the configured AudiobookBay base URL, read once per operation. A null or blank value
 * falls back to the allowlisted default inside [AbbHostPolicy.validateBaseUrl]; a refused value is
 * reported instead of being replaced by a hardcoded host.
 */
fun interface AbbBaseUrlProvider {
    suspend fun baseUrl(): String?
}
