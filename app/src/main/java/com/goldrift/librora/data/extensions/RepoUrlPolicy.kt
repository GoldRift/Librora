package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.core.network.SystemDnsResolver
import com.goldrift.librora.core.network.UrlValidation

/**
 * Validates repository, index, and package-file URLs and every redirect target.
 * Fetch-time [validate] includes DNS resolution checks (private, loopback,
 * link-local, and reserved resolved or literal addresses are refused).
 * [validateStructure] never resolves DNS and is for offline add-time checks only.
 */
class RepoUrlPolicy(
    dnsResolver: DnsResolver = SystemDnsResolver(),
) {
    private val validator = SourceUrlValidator(dnsResolver)

    fun validate(rawUrl: String): UrlValidation = validator.validate(rawUrl)

    fun validateStructure(rawUrl: String): UrlValidation = validator.validateStructure(rawUrl)
}
