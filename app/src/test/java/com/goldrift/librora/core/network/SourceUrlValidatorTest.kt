package com.goldrift.librora.core.network

import java.net.InetAddress
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceUrlValidatorTest {
    private val publicV4 = address("93.184.216.34")
    private val resolver = FakeDnsResolver(
        mapOf(
            "example.com" to listOf(publicV4),
            "loopback.example" to listOf(address("127.0.0.1")),
            "private.example" to listOf(address("10.1.2.3")),
            "mixed.example" to listOf(publicV4, address("192.168.1.10")),
            "empty.example" to emptyList(),
        ),
    )
    private val validator = SourceUrlValidator(resolver)

    @Test
    fun publicHttpsHostIsAllowed() {
        val result = validator.validate("https://example.com/path?q=1")

        assertTrue(result is UrlValidation.Valid)
        assertEquals("https://example.com/path?q=1", (result as UrlValidation.Valid).url.toString())
    }

    @Test
    fun explicitDefaultPortIsAllowed() {
        assertTrue(validator.validate("https://example.com:443/") is UrlValidation.Valid)
    }

    @Test
    fun publicIpv4LiteralIsAllowed() {
        assertTrue(validator.validate("https://93.184.216.34/") is UrlValidation.Valid)
    }

    @Test
    fun publicIpv6LiteralIsAllowed() {
        assertTrue(validator.validate("https://[2001:4860:4860::8888]/") is UrlValidation.Valid)
    }

    @Test
    fun httpIsRefused() {
        assertRefused("http://example.com/", UrlRefusalReason.NOT_HTTPS)
    }

    @Test
    fun userInfoIsRefused() {
        assertRefused("https://user:pass@example.com/", UrlRefusalReason.USERINFO_PRESENT)
        assertRefused("https://user@example.com/", UrlRefusalReason.USERINFO_PRESENT)
    }

    @Test
    fun nonStandardPortIsRefused() {
        assertRefused("https://example.com:8443/", UrlRefusalReason.NON_STANDARD_PORT)
    }

    @Test
    fun emptyHostIsRefused() {
        assertRefused("https://", UrlRefusalReason.EMPTY_HOST)
        assertRefused("https:///path", UrlRefusalReason.EMPTY_HOST)
        assertRefused("https://:443/path", UrlRefusalReason.EMPTY_HOST)
    }

    @Test
    fun privateIpv4IsRefused() {
        assertRefused("https://10.0.0.1/", UrlRefusalReason.ADDRESS_PRIVATE)
        assertRefused("https://172.16.0.1/", UrlRefusalReason.ADDRESS_PRIVATE)
        assertRefused("https://172.31.255.255/", UrlRefusalReason.ADDRESS_PRIVATE)
        assertRefused("https://192.168.1.1/", UrlRefusalReason.ADDRESS_PRIVATE)
        assertRefused("https://100.64.0.1/", UrlRefusalReason.ADDRESS_PRIVATE)
        assertRefused("https://198.18.0.1/", UrlRefusalReason.ADDRESS_PRIVATE)
    }

    @Test
    fun loopbackIpv4IsRefused() {
        assertRefused("https://127.0.0.1/", UrlRefusalReason.ADDRESS_LOOPBACK)
        assertRefused("https://127.42.0.9/", UrlRefusalReason.ADDRESS_LOOPBACK)
    }

    @Test
    fun linkLocalIpv4IsRefused() {
        assertRefused("https://169.254.169.254/", UrlRefusalReason.ADDRESS_LINK_LOCAL)
    }

    @Test
    fun unspecifiedIpv4IsRefused() {
        assertRefused("https://0.0.0.0/", UrlRefusalReason.ADDRESS_UNSPECIFIED)
        assertRefused("https://0.1.2.3/", UrlRefusalReason.ADDRESS_UNSPECIFIED)
    }

    @Test
    fun multicastIpv4IsRefused() {
        assertRefused("https://224.0.0.1/", UrlRefusalReason.ADDRESS_MULTICAST)
        assertRefused("https://239.255.255.250/", UrlRefusalReason.ADDRESS_MULTICAST)
    }

    @Test
    fun reservedIpv4IsRefused() {
        assertRefused("https://255.255.255.255/", UrlRefusalReason.ADDRESS_RESERVED)
        assertRefused("https://240.0.0.1/", UrlRefusalReason.ADDRESS_RESERVED)
    }

    @Test
    fun loopbackIpv6IsRefused() {
        assertRefused("https://[::1]/", UrlRefusalReason.ADDRESS_LOOPBACK)
    }

    @Test
    fun unspecifiedIpv6IsRefused() {
        assertRefused("https://[::]/", UrlRefusalReason.ADDRESS_UNSPECIFIED)
    }

    @Test
    fun linkLocalIpv6IsRefused() {
        assertRefused("https://[fe80::1]/", UrlRefusalReason.ADDRESS_LINK_LOCAL)
    }

    @Test
    fun uniqueLocalIpv6IsRefused() {
        assertRefused("https://[fc00::1]/", UrlRefusalReason.ADDRESS_UNIQUE_LOCAL)
        assertRefused("https://[fd12:3456::1]/", UrlRefusalReason.ADDRESS_UNIQUE_LOCAL)
    }

    @Test
    fun siteLocalIpv6IsRefused() {
        assertRefused("https://[fec0::1]/", UrlRefusalReason.ADDRESS_PRIVATE)
    }

    @Test
    fun multicastIpv6IsRefused() {
        assertRefused("https://[ff02::1]/", UrlRefusalReason.ADDRESS_MULTICAST)
    }

    @Test
    fun ipv4MappedIpv6IsRefusedByItsIpv4Class() {
        assertRefused("https://[::ffff:127.0.0.1]/", UrlRefusalReason.ADDRESS_LOOPBACK)
        assertRefused("https://[::ffff:10.0.0.1]/", UrlRefusalReason.ADDRESS_PRIVATE)
        assertRefused("https://[::ffff:169.254.1.1]/", UrlRefusalReason.ADDRESS_LINK_LOCAL)
    }

    @Test
    fun dnsResolvingToHostileAddressIsRefused() {
        assertRefused("https://loopback.example/", UrlRefusalReason.ADDRESS_LOOPBACK)
        assertRefused("https://private.example/", UrlRefusalReason.ADDRESS_PRIVATE)
    }

    @Test
    fun oneHostileAddressInAResolvedSetRefusesTheHost() {
        assertRefused("https://mixed.example/", UrlRefusalReason.ADDRESS_PRIVATE)
    }

    @Test
    fun structuralValidationAcceptsAHostnameWithoutResolvingIt() {
        val result = validator.validateStructure("https://missing.example/")

        assertTrue(result is UrlValidation.Valid)
    }

    @Test
    fun dnsFailureIsRefused() {
        assertRefused("https://missing.example/", UrlRefusalReason.DNS_FAILURE)
    }

    @Test
    fun emptyDnsAnswerIsRefused() {
        assertRefused("https://empty.example/", UrlRefusalReason.DNS_FAILURE)
    }

    private fun assertRefused(url: String, expected: UrlRefusalReason) {
        val result = validator.validate(url)
        assertTrue("expected refusal for $url but got $result", result is UrlValidation.Refused)
        assertEquals(expected, (result as UrlValidation.Refused).reason)
    }

    private class FakeDnsResolver(
        private val answers: Map<String, List<InetAddress>>,
    ) : DnsResolver {
        override fun resolve(host: String): List<InetAddress> =
            answers[host] ?: throw UnknownHostException(host)
    }

    private companion object {
        fun address(literal: String): InetAddress = InetAddress.getByName(literal)
    }
}
