# TvRemote PC & Android Companion Tools

TvRemote includes zero-config companion scripts for:
1. **Wi-Fi & Wi-Fi Direct Keyboard / Mouse Input** (Phone → Windows, macOS, Linux, or another Android phone)
2. **Wi-Fi PC Webcam & Wi-Fi PC Speaker** (Phone ↔ PC over LAN)

---

## 1. Wi-Fi & Wi-Fi Direct Keyboard / Mouse Receiver (`pc_input_receiver.py`)

Use your phone's Touchpad, Keyboard, and Joystick modes over **Wi-Fi** or **Wi-Fi Direct**—even when Bluetooth is unavailable.

### Windows (Zero Extra Dependencies)
`pc_input_receiver.py` uses Windows' built-in `SendInput` API directly—no `pip install` needed.
1. Double-click:
   ```
   tools\Start-TvRemote-Input.bat
   ```
   Or run from PowerShell / Command Prompt:
   ```powershell
   python tools/pc_input_receiver.py
   ```
   Optional PIN lock:
   ```powershell
   python tools/pc_input_receiver.py --pin 1234
   ```
2. If Windows Defender Firewall prompts, allow access on **Private networks** (TCP `50007` and UDP `50006`).
3. On your phone, open **TvRemote → Settings** (or the **Devices** radar scanner), choose **Wi-Fi Input**, tap scan or enter your PC IP, and tap **Connect**.

### macOS
1. Install Python 3 and `pynput`:
   ```bash
   pip3 install pynput
   python3 tools/pc_input_receiver.py
   ```
2. **Grant Accessibility Permission (Required by macOS):**
   - Open **System Settings → Privacy & Security → Accessibility**.
   - Enable the toggle for **Terminal** (or **iTerm** / the Python binary you run the script from).
   - Without Accessibility permission, macOS will accept the connection but ignore simulated mouse/keyboard events.

### Linux (X11 / Wayland)
1. Install Python 3 and `pynput`:
   ```bash
   pip3 install pynput
   python3 tools/pc_input_receiver.py
   ```
2. **Display Server Notes:**
   - **X11 (Ubuntu Xorg, Mint, etc.):** Works out of the box with `pynput`.
   - **Wayland (Ubuntu 22.04+ / Fedora default):** Wayland restricts synthetic input from unprivileged XWayland/uinput clients. Either switch your login session to **Xorg** (recommended for full mouse/keyboard control), or run inside an XWayland-compatible environment / grant `uinput` permissions if using a uinput bridge.

### Android-to-Android Target (No PC Script Needed)
To control a second Android phone or Android TV box running TvRemote:
1. On the **target Android device**:
   - Open **Android Settings → Accessibility → TV Remote input receiver** and turn it **On**.
   - In **TvRemote → Tools** (or Settings), turn on **Android Input Receiver** (and optionally set a 4-digit PIN).
2. On the **controller phone**:
   - Switch **Connection mode** to **Wi-Fi Input** (using **Local Wi-Fi** or **Wi-Fi Direct**), select the target device (or enter `192.168.49.1` over Wi-Fi Direct), and tap **Connect**.

---

## 2. Wi-Fi PC Webcam & Wi-Fi PC Speaker

### Easiest Way (Windows 1-Click Launcher)
1. On your phone, open **TvRemote → Tools** tab and tap **Start webcam** and/or **Start Wi-Fi speaker**.
2. On your Windows PC (same Wi-Fi), double-click:
   ```
   tools\Start-TvRemote-PC.bat
   ```
3. On first run it installs `pyaudiowpatch` once automatically, then auto-discovers your phone on Wi-Fi, opens the interactive **Webcam Control Hub** in your browser (if webcam is on), and starts streaming PC audio to your phone (if speaker is on).

### Manual / Advanced Options

#### Wi-Fi PC Webcam (Browser / OBS Virtual Camera)
- Scan the **QR code** shown in the **Tools** tab, or open `http://<phone-ip>:8080` in any browser.
- The **Web Control Hub** lets you flip Front/Back camera, toggle Torch, switch 720p/480p, go Fullscreen, or save a snapshot directly from your PC.
- **Use as a real PC webcam (Zoom, Meet, Teams, Discord):**
  1. Open **OBS Studio** → **Sources** → **+** → **Media Source** (or **Browser Source**).
  2. Set URL to `http://<phone-ip>:8080/video`.
  3. Click **Start Virtual Camera** in OBS, then pick **OBS Virtual Camera** in Zoom/Meet/Discord.

#### Wi-Fi Speaker (Python or FFmpeg)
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
