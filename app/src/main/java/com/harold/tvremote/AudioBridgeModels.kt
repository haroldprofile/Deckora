package com.harold.tvremote

import android.Manifest
import android.os.Build
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.math.abs

/** Role of this phone in the R2 Phone 2 -> Phone 1 audio bridge. */
enum class AudioBridgeRole(val label: String) {
    IDLE("Off"),
    SPEAKER_OUTPUT("Phone 1 (Speaker)"),
    AUDIO_INPUT("Phone 2 (Input)")
}

/** Selectable audio input source on Phone 2. */
enum class AudioInputSource(val label: String) {
    MEDIA_SYSTEM("Playing Media / System Audio"),
    MICROPHONE("Microphone")
}

/** Transport used to carry audio from Phone 2 to Phone 1. */
enum class AudioTransport(val label: String) {
    WIFI("Wi-Fi"),
    WIFI_DIRECT("Wi-Fi Direct"),
    BLUETOOTH("Bluetooth")
}

/** Status of Android AudioPlaybackCapture on Phone 2. */
enum class PlaybackCaptureStatus(val message: String) {
    READY("Ready to capture playing media/system audio."),
    REQUIRES_ANDROID_10("System/media playback capture requires Android 10 (API 29) or newer. Use Microphone instead."),
    PERMISSION_NEEDED("Allow Microphone (RECORD_AUDIO) and screen/audio capture permission to stream playing media."),
    PERMISSION_DENIED("Audio capture permission was denied. Grant RECORD_AUDIO and capture consent, or switch to Microphone."),
    PROJECTION_STOPPED("Media capture session ended. Tap Start again to grant a fresh capture session."),
    APP_CAPTURE_BLOCKED_OR_SILENT(
        "Playing audio appears silent — Android or the playing app may block playback capture (ALLOW_CAPTURE_BY_NONE/SYSTEM). Switch to Microphone if needed."
    ),
    ACTIVE("Streaming playing media/system audio.")
}

/**
 * Pure-JVM policy and permission checks for Phone 2 audio capture.
 */
object AudioCapturePolicy {

