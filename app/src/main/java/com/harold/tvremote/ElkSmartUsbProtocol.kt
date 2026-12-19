package com.harold.tvremote

import java.io.ByteArrayOutputStream
import java.util.PriorityQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ElkSmartDeviceType(val displayName: String) {
    D226("D226 / ET219i"),
    D552("D552")
}

data class ElkSmartDeviceInfo(
    val deviceType: ElkSmartDeviceType,
    val rawTypeId: Int? = null,
    val revisionLabel: String = deviceType.displayName
)

/**
 * Short-critical-section USB coordinator for ElkSmart/Ocrustar dongles with non-blocking
 * cancel-first semantics:
 * - Capture holds the lock only during open/claim/handshake/LEARN_START and teardown/LEARN_STOP,
 *   releasing it across the multi-second bulkTransfer(IN) read loop.
 * - cancelCapture() never acquires this lock.
 * - Transmit/testHandshake wait up to 300 ms if capture is active and return busy if still capturing.
 */
object ElkSmartUsbLock {
    const val BUSY_CAPTURING_MESSAGE =
        "USB IR dongle is busy capturing a signal. Cancel capture and try again."

    private val lock = ReentrantLock()
    private val captureFinished = lock.newCondition()

    @Volatile
    var capturing: Boolean = false
        private set

    fun tryAcquireForOperation(waitMs: Long = 300L): Boolean {
        val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs.coerceAtLeast(0L))
        val acquired = try {
            lock.tryLock(waitMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        }
        if (!acquired) return false

        try {
            while (capturing) {
                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs <= 0L) {
                    lock.unlock()
                    return false
                }
                captureFinished.awaitNanos(remainingNs)
            }
            return true
        } catch (_: InterruptedException) {
            lock.unlock()
            Thread.currentThread().interrupt()
            return false
        }
    }

    fun releaseOperation() {
        if (lock.isHeldByCurrentThread) {
            lock.unlock()
        }
    }

    fun beginCaptureSession(waitMs: Long = 500L): Boolean {
        val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs.coerceAtLeast(0L))
        val acquired = try {
            lock.tryLock(waitMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        }
        if (!acquired) return false

        try {
            while (capturing) {
                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs <= 0L) {
                    lock.unlock()
                    return false
                }
                captureFinished.awaitNanos(remainingNs)
            }
            capturing = true
            return true
        } catch (_: InterruptedException) {
            lock.unlock()
            Thread.currentThread().interrupt()
            return false
        }
    }

    fun unlockAfterCaptureSetup() {
        if (lock.isHeldByCurrentThread) {
            lock.unlock()
        }
    }

    fun lockForCaptureTeardown() {
        lock.lock()
    }

    fun endCaptureSessionAndUnlock() {
        try {
            capturing = false
            captureFinished.signalAll()
        } finally {
            if (lock.isHeldByCurrentThread) {
                lock.unlock()
            }
        }
    }
}

/**
 * Pure Kotlin encoder/decoder for ElkSmart / Ocrustar USB OTG IR blasters (VID 0x045C).
 * Implements the handshake & revision detection, bit-mangling, carrier frequency encoding,
 * 16us tick WAVZip dictionary compression, HufMZip Huffman compression, 0xFF -> 0xFE
 * collision escaping, 62+1 byte chunking, learned stream reassembly, and carrier detection.
 */
object ElkSmartUsbProtocol {
    const val ELKSMART_VID = 0x045C
    /** Known USB PIDs for ET219i / EKX4S / EKX5S-T dongles that require Stage 2 HufMZip (D226). */
    private val HUFFMAN_PIDS = setOf(0x02AA, 0x0195, 0x0184)
    const val CHUNK_DATA_SIZE = 62
    const val TICK_US = 16

    val HANDSHAKE_REQUEST: ByteArray = byteArrayOf(
        0xFC.toByte(), 0xFC.toByte(), 0xFC.toByte(), 0xFC.toByte()
    )

