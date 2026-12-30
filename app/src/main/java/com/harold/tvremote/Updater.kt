package com.harold.tvremote

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

data class UpdateInfo(
    val version: String,
    val apkUrl: String,
    val notes: String,
    val sizeBytes: Long = 0L,
    val publishedDate: String = "",
    val companionExeUrl: String = ""
)

/** Looks for a newer GitHub release and installs its APK. The repository must be public. */
object Updater {
    // Change these two if your GitHub user name or repository name is different.
    private const val OWNER = "haroldprofile"
    private const val REPO = "Deckora"

    private val client = OkHttpClient()

    @Volatile
    var latestCompanionExeUrl: String = ""
        private set

    @Volatile
    private var activeDownloadCall: Call? = null
    private val downloadCancelled = AtomicBoolean(false)

    fun parseReleaseJson(rawJson: String): UpdateInfo? {
        val json = JSONObject(rawJson)
        val version = json.optString("tag_name", "").removePrefix("v").trim()
        if (version.isEmpty()) return null
        val publishedDate = json.optString("published_at", "").take(10)
        val notes = json.optString("body", "")
        val assets = json.optJSONArray("assets") ?: return null
        var apkUrl = ""
        var apkSize = 0L
        var exeUrl = ""
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            val url = asset.optString("browser_download_url", "")
            if (apkUrl.isEmpty() && name.endsWith(".apk", ignoreCase = true) && url.isNotEmpty()) {
                apkUrl = url
                apkSize = asset.optLong("size", 0L)
            } else if (exeUrl.isEmpty() && name.endsWith(".exe", ignoreCase = true) && url.isNotEmpty()) {
                exeUrl = url
            }
        }
        if (exeUrl.isNotEmpty()) {
            latestCompanionExeUrl = exeUrl
        }
        if (apkUrl.isEmpty()) return null
        return UpdateInfo(
            version = version,
            apkUrl = apkUrl,
            notes = notes,
            sizeBytes = apkSize,
            publishedDate = publishedDate,
            companionExeUrl = exeUrl
        )
    }

    fun formatUpdateSize(bytes: Long): String {
        if (bytes <= 0L) return "—"
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.1f MB", mb)
        } else {
            val kb = (bytes / 1024L).coerceAtLeast(1L)
            "$kb KB"
        }
    }

    fun fetchLatest(): UpdateInfo? {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$OWNER/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val body = response.body?.string() ?: return@use null
            parseReleaseJson(body)
        }
    }

    fun cancelDownload() {
        downloadCancelled.set(true)
        try {
            activeDownloadCall?.cancel()
        } catch (_: Exception) {
        }
    }

    fun isNewer(remote: String, local: String): Boolean {
        val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val l = local.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    fun download(context: Context, url: String, onProgress: ((Float?) -> Unit)? = null): File {
        downloadCancelled.set(false)
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "TvRemote-update.apk")
        val call = client.newCall(Request.Builder().url(url).build())
        activeDownloadCall = call
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) error("Download failed (${response.code})")
                val body = response.body!!
                val total = body.contentLength()
                if (total <= 0L) onProgress?.invoke(null) else onProgress?.invoke(0f)
                body.byteStream().use { input ->
                    file.outputStream().use { output ->
                        val buf = ByteArray(8192)
                        var downloaded = 0L
                        var lastReport = 0L
                        while (true) {
                            if (downloadCancelled.get()) throw CancellationException("Update cancelled")
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            if (total > 0L && (downloaded - lastReport >= 32_768L || downloaded == total)) {
                                lastReport = downloaded
                                onProgress?.invoke((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (downloadCancelled.get()) {
                file.delete()
                throw CancellationException("Update cancelled")
            }
            throw e
        } finally {
            activeDownloadCall = null
        }
        return file
    }

    /** Returns false when Android first needs the "install unknown apps" permission. */
    fun install(context: Context, file: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settings)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }
}
