package com.harold.tvremote

/**
 * Native pure-Kotlin IR protocol encoders built from public physical carrier and timing specs.
 */
data class IrSignal(val frequencyHz: Int, val pattern: IntArray) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IrSignal) return false
        return frequencyHz == other.frequencyHz && pattern.contentEquals(other.pattern)
    }

    override fun hashCode(): Int = 31 * frequencyHz + pattern.contentHashCode()
}

enum class IrEncoding {
    NEC,
    NEC_EXT,
    NEC_EXT16,
    NEC42,
    NEC42_EXT,
    SAMSUNG32,
    SONY_SIRC_12,
    SONY_SIRC_15,
    SONY_SIRC_20,
    RC5,
    RC5X,
    RC6,
    KASEIKYO,
    PIONEER,
    RCA_56,
    RCA_38
}

sealed class IrFrameSpec {
    data class Standard(
        val encoding: IrEncoding,
        val address: Int,
        val command: Int,
        val repeats: Int = 1
    ) : IrFrameSpec() {
        init {
            require(repeats >= 1) { "repeats must be >= 1" }
        }
    }

    data class Raw(val frequencyHz: Int, val pattern: IntArray) : IrFrameSpec() {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Raw) return false
            return frequencyHz == other.frequencyHz && pattern.contentEquals(other.pattern)
        }

        override fun hashCode(): Int = 31 * frequencyHz + pattern.contentHashCode()
    }
}

enum class AcMode(val label: String) {
    AUTO("Auto"),
    COOL("Cool"),
    DRY("Dry"),
    FAN("Fan")
}

enum class AcFanSpeed(val label: String) {
    AUTO("Auto"),
    LOW("Low"),
    MED("Med"),
    HIGH("High")
}

const val AC_TEMP_MIN = 16
const val AC_TEMP_MAX = 30
const val AC_TEMP_DEFAULT = 24

object IrProtocol {

    private const val FREQ_38_KHZ = 38_000
    private const val FREQ_40_KHZ = 40_000
    private const val FREQ_36_KHZ = 36_000
    private const val FREQ_37_KHZ = 37_000
    private const val FREQ_56_KHZ = 56_000

    fun encode(spec: IrFrameSpec, toggle: Boolean = false): IrSignal = when (spec) {
        is IrFrameSpec.Raw -> {
            require(spec.frequencyHz in 20_000..60_000) {
                "IR frequency ${spec.frequencyHz} Hz out of range (20000..60000)"
            }
            require(spec.pattern.isNotEmpty()) { "IR pattern must not be empty" }
            require(spec.pattern.all { it > 0 }) { "All IR durations must be > 0" }
            IrSignal(spec.frequencyHz, spec.pattern.copyOf())
        }
        is IrFrameSpec.Standard -> when (spec.encoding) {
            IrEncoding.NEC -> encodeNec(
                address = spec.address,
                command = spec.command,
                extended = false,
                repeats = spec.repeats
            )
            IrEncoding.NEC_EXT -> encodeNec(
                address = spec.address,
                command = spec.command,
                extended = true,
                repeats = spec.repeats
            )
            IrEncoding.NEC_EXT16 -> encodeNecExt16(
                address = spec.address,
                command = spec.command,
                repeats = spec.repeats
            )
            IrEncoding.NEC42 -> encodeNec42(
                address = spec.address,
                command = spec.command,
                extended = false,
                repeats = spec.repeats
            )
            IrEncoding.NEC42_EXT -> encodeNec42(
                address = spec.address,
                command = spec.command,
                extended = true,
                repeats = spec.repeats
            )
            IrEncoding.SAMSUNG32 -> encodeSamsung32(
                address = spec.address,
                command = spec.command,
                repeats = spec.repeats
            )
            IrEncoding.SONY_SIRC_12 -> encodeSonySirc(
                bits = 12,
                address = spec.address,
                command = spec.command,
                repeats = spec.repeats
            )
            IrEncoding.SONY_SIRC_15 -> encodeSonySirc(
                bits = 15,
                address = spec.address,
                command = spec.command,
                repeats = spec.repeats
            )
            IrEncoding.SONY_SIRC_20 -> encodeSonySirc(
                bits = 20,
                address = spec.address,
                command = spec.command,
                repeats = spec.repeats
            )
            IrEncoding.RC5 -> encodeRc5(
                address = spec.address,
                command = spec.command,
                toggle = toggle,
                repeats = spec.repeats
            )
            IrEncoding.RC5X -> encodeRc5x(
                address = spec.address,
                command = spec.command,
                toggle = toggle,
                repeats = spec.repeats
            )
            IrEncoding.RC6 -> encodeRc6(
                address = spec.address,
                command = spec.command,
                toggle = toggle,
                repeats = spec.repeats
            )
            IrEncoding.KASEIKYO -> encodeKaseikyo(
                address = spec.address,
                command = spec.command,
                repeats = spec.repeats
            )
            IrEncoding.PIONEER -> encodePioneer(
                address = spec.address,
                command = spec.command,
                repeats = spec.repeats
            )
            IrEncoding.RCA_56 -> encodeRca(
                address = spec.address,
                command = spec.command,
                frequencyHz = FREQ_56_KHZ,
                repeats = spec.repeats
            )
            IrEncoding.RCA_38 -> encodeRca(
                address = spec.address,
                command = spec.command,
                frequencyHz = FREQ_38_KHZ,
                repeats = spec.repeats
            )
        }
    }

