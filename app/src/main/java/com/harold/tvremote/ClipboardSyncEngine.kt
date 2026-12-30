package com.harold.tvremote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

enum class ClipboardTargetMode(val label: String) {
    PHONE_TO_PC("Phone <-> PC"),
    PHONE_TO_PHONE("Phone <-> Phone"),
    WEB_HUB("Web Hub Bridge")
}

data class ClipboardHistoryItem(
    val id: String,
    val text: String,
    val source: String,
    val timestampMs: Long
)

object ClipboardHistoryCodec {
    private const val MAX_ITEMS = 20

    fun encode(items: List<ClipboardHistoryItem>): String {
        val arr = JSONArray()
        items.take(MAX_ITEMS).forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("text", item.text.take(4096))
                    .put("source", item.source)
                    .put("timestampMs", item.timestampMs)
            )
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<ClipboardHistoryItem> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(text)
            val out = mutableListOf<ClipboardHistoryItem>()
            for (i in 0 until minOf(arr.length(), MAX_ITEMS)) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val body = obj.optString("text", "")
                if (id.isEmpty() || body.isEmpty()) continue
                out.add(
                    ClipboardHistoryItem(
                        id = id,
                        text = body,
                        source = obj.optString("source", "Phone"),
                        timestampMs = obj.optLong("timestampMs", 0L)
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }
}

sealed class ClipboardPushPlan {
    data class SendProtocolClipboard(val message: WifiInputMessage.ClipboardSet) : ClipboardPushPlan()
    data class FallbackTextAndWebHub(val text: String, val hubUrl: String, val reason: String) : ClipboardPushPlan()
    data class FallbackBluetoothText(val text: String, val reason: String) : ClipboardPushPlan()
    data class StageWebHubOnly(val hubUrl: String, val reason: String) : ClipboardPushPlan()
}

sealed class ClipboardPullPlan {
    data class RequestProtocol(val kind: String) : ClipboardPullPlan()
    data class FallbackToWebHub(
        val hubUrl: String,
        val reason: String,
        val triggerPcSnip: Boolean = false
    ) : ClipboardPullPlan()
}

sealed class ClipboardSyncOutcome {
    data class Synced(val message: String) : ClipboardSyncOutcome()
    data class FallbackToWebHub(val hubUrl: String, val reason: String) : ClipboardSyncOutcome()
    data class Failed(val reason: String) : ClipboardSyncOutcome()
}

/**
 * Pure-JVM planner deciding how clipboard text/image/screenshot sync operates across
 * modern peers, legacy PC helpers without extended capabilities, Bluetooth HID, or the
 * zero-install Web Hub bridge (`/clipboard`).
 */
object ClipboardSyncPlanner {

    fun isWithinNdjsonImageLimit(rawBytesSize: Int): Boolean =
        rawBytesSize in 1..WifiInputConfig.MAX_CLIPBOARD_IMAGE_BYTES

    fun planPushText(
        text: String,
        peerConnected: Boolean,
        peerCapabilities: Set<String>,
        bluetoothConnected: Boolean = false,
        hubUrl: String = ""
    ): ClipboardPushPlan {
        if (peerConnected && WifiInputConfig.CAP_CLIPBOARD_TEXT in peerCapabilities) {
            return ClipboardPushPlan.SendProtocolClipboard(
                WifiInputMessage.ClipboardSet(
                    mime = "text/plain",
                    text = text,
                    sha256 = ClipboardImageCodec.sha256Hex(text.toByteArray(Charsets.UTF_8))
                )
            )
        }
        if (peerConnected) {
            return ClipboardPushPlan.FallbackTextAndWebHub(
                text = text,
                hubUrl = hubUrl,
                reason = "Peer lacks clipboard_text capability; typing directly and staging on Web Hub."
            )
        }
        if (bluetoothConnected) {
            return ClipboardPushPlan.FallbackBluetoothText(
                text = text,
                reason = "Sending text via Bluetooth HID and staging on Web Hub."
            )
        }
        return ClipboardPushPlan.StageWebHubOnly(
            hubUrl = hubUrl,
            reason = "Staged on Web Hub clipboard bridge (open $hubUrl on your PC or phone)."
        )
    }

