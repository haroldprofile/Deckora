package com.harold.tvremote

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt

enum class WebcamLensRole(val label: String) {
    MAIN("Main"),
    ULTRA_WIDE("Ultra-Wide"),
    TELEPHOTO("Telephoto"),
    FRONT("Front"),
    OTHER("Camera")
}

enum class WebcamRotationMode(
    val wireValue: String,
    val label: String,
    val manualDegrees: Int?
) {
    AUTO("auto", "Auto", null),
    DEG_0("0", "0°", 0),
    DEG_90("90", "90°", 90),
    DEG_180("180", "180°", 180),
    DEG_270("270", "270°", 270);

    fun nextCycle(): WebcamRotationMode = when (this) {
        AUTO -> DEG_0
        DEG_0 -> DEG_90
        DEG_90 -> DEG_180
        DEG_180 -> DEG_270
        DEG_270 -> AUTO
    }

    fun rotateStep90(): WebcamRotationMode = when (this) {
        AUTO -> DEG_90
        DEG_0 -> DEG_90
        DEG_90 -> DEG_180
        DEG_180 -> DEG_270
        DEG_270 -> DEG_0
    }

    companion object {
        fun fromWire(raw: String?): WebcamRotationMode? {
            val clean = raw?.trim()?.lowercase()?.removeSuffix("°") ?: return null
            return when (clean) {
                "auto" -> AUTO
                "0" -> DEG_0
                "90" -> DEG_90
                "180" -> DEG_180
                "270" -> DEG_270
                else -> null
            }
        }
    }
}

data class WebcamResolution(
    val width: Int,
    val height: Int,
    val label: String
)

data class RawCameraDescriptor(
    val cameraId: String,
    val lensFacing: Int,
    val focalLengthsMm: FloatArray,
    val sensorWidthMm: Float,
    val sensorHeightMm: Float,
    val sensorOrientationDeg: Int,
    val hasFlash: Boolean,
    val supportedSizes: List<Pair<Int, Int>>,
    val physicalCameraId: String? = null,
    val logicalCameraId: String? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RawCameraDescriptor) return false
        return cameraId == other.cameraId &&
            lensFacing == other.lensFacing &&
            focalLengthsMm.contentEquals(other.focalLengthsMm) &&
            sensorWidthMm == other.sensorWidthMm &&
            sensorHeightMm == other.sensorHeightMm &&
            sensorOrientationDeg == other.sensorOrientationDeg &&
            hasFlash == other.hasFlash &&
            supportedSizes == other.supportedSizes &&
            physicalCameraId == other.physicalCameraId &&
            logicalCameraId == other.logicalCameraId
    }

    override fun hashCode(): Int {
        var result = cameraId.hashCode()
        result = 31 * result + lensFacing
        result = 31 * result + focalLengthsMm.contentHashCode()
        result = 31 * result + sensorWidthMm.hashCode()
        result = 31 * result + sensorHeightMm.hashCode()
        result = 31 * result + sensorOrientationDeg
        result = 31 * result + hasFlash.hashCode()
        result = 31 * result + supportedSizes.hashCode()
        result = 31 * result + (physicalCameraId?.hashCode() ?: 0)
        result = 31 * result + (logicalCameraId?.hashCode() ?: 0)
        return result
    }
}

data class WebcamCameraInfo(
    val cameraId: String,
    val label: String,
    val role: WebcamLensRole,
    val isFront: Boolean,
    val focalLengthMm: Float,
    val sensorOrientationDeg: Int,
    val hasFlash: Boolean,
    val supportedResolutions: List<WebcamResolution>,
    val physicalCameraId: String? = null,
    val logicalCameraId: String? = null
)

object WebcamCatalog {
    const val LENS_FACING_FRONT = 0
    const val LENS_FACING_BACK = 1
    const val LENS_FACING_EXTERNAL = 2

    const val MAX_WIDTH = 3840
    const val MAX_HEIGHT = 2160
    const val MAX_PIXELS = 8_300_000L

    private const val FULL_FRAME_DIAGONAL_MM = 43.27f
    private const val STANDARD_MAIN_EQUIV_MM = 26.0f

    private data class ResolutionTier(
        val label: String,
        val exactTargets: List<Pair<Int, Int>>,
        val minHeight: Int,
        val maxHeight: Int,
        val minWidth: Int,
        val targetAspect: Double
    )

