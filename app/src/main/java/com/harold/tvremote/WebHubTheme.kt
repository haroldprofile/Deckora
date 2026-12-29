package com.harold.tvremote

/**
 * Shared Material 3 Expressive CSS, Light/Dark theme switcher, and unified top navigation bar
 * for all Deckora Web Hub pages (`/`, `/clipboard`, `/files`, `/pair`, and PIN/Access gates).
 * Matches Deckora v3.4.0 Pixel Teal & Indigo Expressive tokens with zero glassmorphism.
 */
internal object WebHubTheme {

    const val GITHUB_RELEASES_URL = "https://github.com/haroldprofile/Deckora/releases/latest"

    fun head(title: String, extraCss: String = ""): String = """<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>$title</title>
<script>
(function(){
  try {
    var saved = localStorage.getItem('deckora_theme');
    var dark = saved ? (saved === 'dark') : !window.matchMedia('(prefers-color-scheme: light)').matches;
    document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
  } catch(_) {}
})();
function toggleDeckoraTheme(){
  var cur = document.documentElement.getAttribute('data-theme') === 'light' ? 'dark' : 'light';
  document.documentElement.setAttribute('data-theme', cur);
  try { localStorage.setItem('deckora_theme', cur); } catch(_) {}
  var btn = document.getElementById('themeToggleBtn');
  if(btn) btn.textContent = cur === 'dark' ? '☀ Light' : '☾ Dark';
}
</script>
<style>
:root,[data-theme="dark"]{
  --bg:#0B111E;--surface:#151E2E;--elevated:#1E293B;--key:#243247;
  --primary:#14B8A6;--on-primary:#042F2E;--primary-container:#115E59;--on-primary-container:#CCFBF1;
  --secondary:#818CF8;--on-secondary:#0B111E;
  --danger:#FB7185;--on-danger:#0B111E;--good:#34D399;--warn:#FBBF24;
  --text:#F1F5F9;--muted:#94A3B8;--border:#2D3B50;--outline:#475569;
  --stage:#050912;
}
[data-theme="light"]{
  --bg:#F6F8FB;--surface:#FFFFFF;--elevated:#EDF2F7;--key:#E2E9F2;
  --primary:#0F766E;--on-primary:#FFFFFF;--primary-container:#CCFBF1;--on-primary-container:#042F2E;
  --secondary:#4F46E5;--on-secondary:#FFFFFF;
  --danger:#BE123C;--on-danger:#FFFFFF;--good:#047857;--warn:#92400E;
  --text:#0F172A;--muted:#475569;--border:#CBD5E1;--outline:#94A3B8;
  --stage:#0F172A;
}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;min-height:100vh;display:flex;flex-direction:column;align-items:center;padding:16px;gap:14px}
.shell{width:100%;max-width:980px;display:flex;flex-direction:column;gap:14px}
.topbar{width:100%;display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px;background:var(--surface);border:1px solid var(--border);border-radius:24px;padding:12px 16px}
.brand{display:flex;align-items:center;gap:10px;font-weight:800;font-size:16px;letter-spacing:-0.01em}
.dot{width:10px;height:10px;border-radius:999px;background:var(--good)}
.nav{display:flex;flex-wrap:wrap;gap:6px;align-items:center}
.nav a,.nav button{appearance:none;border:1px solid var(--border);background:var(--elevated);color:var(--text);padding:8px 14px;border-radius:999px;font-size:13px;font-weight:600;cursor:pointer;text-decoration:none;transition:transform .12s,background .15s,border-color .15s}
.nav a:hover,.nav button:hover{border-color:var(--primary)}
.nav a.active{background:var(--primary-container);color:var(--on-primary-container);border-color:var(--primary)}
.card{width:100%;background:var(--surface);border:1px solid var(--border);border-radius:24px;padding:18px;display:flex;flex-direction:column;gap:12px}
.card.elevated{background:var(--elevated)}
.grid-2{display:grid;grid-template-columns:repeat(auto-fit,minmax(280px,1fr));gap:14px}
.row{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.pill{font-size:12px;font-weight:600;padding:5px 11px;border-radius:999px;background:var(--elevated);border:1px solid var(--border);color:var(--muted)}
.pill.live{background:var(--primary-container);color:var(--on-primary-container);border-color:var(--primary)}
h1,h2,h3{margin:0;letter-spacing:-0.01em}
h1{font-size:20px;font-weight:800}
h2{font-size:16px;font-weight:700}
p{margin:0;font-size:13px;color:var(--muted);line-height:1.5}
button,a.btn{appearance:none;border:1px solid var(--border);background:var(--key);color:var(--text);padding:10px 16px;border-radius:16px;font-size:13px;font-weight:600;cursor:pointer;text-decoration:none;display:inline-flex;align-items:center;justify-content:center;gap:6px;min-height:44px;transition:transform .12s,border-color .15s,background .15s}
button.sm,a.btn.sm{padding:7px 12px;font-size:12px;border-radius:12px;min-height:36px}
button:hover,a.btn:hover{border-color:var(--primary)}
button:active,a.btn:active{transform:scale(0.96)}
button.primary,a.btn.primary{background:var(--primary);color:var(--on-primary);border-color:var(--primary)}
button.secondary,a.btn.secondary{background:var(--secondary);color:var(--on-secondary);border-color:var(--secondary)}
button.on{background:var(--primary-container);border-color:var(--primary);color:var(--on-primary-container)}
code{background:var(--elevated);border:1px solid var(--border);padding:2px 6px;border-radius:8px;color:var(--primary);font-size:12px}
textarea,input[type="text"],input[type="password"],input[inputmode="numeric"]{width:100%;border-radius:16px;border:1px solid var(--border);background:var(--elevated);color:var(--text);padding:12px 14px;font:inherit}
.dropzone{border:2px dashed var(--primary);border-radius:20px;padding:20px;text-align:center;background:var(--elevated);font-size:13px;transition:background .15s,border-color .15s}
.dropzone.dragover{background:var(--primary-container);color:var(--on-primary-container)}
.wavy-wrap{width:100%;height:12px;border-radius:999px;background:var(--key);overflow:hidden;position:relative;display:none}
.wavy-wrap.active{display:block}
.wavy-fill{height:100%;width:0%;border-radius:999px;background:repeating-linear-gradient(135deg,var(--primary) 0 12px,var(--secondary) 12px 24px);background-size:34px 100%;animation:deckoraWave 0.9s linear infinite;transition:width .18s ease}
@keyframes deckoraWave{from{background-position:0 0}to{background-position:34px 0}}
$extraCss
</style></head>"""

    fun topBar(activeRoute: String, rightPillsHtml: String = ""): String {
        fun cls(route: String) = if (activeRoute == route) "active" else ""
        return """<div class="topbar">
  <div class="brand"><span class="dot"></span>Deckora Hub</div>
  <div class="nav">
    <a class="${cls("/")}" href="/">Hub</a>
    <a class="${cls("/clipboard")}" href="/clipboard">Clipboard</a>
    <a class="${cls("/files")}" href="/files">Files</a>
    <a class="${cls("/pair")}" href="/pair">Pair PC</a>
    <button type="button" id="themeToggleBtn" onclick="toggleDeckoraTheme()">☀ Theme</button>
  </div>
  ${if (rightPillsHtml.isNotEmpty()) "<div class=\"row\">$rightPillsHtml</div>" else ""}
</div>"""
    }
}