    val HANDSHAKE_ACK: ByteArray = byteArrayOf(
        0xFA.toByte(), 0xFA.toByte(), 0xFA.toByte(), 0xFA.toByte()
    )

    val LEARN_START: ByteArray = byteArrayOf(
        0xFE.toByte(), 0xFE.toByte(), 0xFE.toByte(), 0xFE.toByte()
    )

    val LEARN_STOP: ByteArray = byteArrayOf(
        0xFD.toByte(), 0xFD.toByte(), 0xFD.toByte(), 0xFD.toByte()
    )

    val SERIAL_QUERY: ByteArray = byteArrayOf(
        0xFB.toByte(), 0xFB.toByte(), 0xFB.toByte(), 0xFB.toByte()
    )

    private val PREAMBLE: ByteArray = byteArrayOf(
        0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()
    )

    private val DICT_SEPARATOR: ByteArray = byteArrayOf(
        0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()
    )

    private sealed class HufNode(val weight: Int) {
        class Leaf(val sym: Int, weight: Int) : HufNode(weight)
        class Internal(weight: Int, val left: HufNode, val right: HufNode) : HufNode(weight)
    }

    /** Accepts standard 0xFAx4 ACK (and 0xFCx4 echo seen on some revisions). */
    fun isHandshakeAck(response: ByteArray, length: Int = response.size): Boolean {
        val limit = length.coerceAtMost(response.size)
        if (limit < 4) return false
        val allFa = (0 until 4).all { (response[it].toInt() and 0xFF) == 0xFA }
        val allFc = (0 until 4).all { (response[it].toInt() and 0xFF) == 0xFC }
        return allFa || allFc
    }

    /**
     * Parses a handshake response from an ElkSmart dongle into [ElkSmartDeviceInfo]:
     * - `FC FC FC FC 02 AA` -> [ElkSmartDeviceType.D226] (`ET219i`, HufMZip + WAVZip)
     * - `FC FC FC FC 70 01` -> [ElkSmartDeviceType.D552] (WAVZip only)
     * - 4-byte `FAx4`/`FCx4` echo with `productId == 0x02AA` or unknown -> [defaultType] (`D226`)
     */
    fun parseHandshakeResponse(
        response: ByteArray,
        length: Int = response.size,
        productId: Int = 0,
        defaultType: ElkSmartDeviceType = ElkSmartDeviceType.D226
    ): ElkSmartDeviceInfo? {
        val limit = length.coerceAtMost(response.size)
        if (!isHandshakeAck(response, limit)) return null

        val allFc = (0 until 4).all { (response[it].toInt() and 0xFF) == 0xFC }
        if (limit >= 6 && allFc) {
            val typeHi = response[4].toInt() and 0xFF
            val typeLo = response[5].toInt() and 0xFF
            val rawTypeId = (typeHi shl 8) or typeLo
            return when {
                typeHi == 0x02 && typeLo == 0xAA -> ElkSmartDeviceInfo(
                    deviceType = ElkSmartDeviceType.D226,
                    rawTypeId = rawTypeId,
                    revisionLabel = "D226 / ET219i (0x02AA)"
                )
                typeHi == 0x70 && typeLo == 0x01 -> if (productId in HUFFMAN_PIDS) {
                    ElkSmartDeviceInfo(
                        deviceType = ElkSmartDeviceType.D226,
                        rawTypeId = rawTypeId,
                        revisionLabel = "D226 / ET219i (PID 0x%04X, rev 0x7001)".format(productId)
                    )
                } else {
                    ElkSmartDeviceInfo(
                        deviceType = ElkSmartDeviceType.D552,
                        rawTypeId = rawTypeId,
                        revisionLabel = "D552 (0x7001)"
                    )
                }
                else -> ElkSmartDeviceInfo(
                    deviceType = defaultType,
                    rawTypeId = rawTypeId,
                    revisionLabel = "${defaultType.displayName} (0x%04X)".format(rawTypeId)
                )
            }
        }

        if (productId in HUFFMAN_PIDS) {
            return ElkSmartDeviceInfo(
                deviceType = ElkSmartDeviceType.D226,
                rawTypeId = productId,
                revisionLabel = "D226 / ET219i (PID 0x%04X)".format(productId)
            )
        }
        return ElkSmartDeviceInfo(
            deviceType = defaultType,
            rawTypeId = null,
            revisionLabel = defaultType.displayName
        )
    }

