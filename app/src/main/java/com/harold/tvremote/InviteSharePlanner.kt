package com.harold.tvremote

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

const val DECKORA_RELEASES_URL = "https://github.com/haroldprofile/Deckora/releases/latest"

enum class InviteShareMode {
    ONLINE_GITHUB_RELEASES,
    OFFLINE_LOCAL_APK
}

data class InviteSharePlan(
    val mode: InviteShareMode,
    val releaseUrl: String = DECKORA_RELEASES_URL,
    val shareMessage: String
)

object InviteSharePlanner {
    fun plan(isInternetAvailable: Boolean, appVersion: String): InviteSharePlan {
        val cleanVer = appVersion.trim().ifEmpty { "1.7.0" }
        return if (isInternetAvailable) {
            InviteSharePlan(
                mode = InviteShareMode.ONLINE_GITHUB_RELEASES,
                releaseUrl = DECKORA_RELEASES_URL,
                shareMessage = "Get Deckora v$cleanVer: $DECKORA_RELEASES_URL"
            )
        } else {
            InviteSharePlan(
                mode = InviteShareMode.OFFLINE_LOCAL_APK,
                releaseUrl = DECKORA_RELEASES_URL,
                shareMessage = "Sharing Deckora v$cleanVer locally (offline)."
            )
        }
    }
}

object NetworkConnectivityChecker {
    /** Pure-JVM helper enforcing BOTH INTERNET and VALIDATED capabilities. */
    fun isInternetValidated(
        hasActiveNetwork: Boolean,
        hasInternetCapability: Boolean,
        hasValidatedCapability: Boolean
    ): Boolean = hasActiveNetwork && hasInternetCapability && hasValidatedCapability

    fun isInternetAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return isInternetValidated(
            hasActiveNetwork = true,
            hasInternetCapability = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            hasValidatedCapability = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        )
    }
}

object ApkShareHelper {
    private const val APK_MIME = "application/vnd.android.package-archive"

    fun appVersionName(context: Context): String = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName?.ifBlank { "1.7.0" } ?: "1.7.0"
    } catch (_: Exception) {
        "1.7.0"
    }

    suspend fun prepareApkForSharing(
        context: Context,
        appVersion: String = appVersionName(context)
    ): File? = withContext(Dispatchers.IO) {
        try {
            val sourcePath = context.applicationInfo?.sourceDir ?: return@withContext null
            val sourceFile = File(sourcePath)
            if (!sourceFile.isFile || !sourceFile.canRead()) return@withContext null

            val sharedDir = File(context.cacheDir, "shared").apply { mkdirs() }
            val safeVer = appVersion.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "1.7.0" }
            val outFile = File(sharedDir, "Deckora-v$safeVer.apk")
            if (!outFile.canonicalPath.startsWith(sharedDir.canonicalPath)) return@withContext null

            if (!outFile.isFile || outFile.length() != sourceFile.length()) {
                sourceFile.inputStream().use { inp ->
                    outFile.outputStream().use { out ->
                        inp.copyTo(out, bufferSize = 32 * 1024)
                    }
                }
            }
            outFile
        } catch (_: Exception) {
            null
        }
    }

    fun getApkContentUri(context: Context, apkFile: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)

    fun buildOnlineShareIntent(shareMessage: String): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Deckora Remote & PC Hub")
            putExtra(Intent.EXTRA_TEXT, shareMessage)
        }
        return Intent.createChooser(send, "Share Deckora Download Link")
    }

    fun buildOpenReleasesIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(DECKORA_RELEASES_URL))

    fun buildOfflineShareIntent(
        context: Context,
        apkUri: Uri,
        preferBluetooth: Boolean = true
    ): Intent {
        val pm = context.packageManager
        val btPackages = listOf("com.android.bluetooth", "com.google.android.bluetooth")

        fun createSendIntent(mime: String): Intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, apkUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("Deckora APK", apkUri)
        }

        if (preferBluetooth) {
            for (mime in listOf(APK_MIME, "*/*")) {
                val base = createSendIntent(mime)
                for (pkg in btPackages) {
                    val probe = Intent(base).setPackage(pkg)
                    if (pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()) {
                        return probe
                    }
                }
            }
        }

        val apkCandidate = createSendIntent(APK_MIME)
        val hasApkHandler = pm.queryIntentActivities(apkCandidate, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()
        val chosenBase = if (hasApkHandler) apkCandidate else createSendIntent("*/*")
        return Intent.createChooser(chosenBase, "Share Deckora via Bluetooth / Local Transfer").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
