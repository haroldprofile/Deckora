package com.harold.tvremote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Inspects device Bluetooth adapter, BLUETOOTH_CONNECT permission, bonded devices, and
 * connected A2DP audio outputs to report R2 Bluetooth audio routing support.
 */
object BluetoothAudioSupport {
    const val SERVICE_NAME = "TvRemoteAudioBridge"
    val BRIDGE_UUID: UUID = UUID.fromString("8d74c2a0-7f1e-4b3a-9c5d-2e6f1a0b4c8d")

    fun hasConnectPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun inspect(ctx: Context): BluetoothAudioSupportInfo {
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        val audioMgr = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        val a2dpNames = try {
            audioMgr?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
                ?.mapNotNull { it.productName?.toString()?.trim()?.takeIf { n -> n.isNotEmpty() } }
                ?.distinct()
                .orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        if (adapter == null) {
            return BluetoothAudioSupportInfo(
                bluetoothPresent = false,
                connectedA2dpOutputs = a2dpNames,
                rfcommBridgeAvailable = false,
                statusText = "This device has no Bluetooth adapter. Use Wi-Fi or Wi-Fi Direct."
            )
        }

        val hasPerm = hasConnectPermission(ctx)
        if (!hasPerm) {
            return BluetoothAudioSupportInfo(
                bluetoothPresent = true,
                bluetoothEnabled = false,
                hasConnectPermission = false,
                connectedA2dpOutputs = a2dpNames,
                rfcommBridgeAvailable = false,
                statusText = "Grant Nearby Devices / Bluetooth permission to use Bluetooth audio bridge."
            )
        }

        val enabled = try {
            adapter.isEnabled
        } catch (_: SecurityException) {
            false
        }
        if (!enabled) {
            return BluetoothAudioSupportInfo(
                bluetoothPresent = true,
                bluetoothEnabled = false,
                hasConnectPermission = true,
                connectedA2dpOutputs = a2dpNames,
                rfcommBridgeAvailable = false,
                statusText = "Turn Bluetooth on to connect paired phones."
            )
        }

        val bonded = try {
            adapter.bondedDevices.orEmpty()
                .map { d ->
                    BondedAudioDevice(
                        name = d.name?.ifBlank { d.address } ?: d.address,
                        address = d.address
                    )
                }
                .sortedBy { it.name.lowercase() }
        } catch (_: SecurityException) {
            emptyList()
        }

        val status = when {
            bonded.isEmpty() -> "Bluetooth on, no paired phones yet. Pair Phone 1 & Phone 2 in Android Bluetooth settings."
            a2dpNames.isNotEmpty() -> "BT Bridge ready (${bonded.size} paired) · A2DP output: ${a2dpNames.joinToString()}"
            else -> "BT Bridge ready (${bonded.size} paired device(s))."
        }

        return BluetoothAudioSupportInfo(
            bluetoothPresent = true,
            bluetoothEnabled = true,
            hasConnectPermission = true,
            bondedDevices = bonded,
            connectedA2dpOutputs = a2dpNames,
            rfcommBridgeAvailable = true,
            statusText = status
        )
    }

    /** Returns null if RFCOMM bridge can operate with [targetAddress] (if provided), else user-friendly error. */
    @SuppressLint("MissingPermission")
    fun validateForBridge(ctx: Context, targetAddress: String? = null): String? {
        if (!hasConnectPermission(ctx)) return "Allow Bluetooth permission first."
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: return "This device has no Bluetooth adapter."
        if (!adapter.isEnabled) return "Turn Bluetooth on first."
        if (targetAddress != null) {
            val clean = targetAddress.trim()
            if (clean.isEmpty()) return "Select a paired Bluetooth phone first."
            val isBonded = try {
                adapter.bondedDevices.orEmpty().any { it.address.equals(clean, ignoreCase = true) }
            } catch (_: SecurityException) {
                false
            }
            if (!isBonded) {
                return "Device $clean is not paired. Pair both phones in Android Bluetooth settings first."
            }
        }
        return null
    }
}

data class BluetoothAudioHeader(
    val flags: Int,
    val seq: Int,
    val payloadLen: Int
)

data class BluetoothAudioFrame(
    val flags: Int,
    val seq: Int,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BluetoothAudioFrame) return false
        return flags == other.flags && seq == other.seq && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = flags
        result = 31 * result + seq
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

/**
 * Pure-JVM 8-byte binary framing codec for Classic Bluetooth RFCOMM (SPP) audio streaming.
 *
 * Frame layout:
 * - Bytes 0..1: magic `0x54, 0x52` ('TR')
 * - Byte 2: `flags` (`0` = 48 kHz stereo PCM16, `1` = 48 kHz mono PCM16 default)
 * - Byte 3: `seq` (unsigned byte sequence 0..255)
 * - Bytes 4..7: `payloadLen` (big-endian int, `0 < payloadLen <= 8192`)
 * - Bytes 8..(8 + payloadLen - 1): raw PCM16 little-endian audio payload
 */
object BluetoothAudioFraming {
    const val MAGIC_0: Byte = 0x54 // 'T'
    const val MAGIC_1: Byte = 0x52 // 'R'
    const val HEADER_SIZE = 8
    const val FLAG_STEREO_48K = 0
    const val FLAG_MONO_48K = 1
    const val MAX_PAYLOAD_BYTES = 8192