    /** Reverses the 8 bits of [value] and bitwise-inverts the result. */
    fun mangle(value: Int): Byte {
        var b = value and 0xFF
        var rev = 0
        repeat(8) {
            rev = (rev shl 1) or (b and 1)
            b = b ushr 1
        }
        return ((rev.inv()) and 0xFF).toByte()
    }

    /**
     * Encodes carrier frequency in Hz as (frequency + 0x7FFFF) split across 3 mangled bytes
     * in mid-significance-first order: [bits 15:8], [bits 23:16], [bits 7:0].
     */
    fun encodeFrequency(frequencyHz: Int): ByteArray {
        val clamped = frequencyHz.coerceIn(15_000, 100_000)
        val encoded = clamped + 0x7FFFF
        val b1 = (encoded ushr 8) and 0xFF
        val b2 = (encoded ushr 16) and 0xFF
        val b3 = encoded and 0xFF
        return byteArrayOf(mangle(b1), mangle(b2), mangle(b3))
    }

    /** Encodes payload length as 2 big-endian mangled bytes (required by ElkSmart/Ocrustar firmware). */
    fun encodeLength(length: Int): ByteArray {
        val clamped = length.coerceIn(0, 0xFFFF)
        return byteArrayOf(
            mangle((clamped ushr 8) and 0xFF),
            mangle(clamped and 0xFF)
        )
    }

    /**
     * Encodes a microsecond duration as 16us ticks in LEB128, escaping any 0xFF byte to 0xFE
     * so it cannot collide with structural 0xFF delimiters.
     */
    fun encodeTick(microseconds: Int): ByteArray {
        val ticks = (microseconds.coerceAtLeast(TICK_US).toDouble() / TICK_US).roundToInt().coerceAtLeast(1)
        return encodeTickValue(ticks)
    }

    /**
     * Encodes an inline literal pulse/space duration in WAVZip body, clamping ticks to >= 2
     * (>= 32 us) so the leading byte can never emit 0x00 or 0x01 and collide with dictionary tokens.
     */
    fun encodeLiteralTick(microseconds: Int): ByteArray {
        val ticks = (microseconds.coerceAtLeast(TICK_US * 2).toDouble() / TICK_US).roundToInt().coerceAtLeast(2)
        return encodeTickValue(ticks)
    }

    private fun encodeTickValue(initialTicks: Int): ByteArray {
        var ticks = initialTicks
        val out = ByteArrayOutputStream()
        while (true) {
            var byteVal = ticks and 0x7F
            ticks = ticks ushr 7
            if (ticks != 0) {
                byteVal = byteVal or 0x80
            }
            if (byteVal == 0xFF) byteVal = 0xFE
            out.write(byteVal)
            if (ticks == 0) break
        }
        return out.toByteArray()
    }

