package com.rebook.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.rebook.app.domain.model.AppThemeMode
import com.rebook.app.domain.model.CustomThemePreset

@Composable
fun RebookTheme(
    appThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    customAppTheme: CustomThemePreset? = null,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val palette = if (customAppTheme != null) {
        buildCustomRebookPalette(customAppTheme)
    } else {
        when (appThemeMode) {
            AppThemeMode.SYSTEM -> if (systemDark) DarkRebookPalette else LightRebookPalette
            AppThemeMode.LIGHT -> LightRebookPalette
            AppThemeMode.DARK -> DarkRebookPalette
            AppThemeMode.SEPIA -> SepiaRebookPalette
            AppThemeMode.NORD -> NordRebookPalette
            AppThemeMode.FOREST -> ForestRebookPalette
            AppThemeMode.ROSE -> RoseRebookPalette
            AppThemeMode.AMOLED -> AmoledRebookPalette
        }
    }
    val isDark = palette.isDark

    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = palette.accentPrimary,
            onPrimary = palette.onAccentPrimary,
            background = palette.canvas,
            onBackground = palette.foreground,
            surface = palette.surface,
            onSurface = palette.foreground,
            surfaceVariant = palette.surfaceMuted,
            onSurfaceVariant = palette.foregroundMuted,
            outline = palette.borderStrong,
            outlineVariant = palette.borderSubtle,
            error = palette.statusError
        )
    } else {
        lightColorScheme(
            primary = palette.accentPrimary,
            onPrimary = palette.onAccentPrimary,
            background = palette.canvas,
            onBackground = palette.foreground,
            surface = palette.surface,
            onSurface = palette.foreground,
            surfaceVariant = palette.surfaceMuted,
            onSurfaceVariant = palette.foregroundMuted,
            outline = palette.borderStrong,
            outlineVariant = palette.borderSubtle,
            error = palette.statusError
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !isDark
                    isAppearanceLightNavigationBars = !isDark
                }
            }
        }
    }

    CompositionLocalProvider(LocalRebookPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = RebookTypography,
            content = content
        )
    }
}

object RebookTokens {
    val colors: RebookPalette
        @Composable get() = LocalRebookPalette.current
}
