package com.harold.tvremote

import android.Manifest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Black-box acceptance suite for R1 (Wi-Fi & Wi-Fi Direct keyboard/mouse control)
 * and R2 (Phone 2 -> Phone 1 audio routing over Wi-Fi, Wi-Fi Direct, and Bluetooth).
 */
class R1R2AcceptanceTest {

    private class FakeInputEventSink(expectedCount: Int = 1) : InputEventSink {
        val events = CopyOnWriteArrayList<String>()
        val latch = CountDownLatch(expectedCount)

        private fun record(entry: String) {
            events.add(entry)
            latch.countDown()
        }

        override fun onRemoteKey(key: RemoteKey, action: String) = record("key:${key.name}:$action")
        override fun onPcKey(key: PcKey) = record("pc_key:${key.name}")
        override fun onCombo(modifiers: Int, usage: Int) = record("combo:$modifiers:$usage")
        override fun onKeyDown(modifiers: Int, usage: Int) = record("key_down:$modifiers:$usage")
        override fun onReleaseAll() = record("release_all")
        override fun onChar(ch: String, modifiers: Int) = record("char:$ch:$modifiers")
        override fun onText(text: String) = record("text:$text")
        override fun onMouseMove(dx: Int, dy: Int) = record("mouse_move:$dx:$dy")
        override fun onMouseClick(buttons: Int) = record("mouse_click:$buttons")
        override fun onMouseDown(buttons: Int) = record("mouse_down:$buttons")
        override fun onMouseUp(buttons: Int) = record("mouse_up:$buttons")
        override fun onMouseDrag(buttons: Int, dx: Int, dy: Int) = record("mouse_drag:$buttons:$dx:$dy")
        override fun onMouseScroll(delta: Int) = record("mouse_scroll:$delta")
    }

    // -------------------------------------------------------------------------
    // R1: Wi-Fi & Wi-Fi Direct Keyboard/Mouse Acceptance Tests
    // -------------------------------------------------------------------------

