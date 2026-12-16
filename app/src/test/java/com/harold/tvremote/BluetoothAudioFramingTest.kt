package com.harold.tvremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.PipedInputStream
import java.io.PipedOutputStream

class BluetoothAudioFramingTest {

    @Test
    fun encodeAndDecodeRoundtripPreservesMonoAndStereoFrames() {
        val monoPayload = ByteArray(720) { (it and 0xFF).toByte() }
        val encodedMono = BluetoothAudioFraming.encodeFrame(
            flags = BluetoothAudioFraming.FLAG_MONO_48K,
            seq = 42,
            payload = monoPayload
        )
        assertEquals(BluetoothAudioFraming.HEADER_SIZE + 720, encodedMono.size)
        assertEquals(0x54.toByte(), encodedMono[0])
        assertEquals(0x52.toByte(), encodedMono[1])
        assertEquals(1.toByte(), encodedMono[2])
        assertEquals(42.toByte(), encodedMono[3])

        val decodedMono = BluetoothAudioFraming.readFrame(ByteArrayInputStream(encodedMono))!!
        assertEquals(BluetoothAudioFraming.FLAG_MONO_48K, decodedMono.flags)
        assertEquals(42, decodedMono.seq)
        assertArrayEquals(monoPayload, decodedMono.payload)

        val stereoPayload = ByteArray(1440) { ((it * 3) and 0xFF).toByte() }
        val encodedStereo = BluetoothAudioFraming.encodeFrame(
            flags = BluetoothAudioFraming.FLAG_STEREO_48K,
            seq = 255,
            payload = stereoPayload
        )
        val decodedStereo = BluetoothAudioFraming.readFrame(ByteArrayInputStream(encodedStereo))!!
        assertEquals(BluetoothAudioFraming.FLAG_STEREO_48K, decodedStereo.flags)
        assertEquals(255, decodedStereo.seq)
        assertArrayEquals(stereoPayload, decodedStereo.payload)
    }

    @Test
    fun decodeHeaderRejectsInvalidMagicFlagsAndBounds() {
        // Bad magic
        val badMagic = byteArrayOf(0x00, 0x52, 0x01, 0x00, 0x00, 0x00, 0x02, 0xD0.toByte())
        assertThrows(IllegalArgumentException::class.java) {
            BluetoothAudioFraming.decodeHeader(badMagic)
        }

        // Unsupported flags
        val badFlags = byteArrayOf(0x54, 0x52, 0x07, 0x00, 0x00, 0x00, 0x02, 0xD0.toByte())
        assertThrows(IllegalArgumentException::class.java) {
            BluetoothAudioFraming.decodeHeader(badFlags)
        }

        // payloadLen == 0
        val zeroLen = byteArrayOf(0x54, 0x52, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00)
        assertThrows(IllegalArgumentException::class.java) {
            BluetoothAudioFraming.decodeHeader(zeroLen)
        }

        // payloadLen > 8192 (8194)
        val tooBig = byteArrayOf(0x54, 0x52, 0x01, 0x00, 0x00, 0x00, 0x20, 0x02)
        assertThrows(IllegalArgumentException::class.java) {
            BluetoothAudioFraming.decodeHeader(tooBig)
        }

        // Unaligned stereo payloadLen (6 bytes not divisible by 4)
        val unalignedStereo = byteArrayOf(0x54, 0x52, 0x00, 0x00, 0x00, 0x00, 0x00, 0x06)
        assertThrows(IllegalArgumentException::class.java) {
            BluetoothAudioFraming.decodeHeader(unalignedStereo)
        }

        // Unaligned mono payloadLen (3 bytes not divisible by 2)
        val unalignedMono = byteArrayOf(0x54, 0x52, 0x01, 0x00, 0x00, 0x00, 0x00, 0x03)
        assertThrows(IllegalArgumentException::class.java) {
            BluetoothAudioFraming.decodeHeader(unalignedMono)
        }

        // Encode also rejects > 8192 or <= 0
        assertThrows(IllegalArgumentException::class.java) {
            BluetoothAudioFraming.encodeFrame(BluetoothAudioFraming.FLAG_MONO_48K, 0, ByteArray(8194))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BluetoothAudioFraming.encodeFrame(BluetoothAudioFraming.FLAG_MONO_48K, 0, ByteArray(0))
        }
    }

    @Test
    fun boundedDropOldestQueueDropsStaleFramesAboveCapacity8() {
        val queue = BoundedDropOldestFrameQueue(capacity = 8)
        for (i in 0 until 12) {
            assertTrue(queue.enqueue(byteArrayOf(i.toByte())))
        }
        assertEquals(8, queue.size)
        assertEquals(4L, queue.droppedFrames)

        val drained = queue.drainAll()
        assertEquals(8, drained.size)
        // Oldest 4 (0..3) were dropped, leaving 4..11 in FIFO order
        assertEquals((4..11).toList(), drained.map { it[0].toInt() })
    }

    @Test
    fun bluetoothAudioSinkDefaultsToMonoAndStreamsLoopbackWithUpmix() {
        val queue = BoundedDropOldestFrameQueue(capacity = 8)
        val sink = BluetoothAudioSink(queue = queue, monoDefault = true)

        // Two stereo frames: (L=100, R=100) and (L=-200, R=-200) -> mono (100, -200) -> upmix back to exact stereo
        val stereoInput = byteArrayOf(
            100, 0, 100, 0,
            0x38, 0xFF.toByte(), 0x38, 0xFF.toByte()
        )
        sink.writeStereoPcm16(stereoInput, stereoInput.size)
        sink.writeStereoPcm16(stereoInput, stereoInput.size)

        val queuedFrames = queue.drainAll()
        assertEquals(2, queuedFrames.size)

        val pipedIn = PipedInputStream()
        val pipedOut = PipedOutputStream(pipedIn)
        queuedFrames.forEach { pipedOut.write(it) }
        pipedOut.close()

        val receivedStereo = mutableListOf<ByteArray>()
        val count = BluetoothAudioFraming.streamFrames(pipedIn) { pcm, len ->
            receivedStereo.add(pcm.copyOf(len))
        }
        assertEquals(2L, count)
        assertEquals(2, receivedStereo.size)
        assertArrayEquals(stereoInput, receivedStereo[0])
        assertArrayEquals(stereoInput, receivedStereo[1])
    }

    @Test
    fun readFrameHandlesCleanEofAndTruncatedFrame() {
        assertNull(BluetoothAudioFraming.readFrame(ByteArrayInputStream(ByteArray(0))))

        val full = BluetoothAudioFraming.encodeFrame(
            BluetoothAudioFraming.FLAG_MONO_48K,
            1,
            byteArrayOf(1, 2, 3, 4)
        )
        val truncated = full.copyOf(BluetoothAudioFraming.HEADER_SIZE + 2)
        assertThrows(EOFException::class.java) {
            BluetoothAudioFraming.readFrame(ByteArrayInputStream(truncated))
        }
    }
}
