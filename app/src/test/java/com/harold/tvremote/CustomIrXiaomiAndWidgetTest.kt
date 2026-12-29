package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomIrXiaomiAndWidgetTest {

    @Test
    fun consumerIrSanitizerFixesOddLengthFrequencyAndDurationForXiaomi() {
        // Odd length pattern (3 pulses) with out-of-range frequency (56 kHz on 30..40 kHz Xiaomi HAL)
        val rawPattern = intArrayOf(9000, 4500, 560)
        val sanitized = ConsumerIrSanitizer.sanitize(
            frequencyHz = 56_000,
            pattern = rawPattern,
            supportedRanges = listOf(30_000..40_000)
        )
        assertEquals(40_000, sanitized.frequencyHz)
        assertEquals(4, sanitized.pattern.size) // Padded to even length
        assertEquals(ConsumerIrSanitizer.TRAILING_SPACE_US, sanitized.pattern.last())

        // Giant >2s learned capture gets trimmed cleanly at even boundary <= 1.9s
        val hugePattern = IntArray(60) { 90_000 } // 5.4s total
        val trimmed = ConsumerIrSanitizer.sanitize(38_000, hugePattern)
        assertEquals(0, trimmed.pattern.size % 2)
        val total = trimmed.pattern.sumOf { it.toLong() }
        assertTrue("Expected total <= 1.9s, got $total", total <= ConsumerIrSanitizer.MAX_TOTAL_DURATION_US)
        assertTrue(trimmed.pattern.size >= 2)
    }

    @Test
    fun customIrQrCodecRoundTripsCompactRemoteAndParsesIncomingContent() {
        val remote = CustomIrRemote(
            id = "r1",
            name = "Living Room AC",
            applianceType = "AC",
            columns = 3,
            buttons = listOf(
                CustomIrButton("b1", "Power", 38_000, intArrayOf(9000, 4500, 560, 560, 560, 1690), CustomIrButtonRole.POWER),
                CustomIrButton("b2", "Cool", 38_000, intArrayOf(9000, 4500, 560, 1690, 560, 560), CustomIrButtonRole.CUSTOM)
            )
        )
        val qrPayload = CustomIrQrCodec.encodeToQrPayload(remote)
        assertNotNull("Small 2-button remote should fit in QR v10", qrPayload)
        assertTrue(CustomIrQrCodec.isQrPayload(qrPayload))

        val decoded = CustomIrFileShare.parseIncomingRemotes(qrPayload!!).getOrThrow()
        assertEquals(1, decoded.size)
        assertEquals("Living Room AC", decoded[0].name)
        assertEquals(2, decoded[0].buttons.size)
        assertEquals(38_000, decoded[0].buttons[0].frequencyHz)

        // Direct .deckora JSON round-trip
        val json = CustomIrCodec.exportRemote(remote)
        val decodedJson = CustomIrFileShare.parseIncomingRemotes(json).getOrThrow()
        assertEquals(1, decodedJson.size)
        assertEquals("Living Room AC", decodedJson[0].name)
    }

    @Test
    fun customRemoteWidgetGridResizesFreely2x1To5x5AndGlassmorphismIsHidden() {
        assertEquals(1 to 2, CustomRemoteWidgetProvider.computeGridDimensions(110, 56))
        assertEquals(2 to 4, CustomRemoteWidgetProvider.computeGridDimensions(250, 110))
        assertEquals(3 to 4, CustomRemoteWidgetProvider.computeGridDimensions(260, 190))
        assertEquals(4 to 4, CustomRemoteWidgetProvider.computeGridDimensions(260, 260))
        assertEquals(5 to 5, CustomRemoteWidgetProvider.computeGridDimensions(340, 320))
        assertEquals(2 to 3, CustomRemoteWidgetProvider.computeGridDimensions(180, 110))

        assertFalse(WidgetStyle.GLASSMORPHISM in WidgetStyle.selectableStyles)
        assertEquals(listOf(WidgetStyle.LIGHT, WidgetStyle.DARK), WidgetStyle.selectableStyles)
    }

    @Test
    fun customIrButtonCustomizationRoundTripsAndIconCatalogHas40PlusUniqueIcons() {
        assertTrue("Expected >= 40 built-in icons, got ${CustomIrButtonIcons.all.size}", CustomIrButtonIcons.all.size >= 40)
        assertEquals(CustomIrButtonIcons.all.size, CustomIrButtonIcons.validIds.size)

        val remote = CustomIrRemote(
            id = "custom_styled",
            name = "Styled Remote",
            applianceType = "TV",
            columns = 3,
            buttons = listOf(
                CustomIrButton(
                    id = "btn1",
                    label = "Power",
                    frequencyHz = 38_000,
                    pattern = intArrayOf(9000, 4500, 560, 560),
                    role = CustomIrButtonRole.POWER,
                    size = CustomIrButtonSize.WIDE,
                    shape = CustomIrButtonShape.PILL,
                    iconId = "power",
                    colorRole = CustomIrButtonColor.DANGER
                )
            )
        )
        val exported = CustomIrCodec.exportRemote(remote)
        val restored = CustomIrCodec.importRemotes(exported).getOrThrow().single()
        val btn = restored.buttons.single()
        assertEquals(CustomIrButtonSize.WIDE, btn.size)
        assertEquals(CustomIrButtonShape.PILL, btn.shape)
        assertEquals("power", btn.iconId)
        assertEquals(CustomIrButtonColor.DANGER, btn.colorRole)
    }

    @Test
    fun expandedIrDatabaseHas70PlusValidEncodedTemplatesAcrossAllCategories() {
        val allProfiles = ApplianceCategory.values().flatMap { IrDatabase.profilesFor(it) }
        assertTrue("Expected >= 70 IR templates, got ${allProfiles.size}", allProfiles.size >= 70)
        assertEquals("All IR template IDs must be unique", allProfiles.size, allProfiles.map { it.id }.toSet().size)

        ApplianceCategory.values().forEach { cat ->
            val count = IrDatabase.profilesFor(cat).size
            assertTrue("Category $cat should have >= 4 templates, got $count", count >= 4)
        }
        allProfiles.forEach { profile ->
            assertTrue("Profile ${profile.id} must have at least 1 action", profile.actions.isNotEmpty())
            profile.actions.values.forEach { spec ->
                val encoded = IrProtocol.encode(spec)
                assertTrue("Profile ${profile.id} encoded empty pattern", encoded.pattern.isNotEmpty())
            }
        }
    }
}
