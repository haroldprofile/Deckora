package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AndroidInputReceiverTest {

    private class RecordingSink(private val expectedEvents: Int = 1) : InputEventSink {
        val events = CopyOnWriteArrayList<String>()
        val latch = CountDownLatch(expectedEvents)

        private fun record(item: String) {
            events.add(item)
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

    @Test
    fun loopbackControllerAndReceiverTransmitKeyboardAndMouseEvents() {
        val sink = RecordingSink(expectedEvents = 11)
        val receiver = AndroidInputReceiver(
            port = 0,
            deviceNameProvider = { "Test Phone" },
            pinProvider = { "4321" },
            sinkProvider = { sink }
        )
        assertTrue(receiver.start())
        val port = receiver.actualPort

        val statusLatch = CountDownLatch(1)
        val statuses = CopyOnWriteArrayList<String>()
        val controller = WifiInputController(
            host = "127.0.0.1",
            port = port,
            target = WifiInputTarget.ANDROID,
            pin = "4321",
            transport = WifiInputTransport.WIFI_DIRECT
        )
        controller.onStatus = { s ->
            statuses.add(s)
            if (s == "Paired") statusLatch.countDown()
        }

        try {
            controller.connect()
            assertTrue("Controller should pair over loopback", statusLatch.await(3, TimeUnit.SECONDS))
            assertEquals("android", controller.connectedPlatform)
            assertEquals("Test Phone", controller.connectedHostName)

            controller.activeModifierBits = HidKeyMap.CTRL
            assertTrue(controller.sendChar('c') is SendResult.Ok)
            assertTrue(controller.sendCombo(HidKeyMap.ALT, 0x2B) is SendResult.Ok)
            assertTrue(controller.sendPcKey(PcKey.BACKSPACE) is SendResult.Ok)
            assertTrue(controller.sendKey(RemoteKey.HOME) is SendResult.Ok)
            assertTrue(controller.sendText("hi") is SendResult.Ok)
            assertTrue(controller.moveCursor(20, -15) is SendResult.Ok)
            assertTrue(controller.mouseClick(HidKeyMap.MOUSE_LEFT) is SendResult.Ok)
            controller.mouseDown(HidKeyMap.MOUSE_LEFT)
            controller.mouseDrag(HidKeyMap.MOUSE_LEFT, 12, 8)
            controller.mouseUp()
            assertTrue(controller.mouseScroll(2) is SendResult.Ok)

            assertTrue("All 10+ events should arrive at sink", sink.latch.await(3, TimeUnit.SECONDS))
            assertTrue(sink.events.contains("char:c:${HidKeyMap.CTRL}"))
            assertTrue(sink.events.contains("combo:${HidKeyMap.ALT}:43"))
            assertTrue(sink.events.contains("pc_key:BACKSPACE"))
            assertTrue(sink.events.contains("key:HOME:tap"))
            assertTrue(sink.events.contains("text:hi"))
            assertTrue(sink.events.contains("mouse_move:20:-15"))
            assertTrue(sink.events.contains("mouse_click:${HidKeyMap.MOUSE_LEFT}"))
            assertTrue(sink.events.contains("mouse_down:${HidKeyMap.MOUSE_LEFT}"))
            assertTrue(sink.events.contains("mouse_drag:${HidKeyMap.MOUSE_LEFT}:12:8"))
            assertTrue(sink.events.contains("mouse_up:0"))
            assertTrue(sink.events.contains("mouse_scroll:2"))
        } finally {
            controller.close()
            receiver.stop()
        }
    }

    @Test
    fun receiverRejectsWrongPinAndReportsAccessibilityDisabledSafely() {
        val notices = CopyOnWriteArrayList<String>()
        val receiver = AndroidInputReceiver(
            port = 0,
            deviceNameProvider = { "Locked Phone" },
            pinProvider = { "9999" },
            sinkProvider = { null },
            onNotice = { notices.add(it) }
        )
        assertTrue(receiver.start())
        val port = receiver.actualPort

        val failLatch = CountDownLatch(1)
        var lastStatus = ""
        val badController = WifiInputController(
            host = "127.0.0.1",
            port = port,
            target = WifiInputTarget.ANDROID,
            pin = "0000"
        )
        badController.onStatus = { s ->
            lastStatus = s
            if (s.startsWith("Failed")) failLatch.countDown()
        }

        val okLatch = CountDownLatch(1)
        val noticeLatch = CountDownLatch(1)
        val okReceiver = AndroidInputReceiver(
            port = 0,
            pinProvider = { "" },
            sinkProvider = { null },
            onNotice = {
                notices.add(it)
                noticeLatch.countDown()
            }
        )
        assertTrue(okReceiver.start())
        val goodController = WifiInputController(
            host = "127.0.0.1",
            port = okReceiver.actualPort,
            target = WifiInputTarget.ANDROID
        )
        goodController.onStatus = { s -> if (s == "Paired") okLatch.countDown() }

        try {
            badController.connect()
            assertTrue("Wrong PIN should fail handshake", failLatch.await(3, TimeUnit.SECONDS))
            assertTrue(lastStatus.contains("Invalid PIN"))

            goodController.connect()
            assertTrue(okLatch.await(3, TimeUnit.SECONDS))
            goodController.sendKey(RemoteKey.BACK)
            assertTrue("Missing Accessibility sink should emit non-fatal notice", noticeLatch.await(3, TimeUnit.SECONDS))
            assertTrue(notices.any { it.contains("Accessibility") })
        } finally {
            badController.close()
            goodController.close()
            receiver.stop()
            okReceiver.stop()
        }
    }

    @Test
    fun hidUsageDecoderReverseMapsLettersDigitsModifiersAndNav() {
        assertEquals(DecodedHidInput.TextChar('a'), HidUsageDecoder.decode(0, 0x04))
        assertEquals(DecodedHidInput.TextChar('Z'), HidUsageDecoder.decode(HidKeyMap.SHIFT, 0x1D))
        assertEquals(DecodedHidInput.TextChar('!'), HidUsageDecoder.decode(HidKeyMap.SHIFT, 0x1E))
        assertEquals(DecodedHidInput.TextChar('0'), HidUsageDecoder.decode(0, 0x27))
        assertEquals(DecodedHidInput.EditAction("COPY"), HidUsageDecoder.decode(HidKeyMap.CTRL, 0x06))
        assertEquals(DecodedHidInput.EditAction("PASTE"), HidUsageDecoder.decode(HidKeyMap.CTRL, 0x19))
        assertEquals(DecodedHidInput.Special(PcKey.BACKSPACE), HidUsageDecoder.decode(0, 0x2A))
        assertEquals(DecodedHidInput.Nav(RemoteKey.ENTER), HidUsageDecoder.decode(0, 0x28))
        assertEquals(DecodedHidInput.Nav(RemoteKey.UP), HidUsageDecoder.decode(0, 0x52))
    }
}
