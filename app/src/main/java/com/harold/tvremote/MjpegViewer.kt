package com.harold.tvremote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * In-app MJPEG camera viewer for watching another Android phone running TvRemote Webcam,
 * complete with remote Flip / Lens / Resolution / Rotate 90° / Torch controls over the same HTTP server.
 */
@Composable
fun MjpegCameraViewer(
    peerName: String,
    peerIp: String,
    webcamPort: Int = MjpegHttpServer.DEFAULT_PORT,
    onClose: () -> Unit
) {
    var frame by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf("Connecting to $peerIp:$webcamPort...") }

    DisposableEffect(peerIp, webcamPort) {
        val active = AtomicBoolean(true)
        var conn: HttpURLConnection? = null
        val worker = thread(name = "mjpeg-viewer") {
            try {
                val url = URL("http://$peerIp:$webcamPort/video")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 8000
                }
                val stream = BufferedInputStream(conn!!.inputStream, 32 * 1024)
                status = "Live · $peerName"
                while (active.get()) {
                    val contentLength = readNextPartContentLength(stream) ?: break
                    if (contentLength <= 0 || contentLength > 5_000_000) continue
                    val jpeg = ByteArray(contentLength)
                    var offset = 0
                    while (offset < contentLength && active.get()) {
                        val n = stream.read(jpeg, offset, contentLength - offset)
                        if (n <= 0) break
                        offset += n
                    }
                    if (offset == contentLength && active.get()) {
                        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, contentLength)
                        if (bmp != null) {
                            frame = bmp
                        }
                    }
                }
            } catch (e: Exception) {
                if (active.get()) status = "Stream disconnected: ${e.message}"
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
        onDispose {
            active.set(false)
            try { conn?.disconnect() } catch (_: Exception) {}
            worker.interrupt()
        }
    }

    fun sendRemoteCmd(query: String) {
        thread(name = "mjpeg-remote-cmd") {
            try {
                val c = URL("http://$peerIp:$webcamPort/api/cmd?$query").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 2500
                c.readTimeout = 2500
                if (c.responseCode == 200) {
                    val body = c.inputStream.bufferedReader().readText()
                    val obj = try { JSONObject(body) } catch (_: Exception) { null }
                    if (obj != null) {
                        val lens = obj.optString("cameraLabel", "").ifBlank {
                            if (obj.optBoolean("front", false)) "Front" else "Back"
                        }
                        val res = obj.optString("resLabel", "").ifBlank {
                            if (obj.optBoolean("hd720p", true)) "720p" else "480p"
                        }
                        val rot = obj.optString("rotation", "auto")
                        val fps = obj.optInt("fps", 0)
                        status = "Live · $peerName · $lens · $res · $rot · ${fps}fps"
                    }
                }
                c.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    val boxShape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelElevated, boxShape)
            .border(1.dp, Accent.copy(alpha = 0.5f), boxShape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(status, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Key3D("Close", base = Danger, faceHeight = 32.dp, fontSize = 11.sp, onClick = onClose)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF020617)),
            contentAlignment = Alignment.Center
        ) {
            val current = frame
            if (current != null) {
                Image(
                    bitmap = current.asImageBitmap(),
                    contentDescription = "Remote camera feed",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text("Waiting for video frames...", color = TextDim, fontSize = 12.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key3D("Flip cam", Modifier.weight(1f), faceHeight = 36.dp, fontSize = 12.sp) { sendRemoteCmd("action=flip") }
            Key3D("Lens", Modifier.weight(1f), faceHeight = 36.dp, fontSize = 12.sp) { sendRemoteCmd("action=lens") }
            Key3D("Quality", Modifier.weight(1f), faceHeight = 36.dp, fontSize = 12.sp) { sendRemoteCmd("action=res") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key3D("Rotate 90°", Modifier.weight(1f), faceHeight = 36.dp, fontSize = 12.sp) { sendRemoteCmd("action=rotate&value=plus90") }
            Key3D("Torch", Modifier.weight(1f), faceHeight = 36.dp, fontSize = 12.sp) { sendRemoteCmd("action=torch") }
        }
    }
}

/** Reads multipart headers until empty line and returns the Content-Length value, or null on EOF. */
internal fun readNextPartContentLength(stream: BufferedInputStream): Int? {
    var contentLength = -1
    val lineBuf = StringBuilder()
    var seenHeader = false
    while (true) {
        val b = stream.read()
        if (b == -1) return null
        if (b == '\n'.code) {
            val line = lineBuf.toString().trim()
            lineBuf.setLength(0)
            if (line.isEmpty()) {
                if (seenHeader && contentLength > 0) return contentLength
            } else {
                seenHeader = true
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: -1
                }
            }
        } else if (b != '\r'.code) {
            lineBuf.append(b.toChar())
        }
    }
}
