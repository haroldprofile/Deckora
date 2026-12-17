package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.EOFException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class WebcamUpgradeTest {

    private fun descriptor(
        id: String,
        facing: Int,
        focalMm: Float,
        sensorW: Float = 6.4f,
        sensorH: Float = 4.8f,
        sensorOrientation: Int = if (facing == WebcamCatalog.LENS_FACING_FRONT) 270 else 90,
        hasFlash: Boolean = facing == WebcamCatalog.LENS_FACING_BACK,
        sizes: List<Pair<Int, Int>> = listOf(640 to 480, 1280 to 720, 1920 to 1080),
        physicalId: String? = null,
        logicalId: String? = null
    ) = RawCameraDescriptor(
        cameraId = id,
        lensFacing = facing,
        focalLengthsMm = if (focalMm > 0f) floatArrayOf(focalMm) else floatArrayOf(),
        sensorWidthMm = sensorW,
        sensorHeightMm = sensorH,
        sensorOrientationDeg = sensorOrientation,
        hasFlash = hasFlash,
        supportedSizes = sizes,
        physicalCameraId = physicalId,
        logicalCameraId = logicalId
    )

    @Test
    fun classifyLensesIdentifiesFrontMainUltraWideTelephotoAndDeduplicates() {
        val multiCam = listOf(
            // Logical back main (~25.4mm equiv)
            descriptor("0", WebcamCatalog.LENS_FACING_BACK, focalMm = 4.7f, sizes = listOf(640 to 480, 1280 to 720, 1920 to 1080, 3840 to 2160)),
            // Physical child that duplicates logical back main -> must be deduplicated
            descriptor("0:p2", WebcamCatalog.LENS_FACING_BACK, focalMm = 4.8f, physicalId = "2", logicalId = "0"),
            // Physical Ultra-Wide (~15.9mm equiv < 0.80 * 25.4)
            descriptor("0:p3", WebcamCatalog.LENS_FACING_BACK, focalMm = 2.2f, sensorW = 4.8f, sensorH = 3.6f, physicalId = "3", logicalId = "0"),
            // Physical Telephoto (~86.5mm equiv > 1.40 * 25.4)
            descriptor("0:p4", WebcamCatalog.LENS_FACING_BACK, focalMm = 12.0f, sensorW = 4.8f, sensorH = 3.6f, physicalId = "4", logicalId = "0"),
            // Logical front + duplicate physical front child
            descriptor("1", WebcamCatalog.LENS_FACING_FRONT, focalMm = 3.0f, sensorW = 4.0f, sensorH = 3.0f),
            descriptor("1:p5", WebcamCatalog.LENS_FACING_FRONT, focalMm = 3.0f, sensorW = 4.0f, sensorH = 3.0f, physicalId = "5", logicalId = "1")
        )

        val lenses = WebcamCatalog.classifyLenses(multiCam)
        assertEquals(4, lenses.size)
        assertEquals(listOf(WebcamLensRole.MAIN, WebcamLensRole.ULTRA_WIDE, WebcamLensRole.TELEPHOTO, WebcamLensRole.FRONT), lenses.map { it.role })
        assertEquals(listOf("Main", "Ultra-Wide", "Telephoto", "Front"), lenses.map { it.label })
        assertEquals(listOf("0", "0:p3", "0:p4", "1"), lenses.map { it.cameraId })
        assertFalse(lenses[0].isFront)
        assertTrue(lenses[3].isFront)

        // Single-camera fallback without focal/sensor metadata
        val single = WebcamCatalog.classifyLenses(
            listOf(descriptor("0", WebcamCatalog.LENS_FACING_BACK, focalMm = 0f, sensorW = 0f, sensorH = 0f))
        )
        assertEquals(1, single.size)
        assertEquals(WebcamLensRole.MAIN, single[0].role)

        // Dual-camera (1 back + 1 front)
        val dual = WebcamCatalog.classifyLenses(
            listOf(
                descriptor("0", WebcamCatalog.LENS_FACING_BACK, focalMm = 4.5f),
                descriptor("1", WebcamCatalog.LENS_FACING_FRONT, focalMm = 2.8f)
            )
        )
        assertEquals(listOf(WebcamLensRole.MAIN, WebcamLensRole.FRONT), dual.map { it.role })
        assertTrue(WebcamCatalog.classifyLenses(emptyList()).isEmpty())
    }

    @Test
    fun selectSupportedResolutionsAndRenegotiationHandle4kCapsAndFallbacks() {
        val hardware = listOf(
            4096 to 2160, // > MAX_WIDTH / MAX_PIXELS -> excluded
            3840 to 2160, // 4K
            1920 to 1080, // 1080p
            1080 to 1920, // portrait -> excluded
            1281 to 720,  // odd width -> excluded
            1280 to 720,  // 720p
            640 to 480    // 480p
        )
        val selected = WebcamCatalog.selectSupportedResolutions(hardware)
        assertEquals(
            listOf(
                WebcamResolution(640, 480, "480p"),
                WebcamResolution(1280, 720, "720p"),
                WebcamResolution(1920, 1080, "1080p"),
                WebcamResolution(3840, 2160, "4K")
            ),
            selected
        )
        assertTrue(selected.all { it.width.toLong() * it.height.toLong() <= WebcamCatalog.MAX_PIXELS })

        // Closest landscape aspect match when exact 16:9 sizes are absent
        val approx = WebcamCatalog.selectSupportedResolutions(
            listOf(800 to 480, 1280 to 768, 1600 to 1080, 3600 to 2160)
        )
        assertEquals(listOf("480p", "720p", "1080p", "4K"), approx.map { it.label })

        // Empty fallback
        assertEquals(WebcamCatalog.DEFAULT_FALLBACK_RESOLUTIONS, WebcamCatalog.selectSupportedResolutions(emptyList()))

        // Renegotiation: exact match, clamp down when lens lacks 4K, fallback when all sizes exceed target
        val no4kLens = listOf(WebcamResolution(640, 480, "480p"), WebcamResolution(1280, 720, "720p"), WebcamResolution(1920, 1080, "1080p"))
        assertEquals(WebcamResolution(1280, 720, "720p"), WebcamCatalog.renegotiateResolution(1280, 720, no4kLens))
        assertEquals(WebcamResolution(1920, 1080, "1080p"), WebcamCatalog.renegotiateResolution(3840, 2160, no4kLens))

        val hdOnly = listOf(WebcamResolution(1280, 720, "720p"), WebcamResolution(1920, 1080, "1080p"))
        assertEquals(WebcamResolution(1280, 720, "720p"), WebcamCatalog.renegotiateResolution(320, 240, hdOnly))
    }

    @Test
    fun rotationResolverComputesAutoAndManualOrientations() {
        // Back camera (sensor 90) AUTO across display rotations 0, 90, 180, 270
        assertEquals(90, WebcamRotationResolver.resolveOutputRotationDeg(WebcamRotationMode.AUTO, 90, false, 0))
        assertEquals(0, WebcamRotationResolver.resolveOutputRotationDeg(WebcamRotationMode.AUTO, 90, false, 90))
        assertEquals(270, WebcamRotationResolver.resolveOutputRotationDeg(WebcamRotationMode.AUTO, 90, false, 180))
        assertEquals(180, WebcamRotationResolver.resolveOutputRotationDeg(WebcamRotationMode.AUTO, 90, false, 270))

        // Front camera (sensor 270) AUTO across display rotations 0, 90, 180, 270
        assertEquals(270, WebcamRotationResolver.resolveOutputRotationDeg(WebcamRotationMode.AUTO, 270, true, 0))
        assertEquals(0, WebcamRotationResolver.resolveOutputRotationDeg(WebcamRotationMode.AUTO, 270, true, 90))
        assertEquals(90, WebcamRotationResolver.resolveOutputRotationDeg(WebcamRotationMode.AUTO, 270, true, 180))
        assertEquals(180, WebcamRotationResolver.resolveOutputRotationDeg(WebcamRotationMode.AUTO, 270, true, 270))

        // Manual modes ignore display rotation and add clockwise manual offset to sensor upright base
        val manuals = listOf(
            WebcamRotationMode.DEG_0 to 90,
            WebcamRotationMode.DEG_90 to 180,
            WebcamRotationMode.DEG_180 to 270,
            WebcamRotationMode.DEG_270 to 0
        )
        for ((mode, expected) in manuals) {
            assertEquals(expected, WebcamRotationResolver.resolveOutputRotationDeg(mode, 90, false, 0))
            assertEquals(expected, WebcamRotationResolver.resolveOutputRotationDeg(mode, 90, false, 90))
            assertEquals(expected, WebcamRotationResolver.resolveOutputRotationDeg(mode, 90, false, 270))
        }

        assertEquals(WebcamRotationMode.DEG_90, WebcamRotationMode.fromWire("90°"))
        assertEquals(WebcamRotationMode.AUTO, WebcamRotationMode.fromWire("AUTO"))
        assertEquals(WebcamRotationMode.DEG_0, WebcamRotationMode.AUTO.nextCycle())
        assertEquals(WebcamRotationMode.DEG_90, WebcamRotationMode.AUTO.rotateStep90())
        assertEquals(WebcamRotationMode.DEG_0, WebcamRotationMode.DEG_270.rotateStep90())
    }

    @Test
    fun nv21TransformRotatesYAndUvPlanesAccuratelyAcrossAllAnglesAndEnforcesInvariants() {
        val w = 6
        val h = 4
        val ySize = w * h
        val chromaW = w / 2
        val chromaH = h / 2
        val total = w * h * 3 / 2

        val src = ByteArray(total)
        for (y in 0 until h) {
            for (x in 0 until w) {
                src[y * w + x] = (y * 10 + x + 1).toByte()
            }
        }
        for (cy in 0 until chromaH) {
            for (cx in 0 until chromaW) {
                val idx = ySize + (cy * chromaW + cx) * 2
                src[idx] = (100 + cy * 10 + cx).toByte()     // V
                src[idx + 1] = (200 + cy * 10 + cx).toByte() // U
            }
        }

        // Reuse single preallocated dst buffer across 0, 90, 180, 270 degrees
        val dst = ByteArray(total)

        fun verifyRotation(deg: Int, expectedW: Int, expectedH: Int) {
            val (outW, outH) = Nv21Transform.rotateNv21(src, dst, w, h, deg)
            assertEquals(expectedW, outW)
            assertEquals(expectedH, outH)

            for (y in 0 until h) {
                for (x in 0 until w) {
                    val (nx, ny) = when (deg) {
                        0 -> x to y
                        90 -> (h - 1 - y) to x
                        180 -> (w - 1 - x) to (h - 1 - y)
                        270 -> y to (w - 1 - x)
                        else -> error("invalid")
                    }
                    assertEquals(
                        "Y mismatch at deg=$deg src=($x,$y)->($nx,$ny)",
                        src[y * w + x],
                        dst[ny * outW + nx]
                    )
                }
            }

            val outCw = outW / 2
            for (cy in 0 until chromaH) {
                for (cx in 0 until chromaW) {
                    val (ncx, ncy) = when (deg) {
                        0 -> cx to cy
                        90 -> (chromaH - 1 - cy) to cx
                        180 -> (chromaW - 1 - cx) to (chromaH - 1 - cy)
                        270 -> cy to (chromaW - 1 - cx)
                        else -> error("invalid")
                    }
                    val sIdx = ySize + (cy * chromaW + cx) * 2
                    val dIdx = ySize + (ncy * outCw + ncx) * 2
                    assertEquals("V mismatch at deg=$deg ($cx,$cy)->($ncx,$ncy)", src[sIdx], dst[dIdx])
                    assertEquals("U mismatch at deg=$deg ($cx,$cy)->($ncx,$ncy)", src[sIdx + 1], dst[dIdx + 1])
                }
            }
        }

        verifyRotation(0, 6, 4)
        verifyRotation(90, 4, 6)
        verifyRotation(180, 6, 4)
        verifyRotation(270, 4, 6)
        // Repeat 0 after 270 to verify buffer reuse has no stale residue
        verifyRotation(0, 6, 4)

        // Invariant checks
        fun assertFails(block: () -> Unit) {
            var threw = false
            try {
                block()
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected IllegalArgumentException", threw)
        }

        assertFails { Nv21Transform.rotateNv21(src, src, w, h, 0) }
        assertFails { Nv21Transform.rotateNv21(src, dst, 5, 4, 90) }
        assertFails { Nv21Transform.rotateNv21(src, dst, 6, 3, 90) }
        assertFails { Nv21Transform.rotateNv21(ByteArray(total - 1), dst, w, h, 90) }
        assertFails { Nv21Transform.rotateNv21(src, ByteArray(total - 1), w, h, 90) }
        assertFails { Nv21Transform.rotateNv21(src, dst, w, h, 45) }
    }

    @Test
    fun measuredFpsTrackerAndQualityPolicyWorkAccurately() {
        val tracker = MeasuredFpsTracker(windowMs = 1000L)
        assertEquals(0.0, tracker.currentFps(1000L), 0.001)
        for (i in 0 until 10) {
            tracker.onFrame(1000L + i * 100L)
        }
        assertEquals(10.0, tracker.currentFps(1950L), 0.001)
        assertEquals(10, tracker.currentFpsInt(1950L))
        // After window expires, FPS drops to 0
        assertEquals(0.0, tracker.currentFps(3500L), 0.001)

        tracker.onFrame(4000L)
        assertTrue(tracker.currentFps(4100L) > 0.0)
        tracker.reset()
        assertEquals(0.0, tracker.currentFps(4100L), 0.001)

        assertEquals(82, WebcamQualityPolicy.jpegQualityFor(640, 480))
        assertEquals(82, WebcamQualityPolicy.jpegQualityFor(1280, 720))
        assertEquals(76, WebcamQualityPolicy.jpegQualityFor(1920, 1080))
        assertEquals(70, WebcamQualityPolicy.jpegQualityFor(3840, 2160))
    }

    @Test
    fun mjpegHttpServerParsesOrderIndependentCommandParamsAndPreservesLegacyOnCommand() {
        val capturedCalls = mutableListOf<Pair<String, Map<String, String>>>()
        val port1 = ServerSocket(0).use { it.localPort }
        val server1 = MjpegHttpServer(
            port = port1,
            onCommandParams = { action, params ->
                capturedCalls += action to params
                "{\"ok\":true,\"action\":\"$action\"}"
            }
        )
        assertTrue(server1.start())
        try {
            val queries = listOf(
                "/api/cmd?action=lens&id=0%3Ap3",
                "/api/cmd?action=res&value=1080p",
                "/api/cmd?value=90&action=rotate"
            )
            for (q in queries) {
                val conn = URL("http://127.0.0.1:$port1$q").openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                try {
                    assertEquals(200, conn.responseCode)
                    conn.inputStream.bufferedReader().readText()
                } finally {
                    conn.disconnect()
                }
            }
            assertEquals(3, capturedCalls.size)
            assertEquals("lens", capturedCalls[0].first)
            assertEquals("0:p3", capturedCalls[0].second["id"])
            assertEquals("res", capturedCalls[1].first)
            assertEquals("1080p", capturedCalls[1].second["value"])
            assertEquals("rotate", capturedCalls[2].first)
            assertEquals("90", capturedCalls[2].second["value"])
        } finally {
            server1.stop()
        }

        // Legacy onCommand fallback still works when onCommandParams is omitted
        val port2 = ServerSocket(0).use { it.localPort }
        var legacyAction = ""
        val server2 = MjpegHttpServer(
            port = port2,
            onCommand = { action ->
                legacyAction = action
                "{\"legacy\":\"$action\"}"
            }
        )
        assertTrue(server2.start())
        try {
            val conn = URL("http://127.0.0.1:$port2/api/cmd?value=180&action=rotate").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            try {
                assertEquals(200, conn.responseCode)
                assertTrue(conn.inputStream.bufferedReader().readText().contains("\"legacy\":\"rotate\""))
                assertEquals("rotate", legacyAction)
            } finally {
                conn.disconnect()
            }
        } finally {
            server2.stop()
        }
    }

    @Test
    fun mjpegHttpServerSkipsIntermediateFramesForSlowReaderWithoutBlockingFastReader() {
        val freePort = ServerSocket(0).use { it.localPort }
        val viewerLatch = CountDownLatch(1)
        val server = MjpegHttpServer(
            port = freePort,
            onViewersChanged = { count ->
                if (count >= 2) viewerLatch.countDown()
            }
        )
        assertTrue(server.start())

        fun taggedJpeg(frameId: Int): ByteArray {
            val payload = ByteArray(48 * 1024)
            payload[0] = 0xFF.toByte()
            payload[1] = 0xD8.toByte()
            val bb = ByteBuffer.wrap(payload, 2, 4)
            bb.putInt(frameId)
            payload[payload.size - 2] = 0xFF.toByte()
            payload[payload.size - 1] = 0xD9.toByte()
            return payload
        }

        fun readHttpHeaders(bis: BufferedInputStream) {
            val headerBytes = ByteArray(512)
            var idx = 0
            while (idx < headerBytes.size) {
                val b = bis.read()
                if (b == -1) throw EOFException("Stream ended before headers")
                headerBytes[idx++] = b.toByte()
                if (idx >= 4 &&
                    headerBytes[idx - 4] == '\r'.code.toByte() &&
                    headerBytes[idx - 3] == '\n'.code.toByte() &&
                    headerBytes[idx - 2] == '\r'.code.toByte() &&
                    headerBytes[idx - 1] == '\n'.code.toByte()
                ) {
                    return
                }
            }
            error("Response header too long")
        }

        fun readNextFrameTag(bis: BufferedInputStream): Int {
            val len = readNextPartContentLength(bis)
                ?: throw EOFException("Stream ended before part header")
            val body = ByteArray(len)
            var read = 0
            while (read < len) {
                val n = bis.read(body, read, len - read)
                if (n <= 0) throw EOFException("Unexpected EOF reading frame")
                read += n
            }
            // Consume trailing \r\n
            bis.read()
            bis.read()
            return ByteBuffer.wrap(body, 2, 4).int
        }

        val slowSocket = Socket()
        val fastSocket = Socket()
        try {
            slowSocket.receiveBufferSize = 4096
            slowSocket.soTimeout = 5000
            slowSocket.connect(InetSocketAddress("127.0.0.1", freePort), 3000)
            slowSocket.getOutputStream().write("GET /video HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray(Charsets.US_ASCII))
            slowSocket.getOutputStream().flush()
            val slowIn = BufferedInputStream(slowSocket.getInputStream())
            readHttpHeaders(slowIn)

            fastSocket.soTimeout = 5000
            fastSocket.connect(InetSocketAddress("127.0.0.1", freePort), 3000)
            fastSocket.getOutputStream().write("GET /video HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray(Charsets.US_ASCII))
            fastSocket.getOutputStream().flush()
            val fastIn = BufferedInputStream(fastSocket.getInputStream())
            readHttpHeaders(fastIn)

            assertTrue("Both viewers should register", viewerLatch.await(3, TimeUnit.SECONDS))

            val totalFrames = 14
            val fastLatest = AtomicInteger(0)
            val fastFinalLatch = CountDownLatch(1)
            val fastReader = thread(isDaemon = true) {
                try {
                    while (true) {
                        val tag = readNextFrameTag(fastIn)
                        fastLatest.set(tag)
                        if (tag >= totalFrames) {
                            fastFinalLatch.countDown()
                            break
                        }
                    }
                } catch (_: Exception) {
                }
            }

            // Publish burst of 48KB frames while slow reader is completely stalled
            for (i in 1..totalFrames) {
                server.publishFrame(taggedJpeg(i))
                Thread.sleep(15)
            }

            assertTrue(
                "Fast viewer was blocked by slow viewer (latest=${fastLatest.get()})",
                fastFinalLatch.await(5, TimeUnit.SECONDS)
            )
            assertEquals(totalFrames, fastLatest.get())

            // Now wake slow reader: it must catch up to the latest frame while skipping intermediate frames
            var slowCount = 0
            var slowLastTag = 0
            while (slowCount < totalFrames && slowLastTag < totalFrames) {
                slowLastTag = readNextFrameTag(slowIn)
                slowCount++
            }
            assertEquals(totalFrames, slowLastTag)
            assertTrue("Expected slow reader to skip intermediate frames, read $slowCount/$totalFrames", slowCount < totalFrames)
            fastReader.join(1000)
        } finally {
            try { slowSocket.close() } catch (_: Exception) {}
            try { fastSocket.close() } catch (_: Exception) {}
            server.stop()
        }
    }

    @Test
    fun indexHtmlExposesLensResolutionAndRotationControls() {
        val html = MjpegHttpServer.indexHtml()
        assertTrue(html.contains("id=\"lensRow\""))
        assertTrue(html.contains("id=\"resRow\""))
        assertTrue(html.contains("id=\"rotRow\""))
        assertTrue(html.contains("id=\"fpsPill\""))
        assertTrue(html.contains("cmd('rotate',{value:'auto'})"))
        assertTrue(html.contains("cmd('rotate',{value:'0'})"))
        assertTrue(html.contains("cmd('rotate',{value:'90'})"))
        assertTrue(html.contains("cmd('rotate',{value:'180'})"))
        assertTrue(html.contains("cmd('rotate',{value:'270'})"))
        assertTrue(html.contains("cmd('rotate',{value:'plus90'})"))
        assertTrue(html.contains("cmd('lens'"))
        assertTrue(html.contains("cmd('res'"))
        assertTrue(html.contains("src=\"/video\""))
        assertTrue(html.contains("/api/status"))
        assertTrue(html.contains("/api/cmd"))
    }
}
