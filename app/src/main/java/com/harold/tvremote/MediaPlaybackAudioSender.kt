package com.harold.tvremote

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Captures Phone 2 playing media/system audio on Android 10+ (API 29+) via
 * [AudioPlaybackCaptureConfiguration] and [AudioRecord] at 48 kHz stereo PCM16
 * (with mono-to-stereo fallback), routing frames to [AudioOutputSink] (UDP 50005 or BT RFCOMM).
 */
@RequiresApi(Build.VERSION_CODES.Q)
class MediaPlaybackAudioSender(
    private val mediaProjection: MediaProjection,
    private val sink: AudioOutputSink,
    private val evaluator: PlaybackCaptureEvaluator = PlaybackCaptureEvaluator(),
    private val onStats: ((packets: Long, active: Boolean) -> Unit)? = null,
    private val onSilenceChanged: ((silentWarning: Boolean) -> Unit)? = null,
    private val onProjectionStopped: (() -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null
) {
    companion object {
        const val STEREO_CHUNK_BYTES = 1440 // 360 frames * 4 bytes (7.5 ms at 48 kHz stereo)
        const val MONO_CHUNK_BYTES = 720    // 360 frames * 2 bytes (7.5 ms at 48 kHz mono)
        private const val MAX_CONSECUTIVE_READ_ERRORS = 5
    }

    private val running = AtomicBoolean(false)
    private val cleanedUp = AtomicBoolean(false)
    private val packets = AtomicLong(0L)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var recorder: AudioRecord? = null

    @Volatile
    private var txThread: Thread? = null

    @Volatile
    private var lastSilenceState = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            val wasRunning = running.getAndSet(false)
            try {
                recorder?.stop()
            } catch (_: Exception) {
            }
            if (wasRunning || !cleanedUp.get()) {
                onProjectionStopped?.invoke()
            }
        }
    }

    val isRunning: Boolean get() = running.get()

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        cleanedUp.set(false)
        packets.set(0L)
        evaluator.reset()
        lastSilenceState = false

        return try {
            mediaProjection.registerCallback(projectionCallback, mainHandler)

            val config = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            var isMonoFallback = false
            var rec = createAudioRecord(config, AudioFormat.CHANNEL_IN_STEREO, STEREO_CHUNK_BYTES * 4)
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                try { rec?.release() } catch (_: Exception) {}
                isMonoFallback = true
                rec = createAudioRecord(config, AudioFormat.CHANNEL_IN_MONO, MONO_CHUNK_BYTES * 4)
            }

            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                try { rec?.release() } catch (_: Exception) {}
                running.set(false)
                cleanup()
                onError?.invoke("Could not initialize playback audio capture. Ensure Microphone permission is granted.")
                return false
            }

            recorder = rec
            rec.startRecording()
            onStats?.invoke(0L, true)

            txThread = thread(name = "media-playback-tx") {
                val bufSize = if (isMonoFallback) MONO_CHUNK_BYTES else STEREO_CHUNK_BYTES
                val buf = ByteArray(bufSize)
                var consecutiveReadErrors = 0
                try {
                    while (running.get()) {
                        val read = rec.read(buf, 0, buf.size)
                        if (read < 0) {
                            if (!running.get()) break
                            consecutiveReadErrors++
                            if (consecutiveReadErrors >= MAX_CONSECUTIVE_READ_ERRORS) {
                                onError?.invoke("Media capture read failed (code $read).")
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
                            val stereo = if (isMonoFallback) {
                                WifiAudioSender.monoToStereoPcm16(buf, read)
                            } else {
                                buf
                            }
                            val stereoLen = if (isMonoFallback) {
                                stereo.size
                            } else {
                                WifiAudioConfig.alignedLength(read)
                            }
                            if (stereoLen > 0) {
                                val status = evaluator.evaluatePcm16(stereo, stereoLen)
                                val silent = status == PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT
                                if (silent != lastSilenceState) {
                                    lastSilenceState = silent
                                    onSilenceChanged?.invoke(silent)
                                }
                                sink.writeStereoPcm16(stereo, stereoLen)
                                val count = packets.incrementAndGet()
                                if (count == 1L || count % 40L == 0L) {
                                    onStats?.invoke(count, true)
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) {
                        onError?.invoke("Media capture stream error: ${e.message}")
                    }
                } finally {
                    running.set(false)
                    cleanup()
                }
            }
            true
        } catch (e: SecurityException) {
            running.set(false)
            cleanup()
            onError?.invoke("Audio capture permission required: ${e.message}")
            false
        } catch (e: Exception) {
            running.set(false)
            cleanup()
            onError?.invoke("Could not start playback audio capture: ${e.message}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(
        config: AudioPlaybackCaptureConfiguration,
        channelMask: Int,
        minBufferFloor: Int
    ): AudioRecord? {
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                WifiAudioConfig.SAMPLE_RATE,
                channelMask,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(minBufferFloor)

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(WifiAudioConfig.SAMPLE_RATE)
                .setChannelMask(channelMask)
                .build()

            AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf)
                .setAudioPlaybackCaptureConfig(config)
                .build()
        } catch (_: Exception) {
            null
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
        cleanup()
    }

    private fun cleanup() {
        if (!cleanedUp.compareAndSet(false, true)) return
        running.set(false)
        try {
            mediaProjection.unregisterCallback(projectionCallback)
        } catch (_: Exception) {
        }
        val rec = recorder
        recorder = null
        try { rec?.stop() } catch (_: Exception) {}
        try { rec?.release() } catch (_: Exception) {}
        try { sink.close() } catch (_: Exception) {}
        onStats?.invoke(packets.get(), false)
    }
}