    /**
     * WAVZip-style pulse pair compression: extracts the two most frequent (mark, space) pairs,
     * sorts them by total duration (shorter = 0x00, longer = 0x01), emits pair 0x01 then pair 0x00,
     * appends FF FF FF separator, then encodes the pulse stream using 0x00/0x01 references or
     * inline LEB128 ticks (>= 2 ticks so 0x00/0x01 collisions cannot occur).
     */
    fun compressPulses(pattern: IntArray): ByteArray {
        require(pattern.isNotEmpty()) { "IR pattern cannot be empty" }
        // Ensure even number of mark/space timings by adding a short trailing space if odd.
        val even = if (pattern.size % 2 == 0) pattern else pattern + intArrayOf(1000)

        data class PairTicks(val markUs: Int, val spaceUs: Int) {
            val total: Int get() = markUs + spaceUs
        }

        val pairs = ArrayList<PairTicks>(even.size / 2)
        val counts = LinkedHashMap<PairTicks, Int>()
        var i = 0
        while (i + 1 < even.size) {
            // Quantize to 16us ticks so near-identical timings share dictionary entries.
            val m = ((even[i].coerceAtLeast(TICK_US).toDouble() / TICK_US).roundToInt().coerceAtLeast(1)) * TICK_US
            val s = ((even[i + 1].coerceAtLeast(TICK_US).toDouble() / TICK_US).roundToInt().coerceAtLeast(1)) * TICK_US
            val p = PairTicks(m, s)
            pairs.add(p)
            counts[p] = (counts[p] ?: 0) + 1
            i += 2
        }

        val topTwo = counts.entries
            .sortedWith(compareByDescending<Map.Entry<PairTicks, Int>> { it.value }.thenBy { it.key.total })
            .take(2)
            .map { it.key }
            .sortedBy { it.total }

        val pair0 = topTwo.getOrNull(0) ?: pairs.first()
        val pair1 = topTwo.getOrNull(1) ?: pair0

        val out = ByteArrayOutputStream()
        // Header emits longer pair (0x01) first, then shorter pair (0x00), then FF FF FF.
        out.write(encodeTick(pair1.markUs))
        out.write(encodeTick(pair1.spaceUs))
        out.write(encodeTick(pair0.markUs))
        out.write(encodeTick(pair0.spaceUs))
        out.write(DICT_SEPARATOR)

        for (p in pairs) {
            when (p) {
                pair0 -> out.write(0x00)
                pair1 -> out.write(0x01)
                else -> {
                    out.write(encodeLiteralTick(p.markUs))
                    out.write(encodeLiteralTick(p.spaceUs))
                }
            }
        }
        return out.toByteArray()
    }

    /**
     * Stage 2 HufMZip compression used by D226 / ET219i (0x02AA) firmware over WAVZip output.
     * Layout:
     * - Bytes 0..1: uncompressedLength (u16 LE, 1..65535)
     * - Byte 2: symbolCount (uniqueSymbols and 0xFF; 0 means 256)
     * - Table: ascending sym (0..255) entries of (u8 sym + u16 LE weight)
     * - Tree: PriorityQueue(compareBy { it.weight }) min-heap built from ascending-sym leaves;
     *         single-symbol edge case assigns 1-bit codeword "0"
     * - Bitstream: MSB-first bit packing, LSB zero-padded on final partial byte
     */
    fun compressHuffman(wavZipBytes: ByteArray): ByteArray {
        require(wavZipBytes.isNotEmpty()) { "Huffman input cannot be empty" }
        require(wavZipBytes.size <= 0xFFFF) { "Huffman input exceeds 65535 bytes" }

        val freq = IntArray(256)
        for (b in wavZipBytes) {
            freq[b.toInt() and 0xFF]++
        }

        val pq = PriorityQueue<HufNode>(compareBy { it.weight })
        var uniqueCount = 0
        for (sym in 0..255) {
            val w = freq[sym]
            if (w > 0) {
                uniqueCount++
                pq.add(HufNode.Leaf(sym, w))
            }
        }

        val out = ByteArrayOutputStream()
        val len = wavZipBytes.size
        out.write(len and 0xFF)
        out.write((len ushr 8) and 0xFF)
        out.write(uniqueCount and 0xFF)

        for (sym in 0..255) {
            val w = freq[sym]
            if (w > 0) {
                out.write(sym)
                out.write(w and 0xFF)
                out.write((w ushr 8) and 0xFF)
            }
        }

        while (pq.size > 1) {
            val left = pq.poll()!!
            val right = pq.poll()!!
            pq.add(HufNode.Internal(left.weight + right.weight, left, right))
        }
        val root = pq.poll()!!

        val codes = arrayOfNulls<String>(256)
        if (root is HufNode.Leaf) {
            codes[root.sym] = "0"
        } else {
            fun assignCodes(node: HufNode, prefix: String) {
                when (node) {
                    is HufNode.Leaf -> codes[node.sym] = prefix
                    is HufNode.Internal -> {
                        assignCodes(node.left, prefix + "0")
                        assignCodes(node.right, prefix + "1")
                    }
                }
            }
            assignCodes(root, "")
        }

        var currentByte = 0
        var bitPos = 7
        for (b in wavZipBytes) {
            val code = codes[b.toInt() and 0xFF]!!
            for (idx in 0 until code.length) {
                if (code[idx] == '1') {
                    currentByte = currentByte or (1 shl bitPos)
                }
                bitPos--
                if (bitPos < 0) {
                    out.write(currentByte)
                    currentByte = 0
                    bitPos = 7
                }
            }
        }
        if (bitPos < 7) {
            out.write(currentByte)
        }
        return out.toByteArray()
    }

