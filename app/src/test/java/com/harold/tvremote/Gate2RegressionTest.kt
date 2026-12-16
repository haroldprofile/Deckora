package com.harold.tvremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Gate 2 regression tests for concurrency races, buffer length bounds, and protocol hardening.
 */
class Gate2RegressionTest {

    private class RecordingSink(expectedCount: Int = 1) : InputEventSink {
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

    @Test
    fun wifiInputControllerConcurrentCloseAndSendDoesNotThrowRejectedExecution() {
        val sink = RecordingSink(expectedCount = 1)
        val receiver = AndroidInputReceiver(
            port = 0,
            deviceNameProvider = { "Target Phone" },
            sinkProvider = { sink }
        )
        assertTrue(receiver.start())

        val pairedLatch = CountDownLatch(1)
        val controller = WifiInputController(
            host = "127.0.0.1",
            port = receiver.actualPort,
            target = WifiInputTarget.ANDROID
        ).apply {
            onStatus = { if (it == "Paired") pairedLatch.countDown() }
        }

        try {
            controller.connect()
            assertTrue("Controller should pair before concurrency probe", pairedLatch.await(3, TimeUnit.SECONDS))

            val unexpectedError = AtomicReference<Throwable?>(null)
            val startGate = CountDownLatch(1)
            val doneLatch = CountDownLatch(3)
            val keepSending = AtomicBoolean(true)

            repeat(2) { idx ->
                Thread({
                    try {
                        startGate.await(2, TimeUnit.SECONDS)
                        var i = 0
                        while (keepSending.get() && i < 200) {
                            controller.sendChar('a')
                            controller.moveCursor(4, -3)
                            i++
                        }
                    } catch (t: Throwable) {
                        unexpectedError.compareAndSet(null, t)
                    } finally {
                        doneLatch.countDown()
                    }
                }, "sender-$idx").start()
            }

            Thread({
                try {
                    startGate.await(2, TimeUnit.SECONDS)
                    Thread.sleep(5)
                    controller.close()
                    keepSending.set(false)
                } catch (t: Throwable) {
                    unexpectedError.compareAndSet(null, t)
                } finally {
                    doneLatch.countDown()
                }
            }, "closer").start()

            startGate.countDown()
            assertTrue("Workers should finish promptly", doneLatch.await(5, TimeUnit.SECONDS))
            assertNull("Concurrent close() + send must not throw: ${unexpectedError.get()}", unexpectedError.get())

            assertTrue(
                "Post-close sendChar must safely return NotSupported",
                controller.sendChar('z') is SendResult.NotSupported
            )
            assertTrue(
                "Post-close moveCursor must safely return NotSupported",
                controller.moveCursor(10, 10) is SendResult.NotSupported
            )
        } finally {
            controller.close()
            receiver.stop()
        }
    }

    @Test
    fun playbackCaptureEvaluatorClampsOversizedAndNegativeLengthSafely() {
        val evaluator = PlaybackCaptureEvaluator(silenceChunkThreshold = 2, sampleNoiseFloor = 2)
        val silentBytes = byteArrayOf(0, 0, 0, 0)

        assertEquals(PlaybackCaptureStatus.ACTIVE, evaluator.evaluatePcm16(silentBytes, length = 9999))
        assertEquals(
            PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT,
            evaluator.evaluatePcm16(silentBytes, length = Int.MAX_VALUE)
        )
        assertEquals(
            PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT,
            evaluator.evaluatePcm16(silentBytes, length = -8)
        )

        val audibleBytes = byteArrayOf(0x00, 0x04)
        assertEquals(PlaybackCaptureStatus.ACTIVE, evaluator.evaluatePcm16(audibleBytes, length = 1024))
        assertFalse(evaluator.silenceDetected)
        assertEquals(0, evaluator.currentConsecutiveSilentChunks())
    }

    @Test
    fun wifiAudioSenderMonoToStereoClampsOversizedAndNegativeLength() {
        val mono = byteArrayOf(0x11, 0x22, 0x33) // 1 valid 16-bit sample + 1 trailing byte
        assertArrayEquals(
            byteArrayOf(0x11, 0x22, 0x11, 0x22),
            WifiAudioSender.monoToStereoPcm16(mono, length = 999)
        )
        assertArrayEquals(
            ByteArray(0),
            WifiAudioSender.monoToStereoPcm16(mono, length = -10)
        )
    }

    @Test
    fun androidInputReceiverHandlesNonObjectJsonAndDisconnectCleanup() {
        val sink = RecordingSink(expectedCount = 1)
        val receiver = AndroidInputReceiver(
            port = 0,
            deviceNameProvider = { "Test Android" },
            sinkProvider = { sink }
        )
        assertTrue(receiver.start())
        val port = receiver.actualPort

        try {
            // 1. Non-object JSON as handshake must fail with Expected hello
            Socket("127.0.0.1", port).use { badSock ->
                badSock.soTimeout = 3000
                val w = BufferedWriter(OutputStreamWriter(badSock.getOutputStream(), Charsets.UTF_8))
                val r = BufferedReader(InputStreamReader(badSock.getInputStream(), Charsets.UTF_8))
                w.write("123\n")
                w.flush()
                val ack = WifiInputProtocol.parse(r.readLine()) as? WifiInputMessage.HelloAck
                assertNotNull(ack)
                assertFalse(ack!!.ok)
                assertTrue(ack.error.contains("hello", ignoreCase = true))
            }

            // 2. Valid handshake + non-object JSON + malformed JSON + ping/pong + valid mouse_move + abrupt close
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                val w = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                val r = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                w.write(WifiInputProtocol.encodeLine(WifiInputMessage.Hello(target = WifiInputTarget.ANDROID)))
                w.flush()
                val ack = WifiInputProtocol.parse(r.readLine()) as? WifiInputMessage.HelloAck
                assertNotNull(ack)
                assertTrue(ack!!.ok)

                w.write("123\n[]\nnull\n{bad-json\n")
                w.write(WifiInputProtocol.encodeLine(WifiInputMessage.Ping))
                w.write(WifiInputProtocol.encodeLine(WifiInputMessage.MouseMove(7, -3)))
                w.flush()

                val pong = WifiInputProtocol.parse(r.readLine())
                assertEquals(WifiInputMessage.Pong, pong)
                assertTrue("Valid mouse_move after non-object JSON should dispatch", sink.latch.await(3, TimeUnit.SECONDS))
                assertTrue(sink.events.contains("mouse_move:7:-3"))
            }

            // 3. Stop receiver and confirm clean shutdown
            receiver.stop()
            assertFalse(receiver.isRunning)
        } finally {
            receiver.stop()
        }
    }
}
