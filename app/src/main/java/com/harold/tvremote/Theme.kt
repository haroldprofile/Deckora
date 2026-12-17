package com.harold.tvremote

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import kotlin.math.pow

// Deckora unified dark Material 3 color tokens
val DeckoraBackground = Color(0xFF0F172A)
val DeckoraSurface = Color(0xFF1E293B)
val DeckoraSurfaceElevated = Color(0xFF212E42)
val DeckoraPrimary = Color(0xFF22D3EE)
val DeckoraSecondary = Color(0xFF818CF8)
val DeckoraText = Color(0xFFF1F5F9)
val DeckoraMuted = Color(0xFF94A3B8)
val DeckoraError = Color(0xFFF87171)
val DeckoraOnPrimary = Color(0xFF0F172A)
val DeckoraOnSecondary = Color(0xFF0F172A)
val DeckoraGood = Color(0xFF34D399)
val DeckoraWarn = Color(0xFFFBBF24)
val DeckoraBorder = Color(0x26F1F5F9)
val DeckoraShadow = Color(0xFF070C18)

val DeckoraColorScheme = darkColorScheme(
    primary = DeckoraPrimary,
    onPrimary = DeckoraOnPrimary,
    secondary = DeckoraSecondary,
    onSecondary = DeckoraOnSecondary,
    background = DeckoraBackground,
    onBackground = DeckoraText,
    surface = DeckoraSurface,
    onSurface = DeckoraText,
    surfaceVariant = DeckoraSurfaceElevated,
    onSurfaceVariant = DeckoraMuted,
    outline = DeckoraBorder,
    error = DeckoraError,
    onError = DeckoraOnPrimary
)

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
    val ambientGlow: Color = Color(0x2922D3EE),
    val glassSurface: Color = panel,
    val glassSurfaceElevated: Color = panelElevated,
    val glassBorder: Color = borderSubtle,
    val dpadGlow: Color = accent,
    val navBarGlass: Color = panel,
    val accentText: Color = accent,
    val dangerText: Color = danger,
    val secondary: Color = DeckoraSecondary,
    val onAccent: Color = DeckoraOnPrimary,
    val onSecondary: Color = DeckoraOnSecondary
)

val DeckoraPalette = TvPalette(
    isDark = true,
    bgTop = DeckoraBackground,
    bgBottom = DeckoraBackground,
    panel = DeckoraSurface,
    panelElevated = DeckoraSurfaceElevated,
    keyBase = DeckoraSurface,
    accent = DeckoraPrimary,
    danger = DeckoraError,
    good = DeckoraGood,
    warn = DeckoraWarn,
    textMain = DeckoraText,
    textDim = DeckoraMuted,
    borderSubtle = DeckoraBorder,
    ambientGlow = Color(0x2922D3EE),
    glassSurface = DeckoraSurface,
    glassSurfaceElevated = DeckoraSurfaceElevated,
    glassBorder = DeckoraBorder,
    dpadGlow = DeckoraPrimary,
    navBarGlass = DeckoraSurface,
    accentText = DeckoraPrimary,
    dangerText = DeckoraError,
    secondary = DeckoraSecondary,
    onAccent = DeckoraOnPrimary,
    onSecondary = DeckoraOnSecondary
)

// Keep aliases pointing to the unified Deckora dark palette for backward compatibility.
val DarkTvPalette = DeckoraPalette
val LightTvPalette = DeckoraPalette

val LocalTvPalette = staticCompositionLocalOf { DeckoraPalette }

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

val SecondaryAccent: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.secondary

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
    @Composable @ReadOnlyComposable get() = DeckoraShadow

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
fun DeckoraTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTvPalette provides DeckoraPalette) {
        MaterialTheme(
            colorScheme = DeckoraColorScheme,
            content = content
        )
    }
}

@Composable
fun TvTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    DeckoraTheme(content = content)
}
