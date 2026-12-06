package com.goldrift.librora.core.network

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class UrlRefusalReason {
    MALFORMED_URL,
    EMPTY_HOST,
    NOT_HTTPS,
    USERINFO_PRESENT,
    NON_STANDARD_PORT,
    DNS_FAILURE,
    ADDRESS_PRIVATE,
    ADDRESS_LOOPBACK,
    ADDRESS_LINK_LOCAL,
    ADDRESS_UNSPECIFIED,
    ADDRESS_MULTICAST,
    ADDRESS_UNIQUE_LOCAL,
    ADDRESS_RESERVED,
}

sealed interface UrlValidation {
    data class Valid(val url: HttpUrl) : UrlValidation

    data class Refused(
        val reason: UrlRefusalReason,
        val host: String? = null,
        val address: InetAddress? = null,
        val cause: Throwable? = null,
    ) : UrlValidation
}

fun interface DnsResolver {
    fun resolve(host: String): List<InetAddress>
}

class SystemDnsResolver : DnsResolver {
    override fun resolve(host: String): List<InetAddress> = InetAddress.getAllByName(host).toList()
}

class SourceUrlValidator(
    private val dnsResolver: DnsResolver = SystemDnsResolver(),
) {
    fun validate(rawUrl: String): UrlValidation {
        val structural = validateStructure(rawUrl)
        if (structural !is UrlValidation.Valid) return structural

        val url = structural.url
        if (isIpLiteral(url.host)) return structural
        return validateResolvedHost(url)
    }

    /** Scheme, host and literal address checks that need no DNS, for offline restores. */
    fun validateStructure(rawUrl: String): UrlValidation {
        if (hasEmptyAuthority(rawUrl)) {
            return UrlValidation.Refused(UrlRefusalReason.EMPTY_HOST)
        }

        val url = rawUrl.toHttpUrlOrNull()
            ?: return UrlValidation.Refused(UrlRefusalReason.MALFORMED_URL)

        if (!url.isHttps) {
            return UrlValidation.Refused(UrlRefusalReason.NOT_HTTPS, host = url.host)
        }
        if (hasUserInfo(rawUrl)) {
            return UrlValidation.Refused(UrlRefusalReason.USERINFO_PRESENT, host = url.host)
        }
        if (url.port != HTTPS_PORT) {
            return UrlValidation.Refused(UrlRefusalReason.NON_STANDARD_PORT, host = url.host)
        }
        if (url.host.isEmpty()) {
            return UrlValidation.Refused(UrlRefusalReason.EMPTY_HOST)
        }

        if (isIpLiteral(url.host)) {
            val literal = try {
                InetAddress.getByName(url.host)
            } catch (_: UnknownHostException) {
                return UrlValidation.Refused(UrlRefusalReason.MALFORMED_URL, host = url.host)
            }
            return checkAddress(url, literal)
        }
        return UrlValidation.Valid(url)
    }

    private fun isIpLiteral(host: String): Boolean =
        host.contains(':') || IPV4_LITERAL.matches(host)

    private fun validateResolvedHost(url: HttpUrl): UrlValidation {
        val addresses = try {
            dnsResolver.resolve(url.host)
        } catch (cause: Exception) {
            return UrlValidation.Refused(UrlRefusalReason.DNS_FAILURE, host = url.host, cause = cause)
        }
        if (addresses.isEmpty()) {
            return UrlValidation.Refused(UrlRefusalReason.DNS_FAILURE, host = url.host)
        }
        for (address in addresses) {
            blockedReason(address)?.let { reason ->
                return UrlValidation.Refused(reason, host = url.host, address = address)
            }
        }
        return UrlValidation.Valid(url)
    }

    private fun checkAddress(url: HttpUrl, address: InetAddress): UrlValidation {
        val reason = blockedReason(address)
            ?: return UrlValidation.Valid(url)
        return UrlValidation.Refused(reason, host = url.host, address = address)
    }

    private fun blockedReason(address: InetAddress): UrlRefusalReason? = when (address) {
        is Inet4Address -> ipv4Reason(address.address)
        is Inet6Address -> ipv6Reason(address.address)
        else -> UrlRefusalReason.ADDRESS_RESERVED
    }

    private fun ipv6Reason(bytes: ByteArray): UrlRefusalReason? {
        if (bytes.size != IPV6_BYTES) return UrlRefusalReason.ADDRESS_RESERVED

        val isIpv4Mapped = bytes.take(10).all { it == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() &&
            bytes[11] == 0xFF.toByte()
        if (isIpv4Mapped) {
            return ipv4Reason(bytes.copyOfRange(12, 16))
        }

        if (bytes.all { it == 0.toByte() }) {
            return UrlRefusalReason.ADDRESS_UNSPECIFIED
        }
        if (bytes.take(15).all { it == 0.toByte() } && bytes[15] == 1.toByte()) {
            return UrlRefusalReason.ADDRESS_LOOPBACK
        }
        if (bytes.take(12).all { it == 0.toByte() }) {
            return ipv4Reason(bytes.copyOfRange(12, 16))
        }

        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        return when {
            first == 0xFF -> UrlRefusalReason.ADDRESS_MULTICAST
            first == 0xFE && (second and 0xC0) == 0x80 -> UrlRefusalReason.ADDRESS_LINK_LOCAL
            first and 0xFE == 0xFC -> UrlRefusalReason.ADDRESS_UNIQUE_LOCAL
            first == 0xFE && (second and 0xC0) == 0xC0 -> UrlRefusalReason.ADDRESS_PRIVATE
            else -> null
        }
    }

    private fun ipv4Reason(bytes: ByteArray): UrlRefusalReason? {
        if (bytes.size != IPV4_BYTES) return UrlRefusalReason.ADDRESS_RESERVED

        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        val third = bytes[2].toInt() and 0xFF
        return when {
            first == 0 -> UrlRefusalReason.ADDRESS_UNSPECIFIED
            first == 127 -> UrlRefusalReason.ADDRESS_LOOPBACK
            first == 169 && second == 254 -> UrlRefusalReason.ADDRESS_LINK_LOCAL
            first == 10 -> UrlRefusalReason.ADDRESS_PRIVATE
            first == 172 && second in 16..31 -> UrlRefusalReason.ADDRESS_PRIVATE
            first == 192 && second == 168 -> UrlRefusalReason.ADDRESS_PRIVATE
            first == 100 && second in 64..127 -> UrlRefusalReason.ADDRESS_PRIVATE
            first == 192 && second == 0 && third == 0 -> UrlRefusalReason.ADDRESS_PRIVATE
            first == 198 && second in 18..19 -> UrlRefusalReason.ADDRESS_PRIVATE
            first == 192 && second == 0 && third == 2 -> UrlRefusalReason.ADDRESS_PRIVATE
            first == 198 && second == 51 && third == 100 -> UrlRefusalReason.ADDRESS_PRIVATE
            first == 203 && second == 0 && third == 113 -> UrlRefusalReason.ADDRESS_PRIVATE
            first in 224..239 -> UrlRefusalReason.ADDRESS_MULTICAST
            first >= 240 -> UrlRefusalReason.ADDRESS_RESERVED
            else -> null
        }
    }

    private fun hasEmptyAuthority(rawUrl: String): Boolean {
        val schemeEnd = rawUrl.indexOf("://")
        if (schemeEnd < 0) return false
        val start = schemeEnd + 3
        var end = start
        while (end < rawUrl.length && rawUrl[end] !in AUTHORITY_TERMINATORS) end++
        val authority = rawUrl.substring(start, end)
        return authority.isEmpty() || authority.startsWith(':')
    }

    private fun hasUserInfo(rawUrl: String): Boolean {
        val schemeEnd = rawUrl.indexOf("://")
        if (schemeEnd < 0) return false
        val start = schemeEnd + 3
        var end = start
        while (end < rawUrl.length && rawUrl[end] !in AUTHORITY_TERMINATORS) end++
        return '@' in rawUrl.substring(start, end)
    }

    private companion object {
        const val HTTPS_PORT = 443
        const val IPV4_BYTES = 4
        const val IPV6_BYTES = 16
        const val AUTHORITY_TERMINATORS = "/?#"

        val IPV4_LITERAL = Regex("""\d{1,3}(\.\d{1,3}){3}""")
    }
}
