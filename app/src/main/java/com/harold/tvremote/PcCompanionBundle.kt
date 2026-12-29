package com.harold.tvremote

import android.content.Context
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
        "pc_relay_server.py"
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