    @Test
    fun r1EndToEndLoopbackHandshakeKeyboardMouseAndDisconnectCleanup() {
        val sink = FakeInputEventSink(expectedCount = 16)
        val receiver = AndroidInputReceiver(
            port = 0,
            deviceNameProvider = { "Pixel Phone 1" },
            pinProvider = { "7410" },
            sinkProvider = { sink }
        )
        assertTrue("AndroidInputReceiver should bind ephemeral loopback port", receiver.start())
        val port = receiver.actualPort
        assertTrue(port > 0)

        // 1. Wrong PIN must be rejected during hello handshake
        val wrongPinLatch = CountDownLatch(1)
        val wrongPinNotices = CopyOnWriteArrayList<String>()
        var wrongPinStatus = ""
        val rejectedController = WifiInputController(
            host = "127.0.0.1",
            port = port,
            target = WifiInputTarget.ANDROID,
            pin = "0000",
            transport = WifiInputTransport.LOCAL_WIFI
        ).apply {
            onStatus = { status ->
                wrongPinStatus = status
                if (status.startsWith("Failed")) wrongPinLatch.countDown()
            }
            onNotice = { wrongPinNotices.add(it) }
        }

        // 2. Valid PIN connects, transmits full R1 keyboard + mouse suite, then cleans up on receiver stop
        val pairedLatch = CountDownLatch(1)
        val disconnectedLatch = CountDownLatch(1)
        val notices = CopyOnWriteArrayList<String>()
        val controller = WifiInputController(
            host = "127.0.0.1",
            port = port,
            target = WifiInputTarget.ANDROID,
            pin = "7410",
            transport = WifiInputTransport.WIFI_DIRECT
        ).apply {
            onStatus = { status ->
                when {
                    status == "Paired" -> pairedLatch.countDown()
                    status == "Disconnected" -> disconnectedLatch.countDown()
                }
            }
            onNotice = { notices.add(it) }
        }

        try {
            rejectedController.connect()
            assertTrue("Wrong PIN should fail handshake", wrongPinLatch.await(3, TimeUnit.SECONDS))
            assertTrue("Expected Invalid PIN status, got: $wrongPinStatus", wrongPinStatus.contains("Invalid PIN"))
            assertTrue("Expected notice on PIN failure", wrongPinNotices.any { it.contains("Invalid PIN") })

            controller.connect()
            assertTrue("Valid PIN should complete hello/hello_ack", pairedLatch.await(3, TimeUnit.SECONDS))
            assertEquals("Pixel Phone 1", controller.connectedHostName)
            assertEquals("android", controller.connectedPlatform)

            // Char (unmodified and with modifier latch), combo, and PC keys
            controller.activeModifierBits = 0
            assertEquals(SendResult.Ok, controller.sendChar('a'))
            controller.activeModifierBits = HidKeyMap.CTRL or HidKeyMap.SHIFT
            assertEquals(SendResult.Ok, controller.sendChar('Z'))
            controller.activeModifierBits = 0
            assertEquals(SendResult.Ok, controller.sendCombo(HidKeyMap.CTRL, 0x06)) // Ctrl+C
            assertEquals(SendResult.Ok, controller.sendPcKey(PcKey.ESCAPE))
            assertEquals(SendResult.Ok, controller.sendPcKey(PcKey.WIN_D))

            // Mouse move, click, multi-step drag (down -> drag -> drag -> up)
            assertEquals(SendResult.Ok, controller.moveCursor(42, -18))
            assertEquals(SendResult.Ok, controller.mouseClick(HidKeyMap.MOUSE_LEFT))
            assertEquals(SendResult.Ok, controller.mouseClick(HidKeyMap.MOUSE_RIGHT))
            controller.mouseDown(HidKeyMap.MOUSE_LEFT)
            controller.mouseDrag(HidKeyMap.MOUSE_LEFT, 15, 10)
            controller.mouseDrag(HidKeyMap.MOUSE_LEFT, 5, -4)
            controller.mouseUp()

            // Canonical mouseScroll sign: delta > 0 scrolls UP, delta < 0 scrolls DOWN
            assertEquals(SendResult.Ok, controller.mouseScroll(2))
            assertEquals(SendResult.Ok, controller.mouseScroll(-3))
            // Zero delta / zero move are no-ops that still return Ok
            assertEquals(SendResult.Ok, controller.mouseScroll(0))
            assertEquals(SendResult.Ok, controller.moveCursor(0, 0))

            // Text & RemoteKey
            assertEquals(SendResult.Ok, controller.sendText("tv"))
            assertEquals(SendResult.Ok, controller.sendKey(RemoteKey.BACK))

            assertTrue("All 16 input events should arrive at fake sink", sink.latch.await(3, TimeUnit.SECONDS))
            assertEquals(
                listOf(
                    "char:a:0",
                    "char:Z:${HidKeyMap.CTRL or HidKeyMap.SHIFT}",
                    "combo:${HidKeyMap.CTRL}:6",
                    "pc_key:ESCAPE",
                    "pc_key:WIN_D",
                    "mouse_move:42:-18",
                    "mouse_click:${HidKeyMap.MOUSE_LEFT}",
                    "mouse_click:${HidKeyMap.MOUSE_RIGHT}",
                    "mouse_down:${HidKeyMap.MOUSE_LEFT}",
                    "mouse_drag:${HidKeyMap.MOUSE_LEFT}:15:10",
                    "mouse_drag:${HidKeyMap.MOUSE_LEFT}:5:-4",
                    "mouse_up:0",
                    "mouse_scroll:2",
                    "mouse_scroll:-3",
                    "text:tv",
                    "key:BACK:tap"
                ),
                sink.events.toList()
            )

            // Disconnect cleanup: stopping receiver closes peer socket and transitions controller cleanly
            receiver.stop()
            assertFalse(receiver.isRunning)
            assertTrue("Controller should report Disconnected when receiver stops", disconnectedLatch.await(3, TimeUnit.SECONDS))
            assertTrue("Controller should emit disconnect notice", notices.any { it.contains("closed", ignoreCase = true) })
            assertTrue(
                "Post-disconnect sends must return NotSupported",
                controller.sendChar('x') is SendResult.NotSupported
            )
        } finally {
            rejectedController.close()
            controller.close()
            receiver.stop()
        }
    }

