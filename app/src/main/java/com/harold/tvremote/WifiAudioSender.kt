package com.harold.tvremote

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Android-to-Android Mic Intercom / Wireless Mic sender:
 * Captures 48 kHz 16-bit mono microphone audio via AudioRecord, duplicates to stereo PCM,
 * and streams 1440-byte UDP packets directly to another TvRemote phone running Wi-Fi Speaker.
 */
class WifiAudioSender(
    private val targetIp: String,
    private val targetPort: Int = WifiAudioConfig.DEFAULT_PORT,
    private val onStats: ((packets: Long, active: Boolean) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null
) {
    companion object {
        private const val MONO_CHUNK_BYTES = 720 // 360 mono frames -> 1440 stereo bytes (7.5 ms)

        /** Converts 16-bit little-endian mono PCM bytes into interleaved stereo (L=R) PCM bytes. */
        fun monoToStereoPcm16(mono: ByteArray, length: Int = mono.size): ByteArray {
            val aligned = (length / 2) * 2
            val stereo = ByteArray(aligned * 2)
            var i = 0
            var o = 0
            while (i < aligned) {
                val lo = mono[i]
                val hi = mono[i + 1]
                stereo[o++] = lo
                stereo[o++] = hi
                stereo[o++] = lo
                stereo[o++] = hi
                i += 2
            }
            return stereo
        }
    }

    private val running = AtomicBoolean(false)
    private val packets = AtomicLong(0L)

    @Volatile
    private var recorder: AudioRecord? = null

    @Volatile
    private var socket: DatagramSocket? = null

    val isRunning: Boolean get() = running.get()

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        packets.set(0L)
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                WifiAudioConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(MONO_CHUNK_BYTES * 4)

            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                WifiAudioConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                running.set(false)
                onError?.invoke("Could not initialize microphone.")
                return false
            }

            val sock = DatagramSocket()
            val addr = InetAddress.getByName(targetIp)
            recorder = rec
            socket = sock
            rec.startRecording()
            onStats?.invoke(0L, true)

            thread(name = "wifi-audio-tx") {
                val monoBuf = ByteArray(MONO_CHUNK_BYTES)
                try {
                    while (running.get()) {
                        val read = rec.read(monoBuf, 0, monoBuf.size)
                        if (read >= 2) {
                            val stereo = monoToStereoPcm16(monoBuf, read)
                            sock.send(DatagramPacket(stereo, stereo.size, addr, targetPort))
                            val count = packets.incrementAndGet()
                            if (count % 40L == 1L) {
                                onStats?.invoke(count, true)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) {
                        onError?.invoke("Mic stream error: ${e.message}")
                    }
                } finally {
                    stopInternal()
                }
            }
            true
        } catch (e: Exception) {
            running.set(false)
            onError?.invoke("Could not start Mic Intercom: ${e.message}")
            false
        }
    }

    fun stop() {
        running.set(false)
        stopInternal()
    }

    private fun stopInternal() {
        running.set(false)
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        onStats?.invoke(packets.get(), false)
    }
}
