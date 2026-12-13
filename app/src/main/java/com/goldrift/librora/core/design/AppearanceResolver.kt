package com.goldrift.librora.core.design

import com.goldrift.librora.data.settings.AppearanceMode

enum class ThemeScheme {
    EINK,
    DARK,
    LIGHT,
}

fun resolveThemeScheme(mode: AppearanceMode, systemInDarkTheme: Boolean, eink: Boolean): ThemeScheme =
    when {
        // LibroraTheme checks eink first, so EINK here keeps the e-ink scheme for every mode.
        eink -> ThemeScheme.EINK
        mode == AppearanceMode.DARK -> ThemeScheme.DARK
        mode == AppearanceMode.LIGHT -> ThemeScheme.LIGHT
        systemInDarkTheme -> ThemeScheme.DARK
        else -> ThemeScheme.LIGHT
    }
