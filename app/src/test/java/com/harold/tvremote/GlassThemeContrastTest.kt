package com.harold.tvremote

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassThemeContrastTest {

    @Test
    fun deckoraMaterial3TokensMatchExactSpecification() {
        assertEquals(Color(0xFF0F172A), DeckoraColorScheme.background)
        assertEquals(Color(0xFF1E293B), DeckoraColorScheme.surface)
        assertEquals(Color(0xFF22D3EE), DeckoraColorScheme.primary)
        assertEquals(Color(0xFF818CF8), DeckoraColorScheme.secondary)
        assertEquals(Color(0xFFF1F5F9), DeckoraColorScheme.onBackground)
        assertEquals(Color(0xFFF1F5F9), DeckoraColorScheme.onSurface)
        assertEquals(Color(0xFF94A3B8), DeckoraColorScheme.onSurfaceVariant)
        assertEquals(Color(0xFFF87171), DeckoraColorScheme.error)
        assertEquals(Color(0xFF0F172A), DeckoraColorScheme.onPrimary)
        assertEquals(Color(0xFF0F172A), DeckoraColorScheme.onSecondary)

        assertEquals(DeckoraPalette, DarkTvPalette)
        assertEquals(DeckoraPalette, LightTvPalette)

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
            borderSubtle = Color.White.copy(alpha = 0.15f)
        )
        assertEquals(legacyPalette.panel, legacyPalette.glassSurface)
        assertEquals(legacyPalette.panelElevated, legacyPalette.glassSurfaceElevated)
        assertEquals(legacyPalette.accent, legacyPalette.dpadGlow)
        assertEquals(legacyPalette.accent, legacyPalette.accentText)
        assertEquals(legacyPalette.danger, legacyPalette.dangerText)
    }

    @Test
    fun primarySecondaryAndErrorMeetWcagAaOnSurfacesAndOnAccentText() {
        val surfaces = listOf(
            "background" to DeckoraColorScheme.background,
            "surface" to DeckoraColorScheme.surface,
            "surfaceVariant" to DeckoraColorScheme.surfaceVariant
        )
        surfaces.forEach { (name, surface) ->
            val primaryRatio = wcagContrastRatio(DeckoraColorScheme.primary, surface)
            val secondaryRatio = wcagContrastRatio(DeckoraColorScheme.secondary, surface)
            val errorRatio = wcagContrastRatio(DeckoraColorScheme.error, surface)
            assertTrue("$name primary contrast $primaryRatio < 4.5", primaryRatio >= 4.5)
            assertTrue("$name secondary contrast $secondaryRatio < 4.5", secondaryRatio >= 4.5)
            assertTrue("$name error contrast $errorRatio < 4.5", errorRatio >= 4.5)
        }

        val onPrimaryRatio = wcagContrastRatio(DeckoraColorScheme.onPrimary, DeckoraColorScheme.primary)
        val onSecondaryRatio = wcagContrastRatio(DeckoraColorScheme.onSecondary, DeckoraColorScheme.secondary)
        val onErrorRatio = wcagContrastRatio(DeckoraColorScheme.onError, DeckoraColorScheme.error)
        assertTrue("onPrimary contrast $onPrimaryRatio < 4.5", onPrimaryRatio >= 4.5)
        assertTrue("onSecondary contrast $onSecondaryRatio < 4.5", onSecondaryRatio >= 4.5)
        assertTrue("onError contrast $onErrorRatio < 4.5", onErrorRatio >= 4.5)
    }

    @Test
    fun primaryAndMutedTextMeetWcagAaAcrossAllDeckoraSurfaces() {
        val surfaces = listOf(
            "background" to DeckoraPalette.bgBottom,
            "panel" to DeckoraPalette.panel,
            "panelElevated" to DeckoraPalette.panelElevated,
            "keyBase" to DeckoraPalette.keyBase
        )
        surfaces.forEach { (name, surf) ->
            val effective = compositeOverOpaque(surf, DeckoraPalette.bgBottom)
            val mainRatio = wcagContrastRatio(DeckoraPalette.textMain, effective)
            assertTrue("$name textMain contrast $mainRatio < 4.5", mainRatio >= 4.5)
        }
        val dimOnSurface = wcagContrastRatio(DeckoraPalette.textDim, DeckoraPalette.panel)
        assertTrue("surface textDim contrast $dimOnSurface < 4.5", dimOnSurface >= 4.5)
    }

    @Test
    fun key3dButtonsAndFaceTopGradientsMeetWcagAaInDeckoraTheme() {
        val bases = listOf(
            "primary" to DeckoraPalette.accent,
            "secondary" to DeckoraPalette.secondary,
            "error" to DeckoraPalette.danger,
            "surface" to DeckoraPalette.keyBase
        )
        bases.forEach { (btnName, baseColor) ->
            val labelColor = resolveKeyLabelColor(baseColor, DeckoraPalette)
            val faceTop = resolveKeyFaceTop(baseColor, DeckoraPalette, labelColor)
            val opaqueBase = compositeOverOpaque(baseColor, DeckoraPalette.bgBottom)
            val opaqueTop = compositeOverOpaque(faceTop, DeckoraPalette.bgBottom)
            val baseRatio = wcagContrastRatio(labelColor, opaqueBase)
            val topRatio = wcagContrastRatio(labelColor, opaqueTop)
            assertTrue("$btnName base contrast $baseRatio < 4.5", baseRatio >= 4.5)
            assertTrue("$btnName faceTop contrast $topRatio < 4.5", topRatio >= 4.5)
        }
    }
}
