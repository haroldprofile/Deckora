package com.harold.tvremote

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassThemeContrastTest {

    @Test
    fun deckoraDarkAndLightMaterial3TokensMatchSpecification() {
        assertEquals(Color(0xFF0F172A), DeckoraDarkColorScheme.background)
        assertEquals(Color(0xFF1E293B), DeckoraDarkColorScheme.surface)
        assertEquals(Color(0xFF22D3EE), DeckoraDarkColorScheme.primary)
        assertEquals(Color(0xFF818CF8), DeckoraDarkColorScheme.secondary)
        assertEquals(Color(0xFFF1F5F9), DeckoraDarkColorScheme.onBackground)
        assertEquals(Color(0xFFF1F5F9), DeckoraDarkColorScheme.onSurface)
        assertEquals(Color(0xFF94A3B8), DeckoraDarkColorScheme.onSurfaceVariant)
        assertEquals(Color(0xFFF87171), DeckoraDarkColorScheme.error)
        assertEquals(Color(0xFF0F172A), DeckoraDarkColorScheme.onPrimary)
        assertEquals(Color(0xFF0F172A), DeckoraDarkColorScheme.onSecondary)

        assertEquals(Color(0xFFF8FAFC), DeckoraLightColorScheme.background)
        assertEquals(Color(0xFFFFFFFF), DeckoraLightColorScheme.surface)
        assertEquals(Color(0xFF0E7490), DeckoraLightColorScheme.primary)
        assertEquals(Color(0xFF4F46E5), DeckoraLightColorScheme.secondary)
        assertEquals(Color(0xFF0F172A), DeckoraLightColorScheme.onBackground)
        assertEquals(Color(0xFF0F172A), DeckoraLightColorScheme.onSurface)
        assertEquals(Color(0xFF475569), DeckoraLightColorScheme.onSurfaceVariant)
        assertEquals(Color(0xFFB91C1C), DeckoraLightColorScheme.error)
        assertEquals(Color(0xFFFFFFFF), DeckoraLightColorScheme.onPrimary)
        assertEquals(Color(0xFFFFFFFF), DeckoraLightColorScheme.onSecondary)

        assertTrue(DarkTvPalette.isDark)
        assertFalse(LightTvPalette.isDark)
        assertNotEquals(DarkTvPalette, LightTvPalette)

        // Theme resolution & cycling checks
        assertTrue(resolveDarkTheme(ThemeMode.SYSTEM, systemInDarkTheme = true))
        assertFalse(resolveDarkTheme(ThemeMode.SYSTEM, systemInDarkTheme = false))
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemInDarkTheme = true))
        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemInDarkTheme = false))

        assertEquals(ThemeMode.LIGHT, nextThemeMode(ThemeMode.SYSTEM))
        assertEquals(ThemeMode.DARK, nextThemeMode(ThemeMode.LIGHT))
        assertEquals(ThemeMode.SYSTEM, nextThemeMode(ThemeMode.DARK))

        // Legacy 13-arg constructor compatibility check
        val legacyPalette = TvPalette(
            isDark = true,
            bgTop = Color(0xFF0F172A),
            bgBottom = Color(0xFF0F172A),
            panel = Color(0xFF1E293B),
            panelElevated = Color(0xFF263449),
            keyBase = Color(0xFF1E293B),
            accent = Color(0xFF22D3EE),
            danger = Color(0xFFF87171),
            good = Color(0xFF34D399),
            warn = Color(0xFFFBBF24),
            textMain = Color(0xFFF1F5F9),
            textDim = Color(0xFF94A3B8),
            borderSubtle = Color(0xFF334155)
        )
        assertEquals(legacyPalette.panel, legacyPalette.glassSurface)
        assertEquals(legacyPalette.panelElevated, legacyPalette.glassSurfaceElevated)
        assertEquals(legacyPalette.accent, legacyPalette.dpadGlow)
        assertEquals(legacyPalette.accent, legacyPalette.accentText)
        assertEquals(legacyPalette.danger, legacyPalette.dangerText)
    }

    @Test
    fun darkAndLightColorSchemesMeetWcagAaAcrossAllRoles() {
        listOf(
            "Dark" to DeckoraDarkColorScheme,
            "Light" to DeckoraLightColorScheme
        ).forEach { (themeName, scheme) ->
            val surfaces = listOf(
                "background" to scheme.background,
                "surface" to scheme.surface,
                "surfaceVariant" to scheme.surfaceVariant
            )
            surfaces.forEach { (name, surface) ->
                val primaryRatio = wcagContrastRatio(scheme.primary, surface)
                val secondaryRatio = wcagContrastRatio(scheme.secondary, surface)
                val errorRatio = wcagContrastRatio(scheme.error, surface)
                assertTrue("$themeName/$name primary contrast $primaryRatio < 4.5", primaryRatio >= 4.5)
                assertTrue("$themeName/$name secondary contrast $secondaryRatio < 4.5", secondaryRatio >= 4.5)
                assertTrue("$themeName/$name error contrast $errorRatio < 4.5", errorRatio >= 4.5)
            }

            assertTrue(
                "$themeName onPrimary contrast < 4.5",
                wcagContrastRatio(scheme.onPrimary, scheme.primary) >= 4.5
            )
            assertTrue(
                "$themeName onSecondary contrast < 4.5",
                wcagContrastRatio(scheme.onSecondary, scheme.secondary) >= 4.5
            )
            assertTrue(
                "$themeName onError contrast < 4.5",
                wcagContrastRatio(scheme.onError, scheme.error) >= 4.5
            )
            assertTrue(
                "$themeName onPrimaryContainer contrast < 4.5",
                wcagContrastRatio(scheme.onPrimaryContainer, scheme.primaryContainer) >= 4.5
            )
            assertTrue(
                "$themeName onSecondaryContainer contrast < 4.5",
                wcagContrastRatio(scheme.onSecondaryContainer, scheme.secondaryContainer) >= 4.5
            )
        }
    }

    @Test
    fun primaryAndMutedTextMeetWcagAaAcrossDarkAndLightSurfaces() {
        listOf("Dark" to DarkTvPalette, "Light" to LightTvPalette).forEach { (name, palette) ->
            val surfaces = listOf(
                "background" to palette.bgBottom,
                "panel" to palette.panel,
                "panelElevated" to palette.panelElevated,
                "keyBase" to palette.keyBase
            )
            surfaces.forEach { (surfName, surf) ->
                val effective = compositeOverOpaque(surf, palette.bgBottom)
                val mainRatio = wcagContrastRatio(palette.textMain, effective)
                val dimRatio = wcagContrastRatio(palette.textDim, effective)
                assertTrue("$name/$surfName textMain contrast $mainRatio < 4.5", mainRatio >= 4.5)
                assertTrue("$name/$surfName textDim contrast $dimRatio < 4.5", dimRatio >= 4.5)
            }
        }
    }

    @Test
    fun key3dButtonsAndBadgesMeetWcagAaInBothThemes() {
        listOf("Dark" to DarkTvPalette, "Light" to LightTvPalette).forEach { (themeName, palette) ->
            val bases = listOf(
                "primary" to palette.accent,
                "secondary" to palette.secondary,
                "error" to palette.danger,
                "surface" to palette.keyBase,
                "elevated" to palette.panelElevated
            )
            bases.forEach { (btnName, baseColor) ->
                val labelColor = resolveKeyLabelColor(baseColor, palette)
                val faceTop = resolveKeyFaceTop(baseColor, palette, labelColor)
                val opaqueBase = compositeOverOpaque(baseColor, palette.bgBottom)
                val opaqueTop = compositeOverOpaque(faceTop, palette.bgBottom)
                val baseRatio = wcagContrastRatio(labelColor, opaqueBase)
                val topRatio = wcagContrastRatio(labelColor, opaqueTop)
                assertTrue("$themeName/$btnName base contrast $baseRatio < 4.5", baseRatio >= 4.5)
                assertTrue("$themeName/$btnName faceTop contrast $topRatio < 4.5", topRatio >= 4.5)
            }

            listOf(palette.accent, palette.secondary, palette.danger, palette.good, palette.warn).forEach { tone ->
                val badgeText = resolveBadgeTextColor(tone, palette)
                val badgeBg = androidx.compose.ui.graphics.lerp(
                    palette.panel,
                    tone,
                    if (palette.isDark) 0.22f else 0.14f
                )
                val ratio = wcagContrastRatio(badgeText, badgeBg)
                assertTrue("$themeName badge contrast $ratio < 4.5", ratio >= 4.5)
            }
        }
    }
}
