package com.harold.tvremote

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

enum class FileTransportType(val priority: Int, val label: String) {
    LAN_WIFI(1, "LAN Wi-Fi"),
    HOTSPOT(2, "Phone Hotspot"),
    WIFI_DIRECT(3, "Wi-Fi Direct"),
    BLUETOOTH(4, "Bluetooth")
}

data class LocalTransportSnapshot(
    val lanIp: String = "",
    val lanAvailable: Boolean = false,
    val hotspotIp: String = "",
    val hotspotAvailable: Boolean = false,
    val wifiDirectConnected: Boolean = false,
    val wifiDirectIp: String = "",
    val wifiDirectPermissionsGranted: Boolean = false,
    val bluetoothAvailable: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val bluetoothPairedTargetAddress: String = "",
    val bluetoothPermissionsGranted: Boolean = false
)

/**
 * Pure-JVM selector prioritizing fastest local transports (`LAN_WIFI > HOTSPOT > WIFI_DIRECT > BLUETOOTH`)
 * with user preference override (when available) and actionable unavailability diagnostics.
 */
object FileTransferTransportSelector {

    fun isAvailable(type: FileTransportType, snapshot: LocalTransportSnapshot): Boolean = when (type) {
        FileTransportType.LAN_WIFI -> snapshot.lanAvailable && snapshot.lanIp.isNotBlank()
        FileTransportType.HOTSPOT -> snapshot.hotspotAvailable && snapshot.hotspotIp.isNotBlank()
        FileTransportType.WIFI_DIRECT -> snapshot.wifiDirectPermissionsGranted &&
            snapshot.wifiDirectConnected &&
            snapshot.wifiDirectIp.isNotBlank()
        FileTransportType.BLUETOOTH -> snapshot.bluetoothPermissionsGranted &&
            snapshot.bluetoothAvailable &&
            snapshot.bluetoothEnabled &&
            snapshot.bluetoothPairedTargetAddress.isNotBlank()
    }

    fun selectOrderedTransports(
        snapshot: LocalTransportSnapshot,
        preferred: FileTransportType? = null
    ): List<FileTransportType> {
        val available = FileTransportType.values()
            .filter { isAvailable(it, snapshot) }
            .sortedBy { it.priority }
        if (preferred != null && preferred in available) {
            return listOf(preferred) + available.filter { it != preferred }
        }
        return available
    }