    private val STANDARD_TIERS = listOf(
        ResolutionTier("480p", listOf(640 to 480, 854 to 480), 440, 540, 640, 4.0 / 3.0),
        ResolutionTier("720p", listOf(1280 to 720), 680, 800, 960, 16.0 / 9.0),
        ResolutionTier("1080p", listOf(1920 to 1080), 1000, 1200, 1400, 16.0 / 9.0),
        ResolutionTier("4K", listOf(3840 to 2160), 2000, 2160, 3200, 16.0 / 9.0)
    )

    val DEFAULT_FALLBACK_RESOLUTIONS = listOf(
        WebcamResolution(640, 480, "480p"),
        WebcamResolution(1280, 720, "720p")
    )

    fun equivalentFocalLength35mm(
        focalLengthMm: Float,
        sensorWidthMm: Float,
        sensorHeightMm: Float
    ): Float {
        if (focalLengthMm <= 0f) return 0f
        if (sensorWidthMm > 0f && sensorHeightMm > 0f) {
            val diag = hypot(sensorWidthMm.toDouble(), sensorHeightMm.toDouble()).toFloat()
            if (diag > 0f) return focalLengthMm * FULL_FRAME_DIAGONAL_MM / diag
        }
        return focalLengthMm
    }

    fun equivalentFocalLength35mm(descriptor: RawCameraDescriptor): Float {
        val rawFocal = descriptor.focalLengthsMm.firstOrNull { it > 0f } ?: 0f
        return equivalentFocalLength35mm(rawFocal, descriptor.sensorWidthMm, descriptor.sensorHeightMm)
    }

    fun selectSupportedResolutions(hardwareSizes: List<Pair<Int, Int>>): List<WebcamResolution> {
        if (hardwareSizes.isEmpty()) return DEFAULT_FALLBACK_RESOLUTIONS

        val validLandscape = hardwareSizes
            .asSequence()
            .filter { (w, h) ->
                w > 0 && h > 0 &&
                    w % 2 == 0 && h % 2 == 0 &&
                    w >= h &&
                    w <= MAX_WIDTH && h <= MAX_HEIGHT &&
                    w.toLong() * h.toLong() <= MAX_PIXELS
            }
            .distinct()
            .toList()

        if (validLandscape.isEmpty()) return DEFAULT_FALLBACK_RESOLUTIONS

        val picked = linkedMapOf<Pair<Int, Int>, WebcamResolution>()
        for (tier in STANDARD_TIERS) {
            val exact = tier.exactTargets.firstOrNull { it in validLandscape }
            val chosen = exact ?: validLandscape
                .filter { (w, h) ->
                    val aspect = w.toDouble() / h.toDouble()
                    h in tier.minHeight..tier.maxHeight &&
                        w >= tier.minWidth &&
                        aspect in 1.25..1.90
                }
                .minByOrNull { (w, h) ->
                    val aspect = w.toDouble() / h.toDouble()
                    val refW = tier.exactTargets.first().first
                    val refH = tier.exactTargets.first().second
                    abs(aspect - tier.targetAspect) * 1000.0 + abs(w - refW) + abs(h - refH)
                }
            if (chosen != null && !picked.containsKey(chosen)) {
                picked[chosen] = WebcamResolution(chosen.first, chosen.second, tier.label)
            }
        }

        if (picked.isEmpty()) {
            val sorted = validLandscape
                .filter { (w, h) -> w >= 320 && h >= 240 }
                .sortedWith(compareBy<Pair<Int, Int>> { it.first.toLong() * it.second }.thenBy { it.first })
            if (sorted.isEmpty()) return DEFAULT_FALLBACK_RESOLUTIONS
            val low = sorted.firstOrNull { it.first >= 640 && it.second >= 480 } ?: sorted.first()
            val high = sorted.last()
            picked[low] = WebcamResolution(low.first, low.second, labelForSize(low.first, low.second))
            if (high != low) {
                picked[high] = WebcamResolution(high.first, high.second, labelForSize(high.first, high.second))
            }
        }

        return picked.values.sortedWith(
            compareBy<WebcamResolution> { it.width.toLong() * it.height.toLong() }.thenBy { it.width }
        )
    }

    fun labelForSize(width: Int, height: Int): String = when {
        width >= 3840 && height >= 2160 -> "4K"
        height in 1000..1200 && width >= 1400 -> "1080p"
        height in 680..800 && width >= 960 -> "720p"
        height in 440..540 && width >= 640 -> "480p"
        else -> "${width}x${height}"
    }

