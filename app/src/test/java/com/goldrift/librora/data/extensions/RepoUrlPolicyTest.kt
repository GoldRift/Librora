package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.UrlRefusalReason
import com.goldrift.librora.core.network.UrlValidation
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoUrlPolicyTest {
    private val publicAddr = InetAddress.getByName("93.184.216.34")
    private val resolver = DnsResolver { host ->
        when (host) {
            "example.com" -> listOf(publicAddr)
            "private.example" -> listOf(InetAddress.getByName("192.168.1.10"))
            "loopback.example" -> listOf(InetAddress.getByName("127.0.0.1"))
            "linklocal.example" -> listOf(InetAddress.getByName("169.254.1.1"))
            else -> throw java.net.UnknownHostException(host)
        }
    }
    private val policy = RepoUrlPolicy(resolver)

    @Test
    fun publicHttpsViaFakeDnsIsValid() {
        val result = policy.validate("https://example.com/repo/index.json")
        assertTrue(result is UrlValidation.Valid)
        assertEquals("https://example.com/repo/index.json", (result as UrlValidation.Valid).url.toString())
    }

    @Test
    fun publicIpLiteralIsValid() {
        assertTrue(policy.validate("https://93.184.216.34/index.json") is UrlValidation.Valid)
    }

    @Test
    fun privateResolvingHostnameRefused() {
        val result = policy.validate("https://private.example/index.json")
        assertTrue(result is UrlValidation.Refused)
        assertEquals(UrlRefusalReason.ADDRESS_PRIVATE, (result as UrlValidation.Refused).reason)
    }

    @Test
    fun loopbackAndLinkLocalResolvingHostnamesRefused() {
        assertTrue(policy.validate("https://loopback.example/") is UrlValidation.Refused)
        assertTrue(policy.validate("https://linklocal.example/") is UrlValidation.Refused)
    }

    @Test
    fun structuralRefusals() {
        assertRefused("http://example.com/", UrlRefusalReason.NOT_HTTPS)
        assertRefused("https://user@example.com/", UrlRefusalReason.USERINFO_PRESENT)
        assertRefused("https://user:pass@example.com/", UrlRefusalReason.USERINFO_PRESENT)
        assertRefused("https://example.com:8443/", UrlRefusalReason.NON_STANDARD_PORT)
        assertRefused("https://127.0.0.1/", UrlRefusalReason.ADDRESS_LOOPBACK)
        assertRefused("https://192.168.1.1/", UrlRefusalReason.ADDRESS_PRIVATE)
        assertRefused("https://10.0.0.5/", UrlRefusalReason.ADDRESS_PRIVATE)
        assertRefused("https://169.254.169.254/", UrlRefusalReason.ADDRESS_LINK_LOCAL)
        assertRefused("https://[::1]/", UrlRefusalReason.ADDRESS_LOOPBACK)
    }

    @Test
    fun structuralVariantDoesNotResolveDns() {
        assertTrue(policy.validateStructure("https://private.example/index.json") is UrlValidation.Valid)
        assertTrue(policy.validateStructure("https://127.0.0.1/") is UrlValidation.Refused)
        assertTrue(policy.validateStructure("http://example.com/") is UrlValidation.Refused)
    }

    private fun assertRefused(url: String, reason: UrlRefusalReason) {
        val result = policy.validate(url)
        assertTrue(result is UrlValidation.Refused)
        assertEquals(reason, (result as UrlValidation.Refused).reason)
    }
}