    /** Decompresses a [compressHuffman] HufMZip payload back into its exact original bytes. */
    fun decompressHuffman(bytes: ByteArray): ByteArray {
        require(bytes.size >= 3) { "HufMZip payload too short" }
        val uncompressedLength = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
        require(uncompressedLength > 0) { "Invalid HufMZip uncompressedLength: $uncompressedLength" }

        val rawSymCount = bytes[2].toInt() and 0xFF
        val symbolCount = if (rawSymCount == 0) 256 else rawSymCount
        val tableEnd = 3 + symbolCount * 3
        require(bytes.size >= tableEnd) { "Truncated HufMZip frequency table" }

        val pq = PriorityQueue<HufNode>(compareBy { it.weight })
        var pos = 3
        repeat(symbolCount) {
            val sym = bytes[pos].toInt() and 0xFF
            val weight = (bytes[pos + 1].toInt() and 0xFF) or ((bytes[pos + 2].toInt() and 0xFF) shl 8)
            require(weight > 0) { "Invalid zero Huffman weight for symbol $sym" }
            pq.add(HufNode.Leaf(sym, weight))
            pos += 3
        }

        while (pq.size > 1) {
            val left = pq.poll()!!
            val right = pq.poll()!!
            pq.add(HufNode.Internal(left.weight + right.weight, left, right))
        }
        val root = pq.poll()!!

        val result = ByteArray(uncompressedLength)
        var byteIdx = tableEnd
        var bitPos = 7

        fun nextBit(): Int {
            require(byteIdx < bytes.size) { "Truncated HufMZip bitstream" }
            val bit = (bytes[byteIdx].toInt() ushr bitPos) and 1
            bitPos--
            if (bitPos < 0) {
                bitPos = 7
                byteIdx++
            }
            return bit
        }

        if (root is HufNode.Leaf) {
            for (outIdx in 0 until uncompressedLength) {
                nextBit()
                result[outIdx] = root.sym.toByte()
            }
        } else {
            for (outIdx in 0 until uncompressedLength) {
                var node: HufNode = root
                while (node is HufNode.Internal) {
                    val bit = nextBit()
                    node = if (bit == 0) node.left else node.right
                }
                result[outIdx] = (node as HufNode.Leaf).sym.toByte()
            }
        }
        return result
    }

    /** Computes the mangled checksum byte for a 62-byte chunk. */
    fun checksum62(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size): Byte {
        var sum = 0
        for (i in offset until (offset + length)) {
            sum += chunk[i].toInt() and 0xFF
        }
        val raw = (sum and 0xF0) or ((sum ushr 8) and 0x0F)
        return mangle(raw)
    }

    /**
     * Backward-compatible overload emitting raw WAVZip ([ElkSmartDeviceType.D552]) frames.
     */
    fun buildTransmitFrames(frequencyHz: Int, pattern: IntArray): List<ByteArray> =
        buildTransmitFrames(frequencyHz, pattern, ElkSmartDeviceType.D552)

