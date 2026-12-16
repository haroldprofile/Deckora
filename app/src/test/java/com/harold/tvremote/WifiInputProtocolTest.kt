package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiInputProtocolTest {

    @Test
    fun roundTripAllProtocolMessages() {
        val samples = listOf(
            WifiInputMessage.Hello(client = "TvRemote", version = 1, target = WifiInputTarget.PC, pin = "1234"),
            WifiInputMessage.HelloAck(ok = true, name = "Desktop-PC", platform = "windows", error = ""),
            WifiInputMessage.Ping,
            WifiInputMessage.Pong,
            WifiInputMessage.Key(RemoteKey.HOME, "tap"),
            WifiInputMessage.PcKeyMsg(PcKey.ALT_TAB),
            WifiInputMessage.Combo(HidKeyMap.CTRL or HidKeyMap.SHIFT, 0x06),
            WifiInputMessage.KeyDown(HidKeyMap.SHIFT, 0x04),
            WifiInputMessage.ReleaseAll,
            WifiInputMessage.CharInput("a", HidKeyMap.CTRL),
            WifiInputMessage.TextInput("hello world!"),
            WifiInputMessage.MouseMove(250, -320),
            WifiInputMessage.MouseClick(HidKeyMap.MOUSE_RIGHT),
            WifiInputMessage.MouseDown(HidKeyMap.MOUSE_LEFT),
            WifiInputMessage.MouseUp(0),
            WifiInputMessage.MouseDrag(HidKeyMap.MOUSE_LEFT, -45, 80),
            WifiInputMessage.MouseScroll(3),
            WifiInputMessage.MouseScroll(-2)
        )

        samples.forEach { msg ->
            val encoded = WifiInputProtocol.encode(msg)
            assertFalse("Encoded NDJSON must not contain newlines: $encoded", encoded.contains('\n'))
            val parsed = WifiInputProtocol.parse(encoded)
            assertEquals("Failed round-trip for $msg", msg, parsed)
        }
    }

    @Test
    fun mouseMoveClampsExtremeOverflowWithoutThrowing() {
        val extreme = WifiInputMessage.MouseMove(Int.MAX_VALUE, Int.MIN_VALUE)
        val parsed = WifiInputProtocol.parse(WifiInputProtocol.encode(extreme)) as WifiInputMessage.MouseMove
        assertEquals(WifiInputConfig.MAX_DELTA, parsed.dx)
        assertEquals(-WifiInputConfig.MAX_DELTA, parsed.dy)
    }

    @Test
    fun malformedAndBlankLinesReturnNullSafely() {
        assertNull(WifiInputProtocol.parse(null))
        assertNull(WifiInputProtocol.parse(""))
        assertNull(WifiInputProtocol.parse("   \r\n  "))
        assertNull(WifiInputProtocol.parse("{not-json"))
        assertNull(WifiInputProtocol.parse("""{"type":"unknown_type"}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"key","key":"NON_EXISTENT"}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"pc_key","pcKey":"BOGUS"}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"char","char":""}"""))
    }

    @Test
    fun savedDeviceAndWidgetPlannerSupportWifiInput() {
        val lanId = SavedDevice.wifiInputId(" 192.168.1.55 ", isWifiDirect = false)
        val p2pId = SavedDevice.wifiInputId(" 192.168.49.1 ", isWifiDirect = true)
        assertEquals("winput:lan:192.168.1.55", lanId)
        assertEquals("winput:p2p:192.168.49.1", p2pId)

        val dev = SavedDevice(
            id = p2pId,
            name = "Phone 1 P2P",
            type = SavedDeviceType.WIFI_INPUT,
            host = "192.168.49.1",
            lastUsedMs = 999L
        )
        val decoded = SavedDeviceCodec.decode(SavedDeviceCodec.encode(listOf(dev)))
        assertEquals(listOf(dev), decoded)

        val plan = WidgetCommandPlanner.plan(dev, WidgetAction.OK)
        assertTrue(plan is WidgetExecutionPlan.OpenAppPrompt)
        assertEquals(dev, (plan as WidgetExecutionPlan.OpenAppPrompt).device)
    }

    @Test
    fun transportSelectionAndAutoConnectCoverAllModes() {
        assertTrue(RemoteViewModel.supportsPcInputForMode(ConnectionMode.BLUETOOTH))
        assertTrue(RemoteViewModel.supportsPcInputForMode(ConnectionMode.WIFI_INPUT))
        assertFalse(RemoteViewModel.supportsPcInputForMode(ConnectionMode.WIFI))
        assertFalse(RemoteViewModel.supportsPcInputForMode(ConnectionMode.IR))

        assertTrue(RemoteViewModel.shouldAutoConnect(ConnectionMode.WIFI_INPUT, "", "", "192.168.1.25"))
        assertFalse(RemoteViewModel.shouldAutoConnect(ConnectionMode.WIFI_INPUT, "192.168.1.25", "AA:BB", ""))
        assertEquals(ConnectionMode.WIFI_INPUT, AppStore.resolveConnectionMode("WIFI_INPUT", legacyBtMode = false))
    }

    @Test
    fun discoveryJsonPreservesLegacyKeysAndParsesAdditiveInputFields() {
        val json = PcDiscoveryResponder.buildReplyJson(
            deviceName = "Workstation",
            webcamPort = 8080,
            audioPort = 50005,
            webcamRunning = false,
            speakerRunning = false,
            inputPort = 50007,
            inputRunning = true,
            role = "pc",
            platform = "windows"
        )
        val peer = PcDiscoveryResponder.parseReplyJson("192.168.1.88", json)
        assertNotNull(peer)
        assertEquals(50007, peer!!.inputPort)
        assertTrue(peer.inputRunning)
        assertEquals("pc", peer.role)
        assertEquals("windows", peer.platform)

        // Legacy payload without additive fields still parses with safe defaults
        val legacyJson = """{"app":"TvRemote","name":"OldPhone","webcam":8080,"audio":50005,"webcamRunning":true,"speakerRunning":false}"""
        val legacyPeer = PcDiscoveryResponder.parseReplyJson("192.168.1.99", legacyJson)
        assertNotNull(legacyPeer)
        assertEquals(50007, legacyPeer!!.inputPort)
        assertFalse(legacyPeer.inputRunning)
        assertEquals("phone", legacyPeer.role)
        assertEquals("android", legacyPeer.platform)
    }
}
