# TvRemote PC Companion Tools

## 1. Wi-Fi PC Webcam (Works in background / while phone is locked)

1. Open TvRemote on your phone and go to the **Tools** tab.
2. Choose **Front** or **Back** camera and **480p** or **720p**, then tap **Start Webcam**.
3. Once started, you can switch apps or lock your phone screen — Android's foreground service keeps the stream alive (the persistent notification and system camera indicator stay visible as required by Android).
4. On your PC:
   - **Any browser:** open `http://<phone-ip>:8080`
   - **OBS Studio (Virtual Camera for Zoom, Teams, Meet, Discord):**
     1. Add a **Media Source** (uncheck *Local File*, set Input to `http://<phone-ip>:8080/video`) or **Browser Source** (`http://<phone-ip>:8080`).
     2. Click **Start Virtual Camera** in OBS.
     3. Pick **OBS Virtual Camera** in Zoom / Teams / Google Meet / Discord.

## 2. Wi-Fi Speaker (Stream PC audio to your phone over Wi-Fi)

Standard unrooted Android phones block apps from acting as a native Bluetooth A2DP speaker, so TvRemote uses low-latency UDP PCM audio over Wi-Fi instead.

1. Open TvRemote → **Tools** tab → tap **Start Wi-Fi Speaker** (listens on UDP port `50005`).
2. On your Windows PC, run either:

### Option A — Python WASAPI Loopback (recommended)
```powershell
pip install pyaudiowpatch
python tools/pc_audio_sender.py <phone-ip> 50005
```

### Option B — FFmpeg (if Stereo Mix is enabled)
```powershell
ffmpeg -f dshow -i audio="Stereo Mix" -f s16le -ar 48000 -ac 2 udp://<phone-ip>:50005?pkt_size=1440
```