    fun renegotiateResolution(
        desiredWidth: Int,
        desiredHeight: Int,
        supported: List<WebcamResolution>
    ): WebcamResolution {
        val list = if (supported.isNotEmpty()) supported else DEFAULT_FALLBACK_RESOLUTIONS
        list.firstOrNull { it.width == desiredWidth && it.height == desiredHeight }?.let { return it }
        val desiredPixels = desiredWidth.toLong() * desiredHeight.toLong()
        if (desiredPixels > 0L) {
            val underOrEqual = list.filter { it.width.toLong() * it.height.toLong() <= desiredPixels }
            if (underOrEqual.isNotEmpty()) {
                return underOrEqual.maxByOrNull { it.width.toLong() * it.height.toLong() }!!
            }
        }
        return list.firstOrNull { it.label == "720p" } ?: list.last()
    }

    fun classifyLenses(descriptors: List<RawCameraDescriptor>): List<WebcamCameraInfo> {
        if (descriptors.isEmpty()) return emptyList()

        data class Analyzed(
            val desc: RawCameraDescriptor,
            val rawFocal: Float,
            val equivMm: Float,
            val resolutions: List<WebcamResolution>
        )

        val analyzed = descriptors
            .distinctBy { it.cameraId }
            .map { d ->
                val rawFocal = d.focalLengthsMm.firstOrNull { it > 0f } ?: 0f
                val equiv = equivalentFocalLength35mm(rawFocal, d.sensorWidthMm, d.sensorHeightMm)
                Analyzed(d, rawFocal, equiv, selectSupportedResolutions(d.supportedSizes))
            }

        val backAll = analyzed.filter { it.desc.lensFacing == LENS_FACING_BACK }
        val frontAll = analyzed.filter { it.desc.lensFacing == LENS_FACING_FRONT }
        val otherAll = analyzed.filter {
            it.desc.lensFacing != LENS_FACING_BACK && it.desc.lensFacing != LENS_FACING_FRONT
        }

        val referencedLogicalIds = analyzed.mapNotNull { it.desc.logicalCameraId }.toSet()

        // Determine main back lens 35mm-equivalent focal length
        val backWithEquiv = backAll.filter { it.equivMm > 0f }
        val mainBackCandidate = backWithEquiv.firstOrNull {
            it.desc.physicalCameraId == null &&
                it.desc.cameraId in referencedLogicalIds &&
                it.equivMm in 18f..40f
        } ?: backWithEquiv.minWithOrNull(
            compareBy<Analyzed> { abs(ln((it.equivMm / STANDARD_MAIN_EQUIV_MM).toDouble())) }
                .thenBy { if (it.desc.physicalCameraId == null) 0 else 1 }
        )
        val mainEquiv = mainBackCandidate?.equivMm ?: 0f

        val classifiedBack = backAll.map { item ->
            val role = when {
                mainEquiv <= 0f || item.equivMm <= 0f -> WebcamLensRole.MAIN
                item.equivMm < 0.80f * mainEquiv -> WebcamLensRole.ULTRA_WIDE
                item.equivMm > 1.40f * mainEquiv -> WebcamLensRole.TELEPHOTO
                else -> WebcamLensRole.MAIN
            }
            item to role
        }

        val logicalMainBack = classifiedBack.firstOrNull { (item, role) ->
            role == WebcamLensRole.MAIN && item.desc.physicalCameraId == null
        }?.first

        // Deduplicate physical MAIN children when logical MAIN represents the same lens
        val dedupedBack = classifiedBack.filter { (item, role) ->
            if (role == WebcamLensRole.MAIN &&
                item.desc.physicalCameraId != null &&
                logicalMainBack != null
            ) {
                val isChildOfLogicalMain = item.desc.logicalCameraId == logicalMainBack.desc.cameraId
                val similarFocal = mainEquiv <= 0f || item.equivMm <= 0f ||
                    abs(item.equivMm - logicalMainBack.equivMm) <= 0.15f * logicalMainBack.equivMm
                !(isChildOfLogicalMain || similarFocal)
            } else {
                true
            }
        }

        // Also avoid duplicate logical+physical front lens entries
        val logicalFront = frontAll.firstOrNull { it.desc.physicalCameraId == null }
        val dedupedFront = frontAll.filter { item ->
            if (item.desc.physicalCameraId != null && logicalFront != null) {
                val isChild = item.desc.logicalCameraId == logicalFront.desc.cameraId
                val similarFocal = item.equivMm <= 0f || logicalFront.equivMm <= 0f ||
                    abs(item.equivMm - logicalFront.equivMm) <= 0.15f * logicalFront.equivMm
                !(isChild || similarFocal)
            } else {
                true
            }
        }

        val result = mutableListOf<WebcamCameraInfo>()
        val roleCounts = mutableMapOf<WebcamLensRole, Int>()

        fun nextLabel(role: WebcamLensRole): String {
            val count = (roleCounts[role] ?: 0) + 1
            roleCounts[role] = count
            return if (count == 1) role.label else "${role.label} $count"
        }

        val orderedBack = dedupedBack.sortedBy { (_, role) ->
            when (role) {
                WebcamLensRole.MAIN -> 0
                WebcamLensRole.ULTRA_WIDE -> 1
                WebcamLensRole.TELEPHOTO -> 2
                else -> 3
            }
        }

        for ((item, role) in orderedBack) {
            result += WebcamCameraInfo(
                cameraId = item.desc.cameraId,
                label = nextLabel(role),
                role = role,
                isFront = false,
                focalLengthMm = item.rawFocal,
                sensorOrientationDeg = item.desc.sensorOrientationDeg,
                hasFlash = item.desc.hasFlash,
                supportedResolutions = item.resolutions,
                physicalCameraId = item.desc.physicalCameraId,
                logicalCameraId = item.desc.logicalCameraId
            )
        }

        for (item in dedupedFront) {
            result += WebcamCameraInfo(
                cameraId = item.desc.cameraId,
                label = nextLabel(WebcamLensRole.FRONT),
                role = WebcamLensRole.FRONT,
                isFront = true,
                focalLengthMm = item.rawFocal,
                sensorOrientationDeg = item.desc.sensorOrientationDeg,
                hasFlash = item.desc.hasFlash,
                supportedResolutions = item.resolutions,
                physicalCameraId = item.desc.physicalCameraId,
                logicalCameraId = item.desc.logicalCameraId
            )
        }

        for (item in otherAll) {
            result += WebcamCameraInfo(
                cameraId = item.desc.cameraId,
                label = nextLabel(WebcamLensRole.OTHER),
                role = WebcamLensRole.OTHER,
                isFront = false,
                focalLengthMm = item.rawFocal,
                sensorOrientationDeg = item.desc.sensorOrientationDeg,
                hasFlash = item.desc.hasFlash,
                supportedResolutions = item.resolutions,
                physicalCameraId = item.desc.physicalCameraId,
                logicalCameraId = item.desc.logicalCameraId
            )
        }

        return result
    }
}