    fun describeUnavailableReason(snapshot: LocalTransportSnapshot): String {
        val issues = mutableListOf<String>()
        if (!snapshot.lanAvailable && !snapshot.hotspotAvailable) {
            issues.add("Connect to Wi-Fi or enable Phone Hotspot for fastest LAN transfer.")
        }
        if (!snapshot.wifiDirectPermissionsGranted) {
            val permHint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                "Nearby Wi-Fi Devices"
            } else {
                "Location / Wi-Fi"
            }
            issues.add("Grant $permHint permission for Wi-Fi Direct.")
        } else if (!snapshot.wifiDirectConnected || snapshot.wifiDirectIp.isBlank()) {
            issues.add("Wi-Fi Direct group is not connected.")
        }
        if (!snapshot.bluetoothAvailable) {
            issues.add("No Bluetooth adapter available.")
        } else if (!snapshot.bluetoothPermissionsGranted) {
            issues.add("Grant Bluetooth / Nearby Devices permission.")
        } else if (!snapshot.bluetoothEnabled) {
            issues.add("Turn Bluetooth on.")
        } else if (snapshot.bluetoothPairedTargetAddress.isBlank()) {
            issues.add("Select a paired Bluetooth device for Bluetooth fallback.")
        }
        return issues.joinToString(" ").ifBlank { "No local transport available." }
    }

    fun inspectSnapshot(
        context: Context,
        wifiDirectState: WifiDirectState = WifiDirectState(),
        btTargetAddress: String = ""
    ): LocalTransportSnapshot {
        var lanIp = ""
        var hotspotIp = ""
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.orEmpty().lowercase()
                val ipv4 = iface.inetAddresses.toList()
                    .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                    ?.hostAddress.orEmpty()
                if (ipv4.isEmpty()) continue
                when {
                    name.startsWith("swlan") || name.startsWith("ap") -> if (hotspotIp.isEmpty()) hotspotIp = ipv4
                    name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("eth") ->
                        if (lanIp.isEmpty()) lanIp = ipv4
                }
            }
        } catch (_: Exception) {
        }
        if (lanIp.isEmpty()) {
            val resolved = WifiNetworkResolver.resolveBestLocalIpv4(context)
            if (resolved.isNotBlank() && resolved != hotspotIp) {
                lanIp = resolved
            }
        }

        val p2pPerms = WifiDirectLogic.requiredPermissions(Build.VERSION.SDK_INT)
            .all { androidx.core.content.ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        val p2pConnected = wifiDirectState.phase == WifiDirectPhase.CONNECTED && wifiDirectState.groupOwnerIp.isNotBlank()

        val btInfo = BluetoothAudioSupport.inspect(context)
        val cleanBtTarget = btTargetAddress.trim().ifEmpty {
            btInfo.bondedDevices.firstOrNull()?.address.orEmpty()
        }

        return LocalTransportSnapshot(
            lanIp = lanIp,
            lanAvailable = lanIp.isNotBlank(),
            hotspotIp = hotspotIp,
            hotspotAvailable = hotspotIp.isNotBlank(),
            wifiDirectConnected = p2pConnected,
            wifiDirectIp = wifiDirectState.groupOwnerIp,
            wifiDirectPermissionsGranted = p2pPerms,
            bluetoothAvailable = btInfo.bluetoothPresent,
            bluetoothEnabled = btInfo.bluetoothEnabled,
            bluetoothPairedTargetAddress = cleanBtTarget,
            bluetoothPermissionsGranted = btInfo.hasConnectPermission
        )
    }
}

data class TransferProgress(
    val transferId: String,
    val fileName: String,
    val transportLabel: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val fraction: Float,
    val completed: Boolean = false,
    val error: String? = null
)

data class FileTransferMeta(
    val transferId: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String
)

data class FileTransferResult(
    val ok: Boolean,
    val transferId: String = "",
    val fileName: String = "",
    val bytesTransferred: Long = 0L,
    val sha256: String = "",
    val usedTransport: FileTransportType? = null,
    val savedFile: File? = null,
    val error: String = ""
)

data class StagedSharedFile(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val file: File,
    val baseDir: File,
    val isReceived: Boolean = false,
    val addedAtMs: Long = System.currentTimeMillis()
)

/**
 * Thread-safe registry for outgoing staged files (`GET /files`, `/download/file?id=...`)
 * and incoming browser uploads (`POST /api/upload`).
 */
object WebHubFileRegistry {
    private val files = ConcurrentHashMap<String, StagedSharedFile>()
    private val listeners = CopyOnWriteArrayList<(List<StagedSharedFile>) -> Unit>()