    /**
     * Builds the framed USB Bulk OUT packets for a single IR transmission for [deviceType]:
     * - [ElkSmartDeviceType.D226]: applies `HufMZip` on top of `WAVZip`.
     * - [ElkSmartDeviceType.D552]: emits `WAVZip` directly.
     * Full 62-byte chunks receive a trailing mangled checksum byte (63 bytes total);
     * a shorter final remainder is sent without a trailing checksum.
     */
    fun buildTransmitFrames(
        frequencyHz: Int,
        pattern: IntArray,
        deviceType: ElkSmartDeviceType
    ): List<ByteArray> {
        val wavZip = compressPulses(pattern)
        val payload = when (deviceType) {
            ElkSmartDeviceType.D226 -> compressHuffman(wavZip)
            ElkSmartDeviceType.D552 -> wavZip
        }
        val full = ByteArrayOutputStream()
        full.write(PREAMBLE)
        full.write(encodeFrequency(frequencyHz))
        full.write(encodeLength(payload.size))
        full.write(payload)
        val bytes = full.toByteArray()

        val frames = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < bytes.size) {
            val remaining = bytes.size - offset
            if (remaining >= CHUNK_DATA_SIZE) {
                val frame = ByteArray(CHUNK_DATA_SIZE + 1)
                System.arraycopy(bytes, offset, frame, 0, CHUNK_DATA_SIZE)
                frame[CHUNK_DATA_SIZE] = checksum62(bytes, offset, CHUNK_DATA_SIZE)
                frames.add(frame)
                offset += CHUNK_DATA_SIZE
            } else {
                frames.add(bytes.copyOfRange(offset, bytes.size))
                offset = bytes.size
            }
        }
        return frames
    }

    /**
     * Stateful stream assembler for ElkSmart learned IR captures.
     * Buffers incoming USB reads until the stream header (`FCx4`/`FAx4` echo and/or
     * `FE FE FE FE <len_hi> <len_lo>`) is resolved (even when split across reads), strips it
     * once at stream start only, and never strips `FAx4`/`FCx4`/`FEx4` from continuation bytes.
     */
    class LearnedPacketAssembler(
        private val maxTimings: Int = 512
    ) {
        var headerParsed: Boolean = false
            private set
        var expectedPayloadBytes: Int? = null
            private set
        var payloadBytesRead: Int = 0
            private set
        var carry: Int = 0
            private set

        private val buffer = ByteArrayOutputStream()
        private val _timings = mutableListOf<Int>()
        val timings: List<Int> get() = _timings

        val isComplete: Boolean
            get() = (expectedPayloadBytes != null && payloadBytesRead >= expectedPayloadBytes!!) ||
                _timings.size >= maxTimings

        fun feed(chunk: ByteArray, length: Int = chunk.size): Int {
            val len = length.coerceIn(0, chunk.size)
            if (len == 0 || isComplete) return 0

            buffer.write(chunk, 0, len)

            if (!headerParsed) {
                val data = buffer.toByteArray()
                var offset = 0
                while (!headerParsed && offset < data.size) {
                    val rem = data.size - offset
                    val isFcPrefix = isAllByte(data, offset, minOf(rem, 4), 0xFC)
                    val isFaPrefix = isAllByte(data, offset, minOf(rem, 4), 0xFA)
                    if (isFcPrefix || isFaPrefix) {
                        if (rem >= 4) {
                            offset += 4
                            continue
                        } else {
                            break
                        }
                    }

                    val isFePrefix = isAllByte(data, offset, minOf(rem, 4), 0xFE)
                    if (isFePrefix) {
                        if (rem >= 6) {
                            val lenHi = data[offset + 4].toInt() and 0xFF
                            val lenLo = data[offset + 5].toInt() and 0xFF
                            expectedPayloadBytes = (lenHi shl 8) or lenLo
                            offset += 6
                            headerParsed = true
                            break
                        } else {
                            break
                        }
                    }

                    headerParsed = true
                    expectedPayloadBytes = null
                    break
                }

                if (offset > 0) {
                    buffer.reset()
                    if (offset < data.size) {
                        buffer.write(data, offset, data.size - offset)
                    }
                }
            }

            if (!headerParsed) return 0

            val payloadData = buffer.toByteArray()
            buffer.reset()
            if (payloadData.isEmpty()) return 0

            val allowed = expectedPayloadBytes?.let { (it - payloadBytesRead).coerceAtLeast(0) }
                ?: payloadData.size
            val toDecode = minOf(payloadData.size, allowed)
            val before = _timings.size
            var idx = 0
            while (idx < toDecode && _timings.size < maxTimings) {
                val b = payloadData[idx++].toInt() and 0xFF
                payloadBytesRead++
                if (b == 0xFF) {
                    carry += 0xFF0
                    continue
                }
                val us = b * TICK_US + carry
                carry = 0
                if (us in 100..150_000) {
                    _timings.add(us)
                }
            }
            return _timings.size - before
        }

        private fun isAllByte(buf: ByteArray, offset: Int, count: Int, target: Int): Boolean {
            if (count <= 0) return false
            for (i in 0 until count) {
                if ((buf[offset + i].toInt() and 0xFF) != target) return false
            }
            return true
        }
    }

    /**
     * Decodes a chunk of raw 16us-tick learned bytes from an ElkSmart/Ocrustar dongle.
     * Each 0xFF byte adds 0xFF0 (4080 us) overflow to [carryIn]; any byte < 0xFF emits
     * `b * 16 + carry` microseconds and resets carry. Leading `FCx4`/`FAx4` and `FE FE FE FE [len]`
     * headers are stripped only at stream start (`carryIn == 0 && out.isEmpty()`).
     */
    fun decodeLearnedChunk(
        raw: ByteArray,
        length: Int = raw.size,
        carryIn: Int = 0,
        out: MutableList<Int>
    ): Int {
        val limit = length.coerceAtMost(raw.size)
        var i = 0
        if (carryIn == 0 && out.isEmpty()) {
            if (limit >= 4 && isHandshakeAck(raw, limit)) {
                i = 4
            }
            if (limit - i >= 6 && (0 until 4).all { (raw[i + it].toInt() and 0xFF) == 0xFE }) {
                i += 6
            } else if (limit - i == 4 && (0 until 4).all { (raw[i + it].toInt() and 0xFF) == 0xFE }) {
                i += 4
            }
        }
        var carry = carryIn
        while (i < limit) {
            val b = raw[i++].toInt() and 0xFF
            if (b == 0xFF) {
                carry += 0xFF0
                continue
            }
            val us = b * TICK_US + carry
            carry = 0
            if (us in 100..150_000) {
                out.add(us)
            }
        }
        return carry
    }

    /** Convenience wrapper for single-chunk learned pulse decoding. */
    fun parseLearnedPulses(raw: ByteArray, length: Int = raw.size): IntArray {
        val out = mutableListOf<Int>()
        decodeLearnedChunk(raw, length, 0, out)
        return out.toIntArray()
    }

    /**
     * Estimates carrier frequency (Hz) from hardware metadata [headerFrequencyHz] if valid,
     * otherwise from the captured timing distribution:
     * - RCA (`56_000 Hz`): 3600..4300/3600..4300 leader + >= 8 data spaces (>=70% in 800..1250 or 1750..2300) + median data mark 380..650
     * - Sony SIRC (`40_000 Hz`): 2100..2700/450..740 leader + ~600 space + ~600/1200 marks
     * - Kaseikyo (`37_000 Hz`): 3100..3800/1500..1950 leader + data marks 350..520
     * - RC6 (`36_000 Hz`): 2350..2950/750..1050 leader
     * - RC5 (`36_000 Hz`): bi-phase 889/1778 pulses without NEC/Samsung/RCA/Sony/Kaseikyo leader
     * - NEC / Samsung32 / Default (`38_000 Hz`)
     */
    fun detectCarrierFrequencyHz(pattern: IntArray, headerFrequencyHz: Int? = null): Int {
        if (headerFrequencyHz != null && headerFrequencyHz in 20_000..60_000) {
            return headerFrequencyHz
        }
        if (pattern.size < 4) return 38_000

        val leadMark = pattern[0]
        val leadSpace = pattern[1]

        // Collect first-frame pulses before any inter-frame repeat gap (> 5000 us).
        val firstFramePulses = mutableListOf<Int>()
        val dataMarks = mutableListOf<Int>()
        val dataSpaces = mutableListOf<Int>()
        firstFramePulses.add(leadMark)
        firstFramePulses.add(leadSpace)
        var idx = 2
        while (idx < pattern.size) {
            val dur = pattern[idx]
            if (idx % 2 == 1 && dur > 5_000) {
                break
            }
            firstFramePulses.add(dur)
            if (idx % 2 == 0) {
                dataMarks.add(dur)
            } else {
                dataSpaces.add(dur)
            }
            idx++
        }

        // Explicit NEC (9000/4500 or 9000/2250) and Samsung32 (4500/4500) guards -> 38 kHz.
        if (leadMark in 8_200..9_800 && (leadSpace in 4_000..4_900 || leadSpace in 1_900..2_600)) {
            return 38_000
        }
        if (leadMark in 4_350..4_750 && leadSpace in 4_350..4_750) {
            return 38_000
        }

        // RCA 56 kHz: 3600..4300 leader (< 4350 so Samsung32 is excluded), >= 8 data spaces
        // with >= 70% in 800..1250 or 1750..2300 and median data mark in 380..650.
        if (leadMark in 3_600..4_300 && leadSpace in 3_600..4_300 && dataSpaces.size >= 8 && dataMarks.isNotEmpty()) {
            val rcaSpaceMatches = dataSpaces.count { it in 800..1_250 || it in 1_750..2_300 }
            val sortedMarks = dataMarks.sorted()
            val medianMark = sortedMarks[sortedMarks.size / 2]
            if (rcaSpaceMatches * 10 >= dataSpaces.size * 7 && medianMark in 380..650) {
                return 56_000
            }
        }

        // Sony SIRC 40 kHz: 2100..2700 mark + 450..740 space, data spaces ~600, marks ~600/1200.
        if (leadMark in 2_100..2_700 && leadSpace in 450..740 && dataMarks.size >= 4 && dataSpaces.size >= 4) {
            val spaceMatches = dataSpaces.count { it in 400..800 }
            val markMatches = dataMarks.count { it in 400..800 || it in 950..1_450 }
            if (spaceMatches * 10 >= dataSpaces.size * 7 && markMatches * 10 >= dataMarks.size * 7) {
                return 40_000
            }
        }

        // Kaseikyo 37 kHz: 3100..3800 mark + 1500..1950 space, data marks 350..520.
        if (leadMark in 3_100..3_800 && leadSpace in 1_500..1_950 && dataMarks.isNotEmpty()) {
            val sortedMarks = dataMarks.sorted()
            val medianMark = sortedMarks[sortedMarks.size / 2]
            if (medianMark in 350..520) {
                return 37_000
            }
        }

        // RC6 36 kHz: 2350..2950 mark + 750..1050 space.
        if (leadMark in 2_350..2_950 && leadSpace in 750..1_050) {
            return 36_000
        }

        // RC5 36 kHz: leaderless bi-phase quantized near 889 / 1778 us.
        if (leadMark < 2_100 && firstFramePulses.size >= 8) {
            val rc5Matches = firstFramePulses.count { p ->
                abs(p - 889) <= 160 || abs(p - 1_778) <= 180
            }
            if (rc5Matches * 10 >= firstFramePulses.size * 8) {
                return 36_000
            }
        }

        return 38_000
    }
}
