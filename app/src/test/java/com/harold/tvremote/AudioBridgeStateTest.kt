package com.harold.tvremote

import android.Manifest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket

class AudioBridgeStateTest {

    @Test
    fun roleSourceAndTransportModelsContainExpectedValues() {
        assertEquals(
            listOf(AudioBridgeRole.IDLE, AudioBridgeRole.SPEAKER_OUTPUT, AudioBridgeRole.AUDIO_INPUT),
            AudioBridgeRole.values().toList()
        )
        assertEquals(
            listOf(AudioInputSource.MEDIA_SYSTEM, AudioInputSource.MICROPHONE),
            AudioInputSource.values().toList()
        )
        assertEquals(
            listOf(AudioTransport.WIFI, AudioTransport.WIFI_DIRECT, AudioTransport.BLUETOOTH),
            AudioTransport.values().toList()
        )

        val state = AudioBridgeState(
            role = AudioBridgeRole.AUDIO_INPUT,
            source = AudioInputSource.MEDIA_SYSTEM,
            transport = AudioTransport.WIFI_DIRECT,
            targetIp = "192.168.49.1",
            senderRunning = true
        )
        assertEquals(AudioBridgeRole.AUDIO_INPUT, state.role)
        assertEquals(AudioInputSource.MEDIA_SYSTEM, state.source)
        assertEquals(AudioTransport.WIFI_DIRECT, state.transport)
        assertEquals("192.168.49.1", state.targetIp)
        assertTrue(state.senderRunning)
    }

    @Test
    fun audioCapturePolicyEnforcesApi29AndDualPermissions() {
        assertFalse(AudioCapturePolicy.supportsPlaybackCapture(26))
        assertFalse(AudioCapturePolicy.supportsPlaybackCapture(28))
        assertTrue(AudioCapturePolicy.supportsPlaybackCapture(29))
        assertTrue(AudioCapturePolicy.supportsPlaybackCapture(34))

        assertTrue(AudioCapturePolicy.requiredPermissionsForPlaybackCapture().contains(Manifest.permission.RECORD_AUDIO))
        assertTrue(AudioCapturePolicy.requiredPermissionsForMicrophone().contains(Manifest.permission.RECORD_AUDIO))

        // API < 29 cannot start AudioPlaybackCapture even with permissions
        assertFalse(AudioCapturePolicy.canStartMediaCapture(28, hasRecordAudioPermission = true, hasProjectionToken = true))
        // Missing RECORD_AUDIO or MediaProjection blocks AudioPlaybackCapture
        assertFalse(AudioCapturePolicy.canStartMediaCapture(34, hasRecordAudioPermission = false, hasProjectionToken = true))
        assertFalse(AudioCapturePolicy.canStartMediaCapture(34, hasRecordAudioPermission = true, hasProjectionToken = false))
        assertTrue(AudioCapturePolicy.canStartMediaCapture(34, hasRecordAudioPermission = true, hasProjectionToken = true))

        assertFalse(AudioCapturePolicy.canStartMicrophone(hasRecordAudioPermission = false))
        assertTrue(AudioCapturePolicy.canStartMicrophone(hasRecordAudioPermission = true))
    }

