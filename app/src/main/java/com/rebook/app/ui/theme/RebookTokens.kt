package com.rebook.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.rebook.app.domain.model.ReaderTheme

/**
 * Minimal modern semantic design tokens.
 * Prioritizes neutral surfaces, crisp 1dp hairline borders, and weight/opacity hierarchy.
 */
@Immutable
data class RebookPalette(
    val isDark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceMuted: Color,
    val borderSubtle: Color,
    val borderStrong: Color,
    val foreground: Color,
    val foregroundMuted: Color,
    val foregroundSubtle: Color,
    val accentPrimary: Color,
    val onAccentPrimary: Color,
    val statusSuccess: Color,
    val statusSuccessBg: Color,
    val statusWarning: Color,
    val statusWarningBg: Color,
    val statusError: Color,
    val statusErrorBg: Color,
    val chipBg: Color,
    val chipBorder: Color
)

val LightRebookPalette = RebookPalette(
    isDark = false,
    canvas = Color(0xFFFAFAFA),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFF4F4F5),
    borderSubtle = Color(0xFFE4E4E7),
    borderStrong = Color(0xFFD4D4D8),
    foreground = Color(0xFF111113),
    foregroundMuted = Color(0xFF52525B),
    foregroundSubtle = Color(0xFF71717A),
    accentPrimary = Color(0xFF18181B),
    onAccentPrimary = Color(0xFFFAFAFA),
    statusSuccess = Color(0xFF059669),
    statusSuccessBg = Color(0xFFECFDF5),
    statusWarning = Color(0xFFD97706),
    statusWarningBg = Color(0xFFFFFBEB),
    statusError = Color(0xFFDC2626),
    statusErrorBg = Color(0xFFFEF2F2),
    chipBg = Color(0xFFF4F4F5),
    chipBorder = Color(0xFFE4E4E7)
)

val DarkRebookPalette = RebookPalette(
    isDark = true,
    canvas = Color(0xFF09090B),
    surface = Color(0xFF111113),
    surfaceElevated = Color(0xFF18181B),
    surfaceMuted = Color(0xFF18181B),
    borderSubtle = Color(0xFF27272A),
    borderStrong = Color(0xFF3F3F46),
    foreground = Color(0xFFF4F4F5),
    foregroundMuted = Color(0xFFA1A1AA),
    foregroundSubtle = Color(0xFF71717A),
    accentPrimary = Color(0xFFF4F4F5),
    onAccentPrimary = Color(0xFF09090B),
    statusSuccess = Color(0xFF34D399),
    statusSuccessBg = Color(0xFF064E3B),
    statusWarning = Color(0xFFFBBF24),
    statusWarningBg = Color(0xFF451A03),
    statusError = Color(0xFFF87171),
    statusErrorBg = Color(0xFF450A0A),
    chipBg = Color(0xFF18181B),
    chipBorder = Color(0xFF27272A)
)

@Immutable
data class ReaderSurfaceColors(
    val background: Color,
    val ink: Color,
    val mutedInk: Color,
    val chromeSurface: Color,
    val chromeBorder: Color,
    val isDark: Boolean
)

fun ReaderTheme.toSurfaceColors(): ReaderSurfaceColors = when (this) {
    ReaderTheme.PAPER -> ReaderSurfaceColors(
        background = Color(0xFFFCFCFB),
        ink = Color(0xFF18181B),
        mutedInk = Color(0xFF71717A),
        chromeSurface = Color(0xFFF4F4F5),
        chromeBorder = Color(0xFFE4E4E7),
        isDark = false
    )
    ReaderTheme.SEPIA -> ReaderSurfaceColors(
        background = Color(0xFFF6EFE2),
        ink = Color(0xFF3A2E21),
        mutedInk = Color(0xFF7C6B57),
        chromeSurface = Color(0xFFECE2D0),
        chromeBorder = Color(0xFFDCD0BA),
        isDark = false
    )
    ReaderTheme.SLATE -> ReaderSurfaceColors(
        background = Color(0xFF181A1F),
        ink = Color(0xFFD8DCE3),
        mutedInk = Color(0xFF8B93A1),
        chromeSurface = Color(0xFF20232A),
        chromeBorder = Color(0xFF2E333D),
        isDark = true
    )
    ReaderTheme.OBSIDIAN -> ReaderSurfaceColors(
        background = Color(0xFF09090B),
        ink = Color(0xFFE4E4E7),
        mutedInk = Color(0xFF71717A),
        chromeSurface = Color(0xFF111113),
        chromeBorder = Color(0xFF27272A),
        isDark = true
    )
    ReaderTheme.EINK -> ReaderSurfaceColors(
        background = Color(0xFFFFFFFF),
        ink = Color(0xFF000000),
        mutedInk = Color(0xFF404040),
        chromeSurface = Color(0xFFF5F5F5),
        chromeBorder = Color(0xFFCCCCCC),
        isDark = false
    )
}

val LocalRebookPalette = staticCompositionLocalOf { LightRebookPalette }