    fun addListener(listener: (List<StagedSharedFile>) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun listFiles(): List<StagedSharedFile> =
        files.values.sortedByDescending { it.addedAtMs }

    fun get(id: String): StagedSharedFile? = files[id.trim()]

    fun stageFile(
        file: File,
        baseDir: File,
        fileName: String = file.name,
        mimeType: String = "application/octet-stream",
        sha256: String = "",
        isReceived: Boolean = false
    ): StagedSharedFile {
        val cleanName = FileTransferProtocol.sanitizeFileName(fileName)
        val digest = sha256.ifBlank {
            if (file.isFile) FileTransferProtocol.sha256Hex(file) else ""
        }
        val entry = StagedSharedFile(
            id = UUID.randomUUID().toString().replace("-", "").take(12),
            fileName = cleanName,
            mimeType = mimeType.ifBlank { "application/octet-stream" },
            sizeBytes = if (file.isFile) file.length() else 0L,
            sha256 = digest,
            file = file,
            baseDir = baseDir,
            isReceived = isReceived
        )
        files[entry.id] = entry
        notifyChanged()
        return entry
    }

    fun remove(id: String) {
        if (files.remove(id.trim()) != null) {
            notifyChanged()
        }
    }

    fun clear() {
        files.clear()
        notifyChanged()
    }

    private fun notifyChanged() {
        val snapshot = listFiles()
        listeners.forEach { it.invoke(snapshot) }
    }
}

/**
 * Pure-JVM `TRFT` framed binary file transfer protocol shared across TCP (`50008`)
 * and Classic Bluetooth RFCOMM (`FILE_BRIDGE_UUID`).
 *
 * Frame layout:
 * - Bytes 0..3: Magic `TRFT` (`0x54, 0x52, 0x46, 0x54`)
 * - Byte 4: Version (`1`)
 * - Bytes 5..8: Metadata JSON length (big-endian int, `1..MAX_HEADER_JSON_BYTES`)
 * - Next `metaLen` bytes: UTF-8 JSON `{transferId, fileName, mimeType, sizeBytes, sha256}`
 * - Next `sizeBytes` bytes: Raw file payload
 * - Receiver response: 1-line UTF-8 JSON `{"ok":true,"sha256":"...","error":""}\n`
 */
object FileTransferProtocol {
    val MAGIC = byteArrayOf(0x54, 0x52, 0x46, 0x54)
    const val VERSION: Byte = 1
    const val DEFAULT_PORT = WifiInputConfig.DEFAULT_FILE_TRANSFER_PORT
    val FILE_BRIDGE_UUID: UUID = UUID.fromString("9e85d3b1-802f-4c4b-ad6e-3f702b1c5d9e")
    const val SERVICE_NAME = "DeckoraFileBridge"
    const val MAX_HEADER_JSON_BYTES = 16_384
    const val MAX_FILE_SIZE_BYTES = 2L * 1024L * 1024L * 1024L
    const val STREAM_BUFFER_BYTES = 32 * 1024

    fun sanitizeFileName(raw: String?): String = WifiInputProtocol.sanitizeFileName(raw)

    fun isPathInsideDir(baseDir: File, candidate: File): Boolean {
        return try {
            val baseCanon = baseDir.canonicalPath
            val candCanon = candidate.canonicalPath
            candCanon.startsWith(baseCanon + File.separator) || candCanon == baseCanon
        } catch (_: Exception) {
            false
        }
    }

    fun uniqueDestinationFile(destDir: File, rawName: String): File {
        destDir.mkdirs()
        val safeName = sanitizeFileName(rawName)
        var target = File(destDir, safeName)
        if (!target.exists()) return target
        val dot = safeName.lastIndexOf('.')
        val stem = if (dot > 0) safeName.substring(0, dot) else safeName
        val ext = if (dot > 0) safeName.substring(dot) else ""
        var counter = 1
        while (target.exists() && counter < 10_000) {
            target = File(destDir, "${stem}_($counter)$ext")
            counter++
        }
        return target
    }

    fun sha256Hex(file: File): String = FileInputStream(file).use { sha256Hex(it) }

