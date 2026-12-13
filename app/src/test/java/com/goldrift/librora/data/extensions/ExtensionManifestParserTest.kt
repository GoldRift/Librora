package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.FilterDimension
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionManifestParserTest {

    private fun validJson(
        id: String = "com.example.books",
        apiVersion: String = "1",
    ): String = """
        {
          "id": "$id",
          "name": "Example Books",
          "version": "1.10.0",
          "apiVersion": $apiVersion,
          "mediaTypes": ["ebook", "audiobook"],
          "hosts": ["example.com", "cdn.example.org"],
          "capabilities": ["search", "detail", "resolveDownload", "resolveTorrent", "challenge.powSha1"],
          "pagination": "page",
          "filters": ["MEDIA_TYPE", "FORMAT", "LANGUAGE"],
          "settings": [
            {"key": "apiKey", "label": "API key", "type": "text", "default": ""},
            {"key": "baseUrl", "label": "Base URL", "type": "url", "default": "https://example.com/books", "allowedHosts": ["example.com"]},
            {"key": "sort", "label": "Sort order", "type": "select", "default": "newest", "options": ["newest", "title"]},
            {"key": "enabled", "label": "Enabled", "type": "bool", "default": true},
            {"key": "pageSize", "label": "Page size", "type": "number", "default": 25}
          ]
        }
    """.trimIndent()

    private fun assertRefused(json: String, reason: ManifestRefusalReason) {
        val result = ExtensionManifestParser.parse(json)
        assertTrue("expected Refused($reason) but was $result", result is ExtensionManifestResult.Refused)
        val refused = result as ExtensionManifestResult.Refused
        assertEquals(reason, refused.reason)
        assertTrue(refused.message.isNotBlank())
    }

    @Test
    fun validManifestParsesFieldByField() {
        val result = ExtensionManifestParser.parse(validJson())
        assertTrue(result is ExtensionManifestResult.Valid)
        val m = (result as ExtensionManifestResult.Valid).manifest
        assertEquals(SourceId("com.example.books"), m.id)
        assertEquals("Example Books", m.name)
        assertEquals(SemVer(1, 10, 0), m.version)
        assertEquals(1, m.version.major)
        assertEquals(10, m.version.minor)
        assertEquals(0, m.version.patch)
        assertEquals(1, m.apiVersion)
        assertEquals(listOf(MediaType.EBOOK, MediaType.AUDIOBOOK), m.mediaTypes)
        assertEquals(listOf("example.com", "cdn.example.org"), m.hosts)
        assertEquals(
            setOf(
                ExtensionCapability.SEARCH,
                ExtensionCapability.DETAIL,
                ExtensionCapability.RESOLVE_DOWNLOAD,
                ExtensionCapability.RESOLVE_TORRENT,
                ExtensionCapability.CHALLENGE_POW_SHA1,
            ),
            m.capabilities,
        )
        assertEquals(ExtensionPagination.PAGE, m.pagination)
        assertEquals(
            setOf(FilterDimension.MEDIA_TYPE, FilterDimension.FORMAT, FilterDimension.LANGUAGE),
            m.filters,
        )
        assertEquals(
            listOf(
                ExtensionSettingField.Text("apiKey", "API key", ""),
                ExtensionSettingField.Url("baseUrl", "Base URL", "https://example.com/books", listOf("example.com")),
                ExtensionSettingField.Select("sort", "Sort order", "newest", listOf("newest", "title")),
                ExtensionSettingField.Bool("enabled", "Enabled", true),
                ExtensionSettingField.Number("pageSize", "Page size", 25.0),
            ),
            m.settings,
        )
    }

    @Test
    fun semVerComparesNumerically() {
        assertTrue(SemVer(1, 10, 0) > SemVer(1, 2, 9))
        assertTrue(SemVer(2, 0, 0) > SemVer(1, 99, 99))
        assertEquals(0, SemVer(1, 2, 3).compareTo(SemVer(1, 2, 3)))
    }

    @Test
    fun legacyIdsAccepted() {
        for (legacy in listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB, SourceId.ANNAS, SourceId.WELIB)) {
            val result = ExtensionManifestParser.parse(validJson(id = legacy.value))
            assertTrue("$legacy should parse: $result", result is ExtensionManifestResult.Valid)
            assertEquals(legacy, (result as ExtensionManifestResult.Valid).manifest.id)
        }
    }

    @Test
    fun unknownTopLevelFieldIgnored() {
        val json = validJson().replace("\"pagination\": \"page\"", "\"pagination\": \"page\", \"futureField\": {\"x\": 1}")
        assertTrue(ExtensionManifestParser.parse(json) is ExtensionManifestResult.Valid)
    }

    @Test
    fun apiVersion99IsUnsupportedApi() {
        val result = ExtensionManifestParser.parse(validJson(apiVersion = "99"))
        assertEquals(ExtensionManifestResult.UnsupportedApi(99, setOf(1)), result)
    }

    @Test
    fun malformedJsonRefused() {
        assertRefused("{not json", ManifestRefusalReason.MALFORMED_JSON)
        assertRefused("[1,2]", ManifestRefusalReason.MALFORMED_JSON)
    }

    @Test
    fun colonInIdRefused() {
        assertRefused(validJson(id = "com.example:foo"), ManifestRefusalReason.INVALID_ID)
    }

    @Test
    fun uppercaseNonLegacyIdRefused() {
        assertRefused(validJson(id = "EXAMPLE.COM"), ManifestRefusalReason.INVALID_ID)
        assertRefused(validJson(id = "Foo.Bar"), ManifestRefusalReason.INVALID_ID)
    }

    @Test
    fun apiVersionZeroRefused() {
        assertRefused(validJson(apiVersion = "0"), ManifestRefusalReason.INVALID_API_VERSION)
    }

    @Test
    fun nonSemverVersionRefused() {
        assertRefused(validJson().replace("\"1.10.0\"", "\"1.2\""), ManifestRefusalReason.INVALID_VERSION)
    }

    @Test
    fun emptyHostsRefused() {
        assertRefused(
            validJson().replace("\"hosts\": [\"example.com\", \"cdn.example.org\"]", "\"hosts\": []"),
            ManifestRefusalReason.INVALID_HOST,
        )
    }

    @Test
    fun duplicateHostsRefused() {
        assertRefused(
            validJson().replace("\"hosts\": [\"example.com\", \"cdn.example.org\"]", "\"hosts\": [\"example.com\", \"example.com\"]"),
            ManifestRefusalReason.INVALID_HOST,
        )
    }

    @Test
    fun hostWithSchemeRefused() {
        assertRefused(validJson().replace("\"example.com\", \"cdn", "\"https://example.com\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
    }

    @Test
    fun hostWithPortRefused() {
        assertRefused(validJson().replace("\"example.com\", \"cdn", "\"example.com:8443\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
    }

    @Test
    fun privateAndLoopbackIpHostsRefused() {
        assertRefused(validJson().replace("\"example.com\", \"cdn", "\"192.168.1.1\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
        assertRefused(validJson().replace("\"example.com\", \"cdn", "\"127.0.0.1\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
        assertRefused(validJson().replace("\"example.com\", \"cdn", "\"10.0.0.5\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
        assertRefused(validJson().replace("\"example.com\", \"cdn", "\"169.254.169.254\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
    }

    @Test
    fun abbreviatedNumericHostsRefused() {
        for (host in listOf("2130706433", "2852039166", "127.1", "192.168.1", "999.1.1.1")) {
            assertRefused(validJson().replace("\"example.com\", \"cdn", "\"$host\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
        }
    }

    @Test
    fun publicDottedQuadHostAccepted() {
        val result = ExtensionManifestParser.parse(validJson().replace("\"example.com\", \"cdn", "\"93.184.216.34\", \"cdn"))
        assertTrue(result is ExtensionManifestResult.Valid)
        assertEquals(listOf("93.184.216.34", "cdn.example.org"), (result as ExtensionManifestResult.Valid).manifest.hosts)
    }

    @Test
    fun urlDefaultAbbreviatedNumericHostRefused() {
        assertRefused(validJson().replace("\"https://example.com/books\"", "\"https://2130706433/\""), ManifestRefusalReason.INVALID_SETTINGS)
    }

    @Test
    fun allowedHostsAbbreviatedNumericRefused() {
        assertRefused(validJson().replace("\"allowedHosts\": [\"example.com\"]", "\"allowedHosts\": [\"2130706433\"]"), ManifestRefusalReason.INVALID_SETTINGS)
    }

    @Test
    fun hexNumericHostsRefused() {
        for (host in listOf("0x7f000001", "0x7f.0.0.1", "0x7f.1")) {
            assertRefused(validJson().replace("\"example.com\", \"cdn", "\"$host\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
        }
    }

    @Test
    fun hexAllowedHostRefused() {
        assertRefused(validJson().replace("\"allowedHosts\": [\"example.com\"]", "\"allowedHosts\": [\"0x7f000001\"]"), ManifestRefusalReason.INVALID_SETTINGS)
    }

    @Test
    fun hexUrlDefaultRefused() {
        val withAllowed = validJson()
            .replace("\"https://example.com/books\"", "\"https://0x7f000001/\"")
            .replace("\"allowedHosts\": [\"example.com\"]", "\"allowedHosts\": [\"0x7f000001\"]")
        val withoutAllowed = validJson()
            .replace("\"https://example.com/books\"", "\"https://0x7f000001/\"")
            .replace(", \"allowedHosts\": [\"example.com\"]", "")
        assertRefused(withAllowed, ManifestRefusalReason.INVALID_SETTINGS)
        assertRefused(withoutAllowed, ManifestRefusalReason.INVALID_SETTINGS)
    }

    @Test
    fun trailingDotNumericUrlDefaultsRefusedWithoutAllowedHosts() {
        for (url in listOf("https://2130706433./", "https://127.0.0.1./", "https://127.1./", "https://192.168.1./")) {
            val json = validJson()
                .replace("\"https://example.com/books\"", "\"$url\"")
                .replace(", \"allowedHosts\": [\"example.com\"]", "")
            assertRefused(json, ManifestRefusalReason.INVALID_SETTINGS)
        }
    }

    @Test
    fun publicDottedQuadUrlDefaultsAccepted() {
        // Trailing-dot public quad was accepted before the fix (OkHttp keeps the dot, range check misses it); pin that.
        for (url in listOf("https://93.184.216.34/", "https://93.184.216.34./")) {
            val json = validJson()
                .replace("\"https://example.com/books\"", "\"$url\"")
                .replace(", \"allowedHosts\": [\"example.com\"]", "")
            val result = ExtensionManifestParser.parse(json)
            assertTrue("$url should parse: $result", result is ExtensionManifestResult.Valid)
        }
    }

    @Test
    fun labelOver63CharsRefused() {
        val longHost = "${"a".repeat(64)}.com"
        assertRefused(validJson().replace("\"example.com\", \"cdn", "\"$longHost\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
    }

    @Test
    fun labelOf63CharsAccepted() {
        val host = "${"a".repeat(63)}.com"
        val result = ExtensionManifestParser.parse(validJson().replace("\"example.com\", \"cdn", "\"$host\", \"cdn"))
        assertTrue(result is ExtensionManifestResult.Valid)
        assertEquals(listOf(host, "cdn.example.org"), (result as ExtensionManifestResult.Valid).manifest.hosts)
    }

    @Test
    fun localhostHostRefused() {
        assertRefused(validJson().replace("\"example.com\", \"cdn", "\"localhost\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
    }

    @Test
    fun uppercaseHostRefused() {
        assertRefused(validJson().replace("\"example.com\", \"cdn", "\"EXAMPLE.com\", \"cdn"), ManifestRefusalReason.INVALID_HOST)
    }

    @Test
    fun unknownCapabilityRefused() {
        assertRefused(validJson().replace("\"search\"", "\"download\""), ManifestRefusalReason.INVALID_CAPABILITY)
    }

    @Test
    fun powSha1WithoutSearchRefused() {
        assertRefused(validJson().replace("\"search\", \"detail\"", "\"detail\""), ManifestRefusalReason.INVALID_CAPABILITY)
    }

    @Test
    fun unknownMediaTypeRefused() {
        assertRefused(validJson().replace("\"ebook\"", "\"video\""), ManifestRefusalReason.INVALID_MEDIA_TYPE)
    }

    @Test
    fun emptyMediaTypesRefused() {
        assertRefused(
            validJson().replace("\"mediaTypes\": [\"ebook\", \"audiobook\"]", "\"mediaTypes\": []"),
            ManifestRefusalReason.INVALID_MEDIA_TYPE,
        )
    }

    @Test
    fun unknownFilterDimensionRefused() {
        assertRefused(validJson().replace("\"MEDIA_TYPE\"", "\"PRICE\""), ManifestRefusalReason.INVALID_FILTER)
        assertRefused(validJson().replace("\"FORMAT\"", "\"format\""), ManifestRefusalReason.INVALID_FILTER)
    }

    @Test
    fun selectDefaultOutsideOptionsRefused() {
        assertRefused(validJson().replace("\"default\": \"newest\"", "\"default\": \"oldest\""), ManifestRefusalReason.INVALID_SETTINGS)
    }

    @Test
    fun urlDefaultHttpRefused() {
        assertRefused(validJson().replace("\"https://example.com/books\"", "\"http://example.com/books\""), ManifestRefusalReason.INVALID_SETTINGS)
    }

    @Test
    fun urlDefaultOutsideAllowedHostsRefused() {
        assertRefused(validJson().replace("\"allowedHosts\": [\"example.com\"]", "\"allowedHosts\": [\"other.example.org\"]"), ManifestRefusalReason.INVALID_SETTINGS)
    }

    @Test
    fun unknownSettingsTypeRefused() {
        assertRefused(validJson().replace("\"type\": \"text\"", "\"type\": \"password\""), ManifestRefusalReason.INVALID_SETTINGS)
    }
}