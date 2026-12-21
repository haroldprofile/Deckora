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
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ClipboardAndFileTransferTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("deckora_test_").toFile()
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
    fun wifiInputProtocolRoundTripsCapabilitiesClipboardAndFileMessages() {
        val sampleImgBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        val sampleImgB64 = Base64.getEncoder().encodeToString(sampleImgBytes)
        val chunk128Kb = ByteArray(WifiInputConfig.MAX_FILE_CHUNK_BYTES) { (it % 251).toByte() }
        val chunk128KbB64 = Base64.getEncoder().encodeToString(chunk128Kb)

        val messages = listOf(
            WifiInputMessage.HelloAck(
                ok = true,
                name = "Desk-PC",
                platform = "windows",
                error = "",
                capabilities = listOf(
                    WifiInputConfig.CAP_CLIPBOARD_TEXT,
                    WifiInputConfig.CAP_CLIPBOARD_IMAGE,
                    WifiInputConfig.CAP_SCREENSHOT_PULL,
                    WifiInputConfig.CAP_FILE_TRANSFER
                )
            ),
            WifiInputMessage.ClipboardSet(
                mime = "text/plain",
                text = "Hello Deckora",
                sha256 = "abc123"
            ),
            WifiInputMessage.ClipboardSet(
                mime = "image/png",
                imageBase64 = sampleImgB64,
                sha256 = "def456"
            ),
            WifiInputMessage.ClipboardGet("text"),
            WifiInputMessage.ClipboardGet("image"),
            WifiInputMessage.ClipboardGet("any"),
            WifiInputMessage.ScreenshotGet("pc"),
            WifiInputMessage.ScreenshotGet("phone"),
            WifiInputMessage.ClipboardData(
                ok = true,
                mime = "image/jpeg",
                imageBase64 = sampleImgB64,
                source = "pc_screenshot",
                timestampMs = 1_700_000_000_000L
            ),
            WifiInputMessage.ClipboardData(
                ok = false,
                error = "Clipboard empty"
            ),
            WifiInputMessage.FileOffer(
                transferId = "tx01",
                fileName = "report.pdf",
                mimeType = "application/pdf",
                sizeBytes = 2048L,
                sha256 = "0123456789abcdef",
                chunkSize = 65_536,
                httpUrl = "http://192.168.1.10:8080/download/file?id=tx01"
            ),
            WifiInputMessage.FileAccept(
                transferId = "tx01",
                accepted = true,
                streamPort = 50008,
                reason = ""
            ),
            WifiInputMessage.FileAccept(
                transferId = "tx02",
                accepted = false,
                streamPort = 0,
                reason = "Declined"
            ),
            WifiInputMessage.FileChunk(
                transferId = "tx01",
                seq = 0,
                offset = 0L,
                dataBase64 = chunk128KbB64
            ),
            WifiInputMessage.FileComplete(
                transferId = "tx01",
                ok = true,
                sha256 = "0123456789abcdef",
                error = ""
            )
        )

        messages.forEach { msg ->
            val encoded = WifiInputProtocol.encode(msg)
            assertFalse("NDJSON line must not contain \\n", encoded.contains('\n'))
            val parsed = WifiInputProtocol.parse(encoded)
            assertEquals("Round-trip mismatch for $msg", msg, parsed)
        }

        // Legacy HelloAck without capabilities parses as emptyList()
        val legacyAckJson = """{"type":"hello_ack","ok":true,"name":"LegacyPC","platform":"windows","error":""}"""
        val legacyAck = WifiInputProtocol.parse(legacyAckJson) as WifiInputMessage.HelloAck
        assertTrue(legacyAck.ok)
        assertEquals(emptyList<String>(), legacyAck.capabilities)
    }

    @Test
    fun protocolRejectsOversizedPayloadsAndSanitizesTraversalPaths() {
        // Oversized clipboard image base64 (> 144 KB decoded or > MAX_CLIPBOARD_IMAGE_BASE64_CHARS)
        val oversizedImgBytes = ByteArray(WifiInputConfig.MAX_CLIPBOARD_IMAGE_BYTES + 1) { 0x2A }
        val oversizedImgB64 = Base64.getEncoder().encodeToString(oversizedImgBytes)
        val oversizedClipJson = JSONObject()
            .put("type", "clipboard_set")
            .put("mime", "image/png")
            .put("imageBase64", oversizedImgB64)
            .toString()
        assertNull(WifiInputProtocol.parse(oversizedClipJson))

        val oversizedDataJson = JSONObject()
            .put("type", "clipboard_data")
            .put("ok", true)
            .put("mime", "image/jpeg")
            .put("imageBase64", "A".repeat(WifiInputConfig.MAX_CLIPBOARD_IMAGE_BASE64_CHARS + 4))
            .toString()
        assertNull(WifiInputProtocol.parse(oversizedDataJson))

        // Oversized FileChunk (> 128 KB raw)
        val oversizedChunkBytes = ByteArray(WifiInputConfig.MAX_FILE_CHUNK_BYTES + 1) { 0x55 }
        val oversizedChunkB64 = Base64.getEncoder().encodeToString(oversizedChunkBytes)
        val oversizedChunkJson = JSONObject()
            .put("type", "file_chunk")
            .put("transferId", "tx1")
            .put("seq", 0)
            .put("offset", 0)
            .put("dataBase64", oversizedChunkB64)
            .toString()
        assertNull(WifiInputProtocol.parse(oversizedChunkJson))

        // Invalid base64 / negative seq
        assertNull(WifiInputProtocol.parse("""{"type":"file_chunk","transferId":"tx1","seq":0,"offset":0,"dataBase64":"!!!"}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"file_chunk","transferId":"tx1","seq":-1,"offset":0,"dataBase64":"AQID"}"""))

        // Path traversal & special characters sanitization
        assertEquals("passwd", WifiInputProtocol.sanitizeFileName("../../etc/passwd"))
        assertEquals("win.ini", WifiInputProtocol.sanitizeFileName("..\\..\\Windows\\System32\\win.ini"))
        assertEquals("deckora_file", WifiInputProtocol.sanitizeFileName(".."))
        assertEquals("deckora_file", WifiInputProtocol.sanitizeFileName("   "))
        assertEquals("my_file_.txt", WifiInputProtocol.sanitizeFileName("my:file?.txt"))

        val offerWithTraversal = WifiInputProtocol.parse(
            """{"type":"file_offer","transferId":"tx9","fileName":"../../secret/notes.txt","sizeBytes":12}"""
        ) as WifiInputMessage.FileOffer
        assertEquals("notes.txt", offerWithTraversal.fileName)
    }

    @Test
    fun clipboardSyncPlannerCoversCapabilitiesAndZeroDesktopFallbacks() {
        val hubUrl = "http://192.168.1.20:8080/clipboard"
        val modernCaps = setOf(
            WifiInputConfig.CAP_CLIPBOARD_TEXT,
            WifiInputConfig.CAP_CLIPBOARD_IMAGE,
            WifiInputConfig.CAP_SCREENSHOT_PULL
        )

        // Push text
        val pushModern = ClipboardSyncPlanner.planPushText("hi", peerConnected = true, peerCapabilities = modernCaps, hubUrl = hubUrl)
        assertTrue(pushModern is ClipboardPushPlan.SendProtocolClipboard)

        val pushLegacyPeer = ClipboardSyncPlanner.planPushText("hi", peerConnected = true, peerCapabilities = emptySet(), hubUrl = hubUrl)
        assertTrue(pushLegacyPeer is ClipboardPushPlan.FallbackTextAndWebHub)
        assertEquals(hubUrl, (pushLegacyPeer as ClipboardPushPlan.FallbackTextAndWebHub).hubUrl)

        val pushBtOnly = ClipboardSyncPlanner.planPushText("hi", peerConnected = false, peerCapabilities = emptySet(), bluetoothConnected = true, hubUrl = hubUrl)
        assertTrue(pushBtOnly is ClipboardPushPlan.FallbackBluetoothText)

        val pushWebHubOnly = ClipboardSyncPlanner.planPushText("hi", peerConnected = false, peerCapabilities = emptySet(), bluetoothConnected = false, hubUrl = hubUrl)
        assertTrue(pushWebHubOnly is ClipboardPushPlan.StageWebHubOnly)

        // Push image within vs exceeding 144 KB NDJSON cap
        val smallImg = ByteArray(1024) { 1 }
        val bigImg = ByteArray(WifiInputConfig.MAX_CLIPBOARD_IMAGE_BYTES + 10) { 2 }
        assertTrue(
            ClipboardSyncPlanner.planPushImage(smallImg, "image/png", peerConnected = true, peerCapabilities = modernCaps, hubUrl = hubUrl)
                is ClipboardPushPlan.SendProtocolClipboard
        )
        assertTrue(
            ClipboardSyncPlanner.planPushImage(bigImg, "image/png", peerConnected = true, peerCapabilities = modernCaps, hubUrl = hubUrl)
                is ClipboardPushPlan.StageWebHubOnly
        )
        assertTrue(
            ClipboardSyncPlanner.planPushImage(smallImg, "image/png", peerConnected = true, peerCapabilities = emptySet(), hubUrl = hubUrl)
                is ClipboardPushPlan.StageWebHubOnly
        )

        // Pull text & screenshot: capability-present vs capability-absent fallback without hanging
        val pullTextModern = ClipboardSyncPlanner.planPullText(peerConnected = true, peerCapabilities = modernCaps, hubUrl = hubUrl)
        assertEquals(ClipboardPullPlan.RequestProtocol("text"), pullTextModern)

        val pullTextLegacy = ClipboardSyncPlanner.planPullText(peerConnected = true, peerCapabilities = emptySet(), hubUrl = hubUrl)
        assertTrue(pullTextLegacy is ClipboardPullPlan.FallbackToWebHub)
        assertEquals(hubUrl, (pullTextLegacy as ClipboardPullPlan.FallbackToWebHub).hubUrl)

        val pullShotModern = ClipboardSyncPlanner.planPullScreenshot("pc", peerConnected = true, peerCapabilities = modernCaps, hubUrl = hubUrl)
        assertEquals(ClipboardPullPlan.RequestProtocol("pc"), pullShotModern)

        val pullShotLegacy = ClipboardSyncPlanner.planPullScreenshot("pc", peerConnected = true, peerCapabilities = emptySet(), hubUrl = hubUrl)
        assertTrue(pullShotLegacy is ClipboardPullPlan.FallbackToWebHub)
        assertTrue((pullShotLegacy as ClipboardPullPlan.FallbackToWebHub).triggerPcSnip)

        val pullShotDisconnected = ClipboardSyncPlanner.planPullScreenshot("pc", peerConnected = false, peerCapabilities = emptySet(), hubUrl = hubUrl)
        assertTrue(pullShotDisconnected is ClipboardPullPlan.FallbackToWebHub)
        assertFalse((pullShotDisconnected as ClipboardPullPlan.FallbackToWebHub).triggerPcSnip)
    }

    @Test
    fun androidInputReceiverLoopbackAdvertisesCapabilitiesAndHandlesClipboardAndScreenshot() {
        val capturedClipSet = AtomicReference<WifiInputMessage.ClipboardSet?>()
        val capturedOffer = AtomicReference<WifiInputMessage.FileOffer?>()
        val receiver = AndroidInputReceiver(
            port = 0,
            deviceNameProvider = { "Pixel-Test" },
            sinkProvider = { null },
            capabilitiesProvider = {
                AndroidInputReceiver.DEFAULT_CAPABILITIES + WifiInputConfig.CAP_SCREENSHOT_PULL
            },
            onClipboardSet = { msg ->
                capturedClipSet.set(msg)
                WifiInputMessage.CommandResultMsg(ok = true, action = "clipboard_set", message = "Updated")
            },
            onClipboardGet = { req ->
                WifiInputMessage.ClipboardData(
                    ok = true,
                    mime = "text/plain",
                    text = "from-phone-${req.kind}",
                    source = "phone"
                )
            },
            onScreenshotGet = { req ->
                val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
                WifiInputMessage.ClipboardData(
                    ok = true,
                    mime = "image/png",
                    imageBase64 = Base64.getEncoder().encodeToString(png),
                    source = "phone:${req.source}"
                )
            },
            onFileOffer = { offer ->
                capturedOffer.set(offer)
                WifiInputMessage.FileAccept(transferId = offer.transferId, accepted = true, streamPort = 50008)
            }
        )
        assertTrue(receiver.start())

        val pairedLatch = CountDownLatch(1)
        val cmdResultLatch = CountDownLatch(1)
        val lastCmdResult = AtomicReference<WifiInputMessage.CommandResultMsg?>()
        val controller = WifiInputController(
            host = "127.0.0.1",
            port = receiver.actualPort,
            target = WifiInputTarget.ANDROID
        ).apply {
            onStatus = { if (it == "Paired") pairedLatch.countDown() }
            onCommandResult = {
                lastCmdResult.set(it)
                cmdResultLatch.countDown()
            }
        }

        try {
            controller.connect()
            assertTrue("Controller should pair with AndroidInputReceiver", pairedLatch.await(4, TimeUnit.SECONDS))
            assertTrue(controller.hasCapability(WifiInputConfig.CAP_CLIPBOARD_TEXT))
            assertTrue(controller.hasCapability(WifiInputConfig.CAP_CLIPBOARD_IMAGE))
            assertTrue(controller.hasCapability(WifiInputConfig.CAP_SCREENSHOT_PULL))
            assertTrue(controller.hasCapability(WifiInputConfig.CAP_FILE_TRANSFER))

            assertEquals(SendResult.Ok, controller.sendClipboardSet(mime = "text/plain", text = "Hello Phone"))
            assertTrue(cmdResultLatch.await(3, TimeUnit.SECONDS))
            assertTrue(lastCmdResult.get()?.ok == true)
            assertEquals("Hello Phone", capturedClipSet.get()?.text)

            val pulledClip = controller.pullClipboard("text", timeoutMs = 3_000L)
            assertTrue(pulledClip.ok)
            assertEquals("from-phone-text", pulledClip.text)

            val pulledShot = controller.pullScreenshot("phone", timeoutMs = 3_000L)
            assertTrue(pulledShot.ok)
            assertEquals("image/png", pulledShot.mime)
            assertEquals("phone:phone", pulledShot.source)

            val accept = controller.awaitFileAccept("tx-loop", timeoutMs = 3_000L) {
                controller.sendFileOffer(
                    WifiInputMessage.FileOffer(
                        transferId = "tx-loop",
                        fileName = "../../evil.txt",
                        sizeBytes = 10L
                    )
                )
            }
            assertNotNull(accept)
            assertTrue(accept!!.accepted)
            assertEquals("evil.txt", capturedOffer.get()?.fileName)
        } finally {
            controller.close()
            receiver.stop()
        }

        // Background restriction / unconfigured handler error path
        val restrictedReceiver = AndroidInputReceiver(
            port = 0,
            deviceNameProvider = { "Bg-Phone" },
            sinkProvider = { null }
        )
        assertTrue(restrictedReceiver.start())
        val restrictedPaired = CountDownLatch(1)
        val ctrl2 = WifiInputController(
            host = "127.0.0.1",
            port = restrictedReceiver.actualPort,
            target = WifiInputTarget.ANDROID
        ).apply {
            onStatus = { if (it == "Paired") restrictedPaired.countDown() }
        }
        try {
            ctrl2.connect()
            assertTrue(restrictedPaired.await(4, TimeUnit.SECONDS))
            val bgClip = ctrl2.pullClipboard("text", timeoutMs = 3_000L)
            assertFalse(bgClip.ok)
            assertEquals(AndroidClipboardBridge.BACKGROUND_CLIPBOARD_ERROR, bgClip.error)

            // ScreenshotGet when peer didn't advertise screenshot_pull falls back cleanly without hanging
            val bgShot = ctrl2.pullScreenshot("phone", timeoutMs = 3_000L)
            assertFalse(bgShot.ok)
            assertTrue(bgShot.error.contains("Web Hub"))
        } finally {
            ctrl2.close()
            restrictedReceiver.stop()
        }
    }

    @Test
    fun mjpegHttpServerSupportsClipboardFileUploadDownloadApkAndAccessControl() {
        val ac = HubAccessController(initialMode = HubAccessMode.PUBLIC, initialPin = "123456")
        val uploadDir = File(tempDir, "uploads").apply { mkdirs() }
        val stagedDir = File(tempDir, "staged").apply { mkdirs() }
        val fakeApk = File(tempDir, "Deckora-test.apk").apply {
            writeBytes("FAKE_APK_PAYLOAD_1234567890".toByteArray(Charsets.UTF_8))
        }
        val stagedPayload = "Staged local file content 12345".toByteArray(Charsets.UTF_8)
        val stagedFile = File(stagedDir, "hello.txt").apply { writeBytes(stagedPayload) }
        val stagedEntry = WebHubFileRegistry.stageFile(stagedFile, stagedDir, "hello.txt", "text/plain")

        val freePort = ServerSocket(0).use { it.localPort }
        val server = MjpegHttpServer(
            port = freePort,
            accessController = ac,
            uploadDirProvider = { uploadDir },
            apkFileProvider = { fakeApk }
        )
        assertTrue(server.start())
        try {
            // 1. POST /api/clipboard (JSON text) + GET /api/clipboard
            val postClip = URL("http://127.0.0.1:$freePort/api/clipboard").openConnection() as HttpURLConnection
            postClip.requestMethod = "POST"
            postClip.doOutput = true
            postClip.setRequestProperty("Content-Type", "application/json")
            val clipBody = """{"mime":"text/plain","text":"Synced via HTTP","source":"Laptop"}""".toByteArray(Charsets.UTF_8)
            postClip.setFixedLengthStreamingMode(clipBody.size)
            postClip.outputStream.use { it.write(clipBody) }
            assertEquals(200, postClip.responseCode)
            postClip.disconnect()

            val getClip = URL("http://127.0.0.1:$freePort/api/clipboard").openConnection() as HttpURLConnection
            assertEquals(200, getClip.responseCode)
            val clipJson = JSONObject(getClip.inputStream.bufferedReader().readText())
            assertTrue(clipJson.getBoolean("ok"))
            assertEquals("text/plain", clipJson.getString("mime"))
            assertEquals("Synced via HTTP", clipJson.getString("text"))
            getClip.disconnect()

            // 2. Oversized POST /api/clipboard -> 413 Payload Too Large (checked via raw socket before body)
            Socket("127.0.0.1", freePort).use { sock ->
                val oversizedLen = WebHubClipboardStore.MAX_HTTP_CLIPBOARD_BYTES + 1
                val req = "POST /api/clipboard HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:$freePort\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: $oversizedLen\r\n" +
                    "Connection: close\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()
                val statusLine = sock.getInputStream().bufferedReader().readLine()
                assertTrue("Expected 413 status, got: $statusLine", statusLine.contains("413"))
            }

            // 3. POST /api/upload with ../ traversal attempt -> sanitized inside uploadDir
            val uploadBytes = "Upload payload ABCXYZ".toByteArray(Charsets.UTF_8)
            val upConn = URL("http://127.0.0.1:$freePort/api/upload?filename=../../outside/evil.txt").openConnection() as HttpURLConnection
            upConn.requestMethod = "POST"
            upConn.doOutput = true
            upConn.setRequestProperty("Content-Type", "text/plain")
            upConn.setFixedLengthStreamingMode(uploadBytes.size)
            upConn.outputStream.use { it.write(uploadBytes) }
            assertEquals(200, upConn.responseCode)
            val upResp = JSONObject(upConn.inputStream.bufferedReader().readText())
            upConn.disconnect()
            assertTrue(upResp.getBoolean("ok"))
            assertEquals("evil.txt", upResp.getString("fileName"))
            assertTrue(File(uploadDir, "evil.txt").isFile)
            assertFalse(File(tempDir, "outside/evil.txt").exists())

            // 4. GET /download/file?id=...
            val dlConn = URL("http://127.0.0.1:$freePort/download/file?id=${stagedEntry.id}").openConnection() as HttpURLConnection
            assertEquals(200, dlConn.responseCode)
            assertArrayEquals(stagedPayload, dlConn.inputStream.readBytes())
            dlConn.disconnect()

            // Path traversal guard on staged file pointing outside its baseDir -> 403
            val escapedFile = File(tempDir, "escaped.txt").apply { writeText("secret") }
            val escapedEntry = WebHubFileRegistry.stageFile(escapedFile, stagedDir, "escaped.txt", "text/plain")
            val traversalDl = URL("http://127.0.0.1:$freePort/download/file?id=${escapedEntry.id}").openConnection() as HttpURLConnection
            assertEquals(403, traversalDl.responseCode)
            traversalDl.disconnect()

            // 5. GET /download/deckora.apk
            val apkConn = URL("http://127.0.0.1:$freePort/download/deckora.apk").openConnection() as HttpURLConnection
            assertEquals(200, apkConn.responseCode)
            assertEquals("application/vnd.android.package-archive", apkConn.getHeaderField("Content-Type"))
            assertArrayEquals(fakeApk.readBytes(), apkConn.inputStream.readBytes())
            apkConn.disconnect()

            // 6. VIEW_ONLY access control -> GET allowed (200), POST /api/clipboard & /api/upload rejected (403)
            ac.setPermission("127.0.0.1", ClientPermission.VIEW_ONLY)

            val viewClipGet = URL("http://127.0.0.1:$freePort/api/clipboard").openConnection() as HttpURLConnection
            assertEquals(200, viewClipGet.responseCode)
            viewClipGet.disconnect()

            val viewClipPost = URL("http://127.0.0.1:$freePort/api/clipboard").openConnection() as HttpURLConnection
            viewClipPost.requestMethod = "POST"
            viewClipPost.doOutput = true
            viewClipPost.setFixedLengthStreamingMode(clipBody.size)
            viewClipPost.outputStream.use { it.write(clipBody) }
            assertEquals(403, viewClipPost.responseCode)
            viewClipPost.disconnect()

            val viewUploadPost = URL("http://127.0.0.1:$freePort/api/upload?filename=test.txt").openConnection() as HttpURLConnection
            viewUploadPost.requestMethod = "POST"
            viewUploadPost.doOutput = true
            viewUploadPost.setFixedLengthStreamingMode(uploadBytes.size)
            viewUploadPost.outputStream.use { it.write(uploadBytes) }
            assertEquals(403, viewUploadPost.responseCode)
            viewUploadPost.disconnect()
        } finally {
            server.stop()
        }
    }

    @Test
    fun fileTransferTransportSelectorPrioritizesFastestAndHandlesFallbacks() {
        val allAvailable = LocalTransportSnapshot(
            lanIp = "192.168.1.50",
            lanAvailable = true,
            hotspotIp = "192.168.43.1",
            hotspotAvailable = true,
            wifiDirectConnected = true,
            wifiDirectIp = "192.168.49.1",
            wifiDirectPermissionsGranted = true,
            bluetoothAvailable = true,
            bluetoothEnabled = true,
            bluetoothPairedTargetAddress = "AA:BB:CC:DD:EE:FF",
            bluetoothPermissionsGranted = true
        )

        // Exact priority order: LAN_WIFI > HOTSPOT > WIFI_DIRECT > BLUETOOTH
        assertEquals(
            listOf(
                FileTransportType.LAN_WIFI,
                FileTransportType.HOTSPOT,
                FileTransportType.WIFI_DIRECT,
                FileTransportType.BLUETOOTH
            ),
            FileTransferTransportSelector.selectOrderedTransports(allAvailable)
        )

        // Preferred override puts chosen available transport first while keeping fallback order
        assertEquals(
            listOf(
                FileTransportType.BLUETOOTH,
                FileTransportType.LAN_WIFI,
                FileTransportType.HOTSPOT,
                FileTransportType.WIFI_DIRECT
            ),
            FileTransferTransportSelector.selectOrderedTransports(allAvailable, preferred = FileTransportType.BLUETOOTH)
        )

        // Missing permissions or unavailable transports fall back cleanly
        val noLanOrP2pPerms = allAvailable.copy(
            lanAvailable = false,
            lanIp = "",
            wifiDirectPermissionsGranted = false
        )
        assertEquals(
            listOf(FileTransportType.HOTSPOT, FileTransportType.BLUETOOTH),
            FileTransferTransportSelector.selectOrderedTransports(noLanOrP2pPerms, preferred = FileTransportType.WIFI_DIRECT)
        )

        // Bluetooth only when Wi-Fi, Hotspot, and Wi-Fi Direct are unavailable
        val btOnly = LocalTransportSnapshot(
            bluetoothAvailable = true,
            bluetoothEnabled = true,
            bluetoothPairedTargetAddress = "11:22:33:44:55:66",
            bluetoothPermissionsGranted = true
        )
        assertEquals(listOf(FileTransportType.BLUETOOTH), FileTransferTransportSelector.selectOrderedTransports(btOnly))

        // Unusable snapshot returns empty list and actionable diagnostics
        val noneAvailable = LocalTransportSnapshot(
            wifiDirectPermissionsGranted = false,
            bluetoothAvailable = true,
            bluetoothEnabled = false,
            bluetoothPermissionsGranted = true
        )
        assertTrue(FileTransferTransportSelector.selectOrderedTransports(noneAvailable).isEmpty())
        val reason = FileTransferTransportSelector.describeUnavailableReason(noneAvailable)
        assertTrue(reason.contains("Wi-Fi") || reason.contains("Hotspot"))
        assertTrue(reason.contains("permission"))
        assertTrue(reason.contains("Bluetooth"))
    }

    @Test
    fun fileTransferServerAndClientLoopbackTrftStreamVerifiesSha256AndCancellation() {
        val receiveDir = File(tempDir, "rx").apply { mkdirs() }
        val receivedLatch = CountDownLatch(1)
        val serverResult = AtomicReference<FileTransferResult?>()

        val server = FileTransferServer(
            port = 0,
            destDir = receiveDir,
            onFileReceived = { res ->
                serverResult.set(res)
                receivedLatch.countDown()
            }
        )
        assertTrue(server.start())
        try {
            // 1. Multi-chunk 160 KB file transfer + SHA-256 verification + progress callbacks
            val srcBytes = ByteArray(160 * 1024) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
            val expectedSha = FileTransferProtocol.sha256Hex(srcBytes.inputStream())
            val srcFile = File(tempDir, "sample_video.bin").apply { writeBytes(srcBytes) }

            val progressUpdates = mutableListOf<TransferProgress>()
            val clientRes = FileTransferClient.sendOverTcp(
                host = "127.0.0.1",
                port = server.actualPort,
                file = srcFile,
                fileName = "../../sample_video.bin",
                transportLabel = FileTransportType.LAN_WIFI.label,
                usedTransport = FileTransportType.LAN_WIFI,
                onProgress = { progressUpdates.add(it) }
            )

            assertTrue("Client transfer failed: ${clientRes.error}", clientRes.ok)
            assertEquals(srcBytes.size.toLong(), clientRes.bytesTransferred)
            assertEquals(expectedSha, clientRes.sha256)
            assertTrue(receivedLatch.await(5, TimeUnit.SECONDS))

            val rxRes = serverResult.get()
            assertNotNull(rxRes)
            assertTrue(rxRes!!.ok)
            assertEquals("sample_video.bin", rxRes.fileName)
            assertEquals(expectedSha, rxRes.sha256)
            assertNotNull(rxRes.savedFile)
            assertTrue(FileTransferProtocol.isPathInsideDir(receiveDir, rxRes.savedFile!!))
            assertArrayEquals(srcBytes, rxRes.savedFile!!.readBytes())
            assertTrue(progressUpdates.any { it.bytesTransferred > 0L && !it.completed })
            assertTrue(progressUpdates.last().completed)
            assertEquals(1f, progressUpdates.last().fraction, 0.001f)

            // 2. Cancellation via AtomicBoolean inside onProgress aborts cleanly
            val cancelled = AtomicBoolean(false)
            val cancelRes = FileTransferClient.sendOverTcp(
                host = "127.0.0.1",
                port = server.actualPort,
                file = srcFile,
                cancelled = cancelled,
                onProgress = { prog ->
                    if (prog.bytesTransferred > 0L) {
                        cancelled.set(true)
                    }
                }
            )
            assertFalse(cancelRes.ok)
            assertTrue(cancelRes.error.contains("cancelled", ignoreCase = true))

            // 3. Corrupt SHA-256 over raw TRFT stream is rejected by server
            Socket("127.0.0.1", server.actualPort).use { sock ->
                val out = BufferedOutputStream(sock.getOutputStream())
                val inp = BufferedInputStream(sock.getInputStream())
                val badMeta = FileTransferMeta(
                    transferId = "badsha",
                    fileName = "corrupt.bin",
                    mimeType = "application/octet-stream",
                    sizeBytes = 4L,
                    sha256 = "0".repeat(64)
                )
                val resBad = FileTransferProtocol.streamSend(
                    out = out,
                    inputAck = inp,
                    meta = badMeta,
                    source = byteArrayOf(1, 2, 3, 4).inputStream(),
                    cancelled = AtomicBoolean(false)
                )
                assertFalse(resBad.ok)
                assertTrue(resBad.error.contains("SHA-256 mismatch"))
                assertFalse(File(receiveDir, "corrupt.bin").exists())
            }
        } finally {
            server.stop()
        }
    }
}
