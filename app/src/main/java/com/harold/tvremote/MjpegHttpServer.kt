package com.harold.tvremote

import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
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
    private val onCommand: ((String) -> String?)? = null,
    private val onCompanionZipBytes: (() -> ByteArray?)? = null,
    private val onCommandParams: ((String, Map<String, String>) -> String?)? = null,
    private val accessController: HubAccessController? = null,
    private val audioStreamer: WebcamAudioStreamer? = null
) {
    private data class FramePacket(val seq: Long, val jpeg: ByteArray)

    companion object {
        const val DEFAULT_PORT = 8080
        const val BOUNDARY = "frame"
        const val MAX_CONCURRENT_CLIENTS = 16
        private val CRLF_BYTES = "\r\n".toByteArray(Charsets.US_ASCII)

        internal fun parseQueryParams(path: String): Map<String, String> {
            val query = path.substringAfter("?", "")
            if (query.isBlank()) return emptyMap()
            val params = linkedMapOf<String, String>()
            for (pair in query.split("&")) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
                val rawVal = if (eq >= 0) pair.substring(eq + 1) else ""
                val key = try {
                    URLDecoder.decode(rawKey, "UTF-8")
                } catch (_: Exception) {
                    rawKey
                }
                val value = try {
                    URLDecoder.decode(rawVal, "UTF-8")
                } catch (_: Exception) {
                    rawVal
                }
                if (key.isNotEmpty()) {
                    params[key] = value
                }
            }
            return params
        }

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
<title>Deckora PC Hub</title>
<style>
:root{--bg:radial-gradient(circle at top,#132a3e,#090f1d 65%);--text:#e2e8f0;--muted:#94a3b8;--glass:rgba(30,41,59,.68);--glass-border:rgba(148,163,184,.24);--pill-bg:rgba(15,23,42,.65);--stage-bg:rgba(2,6,23,.85);--btn-bg:rgba(30,41,59,.78);--btn-hover:rgba(38,53,77,.92);--btn-fg:#f1f5f9;--btn-shadow:#0b1220;--accent-bg:rgba(19,78,74,.82);--accent-fg:#ccfbf1;--code-fg:#5eead4}
@media (prefers-color-scheme:light){:root{--bg:radial-gradient(circle at top,#e0f2fe,#f1f5f9 65%);--text:#0f172a;--muted:#475569;--glass:rgba(255,255,255,.72);--glass-border:rgba(15,23,42,.14);--pill-bg:rgba(241,245,249,.82);--stage-bg:rgba(15,23,42,.92);--btn-bg:rgba(255,255,255,.86);--btn-hover:rgba(241,245,249,.98);--btn-fg:#0f172a;--btn-shadow:#cbd5e1;--accent-bg:rgba(204,251,241,.92);--accent-fg:#115e59;--code-fg:#0f766e}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,Segoe UI,sans-serif;min-height:100vh;display:flex;flex-direction:column;align-items:center;padding:18px;gap:14px}
.bar{width:100%;max-width:980px;display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px;background:var(--glass);backdrop-filter:blur(14px);-webkit-backdrop-filter:blur(14px);border:1px solid var(--glass-border);border-radius:16px;padding:12px 16px;box-shadow:0 10px 26px rgba(0,0,0,.22)}
.brand{display:flex;align-items:center;gap:10px;font-weight:700;font-size:15px}
.dot{width:10px;height:10px;border-radius:999px;background:#22c55e;box-shadow:0 0 10px #22c55e}
.pill{font-size:12px;padding:4px 10px;border-radius:999px;background:var(--pill-bg);border:1px solid var(--glass-border);color:var(--muted)}
.stage{width:100%;max-width:980px;background:var(--stage-bg);border:1px solid var(--glass-border);border-radius:18px;overflow:hidden;display:flex;align-items:center;justify-content:center;min-height:360px;box-shadow:0 16px 40px rgba(0,0,0,.35)}
.stage img{width:100%;max-height:72vh;object-fit:contain;display:block}
.controls{width:100%;max-width:980px;display:flex;flex-wrap:wrap;gap:10px;justify-content:center}
.control-group{width:100%;max-width:980px;display:flex;flex-wrap:wrap;gap:8px;align-items:center;justify-content:center;background:var(--glass);backdrop-filter:blur(14px);-webkit-backdrop-filter:blur(14px);border:1px solid var(--glass-border);border-radius:14px;padding:8px 12px}
.group-label{font-size:11px;font-weight:700;text-transform:uppercase;letter-spacing:.06em;color:var(--muted);margin-right:4px}
button,a.btn{appearance:none;border:1px solid var(--glass-border);background:var(--btn-bg);backdrop-filter:blur(14px);-webkit-backdrop-filter:blur(14px);color:var(--btn-fg);padding:10px 16px;border-radius:12px;font-size:13px;font-weight:600;cursor:pointer;text-decoration:none;transition:transform .08s,border-color .15s,background .15s;box-shadow:0 4px 0 var(--btn-shadow)}
button.sm{padding:7px 12px;font-size:12px;border-radius:10px}
button:hover,a.btn:hover{border-color:#22a99a;background:var(--btn-hover)}
button:active,a.btn:active{transform:translateY(2px);box-shadow:0 2px 0 var(--btn-shadow)}
button.on{background:var(--accent-bg);border-color:#22a99a;color:var(--accent-fg)}
.hint{font-size:12px;color:var(--muted);text-align:center;max-width:760px}
code{background:var(--pill-bg);border:1px solid var(--glass-border);padding:2px 6px;border-radius:6px;color:var(--code-fg);font-size:12px}
</style></head>
<body>
<div class="bar">
  <div class="brand"><span class="dot"></span>Deckora PC Hub</div>
  <div style="display:flex;gap:8px;flex-wrap:wrap">
    <span class="pill" id="camPill">Camera: live</span>
    <span class="pill" id="fpsPill">0 FPS</span>
    <span class="pill" id="spkPill">Wi-Fi Speaker: idle</span>
  </div>
</div>
<div class="stage" id="stage"><img id="feed" src="/video" alt="Deckora Webcam"/></div>
<div class="control-group" id="lensRow">
  <span class="group-label">Lens</span>
  <button id="btnFlip" class="sm" onclick="cmd('flip')">Flip camera</button>
</div>
<div class="control-group" id="resRow">
  <span class="group-label">Quality</span>
  <button id="btnRes" class="sm" onclick="cmd('res')">Resolution: 720p</button>
</div>
<div class="control-group" id="rotRow">
  <span class="group-label">Rotate</span>
  <button class="sm" data-rot="auto" onclick="cmd('rotate',{value:'auto'})">Auto</button>
  <button class="sm" data-rot="0" onclick="cmd('rotate',{value:'0'})">0&deg;</button>
  <button class="sm" data-rot="90" onclick="cmd('rotate',{value:'90'})">90&deg;</button>
  <button class="sm" data-rot="180" onclick="cmd('rotate',{value:'180'})">180&deg;</button>
  <button class="sm" data-rot="270" onclick="cmd('rotate',{value:'270'})">270&deg;</button>
  <button class="sm" onclick="cmd('rotate',{value:'plus90'})">+90&deg;</button>
</div>
<div class="controls">
  <button id="btnTorch" onclick="cmd('torch')">Torch: off</button>
  <button id="btnAudio" onclick="toggleAudio()">Sound: off</button>
  <button id="btnRec" onclick="toggleRecord()">Record stream</button>
  <button onclick="goFs()">Fullscreen</button>
  <a class="btn" href="/snapshot" download="tvremote-snapshot.jpg">Save snapshot</a>
  <a class="btn" href="/download/webcam.bat" download="TvRemote-Webcam.bat" style="border-color:#22a99a;background:var(--accent-bg);color:var(--accent-fg)">Download 1-Click Virtual Webcam (.bat)</a>
  <a class="btn" href="/download/speaker.bat" download="TvRemote-Speaker.bat" style="border-color:#22a99a;background:var(--accent-bg);color:var(--accent-fg)">Download 1-Click PC Speaker (.bat)</a>
  <a class="btn" href="/download/pc-companion.zip" download="pc-companion.zip" style="border-color:#22a99a;background:var(--accent-bg);color:var(--accent-fg)">Download PC Companion Bundle (.zip)</a>
</div>
<audio id="camAudio" preload="none" style="display:none"></audio>
<div class="hint" id="hintText">Recordings save directly to this device's Downloads folder (.webm). For Windows Camera / Zoom / Meet / Teams: install OBS Studio once, then click <strong>Download 1-Click Virtual Webcam (.bat)</strong>. For PC keyboard/mouse, media &amp; presenter control, download <strong>PC Companion Bundle (.zip)</strong>, extract it, and run <code>Start-TvRemote-Input.bat</code>. <a href="/pair" style="color:#22a99a">PC Quick-Pair Guide</a></div>
<script>
let audioOn = false;
let recState = null;
function applyStatus(s){
  const lensName = s.cameraLabel || (s.front ? 'Front' : 'Back');
  const resName = s.resLabel || (s.hd720p ? '720p' : '480p');
  const rotLabel = s.rotation ? (s.rotation === 'auto' ? 'Auto (' + (s.rotationDeg||0) + '\u00B0)' : s.rotation + '\u00B0') : 'Auto';
  const fpsVal = (typeof s.fps === 'number') ? s.fps : 0;
  document.getElementById('camPill').textContent = lensName + ' \u2022 ' + resName + ' \u2022 ' + rotLabel + ' \u2022 ' + s.viewers + ' viewer' + (s.viewers===1?'':'s');
  document.getElementById('fpsPill').textContent = fpsVal + ' FPS';
  document.getElementById('spkPill').textContent = s.speakerRunning ? 'Wi-Fi Speaker: listening' : 'Wi-Fi Speaker: off';
  const btnTorch = document.getElementById('btnTorch');
  btnTorch.textContent = 'Torch: ' + (s.torch ? 'on' : 'off');
  btnTorch.className = s.torch ? 'on' : '';
  const viewOnly = s.clientPermission === 'VIEW_ONLY';
  ['lensRow','resRow','rotRow'].forEach(id => {
    const el = document.getElementById(id);
    if(el) el.style.display = viewOnly ? 'none' : '';
  });
  btnTorch.style.display = viewOnly ? 'none' : '';
  if(Array.isArray(s.cameras) && s.cameras.length > 0){
    const row = document.getElementById('lensRow');
    row.innerHTML = '<span class="group-label">Lens</span>';
    s.cameras.forEach(c => {
      const b = document.createElement('button');
      b.className = 'sm' + (c.id === s.cameraId ? ' on' : '');
      b.textContent = c.label;
      b.onclick = () => cmd('lens', {id: c.id});
      row.appendChild(b);
    });
  }
  if(Array.isArray(s.resolutions) && s.resolutions.length > 0){
    const row = document.getElementById('resRow');
    row.innerHTML = '<span class="group-label">Quality</span>';
    s.resolutions.forEach(r => {
      const active = (s.width === r.width && s.height === r.height) || (!s.width && s.resLabel === r.label);
      const b = document.createElement('button');
      b.className = 'sm' + (active ? ' on' : '');
      b.textContent = r.label;
      b.onclick = () => cmd('res', {value: r.label});
      row.appendChild(b);
    });
  } else {
    const br = document.getElementById('btnRes');
    if(br) br.textContent = 'Resolution: ' + resName;
  }
  document.querySelectorAll('#rotRow button[data-rot]').forEach(b => {
    b.className = 'sm' + ((s.rotation || 'auto') === b.getAttribute('data-rot') ? ' on' : '');
  });
}
async function refresh(){
  try{
    const r = await fetch('/api/status');
    if(r.status === 403){ location.reload(); return; }
    if(!r.ok) return;
    applyStatus(await r.json());
  }catch(_){}
}
async function cmd(action, extra){
  try{
    let q = 'action=' + encodeURIComponent(action);
    if(extra){
      for(const [k,v] of Object.entries(extra)){
        q += '&' + encodeURIComponent(k) + '=' + encodeURIComponent(v);
      }
    }
    const r = await fetch('/api/cmd?' + q, {method:'POST'});
    if(r.ok) applyStatus(await r.json());
    setTimeout(refresh, 300);
  }catch(_){}
}
function toggleAudio(){
  const el = document.getElementById('camAudio');
  const btn = document.getElementById('btnAudio');
  audioOn = !audioOn;
  if(audioOn){
    el.src = '/audio?t=' + Date.now();
    el.play().catch(()=>{});
    btn.textContent = 'Sound: on';
    btn.className = 'on';
  } else {
    el.pause();
    el.removeAttribute('src');
    el.load();
    btn.textContent = 'Sound: off';
    btn.className = '';
  }
}
function toggleRecord(){
  const btn = document.getElementById('btnRec');
  if(recState){
    clearInterval(recState.timer);
    recState.recorder.stop();
    recState = null;
    btn.textContent = 'Record stream';
    btn.className = '';
    return;
  }
  const img = document.getElementById('feed');
  const w = img.naturalWidth || 1280;
  const h = img.naturalHeight || 720;
  const canvas = document.createElement('canvas');
  canvas.width = w; canvas.height = h;
  const ctx = canvas.getContext('2d');
  const stream = canvas.captureStream(24);
  const chunks = [];
  const mime = MediaRecorder.isTypeSupported('video/webm;codecs=vp9') ? 'video/webm;codecs=vp9' : 'video/webm';
  const recorder = new MediaRecorder(stream, {mimeType: mime});
  recorder.ondataavailable = e => { if(e.data && e.data.size > 0) chunks.push(e.data); };
  recorder.onstop = () => {
    const blob = new Blob(chunks, {type: 'video/webm'});
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = 'deckora-recording-' + new Date().toISOString().replace(/[:.]/g,'-') + '.webm';
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 4000);
  };
  const timer = setInterval(() => { try{ ctx.drawImage(img, 0, 0, w, h); }catch(_){} }, 42);
  recorder.start(500);
  recState = {recorder, timer};
  btn.textContent = 'Stop & save recording';
  btn.className = 'on';
}
function goFs(){
  const el = document.getElementById('feed');
  if(el.requestFullscreen) el.requestFullscreen();
}
refresh(); setInterval(refresh, 2000);
</script>
</body></html>"""

        fun accessGateHtml(clientIp: String): String =
            """<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Deckora Private Hub — Access Required</title>
<style>
*{box-sizing:border-box}
body{margin:0;background:#0f172a;color:#f1f5f9;font-family:system-ui,-apple-system,Segoe UI,sans-serif;min-height:100vh;display:flex;align-items:center;justify-content:center;padding:20px}
.card{width:100%;max-width:420px;background:#1e293b;border:1px solid rgba(241,245,249,.16);border-radius:20px;padding:24px;display:flex;flex-direction:column;gap:14px}
h1{margin:0;font-size:20px}
p{margin:0;font-size:13px;color:#94a3b8;line-height:1.5}
input{width:100%;padding:12px 14px;border-radius:12px;border:1px solid rgba(241,245,249,.2);background:#0f172a;color:#f1f5f9;font-size:18px;letter-spacing:4px;text-align:center}
button{padding:12px 16px;border-radius:12px;border:1px solid rgba(241,245,249,.16);background:#22d3ee;color:#0f172a;font-weight:700;font-size:14px;cursor:pointer}
button.sec{background:#263449;color:#f1f5f9}
#msg{font-size:12px;color:#22d3ee;min-height:18px;text-align:center}
</style></head>
<body>
<div class="card">
  <h1>Private Deckora Hub</h1>
  <p>This device (<code>${escapeHtml(clientIp)}</code>) needs permission to connect. Enter the 6-digit PIN shown on the phone, or tap <strong>Request access</strong> to ask the phone owner.</p>
  <input id="pin" maxlength="6" placeholder="6-digit PIN" inputmode="numeric" />
  <button onclick="unlockPin()">Unlock with PIN</button>
  <button class="sec" onclick="reqAccess()">Request access on phone</button>
  <div id="msg"></div>
</div>
<script>
async function unlockPin(){
  const p = document.getElementById('pin').value.trim();
  const r = await fetch('/api/auth?pin=' + encodeURIComponent(p), {method:'POST'});
  if(r.ok){ location.reload(); } else { document.getElementById('msg').textContent = 'Invalid PIN or blocked.'; }
}
async function reqAccess(){
  await fetch('/api/request-access', {method:'POST'});
  document.getElementById('msg').textContent = 'Access requested — tap Approve on the phone...';
}
setInterval(async () => {
  try{
    const r = await fetch('/api/auth-status');
    if(!r.ok) return;
    const s = await r.json();
    if(s.permission === 'FULL_ACCESS' || s.permission === 'VIEW_ONLY'){ location.reload(); }
    if(s.permission === 'BLOCKED'){ document.getElementById('msg').textContent = 'Access blocked by host phone.'; }
  }catch(_){}
}, 1500);
</script>
</body></html>"""

        fun accessBlockedHtml(): String =
            """<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Access Blocked</title></head>
<body style="margin:0;background:#0f172a;color:#f87171;font-family:system-ui,sans-serif;display:flex;align-items:center;justify-content:center;height:100vh">
<div style="background:#1e293b;padding:24px 32px;border-radius:16px;text-align:center"><h2>Access Blocked</h2><p style="color:#94a3b8">The host phone blocked this device.</p></div>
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
<title>Deckora Quick PC Setup</title>
<style>
:root{--bg:radial-gradient(circle at top,#132a3e,#090f1d 65%);--text:#e2e8f0;--body-text:#cbd5e1;--heading:#f8fafc;--muted:#94a3b8;--glass:rgba(30,41,59,.70);--glass-border:rgba(148,163,184,.24);--pill-bg:rgba(15,23,42,.68);--btn-bg:rgba(15,23,42,.78);--btn-fg:#f1f5f9;--accent-bg:rgba(19,78,74,.82);--accent-fg:#ccfbf1;--code-fg:#5eead4}
@media (prefers-color-scheme:light){:root{--bg:radial-gradient(circle at top,#e0f2fe,#f1f5f9 65%);--text:#0f172a;--body-text:#334155;--heading:#0f172a;--muted:#475569;--glass:rgba(255,255,255,.74);--glass-border:rgba(15,23,42,.14);--pill-bg:rgba(241,245,249,.85);--btn-bg:rgba(255,255,255,.88);--btn-fg:#0f172a;--accent-bg:rgba(204,251,241,.92);--accent-fg:#115e59;--code-fg:#0f766e}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,Segoe UI,sans-serif;min-height:100vh;display:flex;flex-direction:column;align-items:center;padding:18px;gap:14px}
.card{width:100%;max-width:760px;background:var(--glass);backdrop-filter:blur(14px);-webkit-backdrop-filter:blur(14px);border:1px solid var(--glass-border);border-radius:18px;padding:18px 20px;box-shadow:0 12px 30px rgba(0,0,0,.22)}
.row{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px}
.brand{display:flex;align-items:center;gap:10px;font-weight:700;font-size:17px}
.dot{width:10px;height:10px;border-radius:999px;background:#22c55e;box-shadow:0 0 10px #22c55e}
.pill{font-size:12px;padding:5px 11px;border-radius:999px;background:var(--pill-bg);border:1px solid var(--glass-border);color:var(--body-text)}
h2{margin:0 0 8px 0;font-size:16px;color:var(--heading)}
ol{margin:8px 0 0 18px;padding:0;line-height:1.6;color:var(--body-text);font-size:14px}
code{background:var(--pill-bg);border:1px solid var(--glass-border);padding:2px 6px;border-radius:6px;color:var(--code-fg);font-size:13px}
.actions{display:flex;flex-wrap:wrap;gap:10px;margin-top:14px}
a.btn{appearance:none;border:1px solid var(--glass-border);background:var(--btn-bg);backdrop-filter:blur(14px);-webkit-backdrop-filter:blur(14px);color:var(--btn-fg);padding:10px 15px;border-radius:12px;font-size:13px;font-weight:600;text-decoration:none}
a.btn.primary{border-color:#22a99a;background:var(--accent-bg);color:var(--accent-fg)}
.muted{color:var(--muted);font-size:12px;margin-top:10px}
</style></head>
<body>
<div class="card">
  <div class="row">
    <div class="brand"><span class="dot"></span>Deckora Quick Setup (Zero Account)</div>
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
    <li>Download and extract the <strong>PC Companion Bundle (.zip)</strong> below (or use <code>tools\Start-TvRemote-Input.bat</code>), then double-click <code>Start-TvRemote-Input.bat</code> or run <code>python pc_input_receiver.py</code> in a terminal (add <code>--tunnel auto</code> for cross-network access).</li>
    <li>In Deckora on your phone, tap <strong>Scan PC QR</strong> (Devices / Tools / Settings) and point the camera at the QR code shown by the PC receiver.</li>
    <li>Deckora fills the IP, port, and pairing token automatically and connects immediately — no login or account required.</li>
  </ol>
  <div class="actions">
    <a class="btn primary" href="/">Open Phone Webcam Hub</a>
    <a class="btn" href="/download/pc-companion.zip" download="pc-companion.zip" style="border-color:#22a99a;background:var(--accent-bg);color:var(--accent-fg)">Download PC Companion Bundle (.zip)</a>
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
                appendLine("setlocal")
                appendLine("title Deckora Wi-Fi Speaker")
                appendLine("echo ============================================")
                appendLine("echo   Deckora 1-Click PC Speaker (Windows)")
                appendLine("echo ============================================")
                appendLine("set \"PYCMD=\"")
                appendLine("python --version >nul 2>nul && set \"PYCMD=python\"")
                appendLine("if \"%PYCMD%\"==\"\" (py -3 --version >nul 2>nul && set \"PYCMD=py -3\")")
                appendLine("if \"%PYCMD%\"==\"\" (")
                appendLine("  echo Python 3 is required. Download from https://www.python.org/downloads/ and check Add to PATH.")
                appendLine("  pause & exit /b 1")
                appendLine(")")
                appendLine("%PYCMD% -c \"import pyaudiowpatch\" >nul 2>nul")
                appendLine("if errorlevel 1 (")
                appendLine("  echo First-time setup: installing pyaudiowpatch...")
                appendLine("  %PYCMD% -m pip install --quiet pyaudiowpatch")
                appendLine(")")
                appendLine("%PYCMD% -c \"s=open(r'%~f0',encoding='utf-8').read().split('###PY_START###',1)[1]; exec(compile(s,'deckora_speaker.py','exec'))\"")
                appendLine("echo.")
                appendLine("pause")
                appendLine("exit /b %errorlevel%")
                appendLine("###PY_START###")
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
                appendLine("    print('No Deckora phone found. Tap Start Wi-Fi Speaker on your phone first.')")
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
            }.replace("\n", "\r\n")
        }

        /** Self-contained Windows .bat that pipes the phone's /video MJPEG stream into OBS Virtual Camera (pyvirtualcam). */
        fun downloadableWebcamBat(fallbackIp: String, webcamPort: Int = DEFAULT_PORT): String {
            val safeIp = fallbackIp.trim()
            return buildString {
                appendLine("@echo off")
                appendLine("setlocal")
                appendLine("title Deckora Virtual Webcam Bridge")
                appendLine("echo ============================================")
                appendLine("echo   Deckora 1-Click Virtual Webcam (Windows)")
                appendLine("echo ============================================")
                appendLine("set \"PYCMD=\"")
                appendLine("python --version >nul 2>nul && set \"PYCMD=python\"")
                appendLine("if \"%PYCMD%\"==\"\" (py -3 --version >nul 2>nul && set \"PYCMD=py -3\")")
                appendLine("if \"%PYCMD%\"==\"\" (")
                appendLine("  echo Python 3 is required. Download from https://www.python.org/downloads/ and check Add to PATH.")
                appendLine("  pause & exit /b 1")
                appendLine(")")
                appendLine("%PYCMD% -c \"import pyvirtualcam, PIL, numpy\" >nul 2>nul")
                appendLine("if errorlevel 1 (")
                appendLine("  echo First-time setup: installing pyvirtualcam, pillow, numpy...")
                appendLine("  %PYCMD% -m pip install --quiet pyvirtualcam pillow numpy")
                appendLine(")")
                appendLine("%PYCMD% -c \"s=open(r'%~f0',encoding='utf-8').read().split('###PY_START###',1)[1]; exec(compile(s,'deckora_webcam.py','exec'))\"")
                appendLine("echo.")
                appendLine("pause")
                appendLine("exit /b %errorlevel%")
                appendLine("###PY_START###")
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
                appendLine("    print('No Deckora phone found. Tap Start PC Webcam on your phone first.')")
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
            }.replace("\n", "\r\n")
        }
    }

    private val running = AtomicBoolean(false)
    private val viewers = AtomicInteger(0)
    private val frameLock = Object()
    private val frameSeq = AtomicLong(0L)

    @Volatile
    private var latestPacket: FramePacket? = null

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var clientExecutor: ExecutorService? = null

    val isRunning: Boolean get() = running.get()
    val viewerCount: Int get() = viewers.get()

    fun publishFrame(jpeg: ByteArray) {
        if (jpeg.isEmpty()) return
        synchronized(frameLock) {
            val seq = frameSeq.incrementAndGet()
            latestPacket = FramePacket(seq, jpeg)
            frameLock.notifyAll()
        }
    }

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            val server = ServerSocket(port).apply { reuseAddress = true }
            serverSocket = server
            val clientCounter = AtomicInteger(1)
            val executor = ThreadPoolExecutor(
                0,
                MAX_CONCURRENT_CLIENTS,
                30L,
                TimeUnit.SECONDS,
                SynchronousQueue(),
                ThreadFactory { r ->
                    Thread(r, "mjpeg-client-${clientCounter.getAndIncrement()}").apply {
                        isDaemon = true
                    }
                }
            )
            clientExecutor = executor
            thread(name = "mjpeg-accept", isDaemon = true) {
                try {
                    while (running.get()) {
                        val client = server.accept()
                        try {
                            executor.execute { handleClient(client) }
                        } catch (_: RejectedExecutionException) {
                            try {
                                client.getOutputStream().write(
                                    "HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                        .toByteArray(Charsets.US_ASCII)
                                )
                                client.close()
                            } catch (_: Exception) {
                            }
                        }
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
            clientExecutor?.shutdownNow()
            clientExecutor = null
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
        clientExecutor?.shutdownNow()
        clientExecutor = null
        viewers.set(0)
        onViewersChanged?.invoke(0)
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 10_000
            val clientIp = socket.inetAddress?.hostAddress.orEmpty().ifBlank { "unknown" }
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val path = requestLine.split(" ").getOrNull(1) ?: "/"
            var userAgent: String? = null
            while (true) {
                val line = reader.readLine()
                if (line.isNullOrEmpty()) break
                if (line.startsWith("User-Agent:", ignoreCase = true)) {
                    userAgent = line.substringAfter(":").trim()
                }
            }
            val out = socket.getOutputStream()
            val ac = accessController

            if (ac != null) {
                when {
                    path.startsWith("/api/auth-status") -> {
                        val perm = ac.touchClient(clientIp, userAgent)
                        sendJson(out, "{\"mode\":\"${ac.mode.name}\",\"permission\":\"${perm.name}\"}")
                        return
                    }
                    path.startsWith("/api/auth") -> {
                        val pin = parseQueryParams(path)["pin"].orEmpty()
                        val ok = ac.submitPin(clientIp, userAgent, pin)
                        if (ok) {
                            sendJson(out, "{\"ok\":true,\"permission\":\"FULL_ACCESS\"}")
                        } else {
                            sendError(out, 401, "Unauthorized", "{\"ok\":false,\"permission\":\"${ac.permissionOf(clientIp)?.name ?: "PENDING"}\"}")
                        }
                        return
                    }
                    path.startsWith("/api/request-access") -> {
                        val perm = ac.requestAccess(clientIp, userAgent)
                        sendJson(out, "{\"permission\":\"${perm.name}\"}")
                        return
                    }
                }

                val perm = ac.touchClient(clientIp, userAgent)
                if (perm == ClientPermission.BLOCKED) {
                    if (path == "/" || path.startsWith("/pair")) {
                        sendRawHtml(out, 403, "Forbidden", accessBlockedHtml())
                    } else {
                        sendError(out, 403, "Forbidden", "{\"error\":\"Blocked\"}")
                    }
                    return
                }
                if (perm == ClientPermission.PENDING) {
                    if (path == "/" || path.startsWith("/pair")) {
                        sendRawHtml(out, 200, "OK", accessGateHtml(clientIp))
                    } else {
                        sendError(out, 403, "Forbidden", "{\"error\":\"Access required\"}")
                    }
                    return
                }
            }

            when {
                path.startsWith("/video") || path.startsWith("/stream.mjpeg") -> streamVideo(socket, out, clientIp)
                path.startsWith("/audio") -> streamAudio(socket, out, clientIp)
                path.startsWith("/snapshot") || path.startsWith("/shot.jpg") -> sendSnapshot(out)
                path.startsWith("/download/webcam.bat") -> sendWebcamBat(out)
                path.startsWith("/download/speaker.bat") -> sendSpeakerBat(out)
                path.substringBefore("?") == "/download/pc-companion.zip" -> sendCompanionZip(out)
                path.startsWith("/api/status") || path.startsWith("/status.json") -> {
                    val baseJson = onStatusJson?.invoke() ?: defaultStatusJson()
                    val permName = ac?.permissionOf(clientIp)?.name ?: ClientPermission.FULL_ACCESS.name
                    val enriched = if (baseJson.endsWith("}")) {
                        baseJson.dropLast(1) + ",\"clientPermission\":\"$permName\"}"
                    } else {
                        baseJson
                    }
                    sendJson(out, enriched)
                }
                path.startsWith("/api/cmd") -> {
                    if (ac != null && !ac.canControl(clientIp, userAgent)) {
                        sendError(out, 403, "Forbidden", "{\"error\":\"View only\"}")
                        return
                    }
                    val params = parseQueryParams(path)
                    val action = params["action"].orEmpty()
                    val json = onCommandParams?.invoke(action, params)
                        ?: onCommand?.invoke(action)
                        ?: onStatusJson?.invoke()
                        ?: defaultStatusJson()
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
        "{\"viewers\":${viewers.get()},\"front\":false,\"hd720p\":true,\"torch\":false,\"speakerRunning\":false," +
            "\"cameraId\":\"\",\"cameraLabel\":\"Back\",\"lensRole\":\"MAIN\",\"cameras\":[]," +
            "\"width\":1280,\"height\":720,\"resLabel\":\"720p\",\"resolutions\":[]," +
            "\"rotation\":\"auto\",\"rotationDeg\":0,\"fps\":0}"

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

    private fun sendCompanionZip(out: OutputStream) {
        val bytes = if (onCompanionZipBytes != null) {
            onCompanionZipBytes.invoke()
        } else {
            PcCompanionBundle.buildZipFromDisk()
        }
        if (bytes == null || bytes.isEmpty()) {
            out.write(
                "HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    .toByteArray(Charsets.US_ASCII)
            )
            out.flush()
            return
        }
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/zip\r\n" +
            "Content-Disposition: attachment; filename=\"${PcCompanionBundle.DOWNLOAD_FILENAME}\"\r\n" +
            "Cache-Control: no-store\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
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
        val frame = latestPacket?.jpeg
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

    private fun sendError(out: OutputStream, code: Int, reason: String, bodyText: String) {
        val body = bodyText.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Cache-Control: no-store\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun sendRawHtml(out: OutputStream, code: Int, reason: String, html: String) {
        val body = html.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Cache-Control: no-store\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun streamAudio(socket: Socket, out: OutputStream, clientIp: String) {
        val streamer = audioStreamer
        if (streamer == null || !streamer.isRunning) {
            sendError(out, 503, "Service Unavailable", "{\"error\":\"Camera microphone audio is off\"}")
            return
        }
        socket.tcpNoDelay = true
        socket.soTimeout = 0
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: audio/wav\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        streamer.writeWavHeader(out)
        val closed = AtomicBoolean(false)
        val listener: (ByteArray, Int) -> Unit = { bytes, len ->
            if (!closed.get()) {
                if (accessController != null && !accessController.canView(clientIp)) {
                    closed.set(true)
                    try { socket.close() } catch (_: Exception) {}
                } else {
                    try {
                        out.write(bytes, 0, len)
                        out.flush()
                    } catch (_: Exception) {
                        closed.set(true)
                    }
                }
            }
        }
        streamer.addListener(listener)
        try {
            while (running.get() && streamer.isRunning && !closed.get()) {
                if (accessController != null && !accessController.canView(clientIp)) break
                Thread.sleep(250)
            }
        } catch (_: InterruptedException) {
        } finally {
            closed.set(true)
            streamer.removeListener(listener)
        }
    }

    private fun streamVideo(socket: Socket, out: OutputStream, clientIp: String) {
        socket.tcpNoDelay = true
        socket.sendBufferSize = 64 * 1024
        socket.soTimeout = 0
        val bos = BufferedOutputStream(out, 32 * 1024)
        val currentViewers = viewers.incrementAndGet()
        onViewersChanged?.invoke(currentViewers)
        try {
            bos.write(streamResponseHeader().toByteArray(Charsets.US_ASCII))
            bos.flush()
            var lastSent = -1L
            while (running.get()) {
                if (accessController != null && !accessController.canView(clientIp)) break
                val packet: FramePacket?
                synchronized(frameLock) {
                    while (running.get() && (latestPacket == null || latestPacket!!.seq == lastSent)) {
                        frameLock.wait(1000)
                    }
                    packet = latestPacket
                }
                if (!running.get()) break
                if (accessController != null && !accessController.canView(clientIp)) break
                if (packet != null && packet.seq != lastSent) {
                    lastSent = packet.seq
                    bos.write(frameHeader(packet.jpeg.size).toByteArray(Charsets.US_ASCII))
                    bos.write(packet.jpeg)
                    bos.write(CRLF_BYTES)
                    bos.flush()
                }
            }
        } finally {
            val remaining = (viewers.decrementAndGet()).coerceAtLeast(0)
            onViewersChanged?.invoke(remaining)
        }
    }
}
