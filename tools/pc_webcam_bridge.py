#!/usr/bin/env python3
"""
TvRemote Virtual Webcam Bridge (Windows / macOS / Linux):
Auto-discovers your TvRemote phone on Wi-Fi, reads its /video MJPEG stream, and feeds it
straight into a real OS Virtual Webcam device (OBS Virtual Camera / Unity Capture / v4l2loopback)
so Windows Camera, Zoom, Google Meet, Teams, and Discord detect your phone as a webcam.

One-time setup:
    1. Install OBS Studio once (for its free, Microsoft-signed Virtual Camera driver — no need to keep OBS open).
    2. pip install pyvirtualcam pillow numpy

Usage:
    python tools/pc_webcam_bridge.py                # Auto-discover phone on Wi-Fi
    python tools/pc_webcam_bridge.py 192.168.1.42   # Optional manual IP override
"""

import io
import json
import socket
import sys
import urllib.request

DISCOVERY_PORT = 50006
PROBE_PAYLOAD = b"TVREMOTE_DISCOVER"
DEFAULT_WEBCAM_PORT = 8080


def discover_phone(retries: int = 3, timeout_s: float = 1.2):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
    sock.settimeout(timeout_s)
    try:
        for attempt in range(1, retries + 1):
            print(f"Searching Wi-Fi for TvRemote phone ({attempt}/{retries})...")
            try:
                sock.sendto(PROBE_PAYLOAD, ("255.255.255.255", DISCOVERY_PORT))
                data, addr = sock.recvfrom(1024)
                info = json.loads(data.decode("utf-8", errors="ignore"))
                if info.get("app") == "TvRemote":
                    return addr[0], int(info.get("webcam", DEFAULT_WEBCAM_PORT))
            except Exception:
                continue
    finally:
        sock.close()
    return None


def main():
    try:
        import numpy as np
        from PIL import Image
        import pyvirtualcam
    except ImportError:
        print("Missing dependencies. Install once with:")
        print("  pip install pyvirtualcam pillow numpy")
        sys.exit(1)

    if len(sys.argv) >= 2:
        phone_ip = sys.argv[1]
        port = int(sys.argv[2]) if len(sys.argv) >= 3 else DEFAULT_WEBCAM_PORT
    else:
        found = discover_phone()
        if found is None:
            print("No TvRemote phone found on Wi-Fi. Tap 'Start PC Webcam' on your phone first.")
            sys.exit(1)
        phone_ip, port = found

    url = f"http://{phone_ip}:{port}/video"
    print(f"Connecting to {url}...")
    resp = urllib.request.urlopen(url, timeout=8)
    buf = bytearray()
    cam = None
    try:
        while True:
            chunk = resp.read(16384)
            if not chunk:
                break
            buf.extend(chunk)
            start = buf.find(b"\xff\xd8")
            end = buf.find(b"\xff\xd9", start + 2) if start != -1 else -1
            if start != -1 and end != -1:
                jpg = bytes(buf[start : end + 2])
                del buf[: end + 2]
                img = Image.open(io.BytesIO(jpg)).convert("RGB")
                w, h = img.size
                if cam is None or cam.width != w or cam.height != h:
                    if cam is not None:
                        cam.close()
                    cam = pyvirtualcam.Camera(width=w, height=h, fps=30)
                    print(f"Virtual Webcam LIVE as: {cam.device} ({w}x{h}) — select it in Camera / Zoom / Meet / Teams!")
                cam.send(np.asarray(img))
                cam.sleep_until_next_frame()
    except KeyboardInterrupt:
        print("\nStopped.")
    except Exception as e:
        print("Virtual camera error:", e)
        print("Tip: Install OBS Studio once (https://obsproject.com) so Windows has the signed OBS Virtual Camera driver.")
    finally:
        if cam is not None:
            cam.close()


if __name__ == "__main__":
    main()
