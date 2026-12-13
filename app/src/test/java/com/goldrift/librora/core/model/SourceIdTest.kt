package com.goldrift.librora.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SourceIdTest {
    @Test
    fun constantsWrapTheirLegacyStorageValues() {
        assertEquals("LIBGEN", SourceId.LIBGEN.value)
        assertEquals("ZLIBRARY", SourceId.ZLIBRARY.value)
        assertEquals("ABB", SourceId.ABB.value)
        assertEquals("ANNAS", SourceId.ANNAS.value)
        assertEquals("WELIB", SourceId.WELIB.value)
    }

    @Test
    fun validUnknownIdIsAccepted() {
        assertEquals("com.example.fixture", SourceId("com.example.fixture").value)
    }

    @Test
    fun colonIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { SourceId("bad:id") }
    }

    @Test
    fun whitespaceIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { SourceId("bad id") }
        assertThrows(IllegalArgumentException::class.java) { SourceId(" bad") }
    }

    @Test
    fun blankAndEmptyAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { SourceId("") }
        assertThrows(IllegalArgumentException::class.java) { SourceId(" ") }
    }

    @Test
    fun over64CharsIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { SourceId("x".repeat(65)) }
    }

    @Test
    fun leadingNonAlphanumIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { SourceId("-abc") }
    }
}
