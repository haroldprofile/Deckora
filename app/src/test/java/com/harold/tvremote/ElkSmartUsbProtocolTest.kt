package com.harold.tvremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ElkSmartUsbProtocolTest {

    @Test
    fun mangleReversesAndInvertsBits() {
        assertEquals(0xFF.toByte(), ElkSmartUsbProtocol.mangle(0x00))
        assertEquals(0x00.toByte(), ElkSmartUsbProtocol.mangle(0xFF))
        // 0x01 (0000_0001) -> reversed 1000_0000 (0x80) -> inverted 0111_1111 (0x7F)
        assertEquals(0x7F.toByte(), ElkSmartUsbProtocol.mangle(0x01))
        // 0xF0 (1111_0000) -> reversed 0000_1111 (0x0F) -> inverted 1111_0000 (0xF0)
        assertEquals(0xF0.toByte(), ElkSmartUsbProtocol.mangle(0xF0))
    }

    @Test
    fun encodeFrequencyUsesMidSigFirstMangledBytes() {
        // 38000 + 0x7FFFF = 0x8946F -> b1=0x94, b2=0x08, b3=0x6F
        val encoded = ElkSmartUsbProtocol.encodeFrequency(38_000)
        assertEquals(3, encoded.size)
        assertEquals(ElkSmartUsbProtocol.mangle(0x94), encoded[0])
        assertEquals(ElkSmartUsbProtocol.mangle(0x08), encoded[1])
        assertEquals(ElkSmartUsbProtocol.mangle(0x6F), encoded[2])
    }

    @Test
    fun encodeLengthProducesBigEndianMangledBytes() {
        val encoded = ElkSmartUsbProtocol.encodeLength(0x0123)
        assertArrayEquals(
            byteArrayOf(ElkSmartUsbProtocol.mangle(0x01), ElkSmartUsbProtocol.mangle(0x23)),
            encoded
        )
    }

    @Test
    fun encodeTickScalesBy16AndEscapes0xFF() {
        // <= 2032 us: single byte of 16 us ticks (high bit 0)
        assertArrayEquals(byteArrayOf(35), ElkSmartUsbProtocol.encodeTick(560))
        assertArrayEquals(byteArrayOf(0x7F), ElkSmartUsbProtocol.encodeTick(2032))
        // > 2032 us: raw microseconds in LEB128 (NOT divided by 16)
        // 4000 us = 0x0FA0 -> low 7 bits 0x20 | 0x80 = 0xA0, high bits 0x1F
        assertArrayEquals(byteArrayOf(0xA0.toByte(), 0x1F), ElkSmartUsbProtocol.encodeTick(4000))
        // 9000 us = 0x2328 -> low 7 bits 0x28 | 0x80 = 0xA8, high bits 0x46
        assertArrayEquals(byteArrayOf(0xA8.toByte(), 0x46), ElkSmartUsbProtocol.encodeTick(9000))
        // 4095 us = 0x0FFF -> low byte would be (0x7F | 0x80) = 0xFF, must be escaped to 0xFE
        val escaped = ElkSmartUsbProtocol.encodeTick(4095)
        assertTrue(escaped.none { (it.toInt() and 0xFF) == 0xFF })
        assertArrayEquals(byteArrayOf(0xFE.toByte(), 0x1F), escaped)
    }

    @Test
    fun compressPulsesBuildsDictionaryAndSeparatorForNecSignal() {
        val nec = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.NEC, 0x04, 0x08))
        val compressed = ElkSmartUsbProtocol.compressPulses(nec.pattern)
        // Must contain the FF FF FF dictionary boundary marker
        var sepIndex = -1
        for (i in 0 until compressed.size - 2) {
            if ((compressed[i].toInt() and 0xFF) == 0xFF &&
                (compressed[i + 1].toInt() and 0xFF) == 0xFF &&
                (compressed[i + 2].toInt() and 0xFF) == 0xFF
            ) {
                sepIndex = i
                break
            }
        }
        assertTrue("Missing FF FF FF dictionary separator", sepIndex > 0)
        // Compressed body should be much shorter than raw 68 timings * 2 bytes
        assertTrue("Expected dictionary compression to shrink NEC signal", compressed.size < 80)
    }

    @Test
    fun buildTransmitFramesChunksAt62BytesWithChecksum() {
        // Long AC-like signal that spans multiple 62-byte chunks
        val longPattern = IntArray(220) { if (it % 2 == 0) 560 else if (it % 4 == 1) 1690 else 560 }
        // Make pairs unique enough to force > 62 bytes of compressed output
        for (i in 0 until 80 step 2) {
            longPattern[i] = 400 + i * 32
            longPattern[i + 1] = 600 + i * 48
        }
        val frames = ElkSmartUsbProtocol.buildTransmitFrames(38_000, longPattern)
        assertTrue("Expected multiple chunks", frames.size >= 2)
        // First chunk starts with FF FF FF FF preamble and has 62 data + 1 checksum = 63 bytes
        assertEquals(63, frames[0].size)
        for (i in 0 until 4) {
            assertEquals(0xFF.toByte(), frames[0][i])
        }
        assertEquals(ElkSmartUsbProtocol.checksum62(frames[0], 0, 62), frames[0][62])
        // Last chunk (remainder < 62) has no trailing checksum byte
        assertTrue(frames.last().size <= 63)
    }

    @Test
    fun handshakeAckDetection() {
        assertTrue(ElkSmartUsbProtocol.isHandshakeAck(byteArrayOf(0xFA.toByte(), 0xFA.toByte(), 0xFA.toByte(), 0xFA.toByte())))
        assertTrue(ElkSmartUsbProtocol.isHandshakeAck(byteArrayOf(0xFC.toByte(), 0xFC.toByte(), 0xFC.toByte(), 0xFC.toByte())))
        assertFalse(ElkSmartUsbProtocol.isHandshakeAck(byteArrayOf(0x00, 0x00, 0x00, 0x00)))
        assertFalse(ElkSmartUsbProtocol.isHandshakeAck(byteArrayOf(0xFA.toByte(), 0xFA.toByte()), 2))
    }

    @Test
    fun elkSmartVidAndOcrustarRecognizedByDonglePolicy() {
        assertTrue(IrDonglePolicy.isSupportedUsbIrDevice(0x045C, 0x02AA, 255, "Smart IR Blaster"))
        assertTrue(IrDonglePolicy.isSupportedUsbIrDevice(0x045C, 0x0195, 0, null))
        assertTrue(IrDonglePolicy.isUsbIrLearningCapable(0x045C, "Smart IR Blaster"))
        assertTrue(IrDonglePolicy.isUsbIrLearningCapable(0x9999, "Ocrustar USB IR"))
    }

    @Test
    fun controllerSurfacesTransmitterLastError() {
        val failingTransmitter = object : IrTransmitter {
            override fun hasEmitter(): Boolean = true
            override fun transmit(frequencyHz: Int, pattern: IntArray): Boolean = false
            override fun lastError(): String = "Grant USB permission for the IR dongle and tap again."
        }
        val controller = IrBlasterController(failingTransmitter, IrDatabase.defaultProfile(ApplianceCategory.TV))
        val res = controller.sendAction(IrAction.POWER)
        assertTrue(res is SendResult.NotSupported)
        assertEquals(
            "Grant USB permission for the IR dongle and tap again.",
            (res as SendResult.NotSupported).message
        )
    }

    @Test
    fun handshakeAndLearnCommandConstants() {
        assertArrayEquals(byteArrayOf(0xFC.toByte(), 0xFC.toByte(), 0xFC.toByte(), 0xFC.toByte()), ElkSmartUsbProtocol.HANDSHAKE_REQUEST)
        assertArrayEquals(byteArrayOf(0xFA.toByte(), 0xFA.toByte(), 0xFA.toByte(), 0xFA.toByte()), ElkSmartUsbProtocol.HANDSHAKE_ACK)
        assertArrayEquals(byteArrayOf(0xFE.toByte(), 0xFE.toByte(), 0xFE.toByte(), 0xFE.toByte()), ElkSmartUsbProtocol.LEARN_START)
        assertArrayEquals(byteArrayOf(0xFD.toByte(), 0xFD.toByte(), 0xFD.toByte(), 0xFD.toByte()), ElkSmartUsbProtocol.LEARN_STOP)
    }

    @Test
    fun parseLearnedPulsesDecodes0xFFOverflowCarry() {
        // 0xFAx4 status header skipped, then 35*16=560us, then 0xFF+0xFF+0x34 = 4080+4080+832 = 8992us
        val raw = byteArrayOf(
            0xFA.toByte(), 0xFA.toByte(), 0xFA.toByte(), 0xFA.toByte(),
            35,
            0xFF.toByte(), 0xFF.toByte(), 0x34
        )
        val parsed = ElkSmartUsbProtocol.parseLearnedPulses(raw)
        assertArrayEquals(intArrayOf(560, 8992), parsed)
    }

    @Test
    fun decodeLearnedChunkCarriesOverflowAcrossPackets() {
        val out = mutableListOf<Int>()
        val carry1 = ElkSmartUsbProtocol.decodeLearnedChunk(byteArrayOf(0xFF.toByte(), 0xFF.toByte()), 2, 0, out)
        assertEquals(0xFF0 * 2, carry1)
        assertTrue(out.isEmpty())
        val carry2 = ElkSmartUsbProtocol.decodeLearnedChunk(byteArrayOf(0x34), 1, carry1, out)
        assertEquals(0, carry2)
        assertArrayEquals(intArrayOf(8992), out.toIntArray())
    }

    @Test
    fun tclHasMultipleIrTemplatesForMatcher() {
        val tclProfiles = IrDatabase.profilesFor(ApplianceCategory.TV).filter { it.id.startsWith("tv_tcl") }
        assertTrue("Expected at least 4 TCL templates", tclProfiles.size >= 4)
        assertEquals(tclProfiles.size, tclProfiles.map { it.id }.toSet().size)
    }

    @Test
    fun parseHandshakeResponseDetectsDeviceRevision() {
        val d226Resp = byteArrayOf(
            0xFC.toByte(), 0xFC.toByte(), 0xFC.toByte(), 0xFC.toByte(),
            0x02, 0xAA.toByte()
        )
        val d226 = ElkSmartUsbProtocol.parseHandshakeResponse(d226Resp)
        assertEquals(ElkSmartDeviceType.D226, d226?.deviceType)
        assertEquals(0x02AA, d226?.rawTypeId)
        assertTrue(d226!!.revisionLabel.contains("D226"))

        val d552Resp = byteArrayOf(
            0xFC.toByte(), 0xFC.toByte(), 0xFC.toByte(), 0xFC.toByte(),
            0x70, 0x01
        )
        val d552 = ElkSmartUsbProtocol.parseHandshakeResponse(d552Resp)
        assertEquals(ElkSmartDeviceType.D552, d552?.deviceType)
        assertEquals(0x7001, d552?.rawTypeId)
        assertTrue(d552!!.revisionLabel.contains("D552"))

        // EKX4S (PID 0x0195) returning 0x7001 uses plain WAVZip (D552), not Huffman.
        val ekx4s = ElkSmartUsbProtocol.parseHandshakeResponse(d552Resp, productId = 0x0195)
        assertEquals(ElkSmartDeviceType.D552, ekx4s?.deviceType)
        assertEquals(0x7001, ekx4s?.rawTypeId)
        assertTrue(ekx4s!!.revisionLabel.contains("D552"))

        val faEcho = byteArrayOf(0xFA.toByte(), 0xFA.toByte(), 0xFA.toByte(), 0xFA.toByte())
        val pidFallback = ElkSmartUsbProtocol.parseHandshakeResponse(faEcho, productId = 0x02AA)
        assertEquals(ElkSmartDeviceType.D226, pidFallback?.deviceType)

        assertEquals(null, ElkSmartUsbProtocol.parseHandshakeResponse(byteArrayOf(0x00, 0x01, 0x02, 0x03)))
    }

    @Test
    fun compressPulsesLiteralTicksNeverCollideWithDictionaryTokens() {
        assertArrayEquals(byteArrayOf(0x02), ElkSmartUsbProtocol.encodeLiteralTick(16))
        assertArrayEquals(byteArrayOf(0x02), ElkSmartUsbProtocol.encodeLiteralTick(32))

        // 2 frequent pairs become dictionary 0x00 and 0x01; rare (16, 16) literal must emit >= 0x02.
        val pattern = intArrayOf(
            560, 560, 560, 560, 560, 560,
            560, 1690, 560, 1690, 560, 1690,
            16, 16
        )
        val compressed = ElkSmartUsbProtocol.compressPulses(pattern)
        var sepIndex = -1
        for (i in 0 until compressed.size - 2) {
            if ((compressed[i].toInt() and 0xFF) == 0xFF &&
                (compressed[i + 1].toInt() and 0xFF) == 0xFF &&
                (compressed[i + 2].toInt() and 0xFF) == 0xFF
            ) {
                sepIndex = i
                break
            }
        }
        assertTrue(sepIndex > 0)
        val body = compressed.copyOfRange(sepIndex + 3, compressed.size)
        // Body: 3x pair0 (0x00), 3x pair1 (0x01), then literal (16, 16) encoded as (0x02, 0x02)
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x01, 0x01, 0x02, 0x02),
            body
        )
    }

    @Test
    fun huffmanRoundTripSingleSymbolAndMultiSymbolAndLargeWeights() {
        // Single-symbol edge case (1-bit "0" codeword, MSB-first zero-padded)
        val singleSmall = ByteArray(5) { 0x42 }
        val hufSingleSmall = ElkSmartUsbProtocol.compressHuffman(singleSmall)
        // Header: len=5 (05 00), symCount=1 (01), entry=(42, 05, 00), 5 zero bits => 1 byte (0x00)
        assertArrayEquals(
            byteArrayOf(0x05, 0x00, 0x01, 0x42, 0x05, 0x00, 0x00),
            hufSingleSmall
        )
        assertArrayEquals(singleSmall, ElkSmartUsbProtocol.decompressHuffman(hufSingleSmall))

        // Single-symbol with weight > 255
        val singleLarge = ByteArray(300) { 0x7A }
        val hufSingleLarge = ElkSmartUsbProtocol.compressHuffman(singleLarge)
        assertArrayEquals(singleLarge, ElkSmartUsbProtocol.decompressHuffman(hufSingleLarge))

        // Multi-symbol with weights > 255 (tests 16-bit LE weight encoding without lossy scaling)
        val multiLarge = ByteArray(750) { idx ->
            when {
                idx < 400 -> 0x10
                idx < 700 -> 0x20
                else -> 0x30
            }.toByte()
        }
        val hufMultiLarge = ElkSmartUsbProtocol.compressHuffman(multiLarge)
        assertArrayEquals(multiLarge, ElkSmartUsbProtocol.decompressHuffman(hufMultiLarge))

        // All 256 distinct byte values (symbolCount == 256 encoded as 0x00)
        val all256 = ByteArray(512) { (it % 256).toByte() }
        val hufAll256 = ElkSmartUsbProtocol.compressHuffman(all256)
        assertEquals(0x00.toByte(), hufAll256[2])
        assertArrayEquals(all256, ElkSmartUsbProtocol.decompressHuffman(hufAll256))
    }

    @Test
    fun huffmanRoundTripMatchesWavZipAndBuildTransmitFramesSelectsByDeviceType() {
        val nec = IrProtocol.encode(IrFrameSpec.Standard(IrEncoding.NEC, 0x0E, 0x10))
        val wavZip = ElkSmartUsbProtocol.compressPulses(nec.pattern)
        val huf = ElkSmartUsbProtocol.compressHuffman(wavZip)
        assertArrayEquals(wavZip, ElkSmartUsbProtocol.decompressHuffman(huf))

        val framesDefault = ElkSmartUsbProtocol.buildTransmitFrames(nec.frequencyHz, nec.pattern)
        val framesD552 = ElkSmartUsbProtocol.buildTransmitFrames(nec.frequencyHz, nec.pattern, ElkSmartDeviceType.D552)
        assertEquals(framesDefault.size, framesD552.size)
        for (i in framesDefault.indices) {
            assertArrayEquals(framesDefault[i], framesD552[i])
        }

        // D226 uses HufMZip payload after the 9-byte header (4 preamble + 3 freq + 2 len)
        val framesD226 = ElkSmartUsbProtocol.buildTransmitFrames(nec.frequencyHz, nec.pattern, ElkSmartDeviceType.D226)
        assertTrue(framesD226.isNotEmpty())
        val rawStreamD226 = reassembleFrameStream(framesD226)
        val expectedHeaderLen = ElkSmartUsbProtocol.encodeLength(huf.size)
        assertEquals(expectedHeaderLen[0], rawStreamD226[7])
        assertEquals(expectedHeaderLen[1], rawStreamD226[8])
        val payloadD226 = rawStreamD226.copyOfRange(9, rawStreamD226.size)
        assertArrayEquals(huf, payloadD226)
        assertArrayEquals(wavZip, ElkSmartUsbProtocol.decompressHuffman(payloadD226))
    }

    @Test
    fun buildTransmitFramesD226ChunksAt62WithValidChecksums() {
        val longPattern = IntArray(220) { if (it % 2 == 0) 560 else 1690 }
        for (i in 0 until 120 step 2) {
            longPattern[i] = 320 + i * 24
            longPattern[i + 1] = 480 + i * 32
        }
        val frames = ElkSmartUsbProtocol.buildTransmitFrames(38_000, longPattern, ElkSmartDeviceType.D226)
        assertTrue("Expected multi-chunk D226 frame list", frames.size >= 2)
        for (i in 0 until frames.size - 1) {
            assertEquals(63, frames[i].size)
            assertEquals(ElkSmartUsbProtocol.checksum62(frames[i], 0, 62), frames[i][62])
        }
        assertTrue(frames.last().size < 63)
    }

    private fun reassembleFrameStream(frames: List<ByteArray>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (frame in frames) {
            if (frame.size == 63) {
                out.write(frame, 0, 62)
            } else {
                out.write(frame, 0, frame.size)
            }
        }
        return out.toByteArray()
    }
}