    fun frameAlignmentForFlags(flags: Int): Int = when (flags) {
        FLAG_STEREO_48K -> 4
        FLAG_MONO_48K -> 2
        else -> throw IllegalArgumentException("Unsupported Bluetooth audio flags: $flags")
    }

    fun encodeFrame(
        flags: Int,
        seq: Int,
        payload: ByteArray,
        length: Int = payload.size
    ): ByteArray {
        val align = frameAlignmentForFlags(flags)
        if (length <= 0 || length > MAX_PAYLOAD_BYTES || length > payload.size) {
            throw IllegalArgumentException("Invalid Bluetooth audio payload length: $length")
        }
        if (length % align != 0) {
            throw IllegalArgumentException("Payload length $length is not aligned to $align bytes for flags=$flags")
        }
        val out = ByteArray(HEADER_SIZE + length)
        out[0] = MAGIC_0
        out[1] = MAGIC_1
        out[2] = (flags and 0xFF).toByte()
        out[3] = (seq and 0xFF).toByte()
        out[4] = ((length ushr 24) and 0xFF).toByte()
        out[5] = ((length ushr 16) and 0xFF).toByte()
        out[6] = ((length ushr 8) and 0xFF).toByte()
        out[7] = (length and 0xFF).toByte()
        System.arraycopy(payload, 0, out, HEADER_SIZE, length)
        return out
    }

    fun decodeHeader(header: ByteArray): BluetoothAudioHeader {
        if (header.size < HEADER_SIZE) {
            throw IllegalArgumentException("Header too short: ${header.size}")
        }
        if (header[0] != MAGIC_0 || header[1] != MAGIC_1) {
            throw IllegalArgumentException(
                "Invalid frame magic: 0x%02X 0x%02X".format(header[0].toInt() and 0xFF, header[1].toInt() and 0xFF)
            )
        }
        val flags = header[2].toInt() and 0xFF
        val align = frameAlignmentForFlags(flags)
        val seq = header[3].toInt() and 0xFF
        val payloadLen = ((header[4].toInt() and 0xFF) shl 24) or
            ((header[5].toInt() and 0xFF) shl 16) or
            ((header[6].toInt() and 0xFF) shl 8) or
            (header[7].toInt() and 0xFF)
        if (payloadLen <= 0 || payloadLen > MAX_PAYLOAD_BYTES) {
            throw IllegalArgumentException("Payload length out of bounds: $payloadLen")
        }
        if (payloadLen % align != 0) {
            throw IllegalArgumentException("Payload length $payloadLen not aligned to $align bytes for flags=$flags")
        }
        return BluetoothAudioHeader(flags = flags, seq = seq, payloadLen = payloadLen)
    }