    /**
     * Builds a deterministic 38 kHz NEC-style 48-bit (3x byte + inverse complement) stateful AC
     * IR frame. Any change in [profileId], [powerOn], clamped [tempC], [mode], or [fanSpeed]
     * produces a distinct, valid signal.
     */
    fun buildAcStateSignal(
        profileId: String,
        powerOn: Boolean,
        tempC: Int,
        mode: AcMode,
        fanSpeed: AcFanSpeed
    ): IrSignal {
        val clampedTemp = tempC.coerceIn(AC_TEMP_MIN, AC_TEMP_MAX)
        val (b0, b1, stateExtra) = when (profileId) {
            "ac_carrier" -> Triple(0xB1, 0xB1.inv() and 0xFF, 0)
            "ac_daikin" -> Triple(0xB2, 0xB2.inv() and 0xFF, 0)
            "ac_lg" -> Triple(0xB3, 0xB3.inv() and 0xFF, 0)
            "ac_samsung" -> Triple(0xB4, 0xB4.inv() and 0xFF, 0)
            "ac_midea" -> Triple(0xB5, 0xB5.inv() and 0xFF, 0)
            "ac_panasonic" -> Triple(0xB6, 0xB6.inv() and 0xFF, 0)
            "ac_tcl" -> Triple(0xB7, 0xB7.inv() and 0xFF, 0)
            else -> {
                var h = 0x811C9DC5.toInt()
                for (ch in profileId) {
                    h = h xor ch.code
                    h *= 0x01000193
                }
                val p0 = h and 0xFF
                var p1 = (h ushr 8) and 0xFF
                if ((p0 in 0xB1..0xB7) && p1 == (p0.inv() and 0xFF)) {
                    p1 = p1 xor 0x55
                }
                Triple(p0, p1, (h ushr 16) and 0x07)
            }
        }
        val stateByte = ((if (powerOn) 0x80 else 0x00) or
            ((mode.ordinal and 0x03) shl 5) or
            ((fanSpeed.ordinal and 0x03) shl 3) or
            stateExtra) and 0xFF
        val tempByte = ((clampedTemp - AC_TEMP_MIN) and 0x0F) or 0x40

        val bytes = intArrayOf(
            b0 and 0xFF,
            b1 and 0xFF,
            stateByte,
            stateByte.inv() and 0xFF,
            tempByte,
            tempByte.inv() and 0xFF
        )
        val frame = buildList {
            add(9000)
            add(4500)
            for (b in bytes) {
                appendLsbByte(b, mark = 562, zeroSpace = 562, oneSpace = 1687)
            }
            add(562)
        }
        return IrSignal(FREQ_38_KHZ, frame.toIntArray())
    }

    private fun encodeNec(address: Int, command: Int, extended: Boolean, repeats: Int): IrSignal {
        val b0 = address and 0xFF
        val b1 = if (extended) (address ushr 8) and 0xFF else address.inv() and 0xFF
        val b2 = command and 0xFF
        val b3 = command.inv() and 0xFF
        val frame = buildList {
            add(9000)
            add(4500)
            appendLsbByte(b0, mark = 562, zeroSpace = 562, oneSpace = 1687)
            appendLsbByte(b1, mark = 562, zeroSpace = 562, oneSpace = 1687)
            appendLsbByte(b2, mark = 562, zeroSpace = 562, oneSpace = 1687)
            appendLsbByte(b3, mark = 562, zeroSpace = 562, oneSpace = 1687)
            add(562) // stop mark (odd size -> ends with mark)
        }
        return IrSignal(FREQ_38_KHZ, repeatWithGap(frame, repeats, gapUs = 40_000, endsWithSpace = false))
    }

