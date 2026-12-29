package com.harold.tvremote

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.pow

// ----- Dark Mode Material 3 Expressive Tokens (Pixel Obsidian-Slate + Expressive Teal & Indigo) -----
val DeckoraBackground = Color(0xFF0B111E)
val DeckoraSurface = Color(0xFF151E2E)
val DeckoraSurfaceElevated = Color(0xFF1E293B)
val DeckoraPanelElevated = Color(0xFF1E293B)
val DeckoraKeyBase = Color(0xFF243247)
val DeckoraPrimary = Color(0xFF14B8A6)
val DeckoraOnPrimary = Color(0xFF042F2E)
val DeckoraPrimaryContainer = Color(0xFF115E59)
val DeckoraOnPrimaryContainer = Color(0xFFCCFBF1)
val DeckoraSecondary = Color(0xFF818CF8)
val DeckoraOnSecondary = Color(0xFF0B111E)
val DeckoraSecondaryContainer = Color(0xFF312E81)
val DeckoraOnSecondaryContainer = Color(0xFFEEF2FF)
val DeckoraText = Color(0xFFF1F5F9)
val DeckoraMuted = Color(0xFF94A3B8)
val DeckoraError = Color(0xFFFB7185)
val DeckoraOnError = Color(0xFF0B111E)
val DeckoraGood = Color(0xFF34D399)
val DeckoraWarn = Color(0xFFFBBF24)
val DeckoraBorder = Color(0xFF2D3B50)
val DeckoraOutline = Color(0xFF475569)
val DeckoraShadow = Color(0xFF050912)

// ----- Light Mode Material 3 Expressive Tokens (Warm Alabaster + Deep Teal & Indigo) -----
val DeckoraLightBackground = Color(0xFFF6F8FB)
val DeckoraLightSurface = Color(0xFFFFFFFF)
val DeckoraLightSurfaceElevated = Color(0xFFEDF2F7)
val DeckoraLightKeyBase = Color(0xFFE2E9F2)
val DeckoraLightPrimary = Color(0xFF0F766E)
val DeckoraLightOnPrimary = Color(0xFFFFFFFF)
val DeckoraLightPrimaryContainer = Color(0xFFCCFBF1)
val DeckoraLightOnPrimaryContainer = Color(0xFF042F2E)
val DeckoraLightSecondary = Color(0xFF4F46E5)
val DeckoraLightOnSecondary = Color(0xFFFFFFFF)
val DeckoraLightSecondaryContainer = Color(0xFFE0E7FF)
val DeckoraLightOnSecondaryContainer = Color(0xFF1E1B4B)
val DeckoraLightText = Color(0xFF0F172A)
val DeckoraLightMuted = Color(0xFF475569)
val DeckoraLightError = Color(0xFFBE123C)
val DeckoraLightOnError = Color(0xFFFFFFFF)
val DeckoraLightGood = Color(0xFF047857)
val DeckoraLightWarn = Color(0xFF92400E)
val DeckoraLightBorder = Color(0xFFCBD5E1)
val DeckoraLightOutline = Color(0xFF94A3B8)
val DeckoraLightShadow = Color(0xFFCBD5E1)

val DeckoraDarkColorScheme = darkColorScheme(
    primary = DeckoraPrimary,
    onPrimary = DeckoraOnPrimary,
    primaryContainer = DeckoraPrimaryContainer,
    onPrimaryContainer = DeckoraOnPrimaryContainer,
    secondary = DeckoraSecondary,
    onSecondary = DeckoraOnSecondary,
    secondaryContainer = DeckoraSecondaryContainer,
    onSecondaryContainer = DeckoraOnSecondaryContainer,
    background = DeckoraBackground,
    onBackground = DeckoraText,
    surface = DeckoraSurface,
    onSurface = DeckoraText,
    surfaceVariant = DeckoraSurfaceElevated,
    onSurfaceVariant = DeckoraMuted,
    outline = DeckoraOutline,
    outlineVariant = DeckoraBorder,
    error = DeckoraError,
    onError = DeckoraOnError
)

