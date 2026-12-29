package com.harold.tvremote

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File

data class UpdateInfo(val version: String, val apkUrl: String, val notes: String)

/** Looks for a newer GitHub release and installs its APK. The repository must be public. */
object Updater {
    // Change these two if your GitHub user name or repository name is different.
    private const val OWNER = "haroldprofile"
    private const val REPO = "Deckora"

    private val client = OkHttpClient()

    fun fetchLatest(): UpdateInfo? {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$OWNER/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val json = JSONObject(response.body!!.string())
            val version = json.getString("tag_name").removePrefix("v")
            val assets = json.getJSONArray("assets")
            var found: UpdateInfo? = null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (found == null && asset.getString("name").endsWith(".apk")) {
                    found = UpdateInfo(
                        version,
                        asset.getString("browser_download_url"),
                        json.optString("body")
                    )
                }
            }
            found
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
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "TvRemote-update.apk")
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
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