    private fun encodeNecExt16(address: Int, command: Int, repeats: Int): IrSignal {
        val b0 = address and 0xFF
        val b1 = (address ushr 8) and 0xFF
        val b2 = command and 0xFF
        val b3 = (command ushr 8) and 0xFF
        val frame = buildList {
            add(9000)
            add(4500)
            appendLsbByte(b0, mark = 562, zeroSpace = 562, oneSpace = 1687)
            appendLsbByte(b1, mark = 562, zeroSpace = 562, oneSpace = 1687)
            appendLsbByte(b2, mark = 562, zeroSpace = 562, oneSpace = 1687)
            appendLsbByte(b3, mark = 562, zeroSpace = 562, oneSpace = 1687)
            add(562) // stop mark
        }
        return IrSignal(FREQ_38_KHZ, repeatWithGap(frame, repeats, gapUs = 40_000, endsWithSpace = false))
    }

    private fun encodeNec42(address: Int, command: Int, extended: Boolean, repeats: Int): IrSignal {
        val frame = buildList {
            add(9000)
            add(4500)
            if (extended) {
                appendLsbValue(address and 0x3FFFFFF, count = 26, mark = 562, zeroSpace = 562, oneSpace = 1687)
                appendLsbValue(command and 0xFFFF, count = 16, mark = 562, zeroSpace = 562, oneSpace = 1687)
            } else {
                appendLsbValue(address and 0x1FFF, count = 13, mark = 562, zeroSpace = 562, oneSpace = 1687)
                appendLsbValue(address.inv() and 0x1FFF, count = 13, mark = 562, zeroSpace = 562, oneSpace = 1687)
                appendLsbByte(command and 0xFF, mark = 562, zeroSpace = 562, oneSpace = 1687)
                appendLsbByte(command.inv() and 0xFF, mark = 562, zeroSpace = 562, oneSpace = 1687)
            }
            add(562) // stop mark
        }
        return IrSignal(FREQ_38_KHZ, repeatWithGap(frame, repeats, gapUs = 40_000, endsWithSpace = false))
    }

    private fun encodeSamsung32(address: Int, command: Int, repeats: Int): IrSignal {
        val addrByte = address and 0xFF
        val cmdByte = command and 0xFF
        val cmdInv = command.inv() and 0xFF
        val frame = buildList {
            add(4500)
            add(4500)
            appendLsbByte(addrByte, mark = 560, zeroSpace = 560, oneSpace = 1690)
            appendLsbByte(addrByte, mark = 560, zeroSpace = 560, oneSpace = 1690)
            appendLsbByte(cmdByte, mark = 560, zeroSpace = 560, oneSpace = 1690)
            appendLsbByte(cmdInv, mark = 560, zeroSpace = 560, oneSpace = 1690)
            add(560) // stop mark (ends with mark)
        }
        return IrSignal(FREQ_38_KHZ, repeatWithGap(frame, repeats, gapUs = 40_000, endsWithSpace = false))
    }

    private fun encodeSonySirc(bits: Int, address: Int, command: Int, repeats: Int): IrSignal {
        val addrBits = bits - 7
        val frame = buildList {
            add(2400)
            add(600)
            appendLsbBits(command, count = 7, zeroMark = 600, oneMark = 1200, space = 600)
            appendLsbBits(address, count = addrBits, zeroMark = 600, oneMark = 1200, space = 600)
        }
        // Each bit ends with 600 us space, so frame ends with a space.
        val frameDurationUs = frame.sum()
        val gapUs = maxOf(10_000, 45_000 - frameDurationUs)
        return IrSignal(FREQ_40_KHZ, repeatWithGap(frame, repeats, gapUs = gapUs, endsWithSpace = true))
    }

