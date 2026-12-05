package com.goldrift.librora.core.design

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.LocalTonalElevationEnabled
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

val LocalEinkEnabled = staticCompositionLocalOf { false }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibroraTheme(
    eink: Boolean = false,
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        eink -> LibroraColorSchemes.Eink
        useDynamicColor(eink, dynamicColor, Build.VERSION.SDK_INT) -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> LibroraColorSchemes.Dark
        else -> LibroraColorSchemes.Light
    }
    val typography = LibroraTypography.forMode(eink)
    val shapes = LibroraShapes.forMode(eink)
    val motionScheme = LibroraMotion.forMode(eink)
    val indication = LibroraIndication.forMode(eink)

    UpdateSystemBarIcons(lightIcons = eink || !darkTheme)

    CompositionLocalProvider(
        LocalEinkEnabled provides eink,
        // Disable M3 tonal surface tinting globally in e-ink mode so surfaces stay pure white.
        LocalTonalElevationEnabled provides !eink,
        // M3 components call ripple() directly, so a no-op LocalIndication alone does not
        // silence them. The null ripple configuration disables M3 ripple; the no-op
        // indication covers foundation clickables that read LocalIndication.
        LocalIndication provides (indication ?: LocalIndication.current),
        LocalRippleConfiguration provides if (eink) null else LocalRippleConfiguration.current,
    ) {
        if (eink) {
            MaterialTheme(
                colorScheme = colorScheme,
                motionScheme = motionScheme,
                shapes = shapes,
                typography = typography,
                content = content,
            )
        } else {
            MaterialExpressiveTheme(
                colorScheme = colorScheme,
                motionScheme = motionScheme,
                shapes = shapes,
                typography = typography,
                content = content,
            )
        }
    }
}

@Composable
private fun UpdateSystemBarIcons(lightIcons: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val window = view.context.findActivity()?.window ?: return
    SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightIcons
            isAppearanceLightNavigationBars = lightIcons
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
