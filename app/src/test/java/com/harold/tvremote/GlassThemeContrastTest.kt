package com.harold.tvremote

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassThemeContrastTest {

    @Test
    fun darkAndLightPalettesMatchReferenceTokensAndBackwardCompatibility() {
        assertEquals(Color(0xFFC93B10), DarkTvPalette.accent)
        assertEquals(Color(0xFFFF5A26), DarkTvPalette.dpadGlow)
        assertEquals(Color(0xFF0E1015), DarkTvPalette.bgTop)
        assertEquals(Color(0xFF141720), DarkTvPalette.bgBottom)

        assertEquals(Color(0xFF1E56D9), LightTvPalette.accent)
        assertEquals(Color(0xFF3B76F6), LightTvPalette.dpadGlow)
        assertEquals(Color(0xFFF4F6FB), LightTvPalette.bgTop)
        assertEquals(Color(0xFFE7ECF5), LightTvPalette.bgBottom)

        // Legacy 13-arg constructor compatibility check
        val legacyPalette = TvPalette(
            isDark = true,
            bgTop = Color(0xFF101010),
            bgBottom = Color(0xFF181818),
            panel = Color(0xFF222222),
            panelElevated = Color(0xFF2A2A2A),
            keyBase = Color(0xFF333333),
            accent = Color(0xFFC93B10),
            danger = Color(0xFFC82E37),
            good = Color(0xFF3DD68C),
            warn = Color(0xFFF5A623),
            textMain = Color(0xFFF5F7FA),
            textDim = Color(0xFF9AA3B5),
            borderSubtle = Color.White.copy(alpha = 0.15f)
        )
        assertEquals(legacyPalette.panel, legacyPalette.glassSurface)
        assertEquals(legacyPalette.panelElevated, legacyPalette.glassSurfaceElevated)
        assertEquals(legacyPalette.accent, legacyPalette.dpadGlow)
        assertEquals(legacyPalette.accent, legacyPalette.accentText)
        assertEquals(legacyPalette.danger, legacyPalette.dangerText)
    }

    @Test
    fun accentTextAndDangerTextMeetWcagAaOverAllGlassPanels() {
        listOf("Dark" to DarkTvPalette, "Light" to LightTvPalette).forEach { (name, palette) ->
            val panels = listOf(
                "panel" to palette.panel,
                "panelElevated" to palette.panelElevated,
                "glassSurface" to palette.glassSurface,
                "glassSurfaceElevated" to palette.glassSurfaceElevated
            )
            panels.forEach { (panelName, surface) ->
                val effective = compositeOverOpaque(surface, palette.bgBottom)
                val accentRatio = wcagContrastRatio(palette.accentText, effective)
                val dangerRatio = wcagContrastRatio(palette.dangerText, effective)
                assertTrue(
                    "$name $panelName accentText contrast $accentRatio < 4.5",
                    accentRatio >= 4.5
                )
                assertTrue(
                    "$name $panelName dangerText contrast $dangerRatio < 4.5",
                    dangerRatio >= 4.5
                )
            }
        }
    }

    @Test
    fun glassmorphismQuickControlPreviewMeetsWcagAaInLightAndDarkModes() {
        listOf("Dark" to DarkTvPalette, "Light" to LightTvPalette).forEach { (name, palette) ->
            val baseLayer = compositeOverOpaque(Color(0xEB181B24), palette.bgBottom)
            val sheenLayer = compositeOverOpaque(Color(0xFFC93B10).copy(alpha = 0.24f), baseLayer)
            val topHighlight = compositeOverOpaque(Color.White.copy(alpha = 0.14f), sheenLayer)

            val titleContrast = wcagContrastRatio(Color.White, topHighlight)
            val subEffective = compositeOverOpaque(Color.White.copy(alpha = 0.85f), topHighlight)
            val subContrast = wcagContrastRatio(subEffective, topHighlight)

            assertTrue("$name QuickControlCard title contrast $titleContrast < 4.5", titleContrast >= 4.5)
            assertTrue("$name QuickControlCard subtitle contrast $subContrast < 4.5", subContrast >= 4.5)
        }
    }

    @Test
    fun primaryAndSecondaryTextMeetWcagAaAcrossGlassSurfaces() {
        listOf("Dark" to DarkTvPalette, "Light" to LightTvPalette).forEach { (name, palette) ->
            val surfaces = listOf(
                "panel" to palette.panel,
                "panelElevated" to palette.panelElevated,
                "keyBase" to palette.keyBase,
                "glassSurface" to palette.glassSurface,
                "glassSurfaceElevated" to palette.glassSurfaceElevated
            )
            surfaces.forEach { (surfName, surf) ->
                val effective = compositeOverOpaque(surf, palette.bgBottom)
                val mainRatio = wcagContrastRatio(palette.textMain, effective)
                assertTrue(
                    "$name $surfName textMain contrast $mainRatio < 4.5",
                    mainRatio >= 4.5
                )
            }
            val dimPanel = compositeOverOpaque(palette.panel, palette.bgBottom)
            val dimRatio = wcagContrastRatio(palette.textDim, dimPanel)
            assertTrue("$name panel textDim contrast $dimRatio < 4.5", dimRatio >= 4.5)
        }
    }

    @Test
    fun key3dButtonsAndFaceTopGradientsMeetWcagAaInBothModes() {
        listOf("Dark" to DarkTvPalette, "Light" to LightTvPalette).forEach { (name, palette) ->
            val bases = listOf(
                "accent" to palette.accent,
                "danger" to palette.danger,
                "keyBase" to palette.keyBase
            )
            bases.forEach { (btnName, baseColor) ->
                val labelColor = resolveKeyLabelColor(baseColor, palette)
                val faceTop = resolveKeyFaceTop(baseColor, palette, labelColor)

                val baseEffective = compositeOverOpaque(baseColor, palette.bgBottom)
                val topEffective = compositeOverOpaque(faceTop, palette.bgBottom)

                val baseContrast = wcagContrastRatio(labelColor, baseEffective)
                val topContrast = wcagContrastRatio(labelColor, topEffective)

                assertTrue(
                    "$name Key3D($btnName) base contrast $baseContrast < 4.5",
                    baseContrast >= 4.5
                )
                assertTrue(
                    "$name Key3D($btnName) faceTop contrast $topContrast < 4.5",
                    topContrast >= 4.5
                )
            }
        }
    }

    @Test
    fun badge3dTextMeetsWcagAaAcrossAllTonesInBothModes() {
        listOf("Dark" to DarkTvPalette, "Light" to LightTvPalette).forEach { (name, palette) ->
            val tones = listOf(
                "accent" to palette.accent,
                "danger" to palette.danger,
                "good" to palette.good,
                "warn" to palette.warn,
                "keyBase" to palette.keyBase,
                "textDim" to palette.textDim
            )
            tones.forEach { (toneName, tone) ->
                val resolvedText = resolveBadgeTextColor(tone, palette)
                val bgTop = androidx.compose.ui.graphics.lerp(
                    tone.copy(alpha = if (palette.isDark) 0.24f else 0.16f),
                    Color.White,
                    0.06f
                )
                val effectiveBg = compositeOverOpaque(
                    bgTop,
                    compositeOverOpaque(palette.panel, palette.bgBottom)
                )
                val ratio = wcagContrastRatio(resolvedText, effectiveBg)
                assertTrue(
                    "$name Badge3D($toneName) contrast $ratio < 4.5",
                    ratio >= 4.5
                )
            }
        }
    }
}
