package com.harold.tvremote

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Tiny embedded HTTP MJPEG server (zero external dependencies) for streaming
 * Android Camera2 frames to a PC browser, OBS Studio, or VLC over Wi-Fi.
 */
class MjpegHttpServer(
    val port: Int = DEFAULT_PORT,
    private val onViewersChanged: ((Int) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null
) {
    companion object {
        const val DEFAULT_PORT = 8080
        const val BOUNDARY = "frame"

        fun streamResponseHeader(): String =
            "HTTP/1.1 200 OK\r\n" +
                "Connection: close\r\n" +
                "Cache-Control: no-store, no-cache, must-revalidate, max-age=0\r\n" +
                "Pragma: no-cache\r\n" +
                "Content-Type: multipart/x-mixed-replace; boundary=$BOUNDARY\r\n\r\n"

        fun frameHeader(contentLength: Int): String =
            "--$BOUNDARY\r\n" +
                "Content-Type: image/jpeg\r\n" +
                "Content-Length: $contentLength\r\n\r\n"

        fun indexHtml(): String =
            """<!DOCTYPE html>
<html><head><meta charset="utf-8"><title>TvRemote PC Webcam</title>
<style>body{margin:0;background:#111827;display:flex;align-items:center;justify-content:center;height:100vh;overflow:hidden;font-family:sans-serif;color:#e5e7eb}
img{max-width:100vw;max-height:100vh;object-fit:contain;border-radius:12px;box-shadow:0 12px 32px rgba(0,0,0,.5)}</style>
</head><body><img src="/video" alt="TvRemote Webcam"/></body></html>"""
    }

    private val running = AtomicBoolean(false)
    private val viewers = AtomicInteger(0)
    private val frameLock = Object()
    private val frameSeq = AtomicLong(0L)

    @Volatile
    private var latestFrame: ByteArray? = null

    @Volatile
    private var serverSocket: ServerSocket? = null

    val isRunning: Boolean get() = running.get()
    val viewerCount: Int get() = viewers.get()

    fun publishFrame(jpeg: ByteArray) {
        if (jpeg.isEmpty()) return
        synchronized(frameLock) {
            latestFrame = jpeg
            frameSeq.incrementAndGet()
            frameLock.notifyAll()
        }
    }

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            val server = ServerSocket(port).apply { reuseAddress = true }
            serverSocket = server
            thread(name = "mjpeg-accept") {
                try {
                    while (running.get()) {
                        val client = server.accept()
                        thread(name = "mjpeg-client") { handleClient(client) }
                    }
                } catch (e: SocketException) {
                    if (running.get()) onError?.invoke("Webcam server closed: ${e.message}")
                } catch (e: Exception) {
                    if (running.get()) onError?.invoke("Webcam server error: ${e.message}")
                }
            }
            true
        } catch (e: Exception) {
            running.set(false)
            onError?.invoke("Could not bind webcam port $port: ${e.message}")
            false
        }
    }

    fun stop() {
        running.set(false)
        synchronized(frameLock) { frameLock.notifyAll() }
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        viewers.set(0)
        onViewersChanged?.invoke(0)
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 10_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val path = requestLine.split(" ").getOrNull(1) ?: "/"
            // Drain HTTP headers
            while (true) {
                val line = reader.readLine()
                if (line.isNullOrEmpty()) break
            }
            val out = socket.getOutputStream()
            when {
                path.startsWith("/video") -> streamVideo(socket, out)
                path.startsWith("/snapshot") -> sendSnapshot(out)
                else -> sendHtml(out)
            }
        } catch (_: Exception) {
            // Client disconnected.
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun sendHtml(out: OutputStream) {
        val body = indexHtml().toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun sendSnapshot(out: OutputStream) {
        val frame = latestFrame
        if (frame == null) {
            out.write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
            return
        }
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: image/jpeg\r\n" +
            "Content-Length: ${frame.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(frame)
        out.flush()
    }

    private fun streamVideo(socket: Socket, out: OutputStream) {
        socket.soTimeout = 0
        val currentViewers = viewers.incrementAndGet()
        onViewersChanged?.invoke(currentViewers)
        try {
            out.write(streamResponseHeader().toByteArray(Charsets.US_ASCII))
            out.flush()
            var lastSent = -1L
            while (running.get()) {
                val frame: ByteArray?
                synchronized(frameLock) {
                    while (running.get() && frameSeq.get() == lastSent) {
                        frameLock.wait(1000)
                    }
                    lastSent = frameSeq.get()
                    frame = latestFrame
                }
                if (!running.get()) break
                if (frame != null) {
                    out.write(frameHeader(frame.size).toByteArray(Charsets.US_ASCII))
                    out.write(frame)
                    out.write("\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()
                }
            }
        } finally {
            val remaining = (viewers.decrementAndGet()).coerceAtLeast(0)
            onViewersChanged?.invoke(remaining)
        }
    }
}