    fun writeFrame(
        output: OutputStream,
        flags: Int,
        seq: Int,
        payload: ByteArray,
        length: Int = payload.size
    ) {
        val frame = encodeFrame(flags, seq, payload, length)
        output.write(frame)
    }

    /**
     * Reads one framed packet from [input]. Returns `null` on clean EOF before the header starts;
     * throws [IllegalArgumentException] on invalid header/bounds and [EOFException] if truncated mid-frame.
     */
    fun readFrame(input: InputStream): BluetoothAudioFrame? {
        val header = ByteArray(HEADER_SIZE)
        val first = input.read()
        if (first == -1) return null
        header[0] = first.toByte()
        readExact(input, header, 1, HEADER_SIZE - 1)
        val decoded = decodeHeader(header)
        val payload = ByteArray(decoded.payloadLen)
        readExact(input, payload, 0, decoded.payloadLen)
        return BluetoothAudioFrame(flags = decoded.flags, seq = decoded.seq, payload = payload)
    }

    /** Converts a decoded frame payload to 48 kHz stereo PCM16 (upmixing mono frames). */
    fun toStereoPcm16(frame: BluetoothAudioFrame): ByteArray = when (frame.flags) {
        FLAG_STEREO_48K -> frame.payload
        FLAG_MONO_48K -> WifiAudioSender.monoToStereoPcm16(frame.payload, frame.payload.size)
        else -> throw IllegalArgumentException("Unsupported flags: ${frame.flags}")
    }

    /** Reads framed packets until EOF, passing 48 kHz stereo PCM16 buffers to [onStereoPcm16]. */
    fun streamFrames(input: InputStream, onStereoPcm16: (ByteArray, Int) -> Unit): Long {
        var count = 0L
        while (true) {
            val frame = readFrame(input) ?: break
            val stereo = toStereoPcm16(frame)
            if (stereo.isNotEmpty()) {
                onStereoPcm16(stereo, stereo.size)
                count++
            }
        }
        return count
    }