    fun planPushImage(
        imageBytes: ByteArray,
        mimeType: String,
        peerConnected: Boolean,
        peerCapabilities: Set<String>,
        hubUrl: String = ""
    ): ClipboardPushPlan {
        val cleanMime = if (mimeType.equals("image/png", ignoreCase = true)) "image/png" else "image/jpeg"
        if (peerConnected &&
            WifiInputConfig.CAP_CLIPBOARD_IMAGE in peerCapabilities &&
            isWithinNdjsonImageLimit(imageBytes.size)
        ) {
            val b64 = Base64.getEncoder().encodeToString(imageBytes)
            if (b64.length <= WifiInputConfig.MAX_CLIPBOARD_IMAGE_BASE64_CHARS) {
                return ClipboardPushPlan.SendProtocolClipboard(
                    WifiInputMessage.ClipboardSet(
                        mime = cleanMime,
                        imageBase64 = b64,
                        sha256 = ClipboardImageCodec.sha256Hex(imageBytes)
                    )
                )
            }
        }
        val reason = when {
            !peerConnected -> "No direct socket peer connected; staged image on Web Hub."
            WifiInputConfig.CAP_CLIPBOARD_IMAGE !in peerCapabilities ->
                "Peer does not support direct clipboard_image; open Web Hub to copy/save."
            else ->
                "Image exceeds 144 KB NDJSON frame cap (${imageBytes.size / 1024} KB); staged full-resolution on Web Hub."
        }
        return ClipboardPushPlan.StageWebHubOnly(hubUrl = hubUrl, reason = reason)
    }

    fun planPullText(
        peerConnected: Boolean,
        peerCapabilities: Set<String>,
        hubUrl: String = ""
    ): ClipboardPullPlan {
        if (peerConnected && WifiInputConfig.CAP_CLIPBOARD_TEXT in peerCapabilities) {
            return ClipboardPullPlan.RequestProtocol("text")
        }
        val reason = if (!peerConnected) {
            "Paste text in the Web Hub browser page ($hubUrl) to push it straight to this phone."
        } else {
            "Connected PC helper does not support clipboard_get; paste into Web Hub ($hubUrl) with zero desktop update."
        }
        return ClipboardPullPlan.FallbackToWebHub(hubUrl = hubUrl, reason = reason)
    }

    fun planPullScreenshot(
        target: String,
        peerConnected: Boolean,
        peerCapabilities: Set<String>,
        hubUrl: String = ""
    ): ClipboardPullPlan {
        val normTarget = target.trim().lowercase()
        val wantsScreenshot = normTarget == "pc" || normTarget == "laptop" || normTarget == "peer" || normTarget == "any"
        if (peerConnected && (WifiInputConfig.CAP_SCREENSHOT_PULL in peerCapabilities ||
                (!wantsScreenshot && WifiInputConfig.CAP_CLIPBOARD_IMAGE in peerCapabilities))
        ) {
            return ClipboardPullPlan.RequestProtocol(normTarget.ifEmpty { "peer" })
        }
        val reason = if (peerConnected) {
            "Connected peer lacks screenshot_pull capability; use Web Hub ($hubUrl) and press Ctrl+V on your laptop."
        } else {
            "Open $hubUrl in your laptop browser and press Ctrl+V to paste a screenshot straight to Deckora."
        }
        return ClipboardPullPlan.FallbackToWebHub(
            hubUrl = hubUrl,
            reason = reason,
            triggerPcSnip = peerConnected
        )
    }
}

object ClipboardImageCodec {
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun decodeBase64(raw: String?): ByteArray? {
        val clean = raw.orEmpty().replace("\r", "").replace("\n", "").trim()
        if (clean.isEmpty()) return null
        return try {
            Base64.getDecoder().decode(clean)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /**
     * Downscales and JPEG-compresses [bitmap] so it fits comfortably within
     * [maxBytes] (default 144 KB for NDJSON `clipboard_set` / `clipboard_data` frames).
     */
    fun compressBitmapForNdjson(
        bitmap: Bitmap,
        maxBytes: Int = WifiInputConfig.MAX_CLIPBOARD_IMAGE_BYTES
    ): ByteArray? {
        var current = bitmap
        var scale = 1.0f
        val maxDim = maxOf(bitmap.width, bitmap.height)
        if (maxDim > 1280) {
            scale = 1280f / maxDim.toFloat()
            current = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        }
        try {
            var working = current
            repeat(3) { attempt ->
                for (quality in intArrayOf(82, 68, 54, 40)) {
                    val out = ByteArrayOutputStream()
                    working.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    val bytes = out.toByteArray()
                    if (bytes.size <= maxBytes) {
                        return bytes
                    }
                }
                if (attempt < 2) {
                    val nextW = (working.width * 0.72f).toInt().coerceAtLeast(64)
                    val nextH = (working.height * 0.72f).toInt().coerceAtLeast(64)
                    val next = Bitmap.createScaledBitmap(working, nextW, nextH, true)
                    if (working !== bitmap) working.recycle()
                    working = next
                }
            }
            val finalOut = ByteArrayOutputStream()
            working.compress(Bitmap.CompressFormat.JPEG, 32, finalOut)
            val bytes = finalOut.toByteArray()
            return if (bytes.size <= maxBytes) bytes else null
        } finally {
            if (current !== bitmap && !current.isRecycled) {
                current.recycle()
            }
        }
    }

    fun encodePngBytes(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }
}

/**
 * Thread-safe SHA-256 loop guard for bidirectional automatic clipboard sync.
 * Prevents echo loops when a clip written from the remote peer fires local clipboard listeners.
 */
class ClipboardAutoSyncGuard {
    private val lock = Any()
    private var lastSyncedHash: String = ""

    fun shouldSyncText(text: String): Boolean {
        if (text.isEmpty()) return false
        return shouldSyncBytes(text.toByteArray(Charsets.UTF_8))
    }

    fun shouldSyncBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val hash = ClipboardImageCodec.sha256Hex(bytes)
        synchronized(lock) {
            if (hash == lastSyncedHash) return false
            lastSyncedHash = hash
            return true
        }
    }

    fun recordExternalText(text: String) {
        if (text.isEmpty()) return
        recordExternalBytes(text.toByteArray(Charsets.UTF_8))
    }

    fun recordExternalBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val hash = ClipboardImageCodec.sha256Hex(bytes)
        synchronized(lock) {
            lastSyncedHash = hash
        }
    }

