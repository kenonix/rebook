package com.rebook.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.rebook.app.domain.model.CustomThemePreset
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

val SepiaRebookPalette = RebookPalette(
    isDark = false,
    canvas = Color(0xFFF6EFE2),
    surface = Color(0xFFFCF7EE),
    surfaceElevated = Color(0xFFFFFCF5),
    surfaceMuted = Color(0xFFECE2D0),
    borderSubtle = Color(0xFFDCD0BA),
    borderStrong = Color(0xFFC4B395),
    foreground = Color(0xFF3A2E21),
    foregroundMuted = Color(0xFF6B5A47),
    foregroundSubtle = Color(0xFF8C7A65),
    accentPrimary = Color(0xFF8B5E34),
    onAccentPrimary = Color(0xFFFFFBF2),
    statusSuccess = Color(0xFF2F7D5B),
    statusSuccessBg = Color(0xFFE6F4EC),
    statusWarning = Color(0xFFB45309),
    statusWarningBg = Color(0xFFFEF3C7),
    statusError = Color(0xFFB91C1C),
    statusErrorBg = Color(0xFFFEE2E2),
    chipBg = Color(0xFFECE2D0),
    chipBorder = Color(0xFFDCD0BA)
)

val NordRebookPalette = RebookPalette(
    isDark = true,
    canvas = Color(0xFF242933),
    surface = Color(0xFF2E3440),
    surfaceElevated = Color(0xFF3B4252),
    surfaceMuted = Color(0xFF353C4A),
    borderSubtle = Color(0xFF434C5E),
    borderStrong = Color(0xFF4C566A),
    foreground = Color(0xFFECEFF4),
    foregroundMuted = Color(0xFFD8DEE9),
    foregroundSubtle = Color(0xFF8F9BB3),
    accentPrimary = Color(0xFF88C0D0),
    onAccentPrimary = Color(0xFF1E222A),
    statusSuccess = Color(0xFFA3BE8C),
    statusSuccessBg = Color(0xFF2B3A2C),
    statusWarning = Color(0xFFEBCB8B),
    statusWarningBg = Color(0xFF3F3727),
    statusError = Color(0xFFBF616A),
    statusErrorBg = Color(0xFF3E2629),
    chipBg = Color(0xFF3B4252),
    chipBorder = Color(0xFF4C566A)
)

val ForestRebookPalette = RebookPalette(
    isDark = false,
    canvas = Color(0xFFF2F7F4),
    surface = Color(0xFFFAFCFB),
    surfaceElevated = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFE4EFE8),
    borderSubtle = Color(0xFFCEE0D6),
    borderStrong = Color(0xFFA8C7B7),
    foreground = Color(0xFF14281D),
    foregroundMuted = Color(0xFF3D5A4B),
    foregroundSubtle = Color(0xFF638071),
    accentPrimary = Color(0xFF1B6B4A),
    onAccentPrimary = Color(0xFFF6FBF8),
    statusSuccess = Color(0xFF047857),
    statusSuccessBg = Color(0xFFD1FAE5),
    statusWarning = Color(0xFFD97706),
    statusWarningBg = Color(0xFFFEF3C7),
    statusError = Color(0xFFDC2626),
    statusErrorBg = Color(0xFFFEE2E2),
    chipBg = Color(0xFFE4EFE8),
    chipBorder = Color(0xFFCEE0D6)
)

val RoseRebookPalette = RebookPalette(
    isDark = false,
    canvas = Color(0xFFFCF6F7),
    surface = Color(0xFFFFFAFB),
    surfaceElevated = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFF6E8EB),
    borderSubtle = Color(0xFFEBD2D8),
    borderStrong = Color(0xFFD9B2BC),
    foreground = Color(0xFF321B22),
    foregroundMuted = Color(0xFF6E4753),
    foregroundSubtle = Color(0xFF946B77),
    accentPrimary = Color(0xFF9F3A56),
    onAccentPrimary = Color(0xFFFFF8FA),
    statusSuccess = Color(0xFF059669),
    statusSuccessBg = Color(0xFFECFDF5),
    statusWarning = Color(0xFFD97706),
    statusWarningBg = Color(0xFFFFFBEB),
    statusError = Color(0xFFDC2626),
    statusErrorBg = Color(0xFFFEF2F2),
    chipBg = Color(0xFFF6E8EB),
    chipBorder = Color(0xFFEBD2D8)
)

val AmoledRebookPalette = RebookPalette(
    isDark = true,
    canvas = Color(0xFF000000),
    surface = Color(0xFF08080A),
    surfaceElevated = Color(0xFF121215),
    surfaceMuted = Color(0xFF121215),
    borderSubtle = Color(0xFF1F1F24),
    borderStrong = Color(0xFF33333A),
    foreground = Color(0xFFF4F4F5),
    foregroundMuted = Color(0xFFA1A1AA),
    foregroundSubtle = Color(0xFF71717A),
    accentPrimary = Color(0xFFFFFFFF),
    onAccentPrimary = Color(0xFF000000),
    statusSuccess = Color(0xFF34D399),
    statusSuccessBg = Color(0xFF064E3B),
    statusWarning = Color(0xFFFBBF24),
    statusWarningBg = Color(0xFF451A03),
    statusError = Color(0xFFF87171),
    statusErrorBg = Color(0xFF450A0A),
    chipBg = Color(0xFF121215),
    chipBorder = Color(0xFF27272A)
)

fun buildCustomRebookPalette(preset: CustomThemePreset): RebookPalette {
    val bg = Color(preset.backgroundHex)
    val fg = Color(preset.textHex)
    val accent = Color(preset.accentHex)
    val isDark = preset.isDark
    val surface = if (isDark) lerp(bg, Color.White, 0.05f) else lerp(bg, Color.White, 0.45f)
    val elevated = if (isDark) lerp(bg, Color.White, 0.09f) else lerp(bg, Color.White, 0.72f)
    val muted = if (isDark) lerp(bg, Color.White, 0.08f) else lerp(bg, fg, 0.06f)
    val borderSubtle = lerp(bg, fg, if (isDark) 0.16f else 0.12f)
    val borderStrong = lerp(bg, fg, if (isDark) 0.28f else 0.22f)
    val fgMuted = lerp(fg, bg, 0.28f)
    val fgSubtle = lerp(fg, bg, 0.48f)
    val onAccent = if (com.rebook.app.domain.model.CustomThemeCodec.isDarkColor(preset.accentHex)) {
        Color(0xFFFAFAFA)
    } else {
        Color(0xFF111113)
    }
    return RebookPalette(
        isDark = isDark,
        canvas = bg,
        surface = surface,
        surfaceElevated = elevated,
        surfaceMuted = muted,
        borderSubtle = borderSubtle,
        borderStrong = borderStrong,
        foreground = fg,
        foregroundMuted = fgMuted,
        foregroundSubtle = fgSubtle,
        accentPrimary = accent,
        onAccentPrimary = onAccent,
        statusSuccess = if (isDark) Color(0xFF34D399) else Color(0xFF059669),
        statusSuccessBg = if (isDark) Color(0xFF064E3B) else Color(0xFFECFDF5),
        statusWarning = if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706),
        statusWarningBg = if (isDark) Color(0xFF451A03) else Color(0xFFFFFBEB),
        statusError = if (isDark) Color(0xFFF87171) else Color(0xFFDC2626),
        statusErrorBg = if (isDark) Color(0xFF450A0A) else Color(0xFFFEF2F2),
        chipBg = muted,
        chipBorder = borderSubtle
    )
}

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
