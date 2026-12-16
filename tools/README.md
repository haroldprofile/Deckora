# TvRemote PC Tools (Zero-Config Auto-Discovery)

Use your Android phone as a **Wi-Fi PC Webcam** (works even when the phone is locked or in the background) and as a **Wi-Fi PC Speaker** (PC → Phone audio over LAN) — **without ever typing an IP address**.

---

## Easiest Way (Windows 1-Click Launcher)

1. On your phone, open **TvRemote → Tools** tab and tap **Start webcam** and/or **Start Wi-Fi speaker**.
2. On your Windows PC (same Wi-Fi), double-click:
   ```
   tools\Start-TvRemote-PC.bat
   ```
3. That's it! On first run it installs `pyaudiowpatch` once automatically, then auto-discovers your phone on Wi-Fi, opens the interactive **Webcam Control Hub** in your browser (if webcam is on), and starts streaming PC audio to your phone (if speaker is on).

---

## Manual / Advanced Options

### 1. Wi-Fi PC Webcam (Browser / OBS Virtual Camera)
- Scan the **QR code** shown in the **Tools** tab, or open `http://<phone-ip>:8080` in any browser.
- The **Web Control Hub** lets you flip Front/Back camera, toggle Torch, switch 720p/480p, go Fullscreen, or save a snapshot directly from your PC.
- **Use as a real PC webcam (Zoom, Meet, Teams, Discord):**
  1. Open **OBS Studio** → **Sources** → **+** → **Media Source** (or **Browser Source**).
  2. Set URL to `http://<phone-ip>:8080/video`.
  3. Click **Start Virtual Camera** in OBS, then pick **OBS Virtual Camera** in Zoom/Meet/Discord.

### 2. Wi-Fi Speaker (Python or FFmpeg)
- **Auto-discover from terminal:**
  ```powershell
  python tools/pc_audio_sender.py
  ```
- **Manual IP override:**
  ```powershell
  python tools/pc_audio_sender.py 192.168.1.42 50005
  ```
- **FFmpeg one-liner (if Stereo Mix is enabled in Windows Sound settings):**
  ```powershell
  ffmpeg -f dshow -i audio="Stereo Mix" -f s16le -ar 48000 -ac 2 udp://192.168.1.42:50005?pkt_size=1440
  ```