    fun reset() {
        synchronized(lock) {
            lastSyncedHash = ""
        }
    }
}

/**
 * Thread-safe shared clipboard & screenshot hub state used by [MjpegHttpServer] (`/clipboard`,
 * `/api/clipboard`) and Deckora's Copy & Paste UI.
 */
object WebHubClipboardStore {
    const val MAX_HTTP_CLIPBOARD_BYTES = 8 * 1024 * 1024

    data class Snapshot(
        val mime: String = "text/plain",
        val text: String = "",
        val imageBytes: ByteArray = ByteArray(0),
        val sha256: String = "",
        val source: String = "",
        val timestampMs: Long = 0L,
        val version: Long = 0L
    ) {
        val hasText: Boolean get() = mime == "text/plain" && text.isNotEmpty()
        val hasImage: Boolean get() = mime.startsWith("image/") && imageBytes.isNotEmpty()
    }

    private val lock = Any()
    @Volatile
    private var current = Snapshot()
    private val listeners = CopyOnWriteArrayList<(Snapshot) -> Unit>()

    fun snapshot(): Snapshot = current

    fun addListener(listener: (Snapshot) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun setText(text: String, source: String = "Phone"): Snapshot {
        val clean = text.take(WifiInputConfig.MAX_CLIPBOARD_TEXT_CHARS)
        val snap = synchronized(lock) {
            Snapshot(
                mime = "text/plain",
                text = clean,
                imageBytes = ByteArray(0),
                sha256 = ClipboardImageCodec.sha256Hex(clean.toByteArray(Charsets.UTF_8)),
                source = source,
                timestampMs = System.currentTimeMillis(),
                version = current.version + 1L
            ).also { current = it }
        }
        listeners.forEach { it.invoke(snap) }
        return snap
    }

    fun setImage(bytes: ByteArray, mime: String, source: String = "Browser"): Snapshot {
        require(bytes.size <= MAX_HTTP_CLIPBOARD_BYTES) { "Clipboard image exceeds 8 MB limit" }
        val cleanMime = if (mime.equals("image/png", ignoreCase = true)) "image/png" else "image/jpeg"
        val copy = bytes.copyOf()
        val snap = synchronized(lock) {
            Snapshot(
                mime = cleanMime,
                text = "",
                imageBytes = copy,
                sha256 = ClipboardImageCodec.sha256Hex(copy),
                source = source,
                timestampMs = System.currentTimeMillis(),
                version = current.version + 1L
            ).also { current = it }
        }
        listeners.forEach { it.invoke(snap) }
        return snap
    }

    fun clear() {
        synchronized(lock) {
            current = Snapshot(version = current.version + 1L)
        }
    }
}

object ScreenshotStorageHelper {
    fun saveClipboardImageToCache(
        context: Context,
        bytes: ByteArray,
        prefix: String = "deckora-shot",
        mimeType: String = "image/png"
    ): Uri? {
        return try {
            val ext = if (mimeType.contains("jpeg", ignoreCase = true) || mimeType.contains("jpg", ignoreCase = true)) "jpg" else "png"
            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            val safeName = WifiInputProtocol.sanitizeFileName("${prefix}-${System.currentTimeMillis()}.$ext")
            val outFile = File(dir, safeName)
            if (!outFile.canonicalPath.startsWith(dir.canonicalPath)) return null
            outFile.writeBytes(bytes)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Persists a screenshot into `Pictures/Deckora` via `MediaStore` (`IS_PENDING`) on Android 10–14
     * without requiring `WRITE_EXTERNAL_STORAGE`. On API 26–28 returns a cache `FileProvider` URI
     * so callers can also offer SAF `CreateDocument` export.
     */
    fun saveImageToPictures(
        context: Context,
        bytes: ByteArray,
        displayName: String = "Deckora-${System.currentTimeMillis()}",
        mimeType: String = "image/png"
    ): Result<Uri> = runCatching {
        require(bytes.isNotEmpty()) { "Screenshot data is empty." }
        val cleanMime = if (mimeType.contains("jpeg", ignoreCase = true)) "image/jpeg" else "image/png"
        val ext = if (cleanMime == "image/jpeg") "jpg" else "png"
        val safeTitle = WifiInputProtocol.sanitizeFileName(displayName).substringBeforeLast('.')
        val fileName = "$safeTitle.$ext"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, cleanMime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Deckora")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore rejected image insert.")
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("Could not open MediaStore output stream.")
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                uri
            } catch (t: Throwable) {
                try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                throw t
            }
        } else {
            saveClipboardImageToCache(context, bytes, safeTitle, cleanMime)
                ?: throw IllegalStateException("Could not save screenshot to shared cache.")
        }
    }
}

object AndroidClipboardBridge {
    const val BACKGROUND_CLIPBOARD_ERROR = "Open Deckora on the target phone to read its clipboard."

