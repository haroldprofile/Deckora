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
 * Tiny embedded HTTP MJPEG & PC Web Hub server (zero external dependencies) for streaming
 * Android Camera2 frames to a PC/Android browser, OBS Studio, or VLC over Wi-Fi, plus
 * serving a 1-click self-contained Windows PC Speaker launcher.
 */
class MjpegHttpServer(
    val port: Int = DEFAULT_PORT,
    private val onViewersChanged: ((Int) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null,
    private val onStatusJson: (() -> String)? = null,
    private val onCommand: ((String) -> String?)? = null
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
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>TvRemote PC Hub</title>
<style>
*{box-sizing:border-box}
body{margin:0;background:#0f172a;color:#e2e8f0;font-family:system-ui,-apple-system,Segoe UI,sans-serif;min-height:100vh;display:flex;flex-direction:column;align-items:center;padding:18px;gap:14px}
.bar{width:100%;max-width:980px;display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px;background:#1e293b;border:1px solid #334155;border-radius:16px;padding:12px 16px;box-shadow:0 10px 26px rgba(0,0,0,.35)}
.brand{display:flex;align-items:center;gap:10px;font-weight:700;font-size:15px}
.dot{width:10px;height:10px;border-radius:999px;background:#22c55e;box-shadow:0 0 10px #22c55e}
.pill{font-size:12px;padding:4px 10px;border-radius:999px;background:#0f172a;border:1px solid #334155;color:#94a3b8}
.stage{width:100%;max-width:980px;background:#020617;border:1px solid #334155;border-radius:18px;overflow:hidden;display:flex;align-items:center;justify-content:center;min-height:360px;box-shadow:0 16px 40px rgba(0,0,0,.5)}
.stage img{width:100%;max-height:72vh;object-fit:contain;display:block}
.controls{width:100%;max-width:980px;display:flex;flex-wrap:wrap;gap:10px;justify-content:center}
button,a.btn{appearance:none;border:1px solid #334155;background:#1e293b;color:#f1f5f9;padding:10px 16px;border-radius:12px;font-size:13px;font-weight:600;cursor:pointer;text-decoration:none;transition:transform .08s,border-color .15s,background .15s;box-shadow:0 4px 0 #0b1220}
button:hover,a.btn:hover{border-color:#22a99a;background:#26354d}
button:active,a.btn:active{transform:translateY(2px);box-shadow:0 2px 0 #0b1220}
button.on{background:#134e4a;border-color:#22a99a;color:#ccfbf1}
.hint{font-size:12px;color:#94a3b8;text-align:center;max-width:760px}
</style></head>
<body>
<div class="bar">
  <div class="brand"><span class="dot"></span>TvRemote PC Hub</div>
  <div style="display:flex;gap:8px;flex-wrap:wrap">
    <span class="pill" id="camPill">Camera: live</span>
    <span class="pill" id="spkPill">Wi-Fi Speaker: idle</span>
  </div>
</div>
<div class="stage" id="stage"><img id="feed" src="/video" alt="TvRemote Webcam"/></div>
<div class="controls">
  <button id="btnFlip" onclick="cmd('flip')">Flip camera</button>
  <button id="btnRes" onclick="cmd('res')">Resolution: 720p</button>
  <button id="btnTorch" onclick="cmd('torch')">Torch: off</button>
  <button onclick="goFs()">Fullscreen</button>
  <a class="btn" href="/snapshot" download="tvremote-snapshot.jpg">Save snapshot</a>
  <a class="btn" href="/download/webcam.bat" download="TvRemote-Webcam.bat" style="border-color:#22a99a;background:#134e4a;color:#ccfbf1">Download 1-Click Virtual Webcam (.bat)</a>
  <a class="btn" href="/download/speaker.bat" download="TvRemote-Speaker.bat" style="border-color:#22a99a;background:#134e4a;color:#ccfbf1">Download 1-Click PC Speaker (.bat)</a>
</div>
<div class="hint">For Windows Camera / Zoom / Meet / Teams: install OBS Studio once (for its free signed Virtual Camera driver), then click <strong>Download 1-Click Virtual Webcam (.bat)</strong> and double-click it — no need to open OBS! <a href="/pair" style="color:#22a99a">PC Quick-Pair Guide</a></div>
<script>
async function refresh(){
  try{
    const r = await fetch('/api/status'); if(!r.ok) return;
    const s = await r.json();
    document.getElementById('camPill').textContent = (s.front ? 'Front' : 'Back') + ' • ' + (s.hd720p ? '720p' : '480p') + ' • ' + s.viewers + ' viewer' + (s.viewers===1?'':'s');
    document.getElementById('spkPill').textContent = s.speakerRunning ? 'Wi-Fi Speaker: listening' : 'Wi-Fi Speaker: off';
    document.getElementById('btnRes').textContent = 'Resolution: ' + (s.hd720p ? '720p' : '480p');
    document.getElementById('btnTorch').textContent = 'Torch: ' + (s.torch ? 'on' : 'off');
    document.getElementById('btnTorch').className = s.torch ? 'on' : '';
  }catch(_){}
}
async function cmd(action){
  try{ await fetch('/api/cmd?action=' + encodeURIComponent(action), {method:'POST'}); setTimeout(refresh, 250); }catch(_){}
}
function goFs(){
  const el = document.getElementById('feed');
  if(el.requestFullscreen) el.requestFullscreen();
}
refresh(); setInterval(refresh, 3000);
</script>
</body></html>"""

        private fun escapeHtml(raw: String): String =
            raw.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;")

        fun pairHtml(phoneIp: String = "", hubPort: Int = DEFAULT_PORT): String {
            val host = escapeHtml(phoneIp.trim().ifEmpty { "<phone-ip>" })
            return """<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>TvRemote Quick PC Setup</title>
<style>
*{box-sizing:border-box}
body{margin:0;background:#0f172a;color:#e2e8f0;font-family:system-ui,-apple-system,Segoe UI,sans-serif;min-height:100vh;display:flex;flex-direction:column;align-items:center;padding:18px;gap:14px}
.card{width:100%;max-width:760px;background:#1e293b;border:1px solid #334155;border-radius:18px;padding:18px 20px;box-shadow:0 12px 30px rgba(0,0,0,.4)}
.row{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px}
.brand{display:flex;align-items:center;gap:10px;font-weight:700;font-size:17px}
.dot{width:10px;height:10px;border-radius:999px;background:#22c55e;box-shadow:0 0 10px #22c55e}
.pill{font-size:12px;padding:5px 11px;border-radius:999px;background:#0f172a;border:1px solid #334155;color:#cbd5e1}
h2{margin:0 0 8px 0;font-size:16px;color:#f8fafc}
ol{margin:8px 0 0 18px;padding:0;line-height:1.6;color:#cbd5e1;font-size:14px}
code{background:#0f172a;border:1px solid #334155;padding:2px 6px;border-radius:6px;color:#5eead4;font-size:13px}
.actions{display:flex;flex-wrap:wrap;gap:10px;margin-top:14px}
a.btn{appearance:none;border:1px solid #334155;background:#0f172a;color:#f1f5f9;padding:10px 15px;border-radius:12px;font-size:13px;font-weight:600;text-decoration:none}
a.btn.primary{border-color:#22a99a;background:#134e4a;color:#ccfbf1}
.muted{color:#94a3b8;font-size:12px;margin-top:10px}
</style></head>
<body>
<div class="card">
  <div class="row">
    <div class="brand"><span class="dot"></span>TvRemote Quick Setup (Zero Account)</div>
    <span class="pill">Phone Hub: http://$host:$hubPort</span>
  </div>
  <div class="actions" style="margin-top:10px">
    <span class="pill" id="hubStatus">Hub status: checking...</span>
    <span class="pill" id="camStatus">Webcam: checking...</span>
    <span class="pill" id="spkStatus">Wi-Fi Speaker: checking...</span>
  </div>
</div>
<div class="card">
  <h2>Pair Your PC in Under 1 Minute</h2>
  <ol>
    <li>On Windows, double-click <code>tools\Start-TvRemote-Input.bat</code> or run <code>python tools/pc_input_receiver.py</code> in a terminal (add <code>--tunnel auto</code> for cross-network access).</li>
    <li>In TvRemote on your phone, tap <strong>Scan PC QR</strong> (Devices / Tools / Settings) and point the camera at the QR code shown by the PC receiver.</li>
    <li>TvRemote fills the IP, port, and pairing token automatically and connects immediately — no login or account required.</li>
  </ol>
  <div class="actions">
    <a class="btn primary" href="/">Open Phone Webcam Hub</a>
    <a class="btn" href="/download/webcam.bat" download="TvRemote-Webcam.bat">Download Virtual Webcam (.bat)</a>
    <a class="btn" href="/download/speaker.bat" download="TvRemote-Speaker.bat">Download PC Speaker (.bat)</a>
  </div>
  <div class="muted">Live phone status refreshes automatically via <code>/api/status</code>. Pairing tokens stay local on your devices and are never exposed on this page.</div>
</div>
<script>
async function refreshStatus(){
  try{
    const r = await fetch('/api/status');
    if(!r.ok) throw new Error('status');
    const s = await r.json();
    document.getElementById('hubStatus').textContent = 'Hub: online (' + (s.viewers || 0) + ' viewer' + (s.viewers===1?'':'s') + ')';
    document.getElementById('camStatus').textContent = (s.front ? 'Front cam' : 'Back cam') + ' • ' + (s.hd720p ? '720p' : '480p');
    document.getElementById('spkStatus').textContent = s.speakerRunning ? 'Wi-Fi Speaker: listening' : 'Wi-Fi Speaker: off';
  }catch(_){
    document.getElementById('hubStatus').textContent = 'Hub: standby';
  }
}
refreshStatus();
setInterval(refreshStatus, 3000);
</script>
</body></html>"""
        }

        /** Self-contained Windows .bat that auto-installs pyaudiowpatch once, auto-discovers the phone, and streams PC audio. */
        fun downloadableSpeakerBat(fallbackIp: String, audioPort: Int = WifiAudioConfig.DEFAULT_PORT): String {
            val safeIp = fallbackIp.trim()
            return buildString {
                appendLine("@echo off")
                appendLine("title TvRemote Wi-Fi Speaker")
                appendLine("echo ============================================")
                appendLine("echo   TvRemote 1-Click PC Speaker (Windows)")
                appendLine("echo ============================================")
                appendLine("where python >nul 2>nul")
                appendLine("if errorlevel 1 (")
                appendLine("  echo Python 3 is required. Download from https://www.python.org/downloads/")
                appendLine("  pause & exit /b 1")
                appendLine(")")
                appendLine("python -c \"import pyaudiowpatch\" >nul 2>nul")
                appendLine("if errorlevel 1 (")
                appendLine("  echo First-time setup: installing pyaudiowpatch...")
                appendLine("  python -m pip install --quiet pyaudiowpatch")
                appendLine(")")
                appendLine("powershell -NoProfile -Command \"@'")
                appendLine("import json, socket, sys")
                appendLine("import pyaudiowpatch as pyaudio")
                appendLine("FALLBACK_IP = '$safeIp'")
                appendLine("PORT = $audioPort")
                appendLine("def find_phone():")
                appendLine("    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)")
                appendLine("    s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)")
                appendLine("    s.settimeout(1.2)")
                appendLine("    try:")
                appendLine("        for _ in range(3):")
                appendLine("            try:")
                appendLine("                s.sendto(b'TVREMOTE_DISCOVER', ('255.255.255.255', 50006))")
                appendLine("                data, addr = s.recvfrom(1024)")
                appendLine("                info = json.loads(data.decode('utf-8', 'ignore'))")
                appendLine("                if info.get('app') == 'TvRemote':")
                appendLine("                    return addr[0], int(info.get('audio', PORT))")
                appendLine("            except Exception:")
                appendLine("                pass")
                appendLine("    finally:")
                appendLine("        s.close()")
                appendLine("    return (FALLBACK_IP, PORT) if FALLBACK_IP else (None, PORT)")
                appendLine("ip, port = find_phone()")
                appendLine("if not ip:")
                appendLine("    print('No TvRemote phone found. Tap Start Wi-Fi Speaker on your phone first.')")
                appendLine("    sys.exit(1)")
                appendLine("p = pyaudio.PyAudio()")
                appendLine("w = p.get_host_api_info_by_type(pyaudio.paWASAPI)")
                appendLine("dev = p.get_device_info_by_index(w['defaultOutputDevice'])")
                appendLine("if not dev.get('isLoopbackDevice', False):")
                appendLine("    dev = next((d for d in p.get_loopback_device_info_generator() if dev['name'] in d['name']), None)")
                appendLine("if not dev:")
                appendLine("    print('No WASAPI loopback device found.')")
                appendLine("    sys.exit(1)")
                appendLine("rate = int(dev['defaultSampleRate'])")
                appendLine("ch = min(int(dev['maxInputChannels']), 2)")
                appendLine("print(f'Streaming PC audio -> {ip}:{port} (Ctrl+C to stop)')")
                appendLine("sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)")
                appendLine("st = p.open(format=pyaudio.paInt16, channels=ch, rate=rate, input=True, frames_per_buffer=360, input_device_index=dev['index'])")
                appendLine("try:")
                appendLine("    while True:")
                appendLine("        sock.sendto(st.read(360, exception_on_overflow=False), (ip, port))")
                appendLine("except KeyboardInterrupt:")
                appendLine("    pass")
                appendLine("finally:")
                appendLine("    sock.close(); p.terminate()")
                appendLine("'@ | Set-Content -Encoding UTF8 (Join-Path \$env:TEMP 'tvremote_speaker_sender.py')\"")
                appendLine("python \"%TEMP%\\tvremote_speaker_sender.py\"")
                appendLine("pause")
            }.replace("\n", "\r\n")
        }

        /** Self-contained Windows .bat that pipes the phone's /video MJPEG stream into OBS Virtual Camera (pyvirtualcam). */
        fun downloadableWebcamBat(fallbackIp: String, webcamPort: Int = DEFAULT_PORT): String {
            val safeIp = fallbackIp.trim()
            return buildString {
                appendLine("@echo off")
                appendLine("title TvRemote Virtual Webcam Bridge")
                appendLine("echo ============================================")
                appendLine("echo   TvRemote 1-Click Virtual Webcam (Windows)")
                appendLine("echo ============================================")
                appendLine("where python >nul 2>nul")
                appendLine("if errorlevel 1 (")
                appendLine("  echo Python 3 is required. Download from https://www.python.org/downloads/")
                appendLine("  pause & exit /b 1")
                appendLine(")")
                appendLine("python -c \"import pyvirtualcam, PIL, numpy\" >nul 2>nul")
                appendLine("if errorlevel 1 (")
                appendLine("  echo First-time setup: installing pyvirtualcam, pillow, numpy...")
                appendLine("  python -m pip install --quiet pyvirtualcam pillow numpy")
                appendLine(")")
                appendLine("powershell -NoProfile -Command \"@'")
                appendLine("import io, json, socket, sys, urllib.request")
                appendLine("import numpy as np")
                appendLine("from PIL import Image")
                appendLine("import pyvirtualcam")
                appendLine("FALLBACK_IP = '$safeIp'")
                appendLine("PORT = $webcamPort")
                appendLine("def find_phone():")
                appendLine("    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)")
                appendLine("    s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)")
                appendLine("    s.settimeout(1.2)")
                appendLine("    try:")
                appendLine("        for _ in range(3):")
                appendLine("            try:")
                appendLine("                s.sendto(b'TVREMOTE_DISCOVER', ('255.255.255.255', 50006))")
                appendLine("                data, addr = s.recvfrom(1024)")
                appendLine("                info = json.loads(data.decode('utf-8', 'ignore'))")
                appendLine("                if info.get('app') == 'TvRemote':")
                appendLine("                    return addr[0], int(info.get('webcam', PORT))")
                appendLine("            except Exception:")
                appendLine("                pass")
                appendLine("    finally:")
                appendLine("        s.close()")
                appendLine("    return (FALLBACK_IP, PORT) if FALLBACK_IP else (None, PORT)")
                appendLine("ip, port = find_phone()")
                appendLine("if not ip:")
                appendLine("    print('No TvRemote phone found. Tap Start PC Webcam on your phone first.')")
                appendLine("    sys.exit(1)")
                appendLine("url = f'http://{ip}:{port}/video'")
                appendLine("print(f'Connecting to {url}...')")
                appendLine("resp = urllib.request.urlopen(url, timeout=8)")
                appendLine("buf = bytearray()")
                appendLine("cam = None")
                appendLine("try:")
                appendLine("    while True:")
                appendLine("        chunk = resp.read(16384)")
                appendLine("        if not chunk: break")
                appendLine("        buf.extend(chunk)")
                appendLine("        start = buf.find(b'\\xff\\xd8')")
                appendLine("        end = buf.find(b'\\xff\\xd9', start + 2) if start != -1 else -1")
                appendLine("        if start != -1 and end != -1:")
                appendLine("            jpg = bytes(buf[start:end+2])")
                appendLine("            del buf[:end+2]")
                appendLine("            img = Image.open(io.BytesIO(jpg)).convert('RGB')")
                appendLine("            w, h = img.size")
                appendLine("            if cam is None or cam.width != w or cam.height != h:")
                appendLine("                if cam is not None: cam.close()")
                appendLine("                cam = pyvirtualcam.Camera(width=w, height=h, fps=30)")
                appendLine("                print(f'Virtual Webcam LIVE as: {cam.device} ({w}x{h}) — select it in Camera / Zoom / Meet / Teams!')")
                appendLine("            cam.send(np.asarray(img))")
                appendLine("            cam.sleep_until_next_frame()")
                appendLine("except KeyboardInterrupt:")
                appendLine("    pass")
                appendLine("except Exception as e:")
                appendLine("    print('Virtual camera error:', e)")
                appendLine("    print('Tip: Install OBS Studio once (https://obsproject.com) so Windows has the signed OBS Virtual Camera driver.')")
                appendLine("finally:")
                appendLine("    if cam is not None: cam.close()")
                appendLine("'@ | Set-Content -Encoding UTF8 (Join-Path \$env:TEMP 'tvremote_webcam_bridge.py')\"")
                appendLine("python \"%TEMP%\\tvremote_webcam_bridge.py\"")
                appendLine("pause")
            }.replace("\n", "\r\n")
        }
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
            while (true) {
                val line = reader.readLine()
                if (line.isNullOrEmpty()) break
            }
            val out = socket.getOutputStream()
            when {
                path.startsWith("/video") || path.startsWith("/stream.mjpeg") -> streamVideo(socket, out)
                path.startsWith("/snapshot") || path.startsWith("/shot.jpg") -> sendSnapshot(out)
                path.startsWith("/download/webcam.bat") -> sendWebcamBat(out)
                path.startsWith("/download/speaker.bat") -> sendSpeakerBat(out)
                path.startsWith("/api/status") || path.startsWith("/status.json") -> sendJson(out, onStatusJson?.invoke() ?: defaultStatusJson())
                path.startsWith("/api/cmd") -> {
                    val action = path.substringAfter("action=", "").substringBefore("&")
                    val json = onCommand?.invoke(action) ?: onStatusJson?.invoke() ?: defaultStatusJson()
                    sendJson(out, json)
                }
                path == "/pair" || path.startsWith("/pair?") || path.startsWith("/pair/") -> sendPairHtml(out)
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

    private fun defaultStatusJson(): String =
        "{\"viewers\":${viewers.get()},\"front\":false,\"hd720p\":true,\"torch\":false,\"speakerRunning\":false}"

    private fun sendJson(out: OutputStream, json: String) {
        val body = json.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Cache-Control: no-store\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun sendWebcamBat(out: OutputStream) {
        val body = downloadableWebcamBat(PcToolsState.localIp).toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/octet-stream\r\n" +
            "Content-Disposition: attachment; filename=\"TvRemote-Webcam.bat\"\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun sendSpeakerBat(out: OutputStream) {
        val body = downloadableSpeakerBat(PcToolsState.localIp).toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/octet-stream\r\n" +
            "Content-Disposition: attachment; filename=\"TvRemote-Speaker.bat\"\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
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

    private fun sendPairHtml(out: OutputStream) {
        val body = pairHtml(PcToolsState.localIp, port).toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Cache-Control: no-store\r\n" +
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
