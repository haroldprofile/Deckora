package com.harold.tvremote

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Packages the bundled PC companion tools (`app/src/main/assets/pc_companion/`)
 * into a deterministic flat ZIP archive served from the Web Hub at `/download/pc-companion.zip`.
 */
object PcCompanionBundle {

    val COMPANION_FILES: List<String> = listOf(
        "Start-Deckora-Companion.bat",
        "deckora_companion.py",
        "Start-TvRemote-Input.bat",
        "pc_input_receiver.py",
        "pc_media_helper.py",
        "pc_spotlight.py",
        "pc_qr.py",
        "pc_relay_server.py",
        "pc_webcam_bridge.py",
        "pc_audio_sender.py"
    )

    const val ASSET_DIR = "pc_companion"
    const val DOWNLOAD_FILENAME = "pc-companion.zip"

    private val lock = Any()

    @Volatile
    private var cachedZip: ByteArray? = null

    fun buildZip(openFile: (String) -> InputStream?): ByteArray? {
        val baos = ByteArrayOutputStream()
        try {
            ZipOutputStream(baos).use { zos ->
                for (name in COMPANION_FILES) {
                    val stream = openFile(name) ?: return null
                    val bytes = stream.use { it.readBytes() }
                    if (bytes.isEmpty()) return null
                    val entry = ZipEntry(name).apply {
                        time = 0L
                    }
                    zos.putNextEntry(entry)
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
            val result = baos.toByteArray()
            return if (result.isNotEmpty()) result else null
        } catch (_: Exception) {
            return null
        }
    }

    fun getOrBuildZipFromContext(context: Context): ByteArray? {
        cachedZip?.let { return it }
        return synchronized(lock) {
            cachedZip?.let { return@synchronized it }
            val built = buildZip { name ->
                try {
                    context.assets.open("$ASSET_DIR/$name")
                } catch (_: Exception) {
                    null
                }
            }
            if (built != null && built.isNotEmpty()) {
                cachedZip = built
            }
            built
        }
    }

    fun companionExeDownloadUrl(cachedAssetUrl: String? = Updater.latestCompanionExeUrl): String {
        val clean = cachedAssetUrl?.trim().orEmpty()
        return if (clean.startsWith("https://") || clean.startsWith("http://")) {
            clean
        } else {
            WebHubTheme.GITHUB_RELEASES_URL
        }
    }

    fun downloadQrUrl(phoneIp: String, hubPort: Int = MjpegHttpServer.DEFAULT_PORT, preferExeRelease: Boolean = false): String {
        if (preferExeRelease) return companionExeDownloadUrl()
        val cleanIp = phoneIp.trim()
        return if (cleanIp.isNotEmpty()) {
            "http://$cleanIp:$hubPort/download/$DOWNLOAD_FILENAME"
        } else {
            companionExeDownloadUrl()
        }
    }

    fun createCompanionLinkShareIntent(url: String = companionExeDownloadUrl()): Intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Download Deckora Companion for Windows")
            putExtra(
                Intent.EXTRA_TEXT,
                "Download Deckora Companion (.exe) for Windows to pair with Deckora Android:\n$url"
            )
        }

    fun writeBundleFile(context: Context): File? {
        val bytes = getOrBuildZipFromContext(context) ?: return null
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val out = File(dir, DOWNLOAD_FILENAME)
        out.writeBytes(bytes)
        return out
    }

    fun createBluetoothShareIntent(context: Context): Intent? {
        val file = writeBundleFile(context) ?: return null
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Deckora PC Companion ($DOWNLOAD_FILENAME)")
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun buildZipFromDisk(): ByteArray? {
        val dirCandidates = listOf(
            File("app/src/main/assets/$ASSET_DIR"),
            File("src/main/assets/$ASSET_DIR"),
            File("../app/src/main/assets/$ASSET_DIR")
        )
        for (dir in dirCandidates) {
            if (!dir.isDirectory) continue
            val built = buildZip { name ->
                val file = File(dir, name)
                if (file.isFile && file.canRead()) file.inputStream() else null
            }
            if (built != null) return built
        }
        return null
    }
}