    @Test
    fun r1DiscoveryResponderIncludesAdditiveP2pAndInputFieldsOverUdpLoopback() {
        val pcReplyJson = PcDiscoveryResponder.buildReplyJson(
            deviceName = "Harold-Workstation",
            webcamPort = 0,
            audioPort = WifiAudioConfig.DEFAULT_PORT,
            webcamRunning = false,
            speakerRunning = false,
            inputPort = WifiInputConfig.DEFAULT_PORT,
            inputRunning = true,
            role = "pc",
            platform = "windows"
        )
        val parsedPc = PcDiscoveryResponder.parseReplyJson("192.168.49.1", pcReplyJson)
        assertNotNull(parsedPc)
        assertEquals("Harold-Workstation", parsedPc!!.name)
        assertEquals(WifiInputConfig.DEFAULT_PORT, parsedPc.inputPort)
        assertTrue(parsedPc.inputRunning)
        assertEquals("pc", parsedPc.role)
        assertEquals("windows", parsedPc.platform)

        // Backward compatibility: legacy JSON without additive inputPort/inputRunning/role/platform fields
        val legacyJson = """{"app":"TvRemote","name":"LegacyPhone","webcam":8080,"audio":50005,"webcamRunning":true,"speakerRunning":false}"""
        val parsedLegacy = PcDiscoveryResponder.parseReplyJson("10.0.0.5", legacyJson)
        assertNotNull(parsedLegacy)
        assertEquals(WifiInputConfig.DEFAULT_PORT, parsedLegacy!!.inputPort)
        assertFalse(parsedLegacy.inputRunning)
        assertEquals("phone", parsedLegacy.role)
        assertEquals("android", parsedLegacy.platform)

        // Directed broadcast target collection always includes target host
        val targets = PcDiscoveryResponder.collectBroadcastTargets("255.255.255.255")
        assertTrue(targets.any { it.hostAddress == "255.255.255.255" })

        // Actual UDP loopback probe -> responder -> scanPeers
        val freePort = DatagramSocket(0).use { it.localPort }
        val responder = PcDiscoveryResponder(port = freePort) {
            PcDiscoveryResponder.buildReplyJson(
                deviceName = "P2P-Android-Target",
                webcamRunning = false,
                speakerRunning = true,
                inputPort = 50007,
                inputRunning = true,
                role = "phone",
                platform = "android"
            )
        }
        assertTrue(responder.start())
        try {
            val peers = PcDiscoveryResponder.scanPeers(
                timeoutMs = 700,
                targetHost = "127.0.0.1",
                port = freePort
            )
            assertEquals(1, peers.size)
            val peer = peers.first()
            assertEquals("127.0.0.1", peer.ip)
            assertEquals("P2P-Android-Target", peer.name)
            assertTrue(peer.speakerRunning)
            assertTrue(peer.inputRunning)
            assertEquals(50007, peer.inputPort)
            assertEquals("phone", peer.role)
            assertEquals("android", peer.platform)
        } finally {
            responder.stop()
        }
    }

