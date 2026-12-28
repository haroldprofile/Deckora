package com.harold.tvremote

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Pure-JVM compact QR codec for sharing small Custom IR remotes offline.
 * Format: `deckora-ir:<base64url-gzip-json>`
 */
object CustomIrQrCodec {
    const val QR_PREFIX = "deckora-ir:"
    private const val MAX_DECOMPRESSED_BYTES = 128 * 1024

    fun isQrPayload(raw: String?): Boolean =
        raw?.trim()?.startsWith(QR_PREFIX, ignoreCase = false) == true

    /** Returns a compact QR payload if it fits in a Version 20 QR code, or null if too large. */
    fun encodeToQrPayload(remote: CustomIrRemote): String? {
        val compactJson = org.json.JSONObject(CustomIrCodec.exportRemote(remote)).toString()
        val gzipped = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { gz ->
                gz.write(compactJson.toByteArray(Charsets.UTF_8))
            }
            bos.toByteArray()
        }
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(gzipped)
        val payload = QR_PREFIX + b64
        return if (QrCode.encodeMatrix(payload, maxVersion = 20) != null) payload else null
    }

    fun decodeFromQrPayload(raw: String): Result<List<CustomIrRemote>> = runCatching {
        val trimmed = raw.trim()
        require(trimmed.startsWith(QR_PREFIX)) { "Not a Deckora IR QR payload." }
        val b64 = trimmed.removePrefix(QR_PREFIX)
        require(b64.isNotEmpty()) { "Empty Deckora IR QR payload." }
        val gzipped = Base64.getUrlDecoder().decode(b64)
        val json = ByteArrayOutputStream().use { out ->
            GZIPInputStream(ByteArrayInputStream(gzipped)).use { gz ->
                val buf = ByteArray(4096)
                var total = 0
                while (true) {
                    val n = gz.read(buf)
                    if (n <= 0) break
                    total += n
                    require(total <= MAX_DECOMPRESSED_BYTES) { "QR remote payload exceeds size limit." }
                    out.write(buf, 0, n)
                }
            }
            out.toString(Charsets.UTF_8.name())
        }
        CustomIrCodec.importRemotes(json).getOrThrow()
    }
}

/**
 * Direct `.deckora` file export & incoming share/open extraction for custom IR remotes.
 */
object CustomIrFileShare {
    private const val MAX_IMPORT_BYTES = 512 * 1024

    fun sanitizeFileBaseName(name: String): String {
        val cleaned = name.trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_', '.')
        return cleaned.ifEmpty { "custom_remote" }.take(64)
    }

    fun writeDeckoraFile(context: Context, remote: CustomIrRemote): File {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val fileName = "${sanitizeFileBaseName(remote.name)}.deckora"
        val file = File(dir, fileName)
        file.writeText(CustomIrCodec.exportRemote(remote), Charsets.UTF_8)
        return file
    }

    fun createShareIntent(context: Context, remote: CustomIrRemote): Intent {
        val file = writeDeckoraFile(context, remote)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "${remote.name} (Deckora Remote)")
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun extractSharedRemoteContent(context: Context, intent: Intent?): String? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { readUriBounded(context, it) }
            Intent.ACTION_SEND -> {
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (streamUri != null) {
                    readUriBounded(context, streamUri)
                } else {
                    intent.getStringExtra(Intent.EXTRA_TEXT)?.take(MAX_IMPORT_BYTES)
                }
            }
            else -> null
        }
    }

    fun parseIncomingRemotes(rawContent: String): Result<List<CustomIrRemote>> {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Shared content is empty."))
        if (CustomIrQrCodec.isQrPayload(trimmed)) {
            return CustomIrQrCodec.decodeFromQrPayload(trimmed)
        }
        val jsonAttempt = CustomIrCodec.importRemotes(trimmed)
        if (jsonAttempt.isSuccess) return jsonAttempt
        if (trimmed.contains("Filetype: IR signals file", ignoreCase = true) ||
            (trimmed.contains("name:", ignoreCase = true) && trimmed.contains("type:", ignoreCase = true))
        ) {
            return FlipperIrParser.toCustomIrRemote(
                name = "Imported IR Remote",
                rawText = trimmed
            ).map { listOf(it) }
        }
        return jsonAttempt
    }

    private fun readUriBounded(context: Context, uri: Uri): String? = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > MAX_IMPORT_BYTES) break
                out.write(buf, 0, n)
            }
            out.toString(Charsets.UTF_8.name())
        }
    } catch (_: Exception) {
        null
    }
}