    private fun readExact(input: InputStream, dst: ByteArray, offset: Int, len: Int) {
        var readTotal = 0
        while (readTotal < len) {
            val n = input.read(dst, offset + readTotal, len - readTotal)
            if (n < 0) throw EOFException("Unexpected EOF after $readTotal / $len bytes")
            readTotal += n
        }
    }
}

/**
 * Pure-JVM bounded drop-oldest queue (max 8 frames ≈ 60 ms at 7.5 ms/frame) so slow Bluetooth
 * RFCOMM writes drop stale frames instead of blocking AudioRecord.read() or accumulating lag.
 */
class BoundedDropOldestFrameQueue(
    val capacity: Int = DEFAULT_CAPACITY
) {
    companion object {
        const val DEFAULT_CAPACITY = 8
    }

    private val lock = Object()
    private val deque = ArrayDeque<ByteArray>(capacity)
    private var closed = false
    private val droppedCount = AtomicLong(0L)

    init {
        require(capacity > 0) { "Capacity must be positive" }
    }

    val droppedFrames: Long get() = droppedCount.get()

    val size: Int
        get() = synchronized(lock) { deque.size }

    fun enqueue(frame: ByteArray): Boolean {
        synchronized(lock) {
            if (closed) return false
            if (deque.size >= capacity) {
                deque.removeFirst()
                droppedCount.incrementAndGet()
            }
            deque.addLast(frame)
            lock.notifyAll()
            return true
        }
    }

    fun poll(timeoutMs: Long = 200L): ByteArray? {
        synchronized(lock) {
            if (deque.isEmpty() && !closed && timeoutMs > 0L) {
                try {
                    lock.wait(timeoutMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                }
            }
            return if (deque.isEmpty()) null else deque.removeFirst()
        }
    }

    fun drainAll(): List<ByteArray> = synchronized(lock) {
        val list = deque.toList()
        deque.clear()
        list
    }

    fun close() {
        synchronized(lock) {
            closed = true
            deque.clear()
            lock.notifyAll()
        }
    }
}

/**
 * [AudioOutputSink] backed by [BluetoothAudioFraming] and [BoundedDropOldestFrameQueue].
 * Defaults to 48 kHz mono (`FLAG_MONO_48K`, 768 kbps) so Classic BT SPP stays responsive.
 */
class BluetoothAudioSink(
    private val queue: BoundedDropOldestFrameQueue = BoundedDropOldestFrameQueue(),
    private val monoDefault: Boolean = true,
    private val onClose: (() -> Unit)? = null
) : AudioOutputSink {

    private val seq = AtomicInteger(0)

    override fun writeStereoPcm16(data: ByteArray, length: Int) {
        val valid = WifiAudioConfig.alignedLength(length.coerceAtMost(data.size))
        if (valid <= 0) return
        val s = seq.getAndIncrement() and 0xFF
        val frame = if (monoDefault) {
            val mono = WifiAudioSender.stereoToMonoPcm16(data, valid)
            if (mono.isEmpty()) return
            BluetoothAudioFraming.encodeFrame(
                flags = BluetoothAudioFraming.FLAG_MONO_48K,
                seq = s,
                payload = mono,
                length = mono.size
            )
        } else {
            BluetoothAudioFraming.encodeFrame(
                flags = BluetoothAudioFraming.FLAG_STEREO_48K,
                seq = s,
                payload = data,
                length = valid
            )
        }
        queue.enqueue(frame)
    }

    override fun close() {
        queue.close()
        onClose?.invoke()
    }
}

/**
 * Phone 1 Bluetooth RFCOMM server receiving framed 48 kHz PCM16 audio from Phone 2,
 * upmixing mono frames to stereo, and playing through a low-latency [AudioTrack].
 */
class BluetoothAudioServer(
    private val context: Context,
    private val onStats: ((packets: Long, active: Boolean) -> Unit)? = null,
    private val onStatus: ((String) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null
) {
    private val running = AtomicBoolean(false)
    private val cleanedUp = AtomicBoolean(false)
    private val packetCount = AtomicLong(0L)

    @Volatile
    private var serverSocket: BluetoothServerSocket? = null

    @Volatile
    private var clientSocket: BluetoothSocket? = null

    @Volatile
    private var audioTrack: AudioTrack? = null

    @Volatile
    private var acceptThread: Thread? = null

    val isRunning: Boolean get() = running.get()

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        val problem = BluetoothAudioSupport.validateForBridge(context)
        if (problem != null) {
            running.set(false)
            onError?.invoke(problem)
            return false
        }
        cleanedUp.set(false)
        packetCount.set(0L)

        return try {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                ?: throw IllegalStateException("Bluetooth adapter unavailable")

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

            val srv = adapter.listenUsingRfcommWithServiceRecord(
                BluetoothAudioSupport.SERVICE_NAME,
                BluetoothAudioSupport.BRIDGE_UUID
            )

            audioTrack = track
            serverSocket = srv
            track.play()
            onStats?.invoke(0L, true)
            onStatus?.invoke("Bluetooth Speaker waiting for Phone 2...")

            acceptThread = thread(name = "bt-audio-server") {
                try {
                    while (running.get()) {
                        val sock = try {
                            srv.accept()
                        } catch (_: IOException) {
                            break
                        } ?: break
                        clientSocket = sock
                        onStatus?.invoke("Bluetooth Speaker connected to ${sock.remoteDevice?.name ?: "Phone 2"}")
                        try {
                            val input = sock.inputStream
                            while (running.get()) {
                                val frame = BluetoothAudioFraming.readFrame(input) ?: break
                                val stereo = BluetoothAudioFraming.toStereoPcm16(frame)
                                if (stereo.isNotEmpty()) {
                                    track.write(stereo, 0, stereo.size)
                                    val count = packetCount.incrementAndGet()
                                    if (count == 1L || count % 40L == 0L) {
                                        onStats?.invoke(count, true)
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            if (running.get()) {
                                onStatus?.invoke("Bluetooth audio peer disconnected: ${e.message}")
                            }
                        } finally {
                            try { sock.close() } catch (_: Exception) {}
                            clientSocket = null
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) onError?.invoke("Bluetooth Speaker error: ${e.message}")
                } finally {
                    running.set(false)
                    cleanup()
                }
            }
            true
        } catch (e: Exception) {
            running.set(false)
            cleanup()
            onError?.invoke("Could not start Bluetooth Speaker: ${e.message}")
            false
        }
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        try { clientSocket?.close() } catch (_: Exception) {}
        val t = acceptThread
        acceptThread = null
        if (t != null && t !== Thread.currentThread()) {
            try { t.join(500) } catch (_: InterruptedException) {}
        }
        cleanup()
    }

    private fun cleanup() {
        if (!cleanedUp.compareAndSet(false, true)) return
        val srv = serverSocket
        serverSocket = null
        try { srv?.close() } catch (_: Exception) {}
        val cli = clientSocket
        clientSocket = null
        try { cli?.close() } catch (_: Exception) {}
        val track = audioTrack
        audioTrack = null
        try {
            track?.pause()
            track?.flush()
            track?.stop()
            track?.release()
        } catch (_: Exception) {}
        onStats?.invoke(packetCount.get(), false)
    }
}

/**
 * Phone 2 Bluetooth RFCOMM client connecting to bonded Phone 1 and draining frames from a
 * [BoundedDropOldestFrameQueue] (max 8 frames) so AudioRecord never stalls on BT write backpressure.
 */
class BluetoothAudioClient(
    private val context: Context,
    private val targetAddress: String,
    private val onError: ((String) -> Unit)? = null
) {
    val queue = BoundedDropOldestFrameQueue(BoundedDropOldestFrameQueue.DEFAULT_CAPACITY)
    private val running = AtomicBoolean(false)

    @Volatile
    private var socket: BluetoothSocket? = null

    @Volatile
    private var writerThread: Thread? = null

    val isRunning: Boolean get() = running.get()

    fun createSink(): BluetoothAudioSink = BluetoothAudioSink(
        queue = queue,
        monoDefault = true,
        onClose = { stop() }
    )

    @SuppressLint("MissingPermission")
    fun connect(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        val problem = BluetoothAudioSupport.validateForBridge(context, targetAddress)
        if (problem != null) {
            running.set(false)
            onError?.invoke(problem)
            return false
        }

        return try {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                ?: throw IllegalStateException("Bluetooth adapter unavailable")
            val device: BluetoothDevice = adapter.getRemoteDevice(targetAddress.trim())
            val sock = device.createRfcommSocketToServiceRecord(BluetoothAudioSupport.BRIDGE_UUID)
            try { adapter.cancelDiscovery() } catch (_: SecurityException) {}
            sock.connect()
            socket = sock

            writerThread = thread(name = "bt-audio-client-tx") {
                try {
                    val out = sock.outputStream
                    while (running.get()) {
                        val frame = queue.poll(200L) ?: continue
                        out.write(frame)
                    }
                } catch (e: Exception) {
                    if (running.get()) {
                        onError?.invoke("Bluetooth audio disconnected: ${e.message}")
                    }
                } finally {
                    stop()
                }
            }
            true
        } catch (e: Exception) {
            running.set(false)
            stop()
            onError?.invoke("Could not connect Bluetooth audio to $targetAddress: ${e.message}")
            false
        }
    }

    fun stop() {
        running.set(false)
        queue.close()
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        val t = writerThread
        writerThread = null
        if (t != null && t !== Thread.currentThread()) {
            try { t.join(500) } catch (_: InterruptedException) {}
        }
    }
}