    fun writeText(context: Context, label: String = "Deckora", text: String): Boolean {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun readText(context: Context): Result<String> {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return Result.failure(IllegalStateException("Clipboard service unavailable."))
            if (!cm.hasPrimaryClip()) {
                return Result.failure(IllegalStateException(BACKGROUND_CLIPBOARD_ERROR))
            }
            val clip = cm.primaryClip
                ?: return Result.failure(IllegalStateException(BACKGROUND_CLIPBOARD_ERROR))
            if (clip.itemCount == 0) {
                return Result.failure(IllegalStateException("Phone clipboard is empty."))
            }
            val text = clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
            if (text.isEmpty()) {
                Result.failure(IllegalStateException(BACKGROUND_CLIPBOARD_ERROR))
            } else {
                Result.success(text)
            }
        } catch (_: SecurityException) {
            Result.failure(IllegalStateException(BACKGROUND_CLIPBOARD_ERROR))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun writeImageBytes(
        context: Context,
        bytes: ByteArray,
        mimeType: String = "image/png"
    ): Boolean {
        val uri = ScreenshotStorageHelper.saveClipboardImageToCache(context, bytes, "clipboard", mimeType)
            ?: return false
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            cm.setPrimaryClip(ClipData.newUri(context.contentResolver, "Deckora Screenshot", uri))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun readImageBytes(
        context: Context,
        maxBytes: Int = WebHubClipboardStore.MAX_HTTP_CLIPBOARD_BYTES
    ): ByteArray? {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
            val clip = cm.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            val uri = clip.getItemAt(0).uri ?: return null
            context.contentResolver.openInputStream(uri)?.use { inp ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            }
        } catch (_: Exception) {
            null
        }
    }
}
