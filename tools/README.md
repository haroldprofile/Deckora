# TvRemote PC & Android Companion Tools

TvRemote includes zero-account companion scripts (zero third-party `pip` packages required on Windows) for:
1. **Quick QR Pairing & Multiplexed TCP + WebSocket Input Receiver** (`pc_input_receiver.py`, `pc_qr.py`)
2. **Adaptive PC Media Remote, Cover Art, System Volume & Presentation Clicker** (`pc_media_helper.py`, `pc_spotlight.py`)
3. **Zero-Account Cross-Network Rendezvous Relay** (`pc_relay_server.py`)
4. **Wi-Fi PC Webcam & Wi-Fi PC Speaker** (`pc_webcam_bridge.py`, `pc_audio_sender.py`)

---

## 1. Quick QR Setup & PC Companion Receiver (`pc_input_receiver.py`)

### Windows (Zero Extra Dependencies)
`pc_input_receiver.py` uses Python 3.13 stdlib + Windows built-in `SendInput`, WinRT SMTC, Core Audio, PowerPoint COM, and `ctypes`+`tkinter`—no `pip install` needed.
1. Double-click:
   ```
   tools\Start-TvRemote-Input.bat
   ```
   The launcher lets you pick:
   - `[1]` **LAN + Terminal QR** (auto-starts in 8s)
   - `[2]` **LAN + GUI QR Popup Window** (`--qr-gui`)
   - `[3]` **Cross-Network Auto-Tunnel + GUI QR** (`--tunnel auto --qr-gui`)
   - `[4]` **Rotate Pairing Token + GUI QR** (`--rotate-token --qr-gui`)

   Or run from PowerShell / Command Prompt:
   ```powershell
   python tools/pc_input_receiver.py
   python tools/pc_input_receiver.py --qr-gui
   python tools/pc_input_receiver.py --pin MySecretToken
   python tools/pc_input_receiver.py --rotate-token
   ```
2. A per-install pairing token is stored locally in `~/.tvremote/receiver_config.json` (never printed or logged to disk).
3. On your phone, open **TvRemote → Tools** (or **Devices**), tap **Scan PC QR**, and scan the terminal or popup QR code—pairing completes in under 1 minute with no accounts.
4. If Windows Defender Firewall prompts, allow access on **Private networks** (TCP `50007` and UDP `50006`).

### Included PC Companion Capabilities
- **Adaptive Media & HTPC Remote**: Detects active YouTube, Netflix, Spotify, VLC, or generic media via WinRT SMTC + Win32 window titles, streams Now Playing metadata + compressed cover art (`<= 160x160` JPEG), and controls system master volume (`0–100%` + mute) via Windows Core Audio.
- **Presentation Clicker & Click-Through Spotlight**: Controls PowerPoint slideshow via COM (with live slide index, title, and speaker notes) or browser decks via keystrokes, plus a DPI-aware click-through Spotlight / Laser Pointer overlay (`pc_spotlight.py`).
- **Allowlist-Only App Launcher**: Exposes built-in Windows apps, Start Menu `.lnk` shortcuts, and optional entries configured in `~/.tvremote/apps.json` (`[{"id":"my_app","name":"My App","category":"Custom","path":"C:\\Path\\To\\App.exe"}]`). Raw shell commands are never executed.
- **Power Controls**: Lock, Sleep, Restart, Shutdown (confirmation-gated), and Abort Shutdown.

---

## 2. Zero-Account Cross-Network Setup (Control from Any Network)

Port `50007` automatically multiplexes **raw NDJSON TCP** and **RFC 6455 WebSocket** (`GET ` prefix) on the same port. Whenever `--tunnel` or `--relay` is active, a non-empty pairing token and `HMAC-SHA256` challenge-response authentication are enforced automatically.

### Option A: Cloudflare Quick Tunnel (Free, Zero Account)
1. Install `cloudflared` on your PC.
2. Start the receiver with `--tunnel auto` or `--tunnel cloudflared`:
   ```powershell
   python tools/pc_input_receiver.py --tunnel cloudflared --qr-gui
   ```
3. `pc_input_receiver.py` generates a temporary `wss://<random>.trycloudflare.com` endpoint and embeds both your LAN IP (`h=`) and tunnel URL (`r=`) in the QR code. The phone tries LAN first (1.5s) and seamlessly falls back to the tunnel when away from home.

### Option B: Self-Hosted Zero-Account Relay (`pc_relay_server.py`)
Run on any VPS or public host (zero accounts, zero database, 20s ping/pong keepalive):
```powershell
python tools/pc_relay_server.py --port 8765
```
Then connect your PC companion to the relay (behind TLS/Caddy/Nginx `wss://` or local `ws://`):
```powershell
python tools/pc_input_receiver.py --relay wss://relay.yourdomain.example/ws --qr-gui
```

### Option C: UPnP Router Port Mapping
If your router supports UPnP IGD:
```powershell
python tools/pc_input_receiver.py --tunnel upnp --qr-gui
```

### Option D: Direct Mesh / VPN (Tailscale / ZeroTier / WireGuard)
Run `python tools/pc_input_receiver.py` normally and connect your phone directly to your PC's mesh IP (e.g. `100.x.y.z:50007` or `ws://100.x.y.z:50007`).

---

## 3. macOS & Linux Receiver Setup
Install Python 3 and `pynput`:
```bash
pip3 install pynput
python3 tools/pc_input_receiver.py
```
- **macOS**: Grant Accessibility permission to **Terminal** / **iTerm** in **System Settings → Privacy & Security → Accessibility**.
- **Linux**: X11 works out of the box; on Wayland, use an Xorg session for full synthetic input support.

### Android-to-Android Target (No PC Script Needed)
1. On the target Android device, enable **Android Settings → Accessibility → TV Remote input receiver** and turn on **Android Input Receiver** in **TvRemote → Tools**.
2. On the controller phone, switch **Connection mode** to **Wi-Fi Input** and connect.

---

## 4. Wi-Fi PC Webcam & Wi-Fi PC Speaker

### Easiest Way (Windows 1-Click Launcher)
1. On your phone, open **TvRemote → Tools** tab and tap **Start webcam** and/or **Start Wi-Fi speaker**.
2. On your Windows PC (same Wi-Fi), double-click `tools\Start-TvRemote-PC.bat`.

### Manual / Advanced Options
- **Webcam Hub**: Open `http://<phone-ip>:8080` (or `http://<phone-ip>:8080/video` in OBS Media Source -> OBS Virtual Camera).
- **Wi-Fi Speaker**:
  ```powershell
  python tools/pc_audio_sender.py
  python tools/pc_audio_sender.py 192.168.1.42 50005
  ```