val DeckoraLightColorScheme = lightColorScheme(
    primary = DeckoraLightPrimary,
    onPrimary = DeckoraLightOnPrimary,
    primaryContainer = DeckoraLightPrimaryContainer,
    onPrimaryContainer = DeckoraLightOnPrimaryContainer,
    secondary = DeckoraLightSecondary,
    onSecondary = DeckoraLightOnSecondary,
    secondaryContainer = DeckoraLightSecondaryContainer,
    onSecondaryContainer = DeckoraLightOnSecondaryContainer,
    background = DeckoraLightBackground,
    onBackground = DeckoraLightText,
    surface = DeckoraLightSurface,
    onSurface = DeckoraLightText,
    surfaceVariant = DeckoraLightSurfaceElevated,
    onSurfaceVariant = DeckoraLightMuted,
    outline = DeckoraLightOutline,
    outlineVariant = DeckoraLightBorder,
    error = DeckoraLightError,
    onError = DeckoraLightOnError
)

// Backward-compatible alias for the dark Material 3 scheme.
val DeckoraColorScheme = DeckoraDarkColorScheme

val DeckoraTypography = Typography(
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Bold
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Medium
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.6.sp
    )
)

val DeckoraShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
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
    val ambientGlow: Color = Color.Transparent,
    val glassSurface: Color = panel,
    val glassSurfaceElevated: Color = panelElevated,
    val glassBorder: Color = borderSubtle,
    val dpadGlow: Color = accent,
    val navBarGlass: Color = panel,
    val accentText: Color = accent,
    val dangerText: Color = danger,
    val secondary: Color = if (isDark) DeckoraSecondary else DeckoraLightSecondary,
    val onAccent: Color = if (isDark) DeckoraOnPrimary else DeckoraLightOnPrimary,
    val onSecondary: Color = if (isDark) DeckoraOnSecondary else DeckoraLightOnSecondary,
    val primaryContainer: Color = if (isDark) DeckoraPrimaryContainer else DeckoraLightPrimaryContainer,
    val onPrimaryContainer: Color = if (isDark) DeckoraOnPrimaryContainer else DeckoraLightOnPrimaryContainer,
    val secondaryContainer: Color = if (isDark) DeckoraSecondaryContainer else DeckoraLightSecondaryContainer,
    val onSecondaryContainer: Color = if (isDark) DeckoraOnSecondaryContainer else DeckoraLightOnSecondaryContainer,
    val outline: Color = if (isDark) DeckoraOutline else DeckoraLightOutline,
    val shadow: Color = if (isDark) DeckoraShadow else DeckoraLightShadow
)

val DarkTvPalette = TvPalette(
    isDark = true,
    bgTop = DeckoraBackground,
    bgBottom = DeckoraBackground,
    panel = DeckoraSurface,
    panelElevated = DeckoraPanelElevated,
    keyBase = DeckoraKeyBase,
    accent = DeckoraPrimary,
    danger = DeckoraError,
    good = DeckoraGood,
    warn = DeckoraWarn,
    textMain = DeckoraText,
    textDim = DeckoraMuted,
    borderSubtle = DeckoraBorder,
    ambientGlow = Color.Transparent,
    glassSurface = DeckoraSurface,
    glassSurfaceElevated = DeckoraPanelElevated,
    glassBorder = DeckoraBorder,
    dpadGlow = DeckoraPrimary,
    navBarGlass = DeckoraSurface,
    accentText = DeckoraPrimary,
    dangerText = DeckoraError,
    secondary = DeckoraSecondary,
    onAccent = DeckoraOnPrimary,
    onSecondary = DeckoraOnSecondary,
    primaryContainer = DeckoraPrimaryContainer,
    onPrimaryContainer = DeckoraOnPrimaryContainer,
    secondaryContainer = DeckoraSecondaryContainer,
    onSecondaryContainer = DeckoraOnSecondaryContainer,
    outline = DeckoraOutline,
    shadow = DeckoraShadow
)

