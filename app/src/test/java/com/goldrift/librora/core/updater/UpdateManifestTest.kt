package com.goldrift.librora.core.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateManifestTest {

    // 64 uppercase hex chars; stored value must be lowercase.
    private val shaUpper = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"
    private val shaLower = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    private fun validJson(
        version: String = "1.2.3",
        versionCode: Int = 10203,
        notes: String = "Bug fixes",
        url: String = "https://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk",
        size: String = "12345678",
        sha256: String = shaUpper,
    ): String =
        """{"version":"$version","versionCode":$versionCode,"notes":"$notes","apk":{"url":"$url","size":$size,"sha256":"$sha256"}}"""

    @Test
    fun validManifestParsesFieldByFieldAndLowercasesSha() {
        val manifest = UpdateManifestParser.parse(validJson())

        assertEquals(
            UpdateManifest(
                version = "1.2.3",
                versionCode = 10203,
                notes = "Bug fixes",
                apkUrl = "https://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk",
                apkSize = 12345678L,
                apkSha256 = shaLower,
            ),
            manifest,
        )
        assertEquals(manifest, manifest?.let { UpdateManifestParser.parse(UpdateManifestParser.toJson(it)) })
    }

    @Test
    fun absentNotesDefaultsToEmpty() {
        val json = """{"version":"1.2.3","versionCode":10203,"apk":{"url":"https://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk","size":12345678,"sha256":"$shaLower"}}"""

        assertEquals("", UpdateManifestParser.parse(json)?.notes)
    }

    @Test
    fun rejectsNonHttpsUrl() {
        assertNull(UpdateManifestParser.parse(validJson(url = "http://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk")))
    }

    @Test
    fun rejectsForeignHost() {
        assertNull(UpdateManifestParser.parse(validJson(url = "https://example.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk")))
    }

    @Test
    fun rejectsWrongPathPrefix() {
        assertNull(UpdateManifestParser.parse(validJson(url = "https://github.com/GoldRift/Librora/other/v1.2.3/librora.apk")))
    }

    @Test
    fun rejectsZeroSize() {
        assertNull(UpdateManifestParser.parse(validJson(size = "0")))
    }

    @Test
    fun rejectsNegativeSize() {
        assertNull(UpdateManifestParser.parse(validJson(size = "-5")))
    }

    @Test
    fun rejectsFractionalSize() {
        assertNull(UpdateManifestParser.parse(validJson(size = "12345678.5")))
    }

    @Test
    fun rejectsShortSha256() {
        assertNull(UpdateManifestParser.parse(validJson(sha256 = shaLower.dropLast(1))))
    }

    @Test
    fun rejectsNonHexSha256() {
        assertNull(UpdateManifestParser.parse(validJson(sha256 = "g" + shaLower.drop(1))))
    }

    @Test
    fun rejectsMinorAt100() {
        assertNull(UpdateManifestParser.parse(validJson(version = "1.100.3", versionCode = 20003)))
    }

    @Test
    fun rejectsPatchAt100() {
        assertNull(UpdateManifestParser.parse(validJson(version = "1.2.100", versionCode = 10300)))
    }

    @Test
    fun rejectsVersionCodeMismatch() {
        assertNull(UpdateManifestParser.parse(validJson(versionCode = 10204)))
    }

    @Test
    fun rejectsZeroVersionCode() {
        assertNull(UpdateManifestParser.parse(validJson(version = "0.0.0", versionCode = 0)))
    }

    @Test
    fun rejectsNegativeVersionCode() {
        assertNull(UpdateManifestParser.parse(validJson(versionCode = -1)))
    }
}
