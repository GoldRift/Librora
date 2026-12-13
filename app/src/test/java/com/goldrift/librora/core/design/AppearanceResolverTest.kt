package com.goldrift.librora.core.design

import com.goldrift.librora.data.settings.AppearanceMode
import org.junit.Assert.assertEquals
import org.junit.Test

class AppearanceResolverTest {
    @Test
    fun lightModeIsLightUnderBothSystemStates() {
        assertEquals(ThemeScheme.LIGHT, resolveThemeScheme(AppearanceMode.LIGHT, systemInDarkTheme = false, eink = false))
        assertEquals(ThemeScheme.LIGHT, resolveThemeScheme(AppearanceMode.LIGHT, systemInDarkTheme = true, eink = false))
    }

    @Test
    fun darkModeIsDarkUnderBothSystemStates() {
        assertEquals(ThemeScheme.DARK, resolveThemeScheme(AppearanceMode.DARK, systemInDarkTheme = false, eink = false))
        assertEquals(ThemeScheme.DARK, resolveThemeScheme(AppearanceMode.DARK, systemInDarkTheme = true, eink = false))
    }

    @Test
    fun systemModeFollowsTheSystemUnderBothSystemStates() {
        assertEquals(ThemeScheme.LIGHT, resolveThemeScheme(AppearanceMode.SYSTEM, systemInDarkTheme = false, eink = false))
        assertEquals(ThemeScheme.DARK, resolveThemeScheme(AppearanceMode.SYSTEM, systemInDarkTheme = true, eink = false))
    }

    @Test
    fun einkResolvesToTheEinkSchemePathRegardlessOfMode() {
        for (mode in AppearanceMode.entries) {
            assertEquals(ThemeScheme.EINK, resolveThemeScheme(mode, systemInDarkTheme = false, eink = true))
            assertEquals(ThemeScheme.EINK, resolveThemeScheme(mode, systemInDarkTheme = true, eink = true))
        }
    }
}
