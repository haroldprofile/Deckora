package com.harold.tvremote

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Android-to-Android Mic Intercom / Wireless Mic sender:
 * Captures 48 kHz 16-bit mono microphone audio via AudioRecord, duplicates to stereo PCM,
 * and streams to a selectable [AudioOutputSink] ([UdpAudioSink] over Wi-Fi / Wi-Fi Direct,
 * or [BluetoothAudioSink] over Bluetooth RFCOMM).
 */
class WifiAudioSender(
    private val targetIp: String,
    private val targetPort: Int = WifiAudioConfig.DEFAULT_PORT,
    private val customSink: AudioOutputSink? = null,
    private val onStats: ((packets: Long, active: Boolean) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null
) {
    constructor(
        targetIp: String,
        targetPort: Int = WifiAudioConfig.DEFAULT_PORT,
        onStats: ((packets: Long, active: Boolean) -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) : this(targetIp, targetPort, null, onStats, onError)

    companion object {
        const val MONO_CHUNK_BYTES = 720 // 360 mono frames -> 1440 stereo bytes (7.5 ms)
        private const val MAX_CONSECUTIVE_READ_ERRORS = 5

        /** Converts 16-bit little-endian mono PCM bytes into interleaved stereo (L=R) PCM bytes. */
        fun monoToStereoPcm16(mono: ByteArray, length: Int = mono.size): ByteArray {
            val effectiveLen = length.coerceIn(0, mono.size)
            val aligned = (effectiveLen / 2) * 2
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

        /** Downmixes 16-bit little-endian interleaved stereo PCM bytes into mono PCM bytes (average of L and R). */
        fun stereoToMonoPcm16(stereo: ByteArray, length: Int = stereo.size): ByteArray {
            val aligned = WifiAudioConfig.alignedLength(length.coerceAtMost(stereo.size))
            val mono = ByteArray(aligned / 2)
            var i = 0
            var o = 0
            while (i + 3 < aligned) {
                val l = ((stereo[i + 1].toInt() shl 8) or (stereo[i].toInt() and 0xFF))
                val r = ((stereo[i + 3].toInt() shl 8) or (stereo[i + 2].toInt() and 0xFF))
                val avg = (l + r) / 2
                mono[o++] = (avg and 0xFF).toByte()
                mono[o++] = ((avg shr 8) and 0xFF).toByte()
                i += 4
            }
            return mono
        }
    }

    private val running = AtomicBoolean(false)
    private val cleanedUp = AtomicBoolean(false)
    private val packets = AtomicLong(0L)

    @Volatile
    private var recorder: AudioRecord? = null

    @Volatile
    private var activeSink: AudioOutputSink? = null

    @Volatile
    private var txThread: Thread? = null

    val isRunning: Boolean get() = running.get()

    fun updateTarget(ip: String, port: Int = WifiAudioConfig.DEFAULT_PORT) {
        (activeSink as? UdpAudioSink)?.updateTarget(ip, port)
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        cleanedUp.set(false)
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

            val sink = customSink ?: UdpAudioSink(targetIp, targetPort)
            recorder = rec
            activeSink = sink
            rec.startRecording()
            onStats?.invoke(0L, true)

            txThread = thread(name = "wifi-audio-tx") {
                val monoBuf = ByteArray(MONO_CHUNK_BYTES)
                var consecutiveReadErrors = 0
                try {
                    while (running.get()) {
                        val read = rec.read(monoBuf, 0, monoBuf.size)
                        if (read < 0) {
                            if (!running.get()) break
                            consecutiveReadErrors++
                            if (consecutiveReadErrors >= MAX_CONSECUTIVE_READ_ERRORS) {
                                onError?.invoke("Microphone read failed (code $read).")
                                break
                            }
                            try {
                                Thread.sleep(10L)
                            } catch (_: InterruptedException) {
                                break
                            }
                            continue
                        }
                        consecutiveReadErrors = 0
                        if (read >= 2 && running.get()) {
                            val stereo = monoToStereoPcm16(monoBuf, read)
                            sink.writeStereoPcm16(stereo, stereo.size)
                            val count = packets.incrementAndGet()
                            if (count == 1L || count % 40L == 0L) {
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
            stopInternal()
            onError?.invoke("Could not start Mic Intercom: ${e.message}")
            false
        }
    }

    fun stop() {
        running.set(false)
        try {
            recorder?.stop()
        } catch (_: Exception) {
        }
        val t = txThread
        txThread = null
        if (t != null && t !== Thread.currentThread()) {
            try {
                t.join(500)
            } catch (_: InterruptedException) {
            }
        }
        stopInternal()
    }

    private fun stopInternal() {
        if (!cleanedUp.compareAndSet(false, true)) return
        running.set(false)
        val rec = recorder
        recorder = null
        try { rec?.stop() } catch (_: Exception) {}
        try { rec?.release() } catch (_: Exception) {}
        val sink = activeSink
        activeSink = null
        try { sink?.close() } catch (_: Exception) {}
        onStats?.invoke(packets.get(), false)
    }
}
