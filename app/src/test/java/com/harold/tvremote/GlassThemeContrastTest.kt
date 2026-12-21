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

    @Test
    fun overhaulSurfaceHierarchyAndSemanticStatusesMeetWcagAa() {
        assertEquals(Color(0xFF28354C), DarkTvPalette.keyBase)
        assertEquals(Color(0xFF263349), DarkTvPalette.panelElevated)
        assertEquals(Color(0xFFE4ECF5), LightTvPalette.keyBase)
        assertEquals(Color(0xFFEFF4F9), LightTvPalette.panelElevated)

        listOf("Dark" to DarkTvPalette, "Light" to LightTvPalette).forEach { (themeName, palette) ->
            assertNotEquals("$themeName keyBase must differ from panel", palette.panel, palette.keyBase)
            assertNotEquals("$themeName panelElevated must differ from panel", palette.panel, palette.panelElevated)
            assertNotEquals("$themeName panel must differ from bgTop", palette.bgTop, palette.panel)

            val elevatedSurfaces = listOf(
                "bgTop" to palette.bgTop,
                "panel" to palette.panel,
                "panelElevated" to palette.panelElevated
            )
            elevatedSurfaces.forEach { (surfaceName, surfaceColor) ->
                val effective = compositeOverOpaque(surfaceColor, palette.bgBottom)
                val goodRatio = wcagContrastRatio(palette.good, effective)
                val warnRatio = wcagContrastRatio(palette.warn, effective)
                val dangerRatio = wcagContrastRatio(palette.danger, effective)
                val accentRatio = wcagContrastRatio(palette.accent, effective)
                assertTrue("$themeName/$surfaceName good contrast $goodRatio < 4.5", goodRatio >= 4.5)
                assertTrue("$themeName/$surfaceName warn contrast $warnRatio < 4.5", warnRatio >= 4.5)
                assertTrue("$themeName/$surfaceName danger contrast $dangerRatio < 4.5", dangerRatio >= 4.5)
                assertTrue("$themeName/$surfaceName accent contrast $accentRatio < 4.5", accentRatio >= 4.5)
            }

            // Dark muted label (#94A3B8) on Dark keyBase (#28354C) must remain >= 4.5:1 (~4.8:1)
            val dimOnKeyRatio = wcagContrastRatio(
                palette.textDim,
                compositeOverOpaque(palette.keyBase, palette.bgBottom)
            )
            assertTrue("$themeName/keyBase textDim contrast $dimOnKeyRatio < 4.5", dimOnKeyRatio >= 4.5)
        }

        // Verify DeckoraTestTags constants are populated and distinct
        val tags = listOf(
            DeckoraTestTags.TOP_TAB_PREFIX,
            DeckoraTestTags.REMOTE_ADD_APPLIANCE,
            DeckoraTestTags.REMOTE_FULLSCREEN_TOGGLE,
            DeckoraTestTags.REMOTE_FULLSCREEN_EXIT,
            DeckoraTestTags.APPLIANCE_PICKER_DIALOG,
            DeckoraTestTags.APPLIANCE_OPTION_PREFIX,
            DeckoraTestTags.SAVED_DEVICE_ICON_PREFIX,
            DeckoraTestTags.SAVED_DEVICE_CARD_PREFIX,
            DeckoraTestTags.TOOLS_GRID,
            DeckoraTestTags.TOOLS_CARD_PREFIX,
            DeckoraTestTags.TOOLS_BACK_BUTTON,
            DeckoraTestTags.CLIPBOARD_PANEL,
            DeckoraTestTags.FILE_TRANSFER_PANEL,
            DeckoraTestTags.SETTINGS_INVITE_SHARE,
            DeckoraTestTags.PROGRESS_BANNER,
            DeckoraTestTags.CONNECTING_INDICATOR
        )
        assertTrue(tags.all { it.isNotBlank() })
        assertEquals(tags.size, tags.toSet().size)

        // Verify pure active-connection status detection helper
        assertTrue(isActiveConnectionStatus("Connecting...", connected = false))
        assertTrue(isActiveConnectionStatus("Scanning Wi-Fi...", connected = false))
        assertFalse(isActiveConnectionStatus("Connected", connected = true))
        assertFalse(isActiveConnectionStatus("Disconnected", connected = false))
    }
}
