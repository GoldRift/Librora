package com.goldrift.librora.ui.eink

import org.junit.Assert.assertTrue
import org.junit.Test

class EinkWebViewStyleTest {
    @Test
    fun challengePagesGetBlackOnWhiteStylingWithLargeControls() {
        val css = EinkWebViewStyle.css()
        val pageRule = css.substringAfter("html, body {").substringBefore("}")
        val bodyRule = css.substringAfter("\nbody {").substringBefore("}")
        val controlRule = css.substringAfter("\na, button {").substringBefore("}")

        assertTrue(pageRule.contains("background: #FFFFFF"))
        assertTrue(pageRule.contains("color: #000000"))
        assertTrue(bodyRule.contains("font-size: 20px"))
        assertTrue(controlRule.contains("border: 2px solid #000000"))
        assertTrue(controlRule.contains("min-height: 64px"))
        assertTrue(css.contains("animation: none !important"))
        assertTrue(css.contains("transition: none !important"))
        assertTrue(css.contains("scroll-behavior: auto !important"))
    }

    @Test
    fun styleIsInjectedIntoTheHeadWhenPresent() {
        val styled = EinkWebViewStyle.injectStyle("<html><head></head><body>verify</body></html>")

        assertTrue(styled.contains("<style>"))
        assertTrue(styled.contains("</style></head>"))
        assertTrue(styled.contains("background: #FFFFFF"))
    }

    @Test
    fun styleIsInjectedAfterTheHtmlOpenTagWithoutAHead() {
        val styled = EinkWebViewStyle.injectStyle("<!DOCTYPE html><html><body>verify</body></html>")

        assertTrue(styled.startsWith("<!DOCTYPE html><html><style>"))
        assertTrue(styled.endsWith("<body>verify</body></html>"))
    }

    @Test
    fun styleIsInjectedAfterTheDoctypeForAFragment() {
        val styled = EinkWebViewStyle.injectStyle("<!DOCTYPE html><p>verify</p>")

        assertTrue(styled.startsWith("<!DOCTYPE html><style>"))
        assertTrue(styled.endsWith("<p>verify</p>"))
    }

    @Test
    fun styleIsPrependedWhenThereIsNoHeadOrDocumentWrapper() {
        val styled = EinkWebViewStyle.injectStyle("<p>verify</p>")

        assertTrue(styled.startsWith("<style>"))
        assertTrue(styled.endsWith("<p>verify</p>"))
    }
}