object WebcamRotationResolver {
    private fun normalizeDeg(deg: Int): Int = ((deg % 360) + 360) % 360

    fun resolveOutputRotationDeg(
        mode: WebcamRotationMode,
        sensorOrientationDeg: Int,
        isFront: Boolean,
        deviceDisplayRotationDeg: Int
    ): Int {
        val sensor = normalizeDeg(sensorOrientationDeg)
        val display = normalizeDeg(deviceDisplayRotationDeg)
        return when (val manual = mode.manualDegrees) {
            null -> if (isFront) {
                (sensor + display) % 360
            } else {
                (sensor - display + 360) % 360
            }
            else -> {
                val baseUprightDeg = sensor
                (baseUprightDeg + normalizeDeg(manual)) % 360
            }
        }
    }
}

object Nv21Transform {
    fun rotateNv21(
        src: ByteArray,
        dst: ByteArray,
        width: Int,
        height: Int,
        rotationDeg: Int
    ): Pair<Int, Int> {
        require(src !== dst) { "src and dst must be distinct buffers" }
        require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0) {
            "Dimensions must be positive and even: ${width}x${height}"
        }
        val expected = width * height * 3 / 2
        require(src.size >= expected && dst.size >= expected) {
            "NV21 buffers too small for ${width}x${height} (expected $expected, src=${src.size}, dst=${dst.size})"
        }
        require(rotationDeg == 0 || rotationDeg == 90 || rotationDeg == 180 || rotationDeg == 270) {
            "Unsupported rotation: $rotationDeg"
        }

        val ySize = width * height
        val chromaW = width / 2
        val chromaH = height / 2