val LightTvPalette = TvPalette(
    isDark = false,
    bgTop = DeckoraLightBackground,
    bgBottom = DeckoraLightBackground,
    panel = DeckoraLightSurface,
    panelElevated = DeckoraLightSurfaceElevated,
    keyBase = DeckoraLightKeyBase,
    accent = DeckoraLightPrimary,
    danger = DeckoraLightError,
    good = DeckoraLightGood,
    warn = DeckoraLightWarn,
    textMain = DeckoraLightText,
    textDim = DeckoraLightMuted,
    borderSubtle = DeckoraLightBorder,
    ambientGlow = Color.Transparent,
    glassSurface = DeckoraLightSurface,
    glassSurfaceElevated = DeckoraLightSurfaceElevated,
    glassBorder = DeckoraLightBorder,
    dpadGlow = DeckoraLightPrimary,
    navBarGlass = DeckoraLightSurface,
    accentText = DeckoraLightPrimary,
    dangerText = DeckoraLightError,
    secondary = DeckoraLightSecondary,
    onAccent = DeckoraLightOnPrimary,
    onSecondary = DeckoraLightOnSecondary,
    primaryContainer = DeckoraLightPrimaryContainer,
    onPrimaryContainer = DeckoraLightOnPrimaryContainer,
    secondaryContainer = DeckoraLightSecondaryContainer,
    onSecondaryContainer = DeckoraLightOnSecondaryContainer,
    outline = DeckoraLightOutline,
    shadow = DeckoraLightShadow
)

// Backward-compatible default dark palette alias.
val DeckoraPalette = DarkTvPalette

object DeckoraTestTags {
    const val TOP_TAB_PREFIX = "deckora_tab_"
    const val REMOTE_ADD_APPLIANCE = "remote_add_appliance"
    const val REMOTE_FULLSCREEN_TOGGLE = "remote_fullscreen_toggle"
    const val REMOTE_FULLSCREEN_EXIT = "remote_fullscreen_exit"
    const val APPLIANCE_PICKER_DIALOG = "appliance_picker_dialog"
    const val APPLIANCE_OPTION_PREFIX = "appliance_option_"
    const val SAVED_DEVICE_ICON_PREFIX = "saved_device_icon_"
    const val SAVED_DEVICE_CARD_PREFIX = "saved_device_card_"
    const val TOOLS_GRID = "tools_grid"
    const val TOOLS_CARD_PREFIX = "tools_card_"
    const val TOOLS_BACK_BUTTON = "tools_back_button"
    const val CLIPBOARD_PANEL = "clipboard_panel"
    const val FILE_TRANSFER_PANEL = "file_transfer_panel"
    const val SETTINGS_INVITE_SHARE = "settings_invite_share"
    const val PROGRESS_BANNER = "deckora_progress_banner"
    const val CONNECTING_INDICATOR = "deckora_connecting_indicator"
}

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

val OnAccent: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.onAccent

val SecondaryAccent: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.secondary

val OnSecondaryAccent: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.onSecondary

val PrimaryContainer: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.primaryContainer

val OnPrimaryContainer: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.onPrimaryContainer

val SecondaryContainer: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.secondaryContainer

val OnSecondaryContainer: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.onSecondaryContainer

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

val OutlineStrong: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.outline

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
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.borderSubtle

val DepthShadow: Color
    @Composable @ReadOnlyComposable get() = LocalTvPalette.current.shadow

/** Resolves [ThemeMode] into a concrete dark/light boolean. */
internal fun resolveDarkTheme(themeMode: ThemeMode, systemInDarkTheme: Boolean): Boolean =
    when (themeMode) {
        ThemeMode.SYSTEM -> systemInDarkTheme
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

/** Cycles System -> Light -> Dark -> System for the quick top-bar theme switch. */
internal fun nextThemeMode(current: ThemeMode): ThemeMode =
    when (current) {
        ThemeMode.SYSTEM -> ThemeMode.LIGHT
        ThemeMode.LIGHT -> ThemeMode.DARK
        ThemeMode.DARK -> ThemeMode.SYSTEM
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DeckoraTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkTvPalette else LightTvPalette
    val colorScheme = if (darkTheme) DeckoraDarkColorScheme else DeckoraLightColorScheme
    CompositionLocalProvider(LocalTvPalette provides palette) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            typography = DeckoraTypography,
            shapes = DeckoraShapes,
            content = content
        )
    }
}

@Composable
fun TvTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    DeckoraTheme(darkTheme = darkTheme, content = content)
}