    @Test
    fun resolvePlaybackCaptureStatusHandlesPermissionsProjectionStopAndSilence() {
        assertEquals(
            PlaybackCaptureStatus.REQUIRES_ANDROID_10,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 28,
                hasRecordAudioPermission = true,
                hasProjectionToken = true
            )
        )
        assertEquals(
            PlaybackCaptureStatus.PERMISSION_NEEDED,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 34,
                hasRecordAudioPermission = false,
                hasProjectionToken = true
            )
        )
        assertEquals(
            PlaybackCaptureStatus.PERMISSION_NEEDED,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 34,
                hasRecordAudioPermission = true,
                hasProjectionToken = false
            )
        )
        assertEquals(
            PlaybackCaptureStatus.PERMISSION_DENIED,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 34,
                hasRecordAudioPermission = false,
                hasProjectionToken = false,
                permissionDenied = true
            )
        )
        assertEquals(
            PlaybackCaptureStatus.PROJECTION_STOPPED,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 34,
                hasRecordAudioPermission = true,
                hasProjectionToken = false,
                projectionStopped = true,
                captureActive = false
            )
        )
        assertEquals(
            PlaybackCaptureStatus.READY,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 34,
                hasRecordAudioPermission = true,
                hasProjectionToken = true
            )
        )
        assertEquals(
            PlaybackCaptureStatus.ACTIVE,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 34,
                hasRecordAudioPermission = true,
                hasProjectionToken = true,
                captureActive = true,
                sustainedSilence = false
            )
        )
        assertEquals(
            PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 34,
                hasRecordAudioPermission = true,
                hasProjectionToken = true,
                captureActive = true,
                sustainedSilence = true
            )
        )
    }

    @Test
    fun playbackCaptureEvaluatorDetectsSustainedSilenceAndResetsOnAudio() {
        val evaluator = PlaybackCaptureEvaluator(silenceChunkThreshold = 5, sampleNoiseFloor = 2)
        val silentChunk = ByteArray(1440) // all zeros
        val nearZeroChunk = ByteArray(16) { idx -> if (idx % 2 == 0) 2 else 0 } // sample = +2 (within noise floor)
        val audibleChunk = ByteArray(16).apply {
            // sample = 500 (0xF4, 0x01)
            this[0] = 0xF4.toByte()
            this[1] = 0x01
        }

        // First 4 silent chunks remain ACTIVE
        repeat(4) {
            assertEquals(PlaybackCaptureStatus.ACTIVE, evaluator.evaluatePcm16(silentChunk))
            assertFalse(evaluator.silenceDetected)
        }
        // 5th chunk (even with +/-2 noise floor) triggers APP_CAPTURE_BLOCKED_OR_SILENT
        assertEquals(PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT, evaluator.evaluatePcm16(nearZeroChunk))
        assertTrue(evaluator.silenceDetected)
        assertEquals(5, evaluator.currentConsecutiveSilentChunks())

        // Audible playback immediately clears the silence warning
        assertEquals(PlaybackCaptureStatus.ACTIVE, evaluator.evaluatePcm16(audibleChunk))
        assertFalse(evaluator.silenceDetected)
        assertEquals(0, evaluator.currentConsecutiveSilentChunks())

        // Reset clears counters as well
        repeat(5) { evaluator.evaluatePcm16(silentChunk) }
        assertTrue(evaluator.silenceDetected)
        evaluator.reset()
        assertFalse(evaluator.silenceDetected)
        assertEquals(0, evaluator.currentConsecutiveSilentChunks())
    }

    @Test
    fun udpAudioSinkStreamsAlignedPacketsAndSupportsTargetSwitchingOverLoopback() {
        val rx1 = DatagramSocket(0).apply { soTimeout = 2000 }
        val rx2 = DatagramSocket(0).apply { soTimeout = 2000 }
        val sink = UdpAudioSink("127.0.0.1", rx1.localPort)
        try {
            val payload = ByteArray(1443) { (it and 0x7F).toByte() } // 3 trailing bytes should align down to 1440
            sink.writeStereoPcm16(payload, payload.size)

            val buf1 = ByteArray(2048)
            val pkt1 = DatagramPacket(buf1, buf1.size)
            rx1.receive(pkt1)
            assertEquals(1440, pkt1.length)
            assertArrayEquals(payload.copyOf(1440), pkt1.data.copyOf(1440))

            // Switch target (e.g. LAN IP -> Wi-Fi Direct group IP) without recreating sink
            sink.updateTarget("127.0.0.1", rx2.localPort)
            val payload2 = ByteArray(720) { 0x2A }
            sink.writeStereoPcm16(payload2, payload2.size)

            val buf2 = ByteArray(2048)
            val pkt2 = DatagramPacket(buf2, buf2.size)
            rx2.receive(pkt2)
            assertEquals(720, pkt2.length)
            assertArrayEquals(payload2, pkt2.data.copyOf(720))
        } finally {
            sink.close()
            rx1.close()
            rx2.close()
        }
    }

    @Test
    fun stereoToMonoDownmixAveragesChannelsCleanly() {
        // Frame 0: L=1000 (0xE8,0x03), R=3000 (0xB8,0x0B) -> Mono = 2000 (0xD0,0x07)
        // Frame 1: L=-1000 (0x18,0xFC), R=-1000 -> Mono = -1000 (0x18,0xFC)
        val stereo = byteArrayOf(
            0xE8.toByte(), 0x03, 0xB8.toByte(), 0x0B,
            0x18, 0xFC.toByte(), 0x18, 0xFC.toByte(),
            0x7F // unaligned trailing byte ignored
        )
        val mono = WifiAudioSender.stereoToMonoPcm16(stereo, stereo.size)
        assertArrayEquals(
            byteArrayOf(0xD0.toByte(), 0x07, 0x18, 0xFC.toByte()),
            mono
        )
    }
}