    fun sha256Hex(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(STREAM_BUFFER_BYTES)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun writeHeader(out: OutputStream, meta: FileTransferMeta) {
        val jsonBytes = JSONObject()
            .put("transferId", meta.transferId)
            .put("fileName", sanitizeFileName(meta.fileName))
            .put("mimeType", meta.mimeType.ifBlank { "application/octet-stream" })
            .put("sizeBytes", meta.sizeBytes.coerceAtLeast(0L))
            .put("sha256", meta.sha256)
            .toString()
            .toByteArray(Charsets.UTF_8)
        require(jsonBytes.size in 1..MAX_HEADER_JSON_BYTES) { "Header too large: ${jsonBytes.size}" }
        val len = jsonBytes.size
        val prefix = byteArrayOf(
            MAGIC[0],
            MAGIC[1],
            MAGIC[2],
            MAGIC[3],
            VERSION,
            ((len ushr 24) and 0xFF).toByte(),
            ((len ushr 16) and 0xFF).toByte(),
            ((len ushr 8) and 0xFF).toByte(),
            (len and 0xFF).toByte()
        )
        out.write(prefix)
        out.write(jsonBytes)
        out.flush()
    }

    fun readHeader(input: InputStream): FileTransferMeta {
        val prefix = ByteArray(9)
        readExact(input, prefix, 0, 9)
        for (i in 0..3) {
            require(prefix[i] == MAGIC[i]) { "Invalid TRFT file transfer magic" }
        }
        val version = prefix[4]
        require(version == VERSION) { "Unsupported TRFT version: $version" }
        val metaLen = ((prefix[5].toInt() and 0xFF) shl 24) or
            ((prefix[6].toInt() and 0xFF) shl 16) or
            ((prefix[7].toInt() and 0xFF) shl 8) or
            (prefix[8].toInt() and 0xFF)
        require(metaLen in 1..MAX_HEADER_JSON_BYTES) { "TRFT metadata length out of bounds: $metaLen" }
        val metaBytes = ByteArray(metaLen)
        readExact(input, metaBytes, 0, metaLen)
        val obj = JSONObject(String(metaBytes, Charsets.UTF_8))
        val transferId = obj.optString("transferId", "").trim().ifEmpty { UUID.randomUUID().toString() }
        val fileName = sanitizeFileName(obj.optString("fileName", "deckora_file"))
        val mimeType = obj.optString("mimeType", "application/octet-stream").trim().ifEmpty { "application/octet-stream" }
        val sizeBytes = obj.optLong("sizeBytes", -1L)
        require(sizeBytes in 0L..MAX_FILE_SIZE_BYTES) { "Invalid TRFT file size: $sizeBytes" }
        val sha256 = obj.optString("sha256", "").trim().lowercase()
        return FileTransferMeta(
            transferId = transferId,
            fileName = fileName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            sha256 = sha256
        )
    }

    fun streamSend(
        out: OutputStream,
        inputAck: InputStream,
        meta: FileTransferMeta,
        source: InputStream,
        cancelled: AtomicBoolean,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): FileTransferResult {
        writeHeader(out, meta)
        val buf = ByteArray(STREAM_BUFFER_BYTES)
        var sent = 0L
        while (sent < meta.sizeBytes) {
            if (cancelled.get()) {
                return FileTransferResult(
                    ok = false,
                    transferId = meta.transferId,
                    fileName = meta.fileName,
                    bytesTransferred = sent,
                    error = "Transfer cancelled"
                )
            }
            val toRead = minOf(buf.size.toLong(), meta.sizeBytes - sent).toInt()
            val n = source.read(buf, 0, toRead)
            if (n < 0) {
                return FileTransferResult(
                    ok = false,
                    transferId = meta.transferId,
                    fileName = meta.fileName,
                    bytesTransferred = sent,
                    error = "Unexpected EOF reading source file ($sent / ${meta.sizeBytes})"
                )
            }
            if (n == 0) continue
            out.write(buf, 0, n)
            sent += n
            onProgress(sent, meta.sizeBytes)
        }
        out.flush()

        val ackLine = readLineUtf8(inputAck, 4096)
            ?: return FileTransferResult(
                ok = false,
                transferId = meta.transferId,
                fileName = meta.fileName,
                bytesTransferred = sent,
                error = "Peer closed connection before acknowledging receipt"
            )
        val ackObj = JSONObject(ackLine)
        val ackOk = ackObj.optBoolean("ok", false)
        val ackSha = ackObj.optString("sha256", "")
        val ackErr = ackObj.optString("error", "")
        return FileTransferResult(
            ok = ackOk,
            transferId = meta.transferId,
            fileName = meta.fileName,
            bytesTransferred = sent,
            sha256 = ackSha,
            error = ackErr
        )
    }

    fun streamReceive(
        input: InputStream,
        outputAck: OutputStream,
        destDir: File,
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): FileTransferResult {
        destDir.mkdirs()
        val meta = readHeader(input)
        val tmpFile = File(destDir, ".part_${UUID.randomUUID().toString().take(8)}_${meta.fileName}")
        if (!isPathInsideDir(destDir, tmpFile)) {
            writeAck(outputAck, ok = false, sha256 = "", error = "Invalid destination path")
            return FileTransferResult(ok = false, transferId = meta.transferId, fileName = meta.fileName, error = "Invalid destination path")
        }

        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(STREAM_BUFFER_BYTES)
        var received = 0L
        try {
            FileOutputStream(tmpFile).use { fos ->
                while (received < meta.sizeBytes) {
                    val toRead = minOf(buf.size.toLong(), meta.sizeBytes - received).toInt()
                    val n = input.read(buf, 0, toRead)
                    if (n < 0) throw EOFException("Truncated TRFT stream at $received / ${meta.sizeBytes}")
                    if (n == 0) continue
                    fos.write(buf, 0, n)
                    md.update(buf, 0, n)
                    received += n
                    onProgress(meta.fileName, received, meta.sizeBytes)
                }
                fos.flush()
            }
            val actualSha = md.digest().joinToString("") { "%02x".format(it) }
            if (meta.sha256.isNotEmpty() && !actualSha.equals(meta.sha256, ignoreCase = true)) {
                tmpFile.delete()
                val err = "SHA-256 mismatch (expected ${meta.sha256.take(8)}, got ${actualSha.take(8)})"
                writeAck(outputAck, ok = false, sha256 = actualSha, error = err)
                return FileTransferResult(
                    ok = false,
                    transferId = meta.transferId,
                    fileName = meta.fileName,
                    bytesTransferred = received,
                    sha256 = actualSha,
                    error = err
                )
            }

            val finalFile = uniqueDestinationFile(destDir, meta.fileName)
            if (!isPathInsideDir(destDir, finalFile)) {
                tmpFile.delete()
                writeAck(outputAck, ok = false, sha256 = actualSha, error = "Invalid destination path")
                return FileTransferResult(ok = false, transferId = meta.transferId, fileName = meta.fileName, error = "Invalid destination path")
            }
            if (!tmpFile.renameTo(finalFile)) {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }
            writeAck(outputAck, ok = true, sha256 = actualSha, error = "")
            return FileTransferResult(
                ok = true,
                transferId = meta.transferId,
                fileName = finalFile.name,
                bytesTransferred = received,
                sha256 = actualSha,
                savedFile = finalFile
            )
        } catch (t: Throwable) {
            tmpFile.delete()
            val err = t.message ?: "Receive failed"
            try { writeAck(outputAck, ok = false, sha256 = "", error = err) } catch (_: Exception) {}
            return FileTransferResult(
                ok = false,
                transferId = meta.transferId,
                fileName = meta.fileName,
                bytesTransferred = received,
                error = err
            )
        }
    }

    private fun writeAck(out: OutputStream, ok: Boolean, sha256: String, error: String) {
        val line = JSONObject()
            .put("ok", ok)
            .put("sha256", sha256)
            .put("error", error)
            .toString() + "\n"
        out.write(line.toByteArray(Charsets.UTF_8))
        out.flush()
    }

    private fun readExact(input: InputStream, dst: ByteArray, offset: Int, len: Int) {
        var total = 0
        while (total < len) {
            val n = input.read(dst, offset + total, len - total)
            if (n < 0) throw EOFException("Unexpected EOF after $total / $len bytes")
            total += n
        }
    }

    private fun readLineUtf8(input: InputStream, maxBytes: Int): String? {
        val out = ByteArrayOutputStream()
        while (out.size() < maxBytes) {
            val b = input.read()
            if (b == -1) break
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        val text = out.toString(Charsets.UTF_8.name()).trim()
        return text.ifEmpty { null }
    }
}

/**
 * High-speed TCP (`50008` / ephemeral `0`) and optional Classic Bluetooth RFCOMM file receiver
 * using the `TRFT` framed binary protocol with SHA-256 verification.
 */
class FileTransferServer(
    val port: Int = FileTransferProtocol.DEFAULT_PORT,
    private val destDir: File,
    private val context: Context? = null,
    private val onFileReceived: ((FileTransferResult) -> Unit)? = null,
    private val onProgress: ((String, Long, Long) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null
) {
    private val running = AtomicBoolean(false)

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var btServerSocket: BluetoothServerSocket? = null

    @Volatile
    var actualPort: Int = port
        private set

    val isRunning: Boolean get() = running.get()

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            destDir.mkdirs()
            val srv = ServerSocket(port).apply { reuseAddress = true }
            serverSocket = srv
            actualPort = srv.localPort
            thread(name = "trft-tcp-accept", isDaemon = true) {
                try {
                    while (running.get()) {
                        val client = srv.accept()
                        thread(name = "trft-tcp-rx", isDaemon = true) {
                            handleStreamPair(client.getInputStream(), client.getOutputStream(), client)
                        }
                    }
                } catch (_: Exception) {
                }
            }
            if (context != null) {
                startBluetoothRfcommLoop(context)
            }
            true
        } catch (e: Exception) {
            running.set(false)
            onError?.invoke("Could not start File Transfer server on port $port: ${e.message}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBluetoothRfcommLoop(ctx: Context) {
        if (BluetoothAudioSupport.validateForBridge(ctx) != null) return
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
        thread(name = "trft-bt-accept", isDaemon = true) {
            try {
                val btSrv = adapter.listenUsingRfcommWithServiceRecord(
                    FileTransferProtocol.SERVICE_NAME,
                    FileTransferProtocol.FILE_BRIDGE_UUID
                )
                btServerSocket = btSrv
                while (running.get()) {
                    val sock = try {
                        btSrv.accept()
                    } catch (_: Exception) {
                        break
                    } ?: break
                    thread(name = "trft-bt-rx", isDaemon = true) {
                        handleStreamPair(sock.inputStream, sock.outputStream, sock)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun handleStreamPair(
        inp: InputStream,
        out: OutputStream,
        closeable: java.io.Closeable
    ) {
        try {
            if (closeable is Socket) {
                closeable.tcpNoDelay = true
                closeable.soTimeout = 60_000
            }
            val result = FileTransferProtocol.streamReceive(
                input = BufferedInputStream(inp, FileTransferProtocol.STREAM_BUFFER_BYTES),
                outputAck = BufferedOutputStream(out),
                destDir = destDir,
                onProgress = { name, done, total -> onProgress?.invoke(name, done, total) }
            )
            onFileReceived?.invoke(result)
        } catch (e: Exception) {
            onError?.invoke("File receive error: ${e.message}")
        } finally {
            try { closeable.close() } catch (_: Exception) {}
        }
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        try { btServerSocket?.close() } catch (_: Exception) {}
        btServerSocket = null
    }
}

object FileTransferClient {

    fun sendOverTcp(
        host: String,
        port: Int = FileTransferProtocol.DEFAULT_PORT,
        file: File,
        fileName: String = file.name,
        mimeType: String = "application/octet-stream",
        transportLabel: String = FileTransportType.LAN_WIFI.label,
        usedTransport: FileTransportType = FileTransportType.LAN_WIFI,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        connectTimeoutMs: Int = 3_500,
        onProgress: (TransferProgress) -> Unit = {}
    ): FileTransferResult {
        val transferId = UUID.randomUUID().toString().replace("-", "").take(12)
        val cleanName = FileTransferProtocol.sanitizeFileName(fileName)
        if (!file.isFile || !file.canRead()) {
            return FileTransferResult(ok = false, transferId = transferId, fileName = cleanName, usedTransport = usedTransport, error = "Source file is unreadable.")
        }
        val sizeBytes = file.length()
        val sha256 = FileTransferProtocol.sha256Hex(file)
        val meta = FileTransferMeta(transferId, cleanName, mimeType, sizeBytes, sha256)

        return try {
            Socket().use { sock ->
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(host.trim(), port), connectTimeoutMs)
                sock.soTimeout = 60_000
                val startNs = System.nanoTime()
                val out = BufferedOutputStream(sock.getOutputStream(), FileTransferProtocol.STREAM_BUFFER_BYTES)
                val inp = BufferedInputStream(sock.getInputStream())
                val res = FileInputStream(file).use { fis ->
                    FileTransferProtocol.streamSend(out, inp, meta, fis, cancelled) { done, total ->
                        val elapsedSec = ((System.nanoTime() - startNs).coerceAtLeast(1L)) / 1_000_000_000.0
                        val speed = (done / elapsedSec).toLong().coerceAtLeast(0L)
                        val frac = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 1f
                        onProgress(
                            TransferProgress(
                                transferId = transferId,
                                fileName = cleanName,
                                transportLabel = transportLabel,
                                bytesTransferred = done,
                                totalBytes = total,
                                speedBytesPerSec = speed,
                                fraction = frac
                            )
                        )
                    }
                }
                val finalRes = res.copy(usedTransport = usedTransport)
                onProgress(
                    TransferProgress(
                        transferId = transferId,
                        fileName = cleanName,
                        transportLabel = transportLabel,
                        bytesTransferred = finalRes.bytesTransferred,
                        totalBytes = sizeBytes,
                        speedBytesPerSec = 0L,
                        fraction = if (finalRes.ok) 1f else 0f,
                        completed = finalRes.ok,
                        error = finalRes.error.ifBlank { null }
                    )
                )
                finalRes
            }
        } catch (e: Exception) {
            FileTransferResult(
                ok = false,
                transferId = transferId,
                fileName = cleanName,
                usedTransport = usedTransport,
                error = e.message ?: "TCP transfer failed"
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun sendOverBluetoothRfcomm(
        context: Context,
        btAddress: String,
        file: File,
        fileName: String = file.name,
        mimeType: String = "application/octet-stream",
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (TransferProgress) -> Unit = {}
    ): FileTransferResult {
        val transferId = UUID.randomUUID().toString().replace("-", "").take(12)
        val cleanName = FileTransferProtocol.sanitizeFileName(fileName)
        val problem = BluetoothAudioSupport.validateForBridge(context, btAddress)
        if (problem != null) {
            return FileTransferResult(ok = false, transferId = transferId, fileName = cleanName, usedTransport = FileTransportType.BLUETOOTH, error = problem)
        }
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: return FileTransferResult(ok = false, transferId = transferId, fileName = cleanName, usedTransport = FileTransportType.BLUETOOTH, error = "Bluetooth adapter unavailable")
        val sizeBytes = file.length()
        val sha256 = FileTransferProtocol.sha256Hex(file)
        val meta = FileTransferMeta(transferId, cleanName, mimeType, sizeBytes, sha256)

        var btSock: BluetoothSocket? = null
        return try {
            val device = adapter.getRemoteDevice(btAddress.trim())
            btSock = device.createRfcommSocketToServiceRecord(FileTransferProtocol.FILE_BRIDGE_UUID)
            try { adapter.cancelDiscovery() } catch (_: SecurityException) {}
            btSock.connect()
            val startNs = System.nanoTime()
            val out = BufferedOutputStream(btSock.outputStream, FileTransferProtocol.STREAM_BUFFER_BYTES)
            val inp = BufferedInputStream(btSock.inputStream)
            val res = FileInputStream(file).use { fis ->
                FileTransferProtocol.streamSend(out, inp, meta, fis, cancelled) { done, total ->
                    val elapsedSec = ((System.nanoTime() - startNs).coerceAtLeast(1L)) / 1_000_000_000.0
                    val speed = (done / elapsedSec).toLong().coerceAtLeast(0L)
                    val frac = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 1f
                    onProgress(
                        TransferProgress(
                            transferId = transferId,
                            fileName = cleanName,
                            transportLabel = FileTransportType.BLUETOOTH.label,
                            bytesTransferred = done,
                            totalBytes = total,
                            speedBytesPerSec = speed,
                            fraction = frac
                        )
                    )
                }
            }
            res.copy(usedTransport = FileTransportType.BLUETOOTH)
        } catch (e: Exception) {
            FileTransferResult(
                ok = false,
                transferId = transferId,
                fileName = cleanName,
                usedTransport = FileTransportType.BLUETOOTH,
                error = e.message ?: "Bluetooth transfer failed"
            )
        } finally {
            try { btSock?.close() } catch (_: Exception) {}
        }
    }

    /**
     * Attempts local file delivery in prioritized order (`LAN_WIFI -> HOTSPOT -> WIFI_DIRECT -> BLUETOOTH`),
     * automatically falling through when a transport attempt fails unless cancelled.
     */
    fun sendWithFallback(
        context: Context?,
        snapshot: LocalTransportSnapshot,
        preferred: FileTransportType? = null,
        targetHost: String = "",
        tcpPort: Int = FileTransferProtocol.DEFAULT_PORT,
        file: File,
        fileName: String = file.name,
        mimeType: String = "application/octet-stream",
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onAttemptFallback: (FileTransportType, String) -> Unit = { _, _ -> },
        onProgress: (TransferProgress) -> Unit = {}
    ): FileTransferResult {
        val ordered = FileTransferTransportSelector.selectOrderedTransports(snapshot, preferred)
        if (ordered.isEmpty()) {
            return FileTransferResult(
                ok = false,
                fileName = FileTransferProtocol.sanitizeFileName(fileName),
                error = FileTransferTransportSelector.describeUnavailableReason(snapshot)
            )
        }
        var lastResult: FileTransferResult? = null
        for (transport in ordered) {
            if (cancelled.get()) {
                return FileTransferResult(ok = false, fileName = fileName, error = "Transfer cancelled")
            }
            val result = when (transport) {
                FileTransportType.LAN_WIFI,
                FileTransportType.HOTSPOT -> {
                    val host = targetHost.trim()
                    if (host.isEmpty()) {
                        FileTransferResult(
                            ok = false,
                            fileName = fileName,
                            usedTransport = transport,
                            error = "Select a target device IP or use Web Hub /files."
                        )
                    } else {
                        sendOverTcp(
                            host = host,
                            port = tcpPort,
                            file = file,
                            fileName = fileName,
                            mimeType = mimeType,
                            transportLabel = transport.label,
                            usedTransport = transport,
                            cancelled = cancelled,
                            onProgress = onProgress
                        )
                    }
                }
                FileTransportType.WIFI_DIRECT -> {
                    val host = targetHost.trim().ifEmpty { snapshot.wifiDirectIp }
                    sendOverTcp(
                        host = host,
                        port = tcpPort,
                        file = file,
                        fileName = fileName,
                        mimeType = mimeType,
                        transportLabel = transport.label,
                        usedTransport = transport,
                        cancelled = cancelled,
                        onProgress = onProgress
                    )
                }
                FileTransportType.BLUETOOTH -> {
                    if (context == null) {
                        FileTransferResult(
                            ok = false,
                            fileName = fileName,
                            usedTransport = transport,
                            error = "Android Bluetooth context unavailable"
                        )
                    } else {
                        sendOverBluetoothRfcomm(
                            context = context,
                            btAddress = snapshot.bluetoothPairedTargetAddress,
                            file = file,
                            fileName = fileName,
                            mimeType = mimeType,
                            cancelled = cancelled,
                            onProgress = onProgress
                        )
                    }
                }
            }
            if (result.ok) return result
            lastResult = result
            onAttemptFallback(transport, result.error)
        }
        return lastResult ?: FileTransferResult(ok = false, fileName = fileName, error = "All transports failed.")
    }

    fun buildBluetoothOppShareIntent(
        context: Context,
        uri: Uri,
        mimeType: String = "*/*"
    ): Intent {
        val base = Intent(Intent.ACTION_SEND).apply {
            type = mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("Deckora File", uri)
        }
        val pm = context.packageManager
        for (pkg in listOf("com.android.bluetooth", "com.google.android.bluetooth")) {
            val probe = Intent(base).setPackage(pkg)
            if (pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()) {
                return probe
            }
        }
        return Intent.createChooser(base, "Share file via Bluetooth / Local Transfer").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
