package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyMappingTest {

    @Test
    fun samsungNames() {
        assertEquals("KEY_UP", SamsungTvClient.samsungKey(RemoteKey.UP))
        assertEquals("KEY_ENTER", SamsungTvClient.samsungKey(RemoteKey.OK))
        assertEquals("KEY_RETURN", SamsungTvClient.samsungKey(RemoteKey.BACK))
        assertEquals("KEY_VOLUP", SamsungTvClient.samsungKey(RemoteKey.VOL_UP))
        assertEquals("KEY_FF", SamsungTvClient.samsungKey(RemoteKey.FAST_FORWARD))
        assertEquals("KEY_5", SamsungTvClient.samsungKey(RemoteKey.DIGIT_5))
    }

    @Test
    fun samsungKeepsTheOldNamesTheAppUsedBefore() {
        // The old screens sent these exact strings, so nothing may drift.
        val old = mapOf(
            RemoteKey.POWER to "KEY_POWER", RemoteKey.HOME to "KEY_HOME", RemoteKey.MENU to "KEY_MENU",
            RemoteKey.SOURCE to "KEY_SOURCE", RemoteKey.MUTE to "KEY_MUTE", RemoteKey.VOL_DOWN to "KEY_VOLDOWN",
            RemoteKey.CH_UP to "KEY_CHUP", RemoteKey.CH_DOWN to "KEY_CHDOWN", RemoteKey.PLAY to "KEY_PLAY",
            RemoteKey.PAUSE to "KEY_PAUSE", RemoteKey.REWIND to "KEY_REWIND", RemoteKey.DOWN to "KEY_DOWN",
            RemoteKey.LEFT to "KEY_LEFT", RemoteKey.RIGHT to "KEY_RIGHT", RemoteKey.ENTER to "KEY_ENTER",
            RemoteKey.DIGIT_0 to "KEY_0"
        )
        old.forEach { (k, v) -> assertEquals(v, SamsungTvClient.samsungKey(k)) }
    }

    @Test
    fun hidMapsEveryKeyExceptSource() {
        RemoteKey.values().forEach {
            if (it == RemoteKey.SOURCE) assertNull(HidKeyMap.forKey(it)) else assertNotNull(it.name, HidKeyMap.forKey(it))
        }
        assertEquals(HidAction.Keyboard(0x52), HidKeyMap.forKey(RemoteKey.UP))
        assertEquals(HidAction.Consumer(0xE9), HidKeyMap.forKey(RemoteKey.VOL_UP))
        assertEquals(HidAction.Keyboard(0x27), HidKeyMap.forKey(RemoteKey.DIGIT_0))
        assertEquals(HidAction.Keyboard(0x1E), HidKeyMap.forKey(RemoteKey.DIGIT_1))
    }

    @Test
    fun hidTyping() {
        assertEquals(HidAction.Keyboard(0x04), HidKeyMap.forChar('a'))
        assertEquals(HidAction.Keyboard(0x04, HidKeyMap.SHIFT), HidKeyMap.forChar('A'))
        assertEquals(HidAction.Keyboard(0x2C), HidKeyMap.forChar(' '))
        assertEquals(HidAction.Keyboard(0x1E, HidKeyMap.SHIFT), HidKeyMap.forChar('!'))
        assertEquals(HidAction.Keyboard(0x27, HidKeyMap.SHIFT), HidKeyMap.forChar(')'))
        assertEquals(HidAction.Keyboard(0x38), HidKeyMap.forChar('/'))
        assertEquals(HidAction.Keyboard(0x38, HidKeyMap.SHIFT), HidKeyMap.forChar('?'))
        assertNull(HidKeyMap.forChar('é'))
    }

    @Test
    fun hidDescriptorHasMouseOnlyWhenAsked() {
        val without = HidKeyMap.descriptor(false)
        val with = HidKeyMap.descriptor(true)
        assertTrue(with.size > without.size)
        // Report IDs 1 (keyboard) and 2 (consumer) always, 3 (mouse) only with the mouse.
        fun ids(d: ByteArray) = (0 until d.size - 1).filter { d[it] == 0x85.toByte() }.map { d[it + 1].toInt() }
        assertEquals(listOf(1, 2), ids(without))
        assertEquals(listOf(1, 2, 3), ids(with))
    }

    @Test
    fun brandsAndDefaultApps() {
        assertEquals("App ID", Brand.SAMSUNG.appFieldLabel)
        assertEquals("Package name or link", Brand.TCL_GOOGLE_TV.appFieldLabel)
        val tcl = AppStore.defaultApps(Brand.TCL_GOOGLE_TV)
        assertEquals(
            listOf("com.google.android.youtube.tv", "com.netflix.ninja"),
            tcl.map { it.id }
        )
        assertFalse(tcl.any { it.name.contains("tizentube", ignoreCase = true) })
    }

    @Test
    fun googleTvCannotDoTouchpadOrListApps() {
        val tv = TclGoogleTvClient("127.0.0.1", null)
        assertTrue(tv.moveCursor(1, 1) is SendResult.NotSupported)
        assertTrue(tv.listApps() is SendResult.NotSupported)
        assertTrue(tv.sendText("x") is SendResult.NotSupported) // not connected yet, no text field
    }

    @Test
    fun pairingCodeFormatIsChecked() {
        val tv = TclGoogleTvClient("127.0.0.1", null)
        assertNotNull(tv.submitPairingCode("12"))
        assertNotNull(tv.submitPairingCode("ZZZZZZ"))
        assertNull(tv.submitPairingCode(" 1a2B3c "))
    }

    @Test
    fun pcKeysAndMouseReportEncodeCleanly() {
        assertEquals(HidAction.Keyboard(0x29, 0), HidKeyMap.forPcKey(PcKey.ESCAPE))
        assertEquals(HidAction.Keyboard(0x06, HidKeyMap.CTRL), HidKeyMap.forPcKey(PcKey.CTRL_C))
        assertEquals(HidAction.Keyboard(0x19, HidKeyMap.CTRL), HidKeyMap.forPcKey(PcKey.CTRL_V))
        assertEquals(HidAction.Keyboard(0x2B, HidKeyMap.ALT), HidKeyMap.forPcKey(PcKey.ALT_TAB))
        assertEquals(HidAction.Keyboard(0x00, HidKeyMap.META), HidKeyMap.forPcKey(PcKey.WIN))
        assertEquals(HidAction.Keyboard(0x39, 0), HidKeyMap.forPcKey(PcKey.CAPS_LOCK))
        assertEquals(HidAction.Keyboard(0x65, 0), HidKeyMap.forPcKey(PcKey.MENU_KEY))

        val r = HidKeyMap.mouseReport(HidKeyMap.MOUSE_LEFT or HidKeyMap.MOUSE_RIGHT, 300, -300, 150)
        assertEquals(4, r.size)
        assertEquals(0x03.toByte(), r[0])
        assertEquals(127.toByte(), r[1])
        assertEquals((-127).toByte(), r[2])
        assertEquals(127.toByte(), r[3])
    }

    @Test
    fun brightnessPcKeysMapToConsumerHidUsagesAndRoundTripOverWifiInput() {
        assertEquals(HidAction.Consumer(0x006F), HidKeyMap.forPcKeyAction(PcKey.BRIGHTNESS_UP))
        assertEquals(HidAction.Consumer(0x0070), HidKeyMap.forPcKeyAction(PcKey.BRIGHTNESS_DOWN))
        assertEquals(HidAction.Keyboard(0x29, 0), HidKeyMap.forPcKeyAction(PcKey.ESCAPE))

        val upLine = WifiInputProtocol.encode(WifiInputMessage.PcKeyMsg(PcKey.BRIGHTNESS_UP))
        val downLine = WifiInputProtocol.encode(WifiInputMessage.PcKeyMsg(PcKey.BRIGHTNESS_DOWN))
        assertEquals(WifiInputMessage.PcKeyMsg(PcKey.BRIGHTNESS_UP), WifiInputProtocol.parse(upLine))
        assertEquals(WifiInputMessage.PcKeyMsg(PcKey.BRIGHTNESS_DOWN), WifiInputProtocol.parse(downLine))
    }
}
