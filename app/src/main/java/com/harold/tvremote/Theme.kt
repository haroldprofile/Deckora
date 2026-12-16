package com.harold.tvremote

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import kotlin.math.pow

@Immutable
data class TvPalette(
    val isDark: Boolean,
    val bgTop: Color,
    val bgBottom: Color,
    val panel: Color,
    val panelElevated: Color,
    val keyBase: Color,
    val accent: Color,
    val danger: Color,
    val good: Color,
    val warn: Color,
    val textMain: Color,
    val textDim: Color,
    val borderSubtle: Color,
    val ambientGlow: Color = if (isDark) Color(0x38FF5A26) else Color(0x241E56D9),
    val glassSurface: Color = panel,
    val glassSurfaceElevated: Color = panelElevated,
    val glassBorder: Color = borderSubtle,
    val dpadGlow: Color = accent,
    val navBarGlass: Color = panel,
    val accentText: Color = accent,
    val dangerText: Color = danger
)

// Deep obsidian glassmorphism with warm burnt-orange glow & contrast-safe surface accent.
val DarkTvPalette = TvPalette(
    isDark = true,
    bgTop = Color(0xFF0E1015),
    bgBottom = Color(0xFF141720),
    panel = Color(0xCC1B1E26),
    panelElevated = Color(0xD9242834),
    keyBase = Color(0xE6282C38),
    accent = Color(0xFFC93B10),
    danger = Color(0xFFC82E37),
    good = Color(0xFF3DD68C),
    warn = Color(0xFFF5A623),
    textMain = Color(0xFFF5F7FA),
    textDim = Color(0xFF9AA3B5),
    borderSubtle = Color(0x26FFFFFF),
    ambientGlow = Color(0x38FF5A26),
    glassSurface = Color(0xB81E222B),
    glassSurfaceElevated = Color(0xD9282D3B),
    glassBorder = Color(0x2EFFFFFF),
    dpadGlow = Color(0xFFFF5A26),
    navBarGlass = Color(0xE6151821),
    accentText = Color(0xFFFF7A4D),
    dangerText = Color(0xFFFF6B70)
)

// Soft porcelain-white frosted glassmorphism with sapphire active highlights.
val LightTvPalette = TvPalette(
    isDark = false,
    bgTop = Color(0xFFF4F6FB),
    bgBottom = Color(0xFFE7ECF5),
    panel = Color(0xD9FFFFFF),
    panelElevated = Color(0xF0FFFFFF),
    keyBase = Color(0xE6EEF2F8),
    accent = Color(0xFF1E56D9),
    danger = Color(0xFFC82838),
    good = Color(0xFF127444),
    warn = Color(0xFF9A5D00),
    textMain = Color(0xFF141C2E),
    textDim = Color(0xFF535E76),
    borderSubtle = Color(0x1F141C2E),
    ambientGlow = Color(0x241E56D9),
    glassSurface = Color(0xCCFFFFFF),
    glassSurfaceElevated = Color(0xF0FFFFFF),
    glassBorder = Color(0xF2FFFFFF),
    dpadGlow = Color(0xFF3B76F6),
    navBarGlass = Color(0xE6F4F7FC),
    accentText = Color(0xFF1E56D9),
    dangerText = Color(0xFFC42434)
)

val LocalTvPalette = staticCompositionLocalOf { DarkTvPalette }

val BgTop: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.bgTop

val BgBottom: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.bgBottom

val Panel: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.panel

val PanelElevated: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.panelElevated

val KeyBase: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.keyBase

val Accent: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.accent

val Danger: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.danger

val AccentText: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.accentText

val DangerText: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.dangerText

val Good: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.good

val Warn: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.warn

val TextMain: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.textMain

val TextDim: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.textDim

val BorderSubtle: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.borderSubtle

val AmbientGlow: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.ambientGlow

val GlassSurface: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.glassSurface

val GlassSurfaceElevated: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.glassSurfaceElevated

val GlassBorder: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.glassBorder

val DpadGlow: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.dpadGlow

val NavBarGlass: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.navBarGlass

val RimHighlight: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.glassBorder

val DepthShadow: Color
    @Composable @ReadOnlyComposable get() = if (LocalTvPalette.current.isDark) {
        Color(0xFF07090D)
    } else {
        Color(0xFFC7D2E4)
    }

/** Composites [foreground] over opaque [background] for accurate luminance & WCAG checks. */
internal fun compositeOverOpaque(foreground: Color, background: Color): Color {
    val a = foreground.alpha.coerceIn(0f, 1f)
    val inv = 1f - a
    return Color(
        red = foreground.red * a + background.red * inv,
        green = foreground.green * a + background.green * inv,
        blue = foreground.blue * a + background.blue * inv,
        alpha = 1f
    )
}

/** WCAG 2.1 sRGB relative luminance in [0, 1]. */
internal fun wcagRelativeLuminance(color: Color): Double {
    fun linearize(channel: Float): Double {
        val c = channel.toDouble().coerceIn(0.0, 1.0)
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * linearize(color.red) +
        0.7152 * linearize(color.green) +
        0.0722 * linearize(color.blue)
}

/** WCAG 2.1 contrast ratio in [1.0, 21.0]. */
internal fun wcagContrastRatio(foreground: Color, background: Color): Double {
    val l1 = wcagRelativeLuminance(foreground)
    val l2 = wcagRelativeLuminance(background)
    val bright = maxOf(l1, l2)
    val dark = minOf(l1, l2)
    return (bright + 0.05) / (dark + 0.05)
}

@Composable
fun TvTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkTvPalette else LightTvPalette
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            background = palette.bgBottom,
            onBackground = palette.textMain,
            surface = palette.panel,
            onSurface = palette.textMain,
            surfaceVariant = palette.panelElevated,
            onSurfaceVariant = palette.textDim,
            outline = palette.textDim,
            error = palette.danger,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            background = palette.bgBottom,
            onBackground = palette.textMain,
            surface = palette.panel,
            onSurface = palette.textMain,
            surfaceVariant = palette.panelElevated,
            onSurfaceVariant = palette.textDim,
            outline = palette.textDim,
            error = palette.danger,
            onError = Color.White
        )
    }

    CompositionLocalProvider(LocalTvPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
