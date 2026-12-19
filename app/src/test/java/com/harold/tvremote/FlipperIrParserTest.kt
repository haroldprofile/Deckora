package com.harold.tvremote

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FlipperIrParserTest {

    private fun resolveRepoFile(relativeFromRepoRoot: String): File {
        val candidates = listOf(
            File(relativeFromRepoRoot),
            File("..", relativeFromRepoRoot)
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate '$relativeFromRepoRoot' from ${File(".").absolutePath}")
    }

    @Test
    fun parsesAllSupportedFlipperParsedProtocols() {
        val irText = """
            Filetype: IR signals file
            Version: 1
            # Protocol matrix
            name: Sig_NEC
            type: parsed
            protocol: NEC
            address: 04 00 00 00
            command: 08 00 00 00

            name: Sig_NECext_inv
            type: parsed
            protocol: NECext
            address: 04 FB 00 00
            command: 08 F7 00 00

            name: Sig_NECext_zero
            type: parsed
            protocol: NECext
            address: 10 20 00 00
            command: 0A 00 00 00

            name: Sig_NECext_16
            type: parsed
            protocol: NECext
            address: EA C7 00 00
            command: 01 80 00 00

            name: Sig_NEC42
            type: parsed
            protocol: NEC42
            address: 15 0E 00 00
            command: 2A 00 00 00

            name: Sig_NEC42ext
            type: parsed
            protocol: NEC42ext
            address: 78 56 34 02
            command: CD AB 00 00

            name: Sig_Samsung32
            type: parsed
            protocol: Samsung32
            address: 07 00 00 00
            command: 02 00 00 00

            name: Sig_RC5
            type: parsed
            protocol: RC5
            address: 14 00 00 00
            command: 0C 00 00 00

            name: Sig_RC5X
            type: parsed
            protocol: RC5X
            address: 14 00 00 00
            command: 4C 00 00 00

            name: Sig_RC6
            type: parsed
            protocol: RC6
            address: 04 00 00 00
            command: 0C 00 00 00

            name: Sig_SIRC
            type: parsed
            protocol: SIRC
            address: 01 00 00 00
            command: 15 00 00 00

            name: Sig_SIRC15
            type: parsed
            protocol: SIRC15
            address: 90 00 00 00
            command: 15 00 00 00

            name: Sig_SIRC20
            type: parsed
            protocol: SIRC20
            address: 9A 02 00 00
            command: 15 00 00 00

            name: Sig_Pioneer
            type: parsed
            protocol: Pioneer
            address: A5 00 00 00
            command: 1C 00 00 00

            name: Sig_RCA
            type: parsed
            protocol: RCA
            address: 0F 00 00 00
            command: 2A 00 00 00

            name: Sig_Kaseikyo_Denon
            type: parsed
            protocol: Kaseikyo
            address: 00 54 32 01
            command: 12 02 00 00
        """.trimIndent()

        val signals = FlipperIrParser.parseOrThrow(irText)
        assertEquals(16, signals.size)
        val byName = signals.associateBy { it.name }

        assertEquals(IrFrameSpec.Standard(IrEncoding.NEC, 0x04, 0x08), byName.getValue("Sig_NEC").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.NEC_EXT, 0xFB04, 0x08), byName.getValue("Sig_NECext_inv").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.NEC_EXT, 0x2010, 0x0A), byName.getValue("Sig_NECext_zero").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.NEC_EXT16, 0xC7EA, 0x8001), byName.getValue("Sig_NECext_16").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.NEC42, 0x0E15, 0x2A), byName.getValue("Sig_NEC42").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.NEC42_EXT, 0x02345678, 0xABCD), byName.getValue("Sig_NEC42ext").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.SAMSUNG32, 0x07, 0x02), byName.getValue("Sig_Samsung32").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.RC5, 0x14, 0x0C), byName.getValue("Sig_RC5").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.RC5X, 0x14, 0x4C), byName.getValue("Sig_RC5X").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.RC6, 0x04, 0x0C), byName.getValue("Sig_RC6").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.SONY_SIRC_12, 0x01, 0x15), byName.getValue("Sig_SIRC").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.SONY_SIRC_15, 0x90, 0x15), byName.getValue("Sig_SIRC15").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.SONY_SIRC_20, 0x029A, 0x15), byName.getValue("Sig_SIRC20").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.PIONEER, 0xA5, 0x1C), byName.getValue("Sig_Pioneer").spec)
        assertEquals(IrFrameSpec.Standard(IrEncoding.RCA_38, 0x0F, 0x2A), byName.getValue("Sig_RCA").spec)

        val kaseikyoSpec = byName.getValue("Sig_Kaseikyo_Denon").spec as IrFrameSpec.Raw
        assertEquals(37_000, kaseikyoSpec.frequencyHz)
        assertEquals(2 + 48 * 2 + 1, kaseikyoSpec.pattern.size)
        assertEquals(3456, kaseikyoSpec.pattern[0])
        assertEquals(1728, kaseikyoSpec.pattern[1])
        assertEquals(432, kaseikyoSpec.pattern.last())

        // Non-Panasonic vendor bytes (0x54, 0x32) must differ from standard Panasonic (0x02, 0x20)
        val panasonic = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.KASEIKYO, 0x00, 0x12))
        assertNotEquals(panasonic, IrProtocol.encode(kaseikyoSpec))

        signals.forEach { sig ->
            val encoded = IrProtocol.encode(sig.spec, toggle = false)
            assertTrue("${sig.name} freq", encoded.frequencyHz in 20_000..60_000)
            assertTrue("${sig.name} non-empty", encoded.pattern.isNotEmpty())
            assertTrue("${sig.name} positive", encoded.pattern.all { it > 0 })
        }
    }

    @Test
    fun rawParsingSanitizesTrailingZeroCapsBurstsAndRejectsInvalidSignals() {
        val longData = (1..600).joinToString(" ") { if (it % 2 == 1) "500" else "1000" }
        val mixedRaw = """
            Filetype: IR signals file
            Version: 1
            name: TrailingZero
            type: raw
            frequency: 38000
            duty_cycle: 0.330000
            data: 9000 4500 562 562 0 0

            name: TooLowFreq
            type: raw
            frequency: 19999
            data: 9000 4500 562

            name: TooHighFreq
            type: raw
            frequency: 60001
            data: 9000 4500 562

            name: NonPositiveData
            type: raw
            frequency: 38000
            data: 9000 -100 562

            name: AllZeros
            type: raw
            frequency: 38000
            data: 0 0 0

            name: OversizedBurst
            type: raw
            frequency: 40000
            data: $longData
        """.trimIndent()

        val signals = FlipperIrParser.parseOrThrow(mixedRaw)
        assertEquals(2, signals.size)

        val trimmed = signals[0]
        assertEquals("TrailingZero", trimmed.name)
        val trimmedRaw = trimmed.spec as IrFrameSpec.Raw
        assertEquals(38_000, trimmedRaw.frequencyHz)
        assertEquals(listOf(9000, 4500, 562, 562), trimmedRaw.pattern.toList())

        val capped = signals[1]
        assertEquals("OversizedBurst", capped.name)
        val cappedRaw = capped.spec as IrFrameSpec.Raw
        assertEquals(40_000, cappedRaw.frequencyHz)
        assertEquals(FlipperIrParser.MAX_RAW_PULSES, cappedRaw.pattern.size)
        assertTrue(cappedRaw.pattern.all { it > 0 })

        // Reject invalid header / version / all-invalid signals
        assertTrue(FlipperIrParser.parse("Filetype: SubGhz RAW\nVersion: 1\n").isFailure)
        assertTrue(FlipperIrParser.parse("Filetype: IR signals file\nVersion: 2\nname: A\ntype: raw\nfrequency: 38000\ndata: 500 500\n").isFailure)
        assertTrue(FlipperIrParser.parse("Filetype: IR signals file\nVersion: 1\nname: Bad\ntype: raw\nfrequency: 15000\ndata: 500 500\n").isFailure)
    }

    @Test
    fun encodesNewIrProtocolsWithSpecAccurateWaveforms() {
        // NEC_EXT16: 38 kHz, 9000/4500 leader, 32 bits + stop mark = 67 pulses, non-inverse 16-bit cmd
        val necExt16 = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.NEC_EXT16, 0x1234, 0x8001))
        val necExt = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.NEC_EXT, 0x1234, 0x0001))
        assertEquals(38_000, necExt16.frequencyHz)
        assertEquals(67, necExt16.pattern.size)
        assertEquals(9000, necExt16.pattern[0])
        assertEquals(4500, necExt16.pattern[1])
        assertEquals(562, necExt16.pattern.last())
        assertNotEquals(necExt, necExt16)

        // NEC42: 38 kHz, 9000/4500 leader, 42 bits + stop mark = 87 pulses
        val nec42 = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.NEC42, 0x0E15, 0x2A))
        assertEquals(38_000, nec42.frequencyHz)
        assertEquals(87, nec42.pattern.size)
        assertEquals(9000, nec42.pattern[0])
        assertEquals(4500, nec42.pattern[1])
        assertEquals(562, nec42.pattern.last())

        // NEC42_EXT: 38 kHz, 26-bit addr + 16-bit cmd = 87 pulses
        val nec42ExtA = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.NEC42_EXT, 0x02345678, 0xABCD))
        val nec42ExtB = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.NEC42_EXT, 0x03345678, 0xABCD))
        assertEquals(38_000, nec42ExtA.frequencyHz)
        assertEquals(87, nec42ExtA.pattern.size)
        assertNotEquals(nec42ExtA, nec42ExtB)

        // RC5X: 36 kHz, Manchester half-bit 889 us, toggle bit & 7th command bit (S2) alter waveform
        val rc5xT0 = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.RC5X, 0x14, 0x4C), toggle = false)
        val rc5xT1 = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.RC5X, 0x14, 0x4C), toggle = true)
        val rc5xLow = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.RC5X, 0x14, 0x0C), toggle = false)
        assertEquals(36_000, rc5xT0.frequencyHz)
        assertTrue(rc5xT0.pattern.all { it == 889 || it == 1778 })
        assertNotEquals(rc5xT0, rc5xT1)
        assertNotEquals(rc5xT0, rc5xLow)

        // PIONEER: 40 kHz, 8500/4250 leader, 32 bits + 530 stop mark = 67 pulses, repeats insert 25_000 gap
        val pioneer1 = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.PIONEER, 0xA5, 0x1C, repeats = 1))
        val pioneer2 = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.PIONEER, 0xA5, 0x1C, repeats = 2))
        assertEquals(40_000, pioneer1.frequencyHz)
        assertEquals(67, pioneer1.pattern.size)
        assertEquals(8500, pioneer1.pattern[0])
        assertEquals(4250, pioneer1.pattern[1])
        assertEquals(530, pioneer1.pattern.last())
        assertEquals(67 * 2 + 1, pioneer2.pattern.size)
        assertEquals(25_000, pioneer2.pattern[67])
    }

    @Test
    fun convertsFlipperIrFileToCustomIrRemoteWithRolesAndUniqueIds() {
        val irText = """
            Filetype: IR signals file
            Version: 1
            name: Power
            type: parsed
            protocol: NEC
            address: 04 00 00 00
            command: 08 00 00 00

            name: Vol_up
            type: parsed
            protocol: NEC
            address: 04 00 00 00
            command: 02 00 00 00

            name: Up
            type: parsed
            protocol: NEC
            address: 04 00 00 00
            command: 40 00 00 00

            name: Play
            type: parsed
            protocol: NEC
            address: 04 00 00 00
            command: B0 00 00 00

            name: Custom_Macro
            type: raw
            frequency: 38000
            data: 9000 4500 562 1687 562 0

            name: Custom Macro
            type: raw
            frequency: 38000
            data: 9000 4500 562 562 562
        """.trimIndent()

        val remote = FlipperIrParser.toCustomIrRemote(
            name = "Living Room Projector",
            rawText = irText,
            applianceType = "Projector",
            columns = 3,
            remoteId = "test_proj"
        ).getOrThrow()

        assertEquals("test_proj", remote.id)
        assertEquals("Living Room Projector", remote.name)
        assertEquals("Projector", remote.applianceType)
        assertEquals(3, remote.columns)
        assertEquals(6, remote.buttons.size)
        assertEquals(6, remote.buttons.map { it.id }.toSet().size)

        assertEquals(CustomIrButtonRole.POWER, remote.buttons[0].role)
        assertEquals(CustomIrButtonRole.VOLUME, remote.buttons[1].role)
        assertEquals(CustomIrButtonRole.NAV, remote.buttons[2].role)
        assertEquals(CustomIrButtonRole.MEDIA, remote.buttons[3].role)
        assertEquals(CustomIrButtonRole.CUSTOM, remote.buttons[4].role)
        assertEquals("Custom Macro", remote.buttons[4].label)
        assertTrue(remote.buttons.all { it.frequencyHz in 20_000..60_000 && it.pattern.isNotEmpty() && it.pattern.all { p -> p > 0 } })
    }

    @Test
    fun bundledFlipperIrdbCatalogPassesCompletenessEncodingSizeAndLicenseChecks() {
        val dir = resolveRepoFile("app/src/main/assets/flipper_irdb")
        val catalogFile = File(dir, "catalog.json")
        assertTrue("Missing catalog.json at ${catalogFile.path}", catalogFile.isFile)

        // Size budget <= 350 KB uncompressed
        val totalBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        assertTrue("flipper_irdb total size $totalBytes bytes exceeds 350 KB budget", totalBytes <= 350L * 1024L)

        // License & provenance checks
        val catalogRaw = catalogFile.readText(Charsets.UTF_8)
        val root = JSONObject(catalogRaw)
        assertEquals(1, root.getInt("schemaVersion"))
        assertEquals("CC0-1.0", root.getString("license"))
        assertEquals("https://github.com/Lucaslhm/Flipper-IRDB", root.getString("source"))
        assertFalse(catalogRaw.contains("probonopd", ignoreCase = true))
        assertFalse(catalogRaw.contains("GPL-3.0", ignoreCase = true))

        val licenseMd = resolveRepoFile("ASSETS_LICENSE.md").readText(Charsets.UTF_8)
        assertTrue(licenseMd.contains("CC0-1.0"))
        assertTrue(licenseMd.contains("Lucaslhm/Flipper-IRDB"))

        val entries = root.getJSONArray("entries")
        assertTrue("Catalog entries must not be empty", entries.length() > 0)

        for (i in 0 until entries.length()) {
            val obj = entries.getJSONObject(i)
            val id = obj.getString("id")
            val brand = obj.getString("brand")
            val category = ApplianceCategory.valueOf(obj.getString("category"))
            val description = obj.getString("description")
            val relFile = obj.getString("file")

            val irFile = File(dir, relFile)
            assertTrue("Missing .ir file for $id: ${irFile.path}", irFile.isFile)
            val irText = irFile.readText(Charsets.UTF_8)
            assertFalse("probonopd forbidden in $relFile", irText.contains("probonopd", ignoreCase = true))
            assertFalse("GPL-3.0 forbidden in $relFile", irText.contains("GPL-3.0", ignoreCase = true))

            val parsedSignals = FlipperIrParser.parseOrThrow(irText)
            val profile = FlipperIrParser.toIrProfile(id, brand, category, description, parsedSignals)
            assertTrue("Profile $id has no mapped actions", profile.actions.isNotEmpty())

            // Verify IrDatabase also loaded the same profile
            val dbProfile = IrDatabase.findProfile(id)
            assertNotNull("Profile $id not loaded in IrDatabase", dbProfile)
            assertEquals(category, dbProfile!!.category)

            // Verify all required test actions for category exist and encode cleanly
            val requiredTestActions = IrSetupHelpers.testActionsFor(category)
            for (reqAction in requiredTestActions) {
                assertTrue(
                    "Profile $id ($category) missing required test action ${reqAction.name}",
                    profile.actions.containsKey(reqAction)
                )
                assertNotNull(
                    "Profile $id encodeTestAction(${reqAction.name}) returned null",
                    IrSetupHelpers.encodeTestAction(profile, reqAction)
                )
            }

            // Verify every mapped action encodes cleanly without duplicate IrSignal collisions
            val seenSignals = mutableMapOf<IrSignal, IrAction>()
            profile.actions.forEach { (action, spec) ->
                val sig0 = IrProtocol.encode(spec, toggle = false)
                val sig1 = IrProtocol.encode(spec, toggle = true)
                assertTrue("$id/$action freq out of range", sig0.frequencyHz in 20_000..60_000)
                assertTrue("$id/$action empty pattern", sig0.pattern.isNotEmpty())
                assertTrue("$id/$action non-positive", sig0.pattern.all { it > 0 })
                assertTrue("$id/$action toggle=true non-positive", sig1.pattern.all { it > 0 })
                val prev = seenSignals.put(sig0, action)
                assertNull("Duplicate signal collision in $id: $action vs $prev", prev)
            }
        }
    }

    @Test
    fun tclFlipperIrdbProfilesLoadFirstUnderTvTclAndEncodeRcaAt38Khz() {
        val tclGroup = IrDatabase.brandGroupsFor(ApplianceCategory.TV)
            .firstOrNull { it.first == "TCL" }
            ?.second
            .orEmpty()
        assertTrue("Expected >= 33 TCL TV profiles (5 Flipper-IRDB + legacy), got ${tclGroup.size}", tclGroup.size >= 33)
        assertEquals("flipper_tv_tcl_65c635k", tclGroup.first().id)

        val c635 = IrDatabase.findProfile("flipper_tv_tcl_65c635k")!!
        val powerSpec = c635.actions[IrAction.POWER]!!
        assertEquals(IrFrameSpec.Standard(IrEncoding.RCA_38, 0x0F, 0x54), powerSpec)
        val encoded = IrProtocol.encode(powerSpec)
        assertEquals(38_000, encoded.frequencyHz)
        assertTrue(encoded.pattern.isNotEmpty())
    }
}