    @Test
    fun r1SavedDeviceCodecAndWidgetPlannerRouteWifiInputCleanly() {
        val lanDevice = SavedDevice(
            id = SavedDevice.wifiInputId("192.168.1.50", isWifiDirect = false),
            name = "Living Room PC",
            type = SavedDeviceType.WIFI_INPUT,
            host = "192.168.1.50",
            lastUsedMs = 100L
        )
        val p2pDevice = SavedDevice(
            id = SavedDevice.wifiInputId("192.168.49.1", isWifiDirect = true),
            name = "Phone 1 P2P",
            type = SavedDeviceType.WIFI_INPUT,
            host = "192.168.49.1",
            lastUsedMs = 200L
        )
        val tvDevice = SavedDevice(
            id = SavedDevice.wifiId(Brand.SAMSUNG, "192.168.1.20"),
            name = "Samsung TV",
            type = SavedDeviceType.WIFI_TV,
            brand = Brand.SAMSUNG,
            host = "192.168.1.20"
        )

        assertEquals("winput:lan:192.168.1.50", lanDevice.id)
        assertEquals("winput:p2p:192.168.49.1", p2pDevice.id)

        val encoded = SavedDeviceCodec.encode(listOf(lanDevice, p2pDevice, tvDevice))
        val decoded = SavedDeviceCodec.decode(encoded)
        assertEquals(listOf(lanDevice, p2pDevice, tvDevice), decoded)

        // Blank host WIFI_INPUT entry is rejected by codec validation
        val invalidJson = """[{"id":"winput:lan:","name":"Broken","type":"WIFI_INPUT","host":""}]"""
        assertTrue(SavedDeviceCodec.decode(invalidJson).isEmpty())

        // WidgetCommandPlanner routes WIFI_INPUT to OpenKeyboard for TEXT_INPUT and OpenAppPrompt for key actions
        for (action in WidgetAction.values()) {
            val plan = WidgetCommandPlanner.plan(lanDevice, action)
            val expectedLan = if (action == WidgetAction.TEXT_INPUT) {
                WidgetExecutionPlan.OpenKeyboard(lanDevice)
            } else {
                WidgetExecutionPlan.OpenAppPrompt("Wi-Fi Input requires opening Deckora.", lanDevice)
            }
            assertEquals(expectedLan, plan)
            val p2pPlan = WidgetCommandPlanner.plan(p2pDevice, action)
            val expectedP2p = if (action == WidgetAction.TEXT_INPUT) {
                WidgetExecutionPlan.OpenKeyboard(p2pDevice)
            } else {
                WidgetExecutionPlan.OpenAppPrompt("Wi-Fi Input requires opening Deckora.", p2pDevice)
            }
            assertEquals(expectedP2p, p2pPlan)
        }

        // Wi-Fi Direct logic role intent + deterministic GO IP resolution
        assertEquals(15, WifiDirectLogic.groupOwnerIntentForRole(isReceiverRole = true))
        assertEquals(0, WifiDirectLogic.groupOwnerIntentForRole(isReceiverRole = false))
        assertEquals("192.168.49.1", WifiDirectLogic.resolveTargetIp(true, false, "192.168.49.1"))
        assertEquals("192.168.49.77", WifiDirectLogic.resolveTargetIp(true, true, "192.168.49.1", "192.168.49.77"))
        assertTrue(WifiDirectLogic.requiredPermissions(33).contains(Manifest.permission.NEARBY_WIFI_DEVICES))
        assertTrue(WifiDirectLogic.requiredPermissions(32).contains(Manifest.permission.ACCESS_FINE_LOCATION))
    }

    // -------------------------------------------------------------------------
    // R2: Phone 2 -> Phone 1 Audio Routing Acceptance Tests
    // -------------------------------------------------------------------------