    fun supportsPlaybackCapture(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= 29

    fun requiredPermissionsForPlaybackCapture(): List<String> = listOf(Manifest.permission.RECORD_AUDIO)

    fun requiredPermissionsForMicrophone(): List<String> = listOf(Manifest.permission.RECORD_AUDIO)

    fun resolvePlaybackCaptureStatus(
        sdkInt: Int,
        hasRecordAudioPermission: Boolean,
        hasProjectionToken: Boolean,
        projectionStopped: Boolean = false,
        captureActive: Boolean = false,
        sustainedSilence: Boolean = false,
        permissionDenied: Boolean = false
    ): PlaybackCaptureStatus {
        if (!supportsPlaybackCapture(sdkInt)) return PlaybackCaptureStatus.REQUIRES_ANDROID_10
        if (permissionDenied) return PlaybackCaptureStatus.PERMISSION_DENIED
        if (projectionStopped && !captureActive) return PlaybackCaptureStatus.PROJECTION_STOPPED
        if (captureActive) {
            return if (sustainedSilence) {
                PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT
            } else {
                PlaybackCaptureStatus.ACTIVE
            }
        }
        if (!hasRecordAudioPermission || !hasProjectionToken) {
            return PlaybackCaptureStatus.PERMISSION_NEEDED
        }
        return PlaybackCaptureStatus.READY
    }

    fun canStartMediaCapture(
        sdkInt: Int,
        hasRecordAudioPermission: Boolean,
        hasProjectionToken: Boolean
    ): Boolean = supportsPlaybackCapture(sdkInt) && hasRecordAudioPermission && hasProjectionToken

    fun canStartMicrophone(hasRecordAudioPermission: Boolean): Boolean = hasRecordAudioPermission
}

/**
 * Pure-JVM detector for sustained silence during AudioPlaybackCapture, indicating that
 * nothing is playing or the foreground app disabled playback capture (ALLOW_CAPTURE_BY_NONE/SYSTEM).
 */
class PlaybackCaptureEvaluator(
    private val silenceChunkThreshold: Int = DEFAULT_SILENCE_CHUNKS,
    private val sampleNoiseFloor: Int = DEFAULT_NOISE_FLOOR
) {
    companion object {
        // ~3 seconds at 7.5 ms per chunk (400 chunks * 7.5 ms = 3000 ms)
        const val DEFAULT_SILENCE_CHUNKS = 400
        const val DEFAULT_NOISE_FLOOR = 2
    }

    private var consecutiveSilentChunks = 0
    var silenceDetected: Boolean = false
        private set

    fun reset() {
        consecutiveSilentChunks = 0
        silenceDetected = false
    }

    /**
     * Evaluates a 16-bit little-endian PCM buffer and returns the updated [PlaybackCaptureStatus]
     * ([PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT] or [PlaybackCaptureStatus.ACTIVE]).
     */
    fun evaluatePcm16(pcmLe: ByteArray, length: Int = pcmLe.size): PlaybackCaptureStatus {
        val effectiveLen = minOf(length, pcmLe.size).coerceAtLeast(0)
        val aligned = (effectiveLen / 2) * 2
        if (aligned < 2) {
            consecutiveSilentChunks++
        } else if (isBufferSilent(pcmLe, aligned, sampleNoiseFloor)) {
            consecutiveSilentChunks++
        } else {
            consecutiveSilentChunks = 0
            silenceDetected = false
            return PlaybackCaptureStatus.ACTIVE
        }
        if (consecutiveSilentChunks >= silenceChunkThreshold) {
            silenceDetected = true
            return PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT
        }
        return if (silenceDetected) {
            PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT
        } else {
            PlaybackCaptureStatus.ACTIVE
        }
    }

    fun currentConsecutiveSilentChunks(): Int = consecutiveSilentChunks

    internal fun isBufferSilent(pcmLe: ByteArray, alignedLength: Int, noiseFloor: Int): Boolean {
        val safeLimit = minOf(alignedLength, pcmLe.size)
        var i = 0
        while (i + 1 < safeLimit) {
            val lo = pcmLe[i].toInt() and 0xFF
            val hi = pcmLe[i + 1].toInt()
            val sample = (hi shl 8) or lo
            if (abs(sample) > noiseFloor) return false
            i += 2
        }
        return true
    }
}

/** Selectable destination sink for captured 48 kHz stereo PCM16 audio frames. */
interface AudioOutputSink : Closeable {
    fun writeStereoPcm16(data: ByteArray, length: Int = data.size)
}

/**
 * UDP sink sending 48 kHz 16-bit signed little-endian stereo PCM packets (compatible with
 * [WifiAudioReceiver] and [WifiAudioConfig.DEFAULT_PORT] = 50005).
 */
class UdpAudioSink(
    targetIp: String,
    targetPort: Int = WifiAudioConfig.DEFAULT_PORT,
    private val socket: DatagramSocket = DatagramSocket()
) : AudioOutputSink {

    @Volatile
    private var address: InetAddress = InetAddress.getByName(targetIp.trim())

    @Volatile
    private var port: Int = targetPort

    @Volatile
    private var closed = false

    fun updateTarget(targetIp: String, targetPort: Int = WifiAudioConfig.DEFAULT_PORT) {
        address = InetAddress.getByName(targetIp.trim())
        port = targetPort
    }

    override fun writeStereoPcm16(data: ByteArray, length: Int) {
        if (closed) return
        val valid = WifiAudioConfig.alignedLength(length.coerceAtMost(data.size))
        if (valid <= 0) return
        val packet = DatagramPacket(data, valid, address, port)
        socket.send(packet)
    }

    override fun close() {
        closed = true
        try {
            socket.close()
        } catch (_: Exception) {
        }
    }
}

/** Snapshot of Bluetooth audio support reported by [BluetoothAudioSupport]. */
data class BluetoothAudioSupportInfo(
    val bluetoothPresent: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val hasConnectPermission: Boolean = false,
    val bondedDevices: List<BondedAudioDevice> = emptyList(),
    val connectedA2dpOutputs: List<String> = emptyList(),
    val rfcommBridgeAvailable: Boolean = false,
    val statusText: String = "",
    val a2dpSinkUnsupportedReason: String =
        "Standard Android phones block acting as a Bluetooth A2DP Sink speaker. Use Bluetooth RFCOMM Bridge (between paired TvRemote phones) or Wi-Fi / Wi-Fi Direct."
)

data class BondedAudioDevice(
    val name: String,
    val address: String
)

/** Pure-JVM state model for Phone 1 / Phone 2 audio bridge orchestration. */
data class AudioBridgeState(
    val role: AudioBridgeRole = AudioBridgeRole.IDLE,
    val source: AudioInputSource = AudioInputSource.MEDIA_SYSTEM,
    val transport: AudioTransport = AudioTransport.WIFI,
    val targetIp: String = "",
    val targetBtAddress: String = "",
    val speakerRunning: Boolean = false,
    val senderRunning: Boolean = false,
    val btSpeakerRunning: Boolean = false,
    val captureStatus: PlaybackCaptureStatus = PlaybackCaptureStatus.READY,
    val silenceWarning: Boolean = false,
    val packetsCount: Long = 0L
)
