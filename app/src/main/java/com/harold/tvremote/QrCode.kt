package com.harold.tvremote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Minimal, zero-dependency ISO/IEC 18004 QR Code encoder (Byte mode, EC Level L,
 * Versions 2 and 3 — up to 53 UTF-8 bytes, ideal for LAN URLs like http://192.168.1.42:8080).
 */
object QrCode {
    data class Matrix(val size: Int, val modules: BooleanArray) {
        operator fun get(row: Int, col: Int): Boolean = modules[row * size + col]
    }

    private const val FORMAT_EC_L = 0b01
    private const val MASK_ID = 0

    internal fun computeFormatBits(ecLevelBits: Int = FORMAT_EC_L, maskId: Int = MASK_ID): Int {
        val data = (ecLevelBits shl 3) or maskId
        var rem = data shl 10
        val poly = 0x537
        for (i in 14 downTo 10) {
            if (((rem ushr i) and 1) != 0) {
                rem = rem xor (poly shl (i - 10))
            }
        }
        return ((data shl 10) or rem) xor 0x5412
    }

    fun encodeMatrix(text: String, maxVersion: Int = 10): Matrix? {
        if (text.isBlank()) return null
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > 2048) return null
        val clampedMaxVersion = maxVersion.coerceIn(1, 40)
        val maxDim = 17 + 4 * clampedMaxVersion
        return try {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L,
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.MARGIN to 0
            )
            val bitMatrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
            val w = bitMatrix.width
            val h = bitMatrix.height
            if (w <= 0 || w != h || w > maxDim) return null
            val modules = BooleanArray(w * w)
            for (r in 0 until w) {
                for (c in 0 until w) {
                    modules[r * w + c] = bitMatrix.get(c, r)
                }
            }
            Matrix(w, modules)
        } catch (_: Exception) {
            null
        }
    }

    fun encode(text: String): Matrix? {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val version = when {
            bytes.size <= 32 -> 2
            bytes.size <= 53 -> 3
            else -> return null
        }
        val size = 17 + 4 * version // 25 for V2, 29 for V3
        val dataCodewords = if (version == 2) 34 else 55
        val ecCodewords = if (version == 2) 10 else 15
        val alignCenter = if (version == 2) 18 else 22

        val data = encodeBytePayload(bytes, dataCodewords)
        val ec = reedSolomon(data, ecCodewords)
        val allCodewords = ByteArray(data.size + ec.size)
        System.arraycopy(data, 0, allCodewords, 0, data.size)
        System.arraycopy(ec, 0, allCodewords, data.size, ec.size)

        val modules = BooleanArray(size * size)
        val reserved = BooleanArray(size * size)

        fun setMod(r: Int, c: Int, dark: Boolean) {
            if (r in 0 until size && c in 0 until size) {
                modules[r * size + c] = dark
                reserved[r * size + c] = true
            }
        }

        // 1. Finder patterns + separators
        fun drawFinder(top: Int, left: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val r = top + dr
                    val c = left + dc
                    if (r !in 0 until size || c !in 0 until size) continue
                    val dark = dr in 0..6 && dc in 0..6 && (
                        dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4)
                        )
                    setMod(r, c, dark)
                }
            }
        }
        drawFinder(0, 0)
        drawFinder(0, size - 7)
        drawFinder(size - 7, 0)

        // 2. Alignment pattern
        for (dr in -2..2) {
            for (dc in -2..2) {
                val dark = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc)) != 1
                setMod(alignCenter + dr, alignCenter + dc, dark)
            }
        }

        // 3. Timing patterns
        for (i in 8 until size - 8) {
            val dark = (i % 2) == 0
            setMod(6, i, dark)
            setMod(i, 6, dark)
        }

        // 4. Dark module
        setMod(size - 8, 8, true)

        // 5. Reserve format info areas before placing data
        for (i in 0..8) {
            if (i != 6) {
                reserved[8 * size + i] = true
                reserved[i * size + 8] = true
            }
        }
        for (i in 0..7) {
            reserved[8 * size + (size - 1 - i)] = true
            reserved[(size - 1 - i) * size + 8] = true
        }

        // 6. Place data + EC bits in 2-column upward/downward zigzag, applying Mask 0 ((r + c) % 2 == 0)
        var bitIndex = 0
        val totalBits = allCodewords.size * 8
        var upward = true
        var col = size - 1
        while (col > 0) {
            if (col == 6) col-- // Skip vertical timing column
            for (step in 0 until size) {
                val row = if (upward) size - 1 - step else step
                for (dc in 0..1) {
                    val c = col - dc
                    val idx = row * size + c
                    if (!reserved[idx]) {
                        val bit = if (bitIndex < totalBits) {
                            ((allCodewords[bitIndex ushr 3].toInt() ushr (7 - (bitIndex and 7))) and 1) != 0
                        } else {
                            false
                        }
                        bitIndex++
                        val masked = if ((row + c) % 2 == 0) !bit else bit
                        modules[idx] = masked
                    }
                }
            }
            upward = !upward
            col -= 2
        }

        // 7. Write 15-bit format info (EC Level L, Mask 0)
        val fmt = computeFormatBits(FORMAT_EC_L, MASK_ID)
        fun fmtBit(pos: Int): Boolean = ((fmt ushr pos) and 1) != 0

        val topLeftCoords = arrayOf(
            8 to 0, 8 to 1, 8 to 2, 8 to 3, 8 to 4, 8 to 5, 8 to 7, 8 to 8,
            7 to 8, 5 to 8, 4 to 8, 3 to 8, 2 to 8, 1 to 8, 0 to 8
        )
        for (i in 0 until 15) {
            val (r, c) = topLeftCoords[i]
            modules[r * size + c] = fmtBit(14 - i)
        }
        for (i in 0 until 7) {
            modules[(size - 1 - i) * size + 8] = fmtBit(14 - i)
        }
        for (i in 0 until 8) {
            modules[8 * size + (size - 8 + i)] = fmtBit(7 - i)
        }

        return Matrix(size, modules)
    }

    private fun encodeBytePayload(bytes: ByteArray, capacityBytes: Int): ByteArray {
        val bits = ArrayList<Int>(capacityBytes * 8)
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits.add((value ushr i) and 1)
            }
        }
        appendBits(0b0100, 4) // Byte mode
        appendBits(bytes.size, 8)
        for (b in bytes) appendBits(b.toInt() and 0xFF, 8)
        // Terminator (up to 4 zero bits)
        val capBits = capacityBytes * 8
        val term = minOf(4, capBits - bits.size)
        repeat(term) { bits.add(0) }
        // Byte alignment
        while (bits.size % 8 != 0) bits.add(0)
        // Convert to bytes and pad with 0xEC, 0x11
        val out = ByteArray(capacityBytes)
        var bytePos = 0
        var i = 0
        while (i < bits.size && bytePos < capacityBytes) {
            var v = 0
            for (b in 0..7) v = (v shl 1) or bits[i + b]
            out[bytePos++] = v.toByte()
            i += 8
        }
        var padToggle = true
        while (bytePos < capacityBytes) {
            out[bytePos++] = (if (padToggle) 0xEC else 0x11).toByte()
            padToggle = !padToggle
        }
        return out
    }

    private fun gfMul(a: Int, b: Int): Int {
        var x = a
        var y = b
        var r = 0
        while (y > 0) {
            if ((y and 1) != 0) r = r xor x
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
            y = y ushr 1
        }
        return r
    }

    private fun reedSolomon(data: ByteArray, ecCount: Int): ByteArray {
        // Generator polynomial (degree ecCount)
        var gen = IntArray(1) { 1 }
        var root = 1
        repeat(ecCount) {
            val next = IntArray(gen.size + 1)
            for (i in gen.indices) {
                next[i] = next[i] xor gen[i]
                next[i + 1] = next[i + 1] xor gfMul(gen[i], root)
            }
            gen = next
            root = gfMul(root, 2)
        }
        val rem = IntArray(ecCount)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            for (i in 0 until ecCount - 1) rem[i] = rem[i + 1]
            rem[ecCount - 1] = 0
            for (i in 0 until ecCount) {
                rem[i] = rem[i] xor gfMul(gen[i + 1], factor)
            }
        }
        return ByteArray(ecCount) { rem[it].toByte() }
    }
}

@Composable
fun QrCodeBox(content: String, modifier: Modifier = Modifier) {
    val matrix = remember(content) { QrCode.encodeMatrix(content) }
    if (matrix == null) {
        val shape = RoundedCornerShape(14.dp)
        Box(
            modifier = modifier
                .background(GlassSurface, shape)
                .border(1.dp, GlassBorder, shape)
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "QR unavailable for this payload",
                color = TextDim,
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
        }
        return
    }
    Canvas(
        modifier = modifier
            .background(Color.White, RoundedCornerShape(14.dp))
            .padding(10.dp)
    ) {
        val quiet = 2
        val total = matrix.size + quiet * 2
        val cell = minOf(size.width, size.height) / total
        val offsetX = (size.width - cell * total) / 2f
        val offsetY = (size.height - cell * total) / 2f
        for (r in 0 until matrix.size) {
            for (c in 0 until matrix.size) {
                if (matrix[r, c]) {
                    drawRect(
                        color = Color(0xFF0F172A),
                        topLeft = Offset(offsetX + (c + quiet) * cell, offsetY + (r + quiet) * cell),
                        size = Size(cell + 0.5f, cell + 0.5f)
                    )
                }
            }
        }
    }
}