    @Test
    fun r2RoleSourceTransportStatesAndCapturePolicyTransitions() {
        // Phone 1 (SPEAKER_OUTPUT) vs Phone 2 (AUDIO_INPUT) across source & transport options
        val phone1State = AudioBridgeState(
            role = AudioBridgeRole.SPEAKER_OUTPUT,
            transport = AudioTransport.WIFI,
            speakerRunning = true
        )
        assertEquals(AudioBridgeRole.SPEAKER_OUTPUT, phone1State.role)
        assertTrue(phone1State.speakerRunning)

        val phone2MediaWifiDirect = AudioBridgeState(
            role = AudioBridgeRole.AUDIO_INPUT,
            source = AudioInputSource.MEDIA_SYSTEM,
            transport = AudioTransport.WIFI_DIRECT,
            targetIp = "192.168.49.1",
            senderRunning = true
        )
        val phone2MicBluetooth = phone2MediaWifiDirect.copy(
            source = AudioInputSource.MICROPHONE,
            transport = AudioTransport.BLUETOOTH,
            targetBtAddress = "AA:BB:CC:DD:EE:FF"
        )
        assertEquals(AudioInputSource.MEDIA_SYSTEM, phone2MediaWifiDirect.source)
        assertEquals(AudioTransport.WIFI_DIRECT, phone2MediaWifiDirect.transport)
        assertEquals(AudioInputSource.MICROPHONE, phone2MicBluetooth.source)
        assertEquals(AudioTransport.BLUETOOTH, phone2MicBluetooth.transport)

        // Capture policy matrix: API < 29 vs >= 29 + RECORD_AUDIO + MediaProjection token
        data class PolicyCase(
            val sdkInt: Int,
            val hasRecordAudio: Boolean,
            val hasToken: Boolean,
            val projectionStopped: Boolean,
            val captureActive: Boolean,
            val sustainedSilence: Boolean,
            val permissionDenied: Boolean,
            val expected: PlaybackCaptureStatus
        )

        val cases = listOf(
            PolicyCase(28, true, true, false, false, false, false, PlaybackCaptureStatus.REQUIRES_ANDROID_10),
            PolicyCase(29, false, true, false, false, false, false, PlaybackCaptureStatus.PERMISSION_NEEDED),
            PolicyCase(34, true, false, false, false, false, false, PlaybackCaptureStatus.PERMISSION_NEEDED),
            PolicyCase(34, false, false, false, false, false, true, PlaybackCaptureStatus.PERMISSION_DENIED),
            PolicyCase(34, true, false, true, false, false, false, PlaybackCaptureStatus.PROJECTION_STOPPED),
            PolicyCase(34, true, true, false, false, false, false, PlaybackCaptureStatus.READY),
            PolicyCase(34, true, true, false, true, false, false, PlaybackCaptureStatus.ACTIVE),
            PolicyCase(34, true, true, false, true, true, false, PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT)
        )

        for (c in cases) {
            assertEquals(
                "Policy mismatch for $c",
                c.expected,
                AudioCapturePolicy.resolvePlaybackCaptureStatus(
                    sdkInt = c.sdkInt,
                    hasRecordAudioPermission = c.hasRecordAudio,
                    hasProjectionToken = c.hasToken,
                    projectionStopped = c.projectionStopped,
                    captureActive = c.captureActive,
                    sustainedSilence = c.sustainedSilence,
                    permissionDenied = c.permissionDenied
                )
            )
        }

        assertFalse(AudioCapturePolicy.canStartMediaCapture(28, hasRecordAudioPermission = true, hasProjectionToken = true))
        assertFalse(AudioCapturePolicy.canStartMediaCapture(29, hasRecordAudioPermission = false, hasProjectionToken = true))
        assertFalse(AudioCapturePolicy.canStartMediaCapture(29, hasRecordAudioPermission = true, hasProjectionToken = false))
        assertTrue(AudioCapturePolicy.canStartMediaCapture(29, hasRecordAudioPermission = true, hasProjectionToken = true))
        assertFalse(AudioCapturePolicy.canStartMicrophone(hasRecordAudioPermission = false))
        assertTrue(AudioCapturePolicy.canStartMicrophone(hasRecordAudioPermission = true))
    }

    @Test
    fun r2PlaybackCaptureEvaluatorDetectsAppBlockedSustainedSilenceAndRecovers() {
        val evaluator = PlaybackCaptureEvaluator(silenceChunkThreshold = 4, sampleNoiseFloor = 2)
        val zeroChunk = ByteArray(1440)
        val floorNoiseChunk = byteArrayOf(2, 0, 0xFE.toByte(), 0xFF.toByte()) // +2, -2 (within +/-2 noise floor)
        val nonZeroMediaChunk = byteArrayOf(0x00, 0x04, 0x00, 0xFC.toByte()) // +1024, -1024

        // First 3 silent chunks stay ACTIVE before threshold
        repeat(3) {
            assertEquals(PlaybackCaptureStatus.ACTIVE, evaluator.evaluatePcm16(zeroChunk))
            assertFalse(evaluator.silenceDetected)
        }
        // 4th silent/noise-floor chunk trips APP_CAPTURE_BLOCKED_OR_SILENT
        assertEquals(PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT, evaluator.evaluatePcm16(floorNoiseChunk))
        assertTrue(evaluator.silenceDetected)
        assertEquals(4, evaluator.currentConsecutiveSilentChunks())

        // Subsequent audible audio clears warning back to ACTIVE
        assertEquals(PlaybackCaptureStatus.ACTIVE, evaluator.evaluatePcm16(nonZeroMediaChunk))
        assertFalse(evaluator.silenceDetected)
        assertEquals(0, evaluator.currentConsecutiveSilentChunks())
    }