    private fun encodeRc5(address: Int, command: Int, toggle: Boolean, repeats: Int): IrSignal {
        val half = 889
        val segments = mutableListOf<Pair<Boolean, Int>>()
        fun pushBit(bit: Int) {
            if (bit == 1) {
                segments.add(false to half) // space
                segments.add(true to half)  // mark
            } else {
                segments.add(true to half)  // mark
                segments.add(false to half) // space
            }
        }
        // 14 bits MSB-first: 2 start bits (1, 1), toggle, 5-bit address, 6-bit command
        pushBit(1)
        pushBit(1)
        pushBit(if (toggle) 1 else 0)
        for (i in 4 downTo 0) pushBit((address ushr i) and 1)
        for (i in 5 downTo 0) pushBit((command ushr i) and 1)

        val coalesced = coalesceSegments(segments)
        // Drop leading initial space so the pattern starts with the first mark.
        if (coalesced.isNotEmpty() && !coalesced.first().first) {
            coalesced.removeAt(0)
        }
        val endsWithSpace = !coalesced.last().first
        val frame = coalesced.map { it.second }
        val gapUs = maxOf(20_000, 114_000 - frame.sum())
        return IrSignal(FREQ_36_KHZ, repeatWithGap(frame, repeats, gapUs = gapUs, endsWithSpace = endsWithSpace))
    }

    private fun encodeRc5x(address: Int, command: Int, toggle: Boolean, repeats: Int): IrSignal {
        val half = 889
        val segments = mutableListOf<Pair<Boolean, Int>>()
        fun pushBit(bit: Int) {
            if (bit == 1) {
                segments.add(false to half) // space
                segments.add(true to half)  // mark
            } else {
                segments.add(true to half)  // mark
                segments.add(false to half) // space
            }
        }
        // 14 bits MSB-first: start bit (1), inverted S2 (bit 6 of 7-bit command), toggle, 5-bit address, 6-bit command
        val s2 = ((command ushr 6) and 1) xor 1
        pushBit(1)
        pushBit(s2)
        pushBit(if (toggle) 1 else 0)
        for (i in 4 downTo 0) pushBit((address ushr i) and 1)
        for (i in 5 downTo 0) pushBit((command ushr i) and 1)

        val coalesced = coalesceSegments(segments)
        if (coalesced.isNotEmpty() && !coalesced.first().first) {
            coalesced.removeAt(0)
        }
        val endsWithSpace = !coalesced.last().first
        val frame = coalesced.map { it.second }
        val gapUs = maxOf(20_000, 114_000 - frame.sum())
        return IrSignal(FREQ_36_KHZ, repeatWithGap(frame, repeats, gapUs = gapUs, endsWithSpace = endsWithSpace))
    }

    private fun encodeRc6(address: Int, command: Int, toggle: Boolean, repeats: Int): IrSignal {
        val half = 444
        val segments = mutableListOf<Pair<Boolean, Int>>()
        // Leader: 2666 mark, 889 space
        segments.add(true to 2666)
        segments.add(false to 889)

        fun pushBit(bit: Int, width: Int = half) {
            if (bit == 1) {
                segments.add(true to width)  // mark
                segments.add(false to width) // space
            } else {
                segments.add(false to width) // space
                segments.add(true to width)  // mark
            }
        }

        // Start bit (1), 3 mode bits (0, 0, 0), double-width trailer bit, 8-bit address, 8-bit command
        pushBit(1)
        pushBit(0)
        pushBit(0)
        pushBit(0)
        pushBit(if (toggle) 1 else 0, width = half * 2)
        for (i in 7 downTo 0) pushBit((address ushr i) and 1)
        for (i in 7 downTo 0) pushBit((command ushr i) and 1)

        val coalesced = coalesceSegments(segments)
        val endsWithSpace = !coalesced.last().first
        val frame = coalesced.map { it.second }
        val gapUs = maxOf(20_000, 108_000 - frame.sum())
        return IrSignal(FREQ_36_KHZ, repeatWithGap(frame, repeats, gapUs = gapUs, endsWithSpace = endsWithSpace))
    }

    private fun encodeKaseikyo(address: Int, command: Int, repeats: Int): IrSignal {
        val b0 = 0x02
        val b1 = 0x20
        val b2 = address and 0xFF
        val b3 = (address ushr 8) and 0xFF
        val b4 = command and 0xFF
        val b5 = (b2 xor b3 xor b4) and 0xFF
        val frame = buildList {
            add(3456)
            add(1728)
            for (b in intArrayOf(b0, b1, b2, b3, b4, b5)) {
                appendLsbByte(b, mark = 432, zeroSpace = 432, oneSpace = 1296)
            }
            add(432) // stop mark (ends with mark)
        }
        return IrSignal(FREQ_37_KHZ, repeatWithGap(frame, repeats, gapUs = 74_000, endsWithSpace = false))
    }

