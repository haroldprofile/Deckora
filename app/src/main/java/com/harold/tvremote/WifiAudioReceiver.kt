package com.harold.tvremote

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Shared constants and formatting helpers for Wi-Fi Speaker mode (48 kHz 16-bit stereo PCM over UDP). */
object WifiAudioConfig {
    const val DEFAULT_PORT = 50005
    const val SAMPLE_RATE = 48_000
    const val CHANNELS = 2
    const val BYTES_PER_SAMPLE = 2
    const val FRAME_BYTES = CHANNELS * BYTES_PER_SAMPLE // 4 bytes per stereo frame
    const val MAX_PACKET_BYTES = 4096

    /** Aligns raw UDP payload length down to an even 16-bit stereo frame boundary. */
    fun alignedLength(rawLength: Int): Int {
        if (rawLength < FRAME_BYTES) return 0
        return rawLength - (rawLength % FRAME_BYTES)
    }

    fun pythonCommand(phoneIp: String, port: Int = DEFAULT_PORT): String =
        "python tools/pc_audio_sender.py ${phoneIp.ifBlank { "<phone-ip>" }} $port"

    fun ffmpegCommand(phoneIp: String, port: Int = DEFAULT_PORT): String =
        "ffmpeg -f dshow -i audio=\"Stereo Mix\" -f s16le -ar $SAMPLE_RATE -ac $CHANNELS udp://${phoneIp.ifBlank { "<phone-ip>" }}:$port?pkt_size=1440"
}

/**
 * Receives raw 48 kHz 16-bit signed little-endian stereo PCM packets over UDP
 * and plays them through Android's AudioTrack with low-latency buffering.
 */
class WifiAudioReceiver(
    private val port: Int = WifiAudioConfig.DEFAULT_PORT,
    private val onStats: ((packets: Long, active: Boolean) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null
) {
    private val running = AtomicBoolean(false)
    private val cleanedUp = AtomicBoolean(false)
    private val packetCount = AtomicLong(0L)

    @Volatile
    private var socket: DatagramSocket? = null

    @Volatile
    private var audioTrack: AudioTrack? = null

    @Volatile
    private var rxThread: Thread? = null

    val isRunning: Boolean get() = running.get()
    val packetsReceived: Long get() = packetCount.get()

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        cleanedUp.set(false)
        packetCount.set(0L)
        return try {
            val minBuf = AudioTrack.getMinBufferSize(
                WifiAudioConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(WifiAudioConfig.MAX_PACKET_BYTES)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(WifiAudioConfig.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()

            val sock = DatagramSocket(port).apply {
                reuseAddress = true
                receiveBufferSize = 65536
                soTimeout = 1000
            }

            audioTrack = track
            socket = sock
            track.play()
            onStats?.invoke(0L, true)

            rxThread = thread(name = "wifi-audio-rx") {
                val buf = ByteArray(WifiAudioConfig.MAX_PACKET_BYTES)
                val packet = DatagramPacket(buf, buf.size)
                try {
                    while (running.get()) {
                        try {
                            sock.receive(packet)
                            val validLen = WifiAudioConfig.alignedLength(packet.length)
                            if (validLen > 0) {
                                track.write(buf, 0, validLen)
                                val count = packetCount.incrementAndGet()
                                if (count == 1L || count % 50L == 0L) {
                                    onStats?.invoke(count, true)
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            // Idle timeout; stay ready for incoming PC or Phone 2 audio.
                        }
                    }
                } catch (e: SocketException) {
                    if (running.get()) onError?.invoke("Wi-Fi Speaker socket closed: ${e.message}")
                } catch (e: Exception) {
                    if (running.get()) onError?.invoke("Wi-Fi Speaker error: ${e.message}")
                } finally {
                    running.set(false)
                    cleanup()
                }
            }
            true
        } catch (e: Exception) {
            running.set(false)
            cleanup()
            onError?.invoke("Could not start Wi-Fi Speaker on port $port: ${e.message}")
            false
        }
    }

    fun stop() {
        running.set(false)
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        val t = rxThread
        rxThread = null
        if (t != null && t !== Thread.currentThread()) {
            try {
                t.join(500)
            } catch (_: InterruptedException) {
            }
        }
        cleanup()
    }

    private fun cleanup() {
        if (!cleanedUp.compareAndSet(false, true)) return
        val sock = socket
        socket = null
        try {
            sock?.close()
        } catch (_: Exception) {
        }
        val track = audioTrack
        audioTrack = null
        try {
            track?.pause()
            track?.flush()
            track?.stop()
            track?.release()
        } catch (_: Exception) {
        }
        onStats?.invoke(packetCount.get(), false)
    }
}