    @Test
    fun r2BluetoothFramingBoundedQueueAndMonoToStereoUpmixLoopback() {
        // 1. Standalone monoToStereoPcm16 verification (including odd byte truncation)
        val monoInput = byteArrayOf(
            0x34, 0x12, // sample 0: 0x1234
            0x9A.toByte(), 0xFE.toByte(), // sample 1: -358
            0x7F // trailing unaligned byte must be ignored
        )
        val upmixed = WifiAudioSender.monoToStereoPcm16(monoInput, monoInput.size)
        assertArrayEquals(
            byteArrayOf(
                0x34, 0x12, 0x34, 0x12,
                0x9A.toByte(), 0xFE.toByte(), 0x9A.toByte(), 0xFE.toByte()
            ),
            upmixed
        )

        // 2. BoundedDropOldestFrameQueue drops oldest frames on backpressure (capacity = 8)
        val queue = BoundedDropOldestFrameQueue(capacity = 8)
        val sink = BluetoothAudioSink(queue = queue, monoDefault = true)

        for (seq in 0 until 11) {
            val sampleLo = (seq * 10 + 10).toByte()
            // Identical L & R so downmix->upmix round-trips identically
            val stereoFrame = byteArrayOf(sampleLo, 0, sampleLo, 0)
            sink.writeStereoPcm16(stereoFrame, stereoFrame.size)
        }
        assertEquals(8, queue.size)
        assertEquals(3L, queue.droppedFrames)

        // 3. Stream surviving 8 frames through PipedOutputStream -> BluetoothAudioFraming.streamFrames
        val pipedIn = PipedInputStream()
        val pipedOut = PipedOutputStream(pipedIn)
        val framedBytes = queue.drainAll()
        assertEquals(8, framedBytes.size)
        framedBytes.forEach { pipedOut.write(it) }
        pipedOut.close()

        val decodedStereoChunks = mutableListOf<ByteArray>()
        val count = BluetoothAudioFraming.streamFrames(pipedIn) { pcm, len ->
            decodedStereoChunks.add(pcm.copyOf(len))
        }
        assertEquals(8L, count)
        assertEquals(8, decodedStereoChunks.size)

        // Oldest 3 (seq 0,1,2) were dropped; seq 3..10 remain and upmix cleanly to stereo
        for (idx in 0 until 8) {
            val expectedLo = ((idx + 3) * 10 + 10).toByte()
            assertArrayEquals(
                byteArrayOf(expectedLo, 0, expectedLo, 0),
                decodedStereoChunks[idx]
            )
        }

        // 4. Malformed framing header is rejected cleanly
        val badHeader = byteArrayOf(0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x04)
        assertThrows(IllegalArgumentException::class.java) {
            BluetoothAudioFraming.decodeHeader(badHeader)
        }

        // 5. Stereo frame (FLAG_STEREO_48K) round-trips through writeFrame/readFrame -> toStereoPcm16
        val stereoOut = ByteArrayOutputStream()
        val rawStereo = byteArrayOf(10, 0, 20, 0, 30, 0, 40, 0)
        BluetoothAudioFraming.writeFrame(stereoOut, BluetoothAudioFraming.FLAG_STEREO_48K, 7, rawStereo)
        val decodedFrame = BluetoothAudioFraming.readFrame(ByteArrayInputStream(stereoOut.toByteArray()))
        assertNotNull(decodedFrame)
        assertEquals(BluetoothAudioFraming.FLAG_STEREO_48K, decodedFrame!!.flags)
        assertEquals(7, decodedFrame.seq)
        assertArrayEquals(rawStereo, BluetoothAudioFraming.toStereoPcm16(decodedFrame))

        // 6. WifiAudioConfig alignment & UdpAudioSink loopback across LAN -> Wi-Fi Direct target switch
        assertEquals(0, WifiAudioConfig.alignedLength(3))
        assertEquals(1440, WifiAudioConfig.alignedLength(1442))
        val udpRx = DatagramSocket(0).apply { soTimeout = 2000 }
        val udpSink = UdpAudioSink("127.0.0.1", udpRx.localPort)
        try {
            val unalignedPacket = ByteArray(1442) { 0x11 }
            udpSink.writeStereoPcm16(unalignedPacket, unalignedPacket.size)
            val rxBuf = ByteArray(2048)
            val pkt = DatagramPacket(rxBuf, rxBuf.size)
            udpRx.receive(pkt)
            assertEquals(1440, pkt.length)
            assertArrayEquals(unalignedPacket.copyOf(1440), pkt.data.copyOf(1440))
        } finally {
            udpSink.close()
            udpRx.close()
        }
    }
}
