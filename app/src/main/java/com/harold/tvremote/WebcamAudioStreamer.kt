package com.harold.tvremote

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Streams live phone microphone audio as a continuous 16 kHz 16-bit mono WAV stream
 * over HTTP (/audio) so any PC browser on the Deckora PC Hub can listen to the webcam's
 * microphone and include it in browser-side recordings with zero extra software.
 */
class WebcamAudioStreamer(
    private val onError: ((String) -> Unit)? = null
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHANNELS = 1
        const val BITS_PER_SAMPLE = 16

        /** Standard 44-byte RIFF/WAVE header with streaming unknown data length (0xFFFFFFFF). */
        fun buildStreamingWavHeader(
            sampleRate: Int = SAMPLE_RATE,
            channels: Int = CHANNELS,
            bitsPerSample: Int = BITS_PER_SAMPLE
        ): ByteArray {
            val byteRate = sampleRate * channels * (bitsPerSample / 8)
            val blockAlign = channels * (bitsPerSample / 8)
            val buf = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            buf.put("RIFF".toByteArray(Charsets.US_ASCII))
            buf.putInt(-1) // unknown chunk size for live streaming
            buf.put("WAVE".toByteArray(Charsets.US_ASCII))
            buf.put("fmt ".toByteArray(Charsets.US_ASCII))
            buf.putInt(16) // PCM fmt chunk size
            buf.putShort(1) // PCM format
            buf.putShort(channels.toShort())
            buf.putInt(sampleRate)
            buf.putInt(byteRate)
            buf.putShort(blockAlign.toShort())
            buf.putShort(bitsPerSample.toShort())
            buf.put("data".toByteArray(Charsets.US_ASCII))
            buf.putInt(-1) // unknown data size for live streaming
            return buf.array()
        }
    }

    private val running = AtomicBoolean(false)
    private val listeners = CopyOnWriteArrayList<(ByteArray, Int) -> Unit>()

    @Volatile
    private var recorder: AudioRecord? = null

    val isRunning: Boolean get() = running.get()

    fun addListener(listener: (ByteArray, Int) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (ByteArray, Int) -> Unit) {
        listeners.remove(listener)
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)
            val rec = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                running.set(false)
                onError?.invoke("Could not initialize camera microphone.")
                return false
            }
            recorder = rec
            rec.startRecording()
            thread(name = "webcam-audio-mic") {
                val chunk = ByteArray(1600) // 50 ms @ 16kHz 16-bit mono
                try {
                    while (running.get()) {
                        val n = rec.read(chunk, 0, chunk.size)
                        if (n > 0 && listeners.isNotEmpty()) {
                            val copy = chunk.copyOf(n)
                            for (cb in listeners) {
                                try {
                                    cb(copy, n)
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) onError?.invoke("Camera audio error: ${e.message}")
                } finally {
                    stopInternal()
                }
            }
            true
        } catch (e: Exception) {
            running.set(false)
            onError?.invoke("Camera audio unavailable: ${e.message}")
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
        listeners.clear()
    }

    /** Convenience helper to write streaming WAV header to an HTTP client OutputStream. */
    fun writeWavHeader(out: OutputStream) {
        out.write(buildStreamingWavHeader())
        out.flush()
    }
}
