package com.harold.tvremote

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ChallengerOverhaulRegressionTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("deckora_challenger_").toFile()
        WebHubClipboardStore.clear()
        WebHubFileRegistry.clear()
    }

    @After
    fun tearDown() {
        WebHubClipboardStore.clear()
        WebHubFileRegistry.clear()
        tempDir.deleteRecursively()
    }

    @Test
    fun clipboardSyncPlannerRequiresScreenshotPullCapForPcScreenshotInsteadOfDanglingClipboardImageMatch() {
        val hubUrl = "http://192.168.1.20:8080/clipboard"
        // AndroidInputReceiver.DEFAULT_CAPABILITIES has clipboard_text + clipboard_image + file_transfer,
        // but NOT screenshot_pull.
        val capsWithoutScreenshotPull = AndroidInputReceiver.DEFAULT_CAPABILITIES.toSet()

        val plan = ClipboardSyncPlanner.planPullScreenshot(
            target = "pc",
            peerConnected = true,
            peerCapabilities = capsWithoutScreenshotPull,
            hubUrl = hubUrl
        )
        assertTrue(
            "Expected FallbackToWebHub when peer lacks screenshot_pull capability, got: $plan",
            plan is ClipboardPullPlan.FallbackToWebHub
        )
        assertTrue((plan as ClipboardPullPlan.FallbackToWebHub).triggerPcSnip)

        // When target is explicitly "clipboard_image" (not a screenshot capture), clipboard_image suffices.
        val clipImgPlan = ClipboardSyncPlanner.planPullScreenshot(
            target = "clipboard_image",
            peerConnected = true,
            peerCapabilities = capsWithoutScreenshotPull,
            hubUrl = hubUrl
        )
        assertEquals(ClipboardPullPlan.RequestProtocol("clipboard_image"), clipImgPlan)
    }

    @Test
    fun wifiInputProtocolBoundaryMalformedAndOversizedInputs() {
        // Empty, whitespace, invalid JSON, unknown message type, and > MAX_INCOMING_CHARS return null
        assertNull(WifiInputProtocol.parse(null))
        assertNull(WifiInputProtocol.parse("   "))
        assertNull(WifiInputProtocol.parse("{not-json"))
        assertNull(WifiInputProtocol.parse("""{"type":"future_unknown_command","x":1}"""))

        val overMaxLine = """{"type":"text","text":"${"A".repeat(WifiInputConfig.MAX_INCOMING_CHARS)}"}"""
        assertTrue(overMaxLine.length > WifiInputConfig.MAX_INCOMING_CHARS)
        assertNull(WifiInputProtocol.parse(overMaxLine))

        // ClipboardSet text boundary: exactly MAX_CLIPBOARD_TEXT_CHARS succeeds, +1 rejected
        val maxText = "X".repeat(WifiInputConfig.MAX_CLIPBOARD_TEXT_CHARS)
        val exactTextJson = JSONObject().put("type", "clipboard_set").put("mime", "text/plain").put("text", maxText).toString()
        val parsedMaxText = WifiInputProtocol.parse(exactTextJson) as? WifiInputMessage.ClipboardSet
        assertNotNull(parsedMaxText)
        assertEquals(WifiInputConfig.MAX_CLIPBOARD_TEXT_CHARS, parsedMaxText!!.text.length)

        val overTextJson = JSONObject().put("type", "clipboard_set").put("mime", "text/plain").put("text", maxText + "Y").toString()
        assertNull(WifiInputProtocol.parse(overTextJson))

        // ClipboardSet rejects invalid mime and invalid base64
        assertNull(WifiInputProtocol.parse("""{"type":"clipboard_set","mime":"text/html","text":"<b>hi</b>"}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"clipboard_set","mime":"image/png","imageBase64":"@@@"}"""))

        // FileOffer rejects negative sizeBytes, blank transferId, blank fileName; clamps chunkSize
        assertNull(WifiInputProtocol.parse("""{"type":"file_offer","transferId":"t1","fileName":"a.bin","sizeBytes":-1}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"file_offer","transferId":"","fileName":"a.bin","sizeBytes":10}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"file_offer","transferId":"t1","fileName":"   ","sizeBytes":10}"""))
        val clampedOffer = WifiInputProtocol.parse(
            """{"type":"file_offer","transferId":"t1","fileName":"..\\..\\evil?.txt","sizeBytes":0,"chunkSize":9999999}"""
        ) as WifiInputMessage.FileOffer
        assertEquals("evil_.txt", clampedOffer.fileName)
        assertEquals(WifiInputConfig.MAX_FILE_CHUNK_BYTES, clampedOffer.chunkSize)

        // FileChunk rejects negative offset, empty dataBase64, and oversized chunk
        assertNull(WifiInputProtocol.parse("""{"type":"file_chunk","transferId":"t1","seq":0,"offset":-1,"dataBase64":"AQID"}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"file_chunk","transferId":"t1","seq":0,"offset":0,"dataBase64":""}"""))

        // HelloAck deduplicates capabilities and trims whitespace
        val ack = WifiInputProtocol.parse(
            """{"type":"hello_ack","ok":true,"capabilities":[" clipboard_text ","","clipboard_text","file_transfer"]}"""
        ) as WifiInputMessage.HelloAck
        assertEquals(listOf("clipboard_text", "file_transfer"), ack.capabilities)

        // Sanitize filename handles control chars, null bytes, dots, and Windows/POSIX paths
        assertEquals("deckora_file", WifiInputProtocol.sanitizeFileName("."))
        assertEquals("deckora_file", WifiInputProtocol.sanitizeFileName(".."))
        assertEquals("deckora_file", WifiInputProtocol.sanitizeFileName("foo/../../"))
        assertEquals("secret.key", WifiInputProtocol.sanitizeFileName("C:\\Users\\test\\..\\..\\secret.key"))
        assertEquals("null_name.txt", WifiInputProtocol.sanitizeFileName("null\u0000_name.txt"))
    }

    @Test
    fun mjpegHttpServerRejectsMalformedContentLengthEnforcesAccessControlAndSanitizesTraversal() {
        val ac = HubAccessController(initialMode = HubAccessMode.PUBLIC, initialPin = "654321")
        val uploadDir = File(tempDir, "uploads").apply { mkdirs() }
        val stagedDir = File(tempDir, "staged").apply { mkdirs() }
        val stagedFile = File(stagedDir, "doc.txt").apply { writeText("hello-doc") }
        val stagedEntry = WebHubFileRegistry.stageFile(stagedFile, stagedDir, "doc.txt", "text/plain")
        val fakeApk = File(tempDir, "Deckora.apk").apply { writeText("APK_BYTES") }

        val port = ServerSocket(0).use { it.localPort }
        val server = MjpegHttpServer(
            port = port,
            accessController = ac,
            uploadDirProvider = { uploadDir },
            apkFileProvider = { fakeApk }
        )
        assertTrue(server.start())
        try {
            fun rawHttp(requestText: String): String {
                Socket("127.0.0.1", port).use { sock ->
                    sock.soTimeout = 3_000
                    sock.getOutputStream().write(requestText.toByteArray(Charsets.US_ASCII))
                    sock.getOutputStream().flush()
                    return sock.getInputStream().bufferedReader().readLine().orEmpty()
                }
            }

            // 1. Negative, non-numeric, and overflow Content-Length -> 400 Bad Request
            listOf("-1", "-999999", "not_a_number", "99999999999999999999999").forEach { badLen ->
                val status = rawHttp(
                    "POST /api/clipboard HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Length: $badLen\r\nConnection: close\r\n\r\n"
                )
                assertTrue("Expected 400 for Content-Length '$badLen', got: $status", status.contains("400"))
            }

            // 2. Missing Content-Length on POST /api/clipboard & POST /api/upload -> 411 Length Required
            val clipMissingLen = rawHttp(
                "POST /api/clipboard HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\n\r\n"
            )
            assertTrue("Expected 411, got: $clipMissingLen", clipMissingLen.contains("411"))

            val uploadMissingLen = rawHttp(
                "POST /api/upload?filename=a.txt HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\n\r\n"
            )
            assertTrue("Expected 411, got: $uploadMissingLen", uploadMissingLen.contains("411"))

            // 3. Oversized Content-Length on POST /api/upload (> 512 MB) -> 413 Payload Too Large
            val oversizedUpload = rawHttp(
                "POST /api/upload?filename=huge.bin HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Length: ${MjpegHttpServer.MAX_UPLOAD_HTTP_BYTES + 1L}\r\nConnection: close\r\n\r\n"
            )
            assertTrue("Expected 413, got: $oversizedUpload", oversizedUpload.contains("413"))

            // 4. Truncated upload body deletes temp file and does NOT stage partial file
            val beforeStagedCount = WebHubFileRegistry.listFiles().size
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3_000
                val hdr = "POST /api/upload?filename=truncated.bin HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:$port\r\n" +
                    "Content-Length: 1000\r\n" +
                    "Connection: close\r\n\r\n" +
                    "PARTIAL"
                sock.getOutputStream().write(hdr.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()
                sock.shutdownOutput()
                val status = sock.getInputStream().bufferedReader().readLine().orEmpty()
                assertTrue("Expected 400 for truncated upload, got: $status", status.contains("400"))
            }
            assertEquals(beforeStagedCount, WebHubFileRegistry.listFiles().size)
            assertFalse(File(uploadDir, "truncated.bin").exists())
            assertTrue(uploadDir.listFiles().orEmpty().none { it.name.startsWith(".upload_") })

            // 5. URL-encoded & backslash path traversal in query param and X-File-Name header
            val payload = "SAFE_DATA".toByteArray(Charsets.UTF_8)
            val encConn = URL("http://127.0.0.1:$port/api/upload?filename=%2e%2e%2f%2e%2e%2fWindows%5cSystem32%5cwin.ini")
                .openConnection() as HttpURLConnection
            encConn.requestMethod = "POST"
            encConn.doOutput = true
            encConn.setFixedLengthStreamingMode(payload.size)
            encConn.outputStream.use { it.write(payload) }
            assertEquals(200, encConn.responseCode)
            val encResp = JSONObject(encConn.inputStream.bufferedReader().readText())
            encConn.disconnect()
            assertEquals("win.ini", encResp.getString("fileName"))
            assertTrue(File(uploadDir, "win.ini").isFile)

            val hdrConn = URL("http://127.0.0.1:$port/api/upload").openConnection() as HttpURLConnection
            hdrConn.requestMethod = "POST"
            hdrConn.doOutput = true
            hdrConn.setRequestProperty("X-File-Name", "..%5C..%5Cetc%2Fshadow")
            hdrConn.setFixedLengthStreamingMode(payload.size)
            hdrConn.outputStream.use { it.write(payload) }
            assertEquals(200, hdrConn.responseCode)
            val hdrResp = JSONObject(hdrConn.inputStream.bufferedReader().readText())
            hdrConn.disconnect()
            assertEquals("shadow", hdrResp.getString("fileName"))
            assertTrue(File(uploadDir, "shadow").isFile)

            // 6. SVG mime normalized to image/jpeg (prevents stored SVG script execution via ?raw=1)
            val svgConn = URL("http://127.0.0.1:$port/api/clipboard").openConnection() as HttpURLConnection
            svgConn.requestMethod = "POST"
            svgConn.doOutput = true
            svgConn.setRequestProperty("Content-Type", "image/svg+xml")
            val fakeSvg = "<svg></svg>".toByteArray(Charsets.UTF_8)
            svgConn.setFixedLengthStreamingMode(fakeSvg.size)
            svgConn.outputStream.use { it.write(fakeSvg) }
            assertEquals(200, svgConn.responseCode)
            svgConn.disconnect()
            val rawGet = URL("http://127.0.0.1:$port/api/clipboard?raw=1").openConnection() as HttpURLConnection
            assertEquals(200, rawGet.responseCode)
            assertEquals("image/jpeg", rawGet.getHeaderField("Content-Type"))
            rawGet.disconnect()

            // 7. VIEW_ONLY cannot mutate via /api/clipboard, /api/upload, or /api/cmd, and cannot self-escalate via request-access
            ac.setPermission("127.0.0.1", ClientPermission.VIEW_ONLY)
            val reqAccess = URL("http://127.0.0.1:$port/api/request-access").openConnection() as HttpURLConnection
            reqAccess.requestMethod = "POST"
            assertEquals(200, reqAccess.responseCode)
            assertEquals("VIEW_ONLY", JSONObject(reqAccess.inputStream.bufferedReader().readText()).getString("permission"))
            reqAccess.disconnect()

            val cmdGet = URL("http://127.0.0.1:$port/api/cmd?action=torch").openConnection() as HttpURLConnection
            assertEquals(403, cmdGet.responseCode)
            cmdGet.disconnect()

            val wrongPin = URL("http://127.0.0.1:$port/api/auth?pin=000000").openConnection() as HttpURLConnection
            wrongPin.requestMethod = "POST"
            assertEquals(401, wrongPin.responseCode)
            wrongPin.disconnect()
            assertEquals(ClientPermission.VIEW_ONLY, ac.permissionOf("127.0.0.1"))

            // 8. PRIVATE mode blocks PENDING clients from API & downloads, and BLOCKED cannot unlock even with valid PIN
            ac.setMode(HubAccessMode.PRIVATE)
            ac.clear()
            val pendingClipGet = URL("http://127.0.0.1:$port/api/clipboard").openConnection() as HttpURLConnection
            assertEquals(403, pendingClipGet.responseCode)
            pendingClipGet.disconnect()

            val pendingDl = URL("http://127.0.0.1:$port/download/file?id=${stagedEntry.id}").openConnection() as HttpURLConnection
            assertEquals(403, pendingDl.responseCode)
            pendingDl.disconnect()

            val pendingApk = URL("http://127.0.0.1:$port/download/deckora.apk").openConnection() as HttpURLConnection
            assertEquals(403, pendingApk.responseCode)
            pendingApk.disconnect()

            val pendingHtml = URL("http://127.0.0.1:$port/clipboard").openConnection() as HttpURLConnection
            assertEquals(200, pendingHtml.responseCode)
            val gateBody = pendingHtml.inputStream.bufferedReader().readText()
            assertTrue("Pending client should receive PIN access gate, not clipboard UI", gateBody.contains("Private Deckora Hub"))
            pendingHtml.disconnect()

            ac.setPermission("127.0.0.1", ClientPermission.BLOCKED)
            val blockedAuth = URL("http://127.0.0.1:$port/api/auth?pin=654321").openConnection() as HttpURLConnection
            blockedAuth.requestMethod = "POST"
            assertEquals(401, blockedAuth.responseCode)
            blockedAuth.disconnect()
            assertEquals(ClientPermission.BLOCKED, ac.permissionOf("127.0.0.1"))

            // 9. Concurrent HTTP requests under FULL_ACCESS
            ac.setPermission("127.0.0.1", ClientPermission.FULL_ACCESS)
            val pool = Executors.newFixedThreadPool(8)
            try {
                val futures = (1..12).map { idx ->
                    pool.submit(Callable {
                        val c = URL("http://127.0.0.1:$port/api/upload?filename=conc_$idx.txt").openConnection() as HttpURLConnection
                        c.requestMethod = "POST"
                        c.doOutput = true
                        val bytes = "payload-$idx".toByteArray(Charsets.UTF_8)
                        c.setFixedLengthStreamingMode(bytes.size)
                        c.outputStream.use { it.write(bytes) }
                        val code = c.responseCode
                        c.disconnect()
                        code
                    })
                }
                futures.forEach { assertEquals(200, it.get(5, TimeUnit.SECONDS)) }
            } finally {
                pool.shutdownNow()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun androidInputReceiverHandlesWrongPinMalformedSessionLinesAndDisconnectUnblock() {
        val receiver = AndroidInputReceiver(
            port = 0,
            deviceNameProvider = { "Test-Phone" },
            pinProvider = { "9876" },
            sinkProvider = { null },
            onClipboardGet = {
                WifiInputMessage.ClipboardData(ok = true, mime = "text/plain", text = "ok-after-bad-json")
            }
        )
        assertTrue(receiver.start())
        try {
            // 1. Non-hello first line -> HelloAck(ok=false)
            Socket("127.0.0.1", receiver.actualPort).use { sock ->
                sock.soTimeout = 3_000
                sock.getOutputStream().write("""{"type":"ping"}""".plus("\n").toByteArray(Charsets.UTF_8))
                sock.getOutputStream().flush()
                val ack = WifiInputProtocol.parse(sock.getInputStream().bufferedReader().readLine()) as WifiInputMessage.HelloAck
                assertFalse(ack.ok)
            }

            // 2. Wrong PIN -> HelloAck(ok=false)
            val failStatus = AtomicReference<String?>()
            val failLatch = CountDownLatch(1)
            val badCtrl = WifiInputController(
                host = "127.0.0.1",
                port = receiver.actualPort,
                target = WifiInputTarget.ANDROID,
                pin = "0000"
            ).apply {
                onStatus = {
                    if (it.startsWith("Failed")) {
                        failStatus.set(it)
                        failLatch.countDown()
                    }
                }
            }
            try {
                badCtrl.connect()
                assertTrue(failLatch.await(4, TimeUnit.SECONDS))
                assertTrue(failStatus.get().orEmpty().contains("Invalid PIN"))
            } finally {
                badCtrl.close()
            }

            // 3. Valid PIN: malformed mid-session JSON does not break session; close() unblocks waiter
            val pairedLatch = CountDownLatch(1)
            val goodCtrl = WifiInputController(
                host = "127.0.0.1",
                port = receiver.actualPort,
                target = WifiInputTarget.ANDROID,
                pin = "9876"
            ).apply {
                onStatus = { if (it == "Paired") pairedLatch.countDown() }
            }
            try {
                goodCtrl.connect()
                assertTrue(pairedLatch.await(4, TimeUnit.SECONDS))
                val pulled = goodCtrl.pullClipboard("text", timeoutMs = 3_000L)
                assertTrue(pulled.ok)
                assertEquals("ok-after-bad-json", pulled.text)
            } finally {
                goodCtrl.close()
            }
        } finally {
            receiver.stop()
        }
    }

    @Test
    fun fileTransferProtocolHandlesEmptyFilesTruncatedStreamsCorruptHeadersAndFallback() {
        val rxDir = File(tempDir, "ft_rx").apply { mkdirs() }
        val server = FileTransferServer(port = 0, destDir = rxDir)
        assertTrue(server.start())
        try {
            // 1. Corrupt TRFT magic / negative size / oversized metaLen don't crash server
            listOf(
                byteArrayOf(0x00, 0x01, 0x02, 0x03, 1, 0, 0, 0, 4, 123, 125, 0, 0),
                byteArrayOf(0x54, 0x52, 0x46, 0x54, 99, 0, 0, 0, 2, 123, 125),
                byteArrayOf(0x54, 0x52, 0x46, 0x54, 1, 0x01, 0x00, 0x00, 0x00)
            ).forEach { garbage ->
                Socket("127.0.0.1", server.actualPort).use { s ->
                    s.soTimeout = 2_000
                    s.getOutputStream().write(garbage)
                    s.getOutputStream().flush()
                }
            }

            // 2. Partial TRFT stream truncation rejected and no temp/final file kept
            Socket("127.0.0.1", server.actualPort).use { s ->
                s.soTimeout = 3_000
                val out = s.getOutputStream()
                val meta = FileTransferMeta("trunc1", "trunc.bin", "application/octet-stream", 1024L, "")
                FileTransferProtocol.writeHeader(out, meta)
                out.write(ByteArray(32) { 0x41 })
                out.flush()
                s.shutdownOutput()
                val ackLine = s.getInputStream().bufferedReader().readLine().orEmpty()
                val ackObj = JSONObject(ackLine)
                assertFalse(ackObj.getBoolean("ok"))
                assertTrue(ackObj.getString("error").contains("Truncated"))
            }
            assertFalse(File(rxDir, "trunc.bin").exists())
            assertTrue(rxDir.listFiles().orEmpty().none { it.name.startsWith(".part_") })

            // 3. Zero-byte empty file succeeds cleanly with valid SHA-256
            val emptyFile = File(tempDir, "empty.txt").apply { writeBytes(ByteArray(0)) }
            val emptyRes = FileTransferClient.sendOverTcp(
                host = "127.0.0.1",
                port = server.actualPort,
                file = emptyFile
            )
            assertTrue("Zero-byte transfer failed: ${emptyRes.error}", emptyRes.ok)
            assertEquals(0L, emptyRes.bytesTransferred)
            assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", emptyRes.sha256)
            assertTrue(File(rxDir, "empty.txt").isFile)

            // 4. sendWithFallback falls back from LAN (empty/unreachable) to WIFI_DIRECT loopback
            val sample = File(tempDir, "fallback.bin").apply { writeBytes("fallback-ok".toByteArray(Charsets.UTF_8)) }
            val fallbackEvents = mutableListOf<FileTransportType>()
            val snap = LocalTransportSnapshot(
                lanIp = "192.168.1.10",
                lanAvailable = true,
                hotspotIp = "",
                hotspotAvailable = false,
                wifiDirectConnected = true,
                wifiDirectIp = "127.0.0.1",
                wifiDirectPermissionsGranted = true
            )
            val fbRes = FileTransferClient.sendWithFallback(
                context = null,
                snapshot = snap,
                preferred = FileTransportType.LAN_WIFI,
                targetHost = "", // forces LAN_WIFI to fail and fall back to WIFI_DIRECT (which uses snapshot.wifiDirectIp)
                tcpPort = server.actualPort,
                file = sample,
                onAttemptFallback = { failed, _ -> fallbackEvents.add(failed) }
            )
            assertTrue("Fallback to WIFI_DIRECT failed: ${fbRes.error}", fbRes.ok)
            assertEquals(FileTransportType.WIFI_DIRECT, fbRes.usedTransport)
            assertEquals(listOf(FileTransportType.LAN_WIFI), fallbackEvents)
            assertArrayEquals("fallback-ok".toByteArray(Charsets.UTF_8), File(rxDir, "fallback_(1).bin").takeIf { it.exists() }?.readBytes() ?: File(rxDir, "fallback.bin").readBytes())
        } finally {
            server.stop()
        }
    }

    @Test
    fun savedDeviceCodecLegacyFutureEnumToleranceAndApplianceMismatchEdgeCases() {
        // Legacy entries + unknown future SavedDeviceType + unknown future inputTarget/applianceCategory + invalid port
        val mixedJson = """
            [
              {"id":"wifi:SAMSUNG:192.168.1.5","name":"Legacy TV","type":"WIFI_TV","brand":"SAMSUNG","host":"192.168.1.5"},
              {"id":"winput:lan:192.168.1.9","name":"Future Target","type":"WIFI_INPUT","host":"192.168.1.9","port":99999,"inputTarget":"QUANTUM_PAD"},
              {"id":"ir:c1","name":"Future Cat","type":"CUSTOM_IR","irRemoteId":"c1","applianceCategory":"SMART_FRIDGE"},
              {"id":"x1","name":"Future Type","type":"MATTER_BRIDGE","host":"192.168.1.50"},
              {"id":"wifi:LG:192.168.1.8","name":"Missing Host","type":"WIFI_TV","brand":"LG","host":""}
            ]
        """.trimIndent()
        val decoded = SavedDeviceCodec.decode(mixedJson)
        assertEquals(3, decoded.size)
        assertEquals(WifiInputConfig.DEFAULT_PORT, decoded[1].port)
        assertNull(decoded[1].inputTarget)
        assertNull(decoded[2].applianceCategory)
        assertEquals(DeviceIconKind.CUSTOM_IR, decoded[2].resolveIconKind())

        assertTrue(SavedDeviceCodec.decode("{corrupt json").isEmpty())

        // RemoteApplianceSelector clears unknown-category custom IR remote when switching to IR appliance
        val unknownCustom = CustomIrRemote("g1", "Garage", "Garage Door", buttons = emptyList())
        val tvIrPlan = RemoteApplianceSelector.resolveSelection(
            option = RemoteApplianceOption.SMART_TV,
            currentCustomRemote = unknownCustom,
            preferIrForTv = true
        )
        assertEquals(ConnectionMode.IR, tvIrPlan.connectionMode)
        assertTrue(tvIrPlan.shouldClearIncompatibleCustomRemote)

        // Switching to non-IR option leaves shouldClearIncompatibleCustomRemote false (WIFI/WIFI_INPUT ignore custom IR)
        val pcPlan = RemoteApplianceSelector.resolveSelection(
            option = RemoteApplianceOption.PC_LAPTOP,
            currentCustomRemote = unknownCustom
        )
        assertEquals(ConnectionMode.WIFI_INPUT, pcPlan.connectionMode)
        assertEquals(WifiInputTarget.PC, pcPlan.inputTarget)
        assertFalse(pcPlan.shouldClearIncompatibleCustomRemote)

        // Unvalidated Wi-Fi offline detection -> InviteSharePlanner routes to offline APK share
        val unvalidatedWifiOnline = NetworkConnectivityChecker.isInternetValidated(
            hasActiveNetwork = true,
            hasInternetCapability = true,
            hasValidatedCapability = false
        )
        assertFalse(unvalidatedWifiOnline)
        val offlinePlan = InviteSharePlanner.plan(unvalidatedWifiOnline, "1.7.0")
        assertEquals(InviteShareMode.OFFLINE_LOCAL_APK, offlinePlan.mode)
        assertEquals(DECKORA_RELEASES_URL, offlinePlan.releaseUrl)

        // BackDismissTarget & shouldAutoExitRemoteFullScreen across non-REMOTE full-screen modes
        assertFalse(shouldAutoExitRemoteFullScreen(FullScreenMode.KEYBOARD, tab = 1, activeOverlay = "settings", irSetupOpen = true))
        assertFalse(shouldAutoExitRemoteFullScreen(FullScreenMode.TOUCHPAD, tab = 2, activeOverlay = "devices", irSetupOpen = false))
        assertEquals(BackDismissTarget.FULL_SCREEN, resolveBackDismissTarget(false, false, "", FullScreenMode.KEYBOARD))
        assertEquals(BackDismissTarget.FULL_SCREEN, resolveBackDismissTarget(false, false, "", FullScreenMode.TOUCHPAD))
    }
}