        when (rotationDeg) {
            0 -> {
                System.arraycopy(src, 0, dst, 0, expected)
                return width to height
            }

            90 -> {
                // (x, y) -> (height - 1 - y, x), outWidth = height, outHeight = width
                var srcRow = 0
                for (y in 0 until height) {
                    val dstX = height - 1 - y
                    var dstIdx = dstX
                    for (x in 0 until width) {
                        dst[dstIdx] = src[srcRow + x]
                        dstIdx += height
                    }
                    srcRow += width
                }

                var srcUvRow = ySize
                val chromaStrideOut = chromaH * 2
                for (cy in 0 until chromaH) {
                    val dstCx = chromaH - 1 - cy
                    var dstUvIdx = ySize + dstCx * 2
                    for (cx in 0 until chromaW) {
                        val s = srcUvRow + cx * 2
                        dst[dstUvIdx] = src[s]
                        dst[dstUvIdx + 1] = src[s + 1]
                        dstUvIdx += chromaStrideOut
                    }
                    srcUvRow += chromaW * 2
                }
                return height to width
            }

            180 -> {
                var i = 0
                var j = ySize - 1
                while (i < ySize) {
                    dst[j] = src[i]
                    i++
                    j--
                }

                val chromaCount = chromaW * chromaH
                var srcOff = ySize
                var dstOff = ySize + (chromaCount - 1) * 2
                for (c in 0 until chromaCount) {
                    dst[dstOff] = src[srcOff]
                    dst[dstOff + 1] = src[srcOff + 1]
                    srcOff += 2
                    dstOff -= 2
                }
                return width to height
            }

            270 -> {
                // (x, y) -> (y, width - 1 - x), outWidth = height, outHeight = width
                for (y in 0 until height) {
                    val srcRow = y * width
                    var dstIdx = (width - 1) * height + y
                    for (x in 0 until width) {
                        dst[dstIdx] = src[srcRow + x]
                        dstIdx -= height
                    }
                }

                val chromaStrideOut = chromaH * 2
                for (cy in 0 until chromaH) {
                    val srcUvRow = ySize + cy * chromaW * 2
                    var dstUvIdx = ySize + (chromaW - 1) * chromaStrideOut + cy * 2
                    for (cx in 0 until chromaW) {
                        val s = srcUvRow + cx * 2
                        dst[dstUvIdx] = src[s]
                        dst[dstUvIdx + 1] = src[s + 1]
                        dstUvIdx -= chromaStrideOut
                    }
                }
                return height to width
            }

            else -> error("Unreachable rotation: $rotationDeg")
        }
    }
}

class MeasuredFpsTracker(
    private val windowMs: Long = 1000L
) {
    private val lock = Any()
    private val timestamps = ArrayDeque<Long>(64)

    init {
        require(windowMs > 0L) { "windowMs must be positive" }
    }

    fun onFrame(nowMs: Long = System.currentTimeMillis()): Double = synchronized(lock) {
        pruneLocked(nowMs)
        timestamps.addLast(nowMs)
        while (timestamps.size > MAX_TRACKED_FRAMES) {
            timestamps.removeFirst()
        }
        computeFpsLocked()
    }

    fun currentFps(nowMs: Long = System.currentTimeMillis()): Double = synchronized(lock) {
        pruneLocked(nowMs)
        computeFpsLocked()
    }

    fun currentFpsInt(nowMs: Long = System.currentTimeMillis()): Int =
        currentFps(nowMs).roundToInt()

    fun reset() = synchronized(lock) {
        timestamps.clear()
    }

    private fun pruneLocked(nowMs: Long) {
        val cutoff = nowMs - windowMs
        while (timestamps.isNotEmpty() && timestamps.first() <= cutoff) {
            timestamps.removeFirst()
        }
    }

    private fun computeFpsLocked(): Double {
        if (timestamps.isEmpty()) return 0.0
        return timestamps.size.toDouble() * 1000.0 / windowMs.toDouble()
    }

    companion object {
        private const val MAX_TRACKED_FRAMES = 240
    }
}

object WebcamQualityPolicy {
    fun jpegQualityFor(width: Int, height: Int): Int {
        val pixels = width.toLong() * height.toLong()
        return when {
            pixels <= 1280L * 720L -> 82
            pixels <= 1920L * 1080L -> 76
            else -> 70
        }
    }
}