    private fun encodePioneer(address: Int, command: Int, repeats: Int): IrSignal {
        val b0 = address and 0xFF
        val b1 = address.inv() and 0xFF
        val b2 = command and 0xFF
        val b3 = command.inv() and 0xFF
        val frame = buildList {
            add(8500)
            add(4250)
            appendLsbByte(b0, mark = 530, zeroSpace = 530, oneSpace = 1600)
            appendLsbByte(b1, mark = 530, zeroSpace = 530, oneSpace = 1600)
            appendLsbByte(b2, mark = 530, zeroSpace = 530, oneSpace = 1600)
            appendLsbByte(b3, mark = 530, zeroSpace = 530, oneSpace = 1600)
            add(530) // stop mark
        }
        return IrSignal(FREQ_40_KHZ, repeatWithGap(frame, repeats, gapUs = 25_000, endsWithSpace = false))
    }

    internal fun encodeRca(
        address: Int,
        command: Int,
        frequencyHz: Int = FREQ_56_KHZ,
        repeats: Int = 1
    ): IrSignal {
        val addr4 = address and 0x0F
        val cmd8 = command and 0xFF
        val addrInv4 = address.inv() and 0x0F
        val cmdInv8 = command.inv() and 0xFF
        val frame = buildList(51) {
            add(4000)
            add(4000)
            appendMsbBits(addr4, count = 4, mark = 500, zeroSpace = 1000, oneSpace = 2000)
            appendMsbBits(cmd8, count = 8, mark = 500, zeroSpace = 1000, oneSpace = 2000)
            appendMsbBits(addrInv4, count = 4, mark = 500, zeroSpace = 1000, oneSpace = 2000)
            appendMsbBits(cmdInv8, count = 8, mark = 500, zeroSpace = 1000, oneSpace = 2000)
            add(500) // stop mark (51 timings total, ends with mark)
        }
        return IrSignal(frequencyHz, repeatWithGap(frame, repeats, gapUs = 8_000, endsWithSpace = false))
    }

    private fun MutableList<Int>.appendMsbBits(
        value: Int,
        count: Int,
        mark: Int,
        zeroSpace: Int,
        oneSpace: Int
    ) {
        for (bit in (count - 1) downTo 0) {
            add(mark)
            add(if (((value ushr bit) and 1) == 1) oneSpace else zeroSpace)
        }
    }

    private fun MutableList<Int>.appendLsbByte(value: Int, mark: Int, zeroSpace: Int, oneSpace: Int) {
        appendLsbValue(value, count = 8, mark = mark, zeroSpace = zeroSpace, oneSpace = oneSpace)
    }

    private fun MutableList<Int>.appendLsbValue(
        value: Int,
        count: Int,
        mark: Int,
        zeroSpace: Int,
        oneSpace: Int
    ) {
        for (bit in 0 until count) {
            add(mark)
            add(if (((value ushr bit) and 1) == 1) oneSpace else zeroSpace)
        }
    }

    private fun MutableList<Int>.appendLsbBits(
        value: Int,
        count: Int,
        zeroMark: Int,
        oneMark: Int,
        space: Int
    ) {
        for (bit in 0 until count) {
            add(if (((value ushr bit) and 1) == 1) oneMark else zeroMark)
            add(space)
        }
    }

    private fun coalesceSegments(raw: List<Pair<Boolean, Int>>): MutableList<Pair<Boolean, Int>> {
        val out = mutableListOf<Pair<Boolean, Int>>()
        for ((isMark, duration) in raw) {
            if (out.isNotEmpty() && out.last().first == isMark) {
                val prev = out.removeAt(out.lastIndex)
                out.add(isMark to (prev.second + duration))
            } else {
                out.add(isMark to duration)
            }
        }
        return out
    }

    /**
     * Repeats [frame] [repeats] times while preserving strict alternating `[mark, space, ...]`
     * polarity across frame boundaries.
     */
    private fun repeatWithGap(
        frame: List<Int>,
        repeats: Int,
        gapUs: Int,
        endsWithSpace: Boolean
    ): IntArray {
        if (repeats <= 1) return frame.toIntArray()
        val out = ArrayList<Int>(frame.size * repeats + repeats)
        for (i in 0 until repeats) {
            out.addAll(frame)
            if (i < repeats - 1) {
                if (endsWithSpace) {
                    out[out.lastIndex] = out[out.lastIndex] + gapUs
                } else {
                    out.add(gapUs)
                }
            }
        }
        return out.toIntArray()
    }
}
