#!/usr/bin/env python3
"""
TvRemote PC Companion (Zero-Config Auto-Discovery):
- Auto-discovers your phone running TvRemote on the same Wi-Fi (no IP needed).
- Optionally opens the interactive Webcam Control Hub in your browser.
- Streams Windows system audio (WASAPI loopback) to TvRemote Wi-Fi Speaker.

One-time setup (Windows):
    pip install pyaudiowpatch

Usage:
    python tools/pc_audio_sender.py                 # Auto-discover phone on Wi-Fi
    python tools/pc_audio_sender.py --open-webcam   # Auto-discover + open Webcam Hub + stream audio
    python tools/pc_audio_sender.py 192.168.1.42    # Optional manual IP override
"""

import json
import socket
import sys
import time
import webbrowser

DISCOVERY_PORT = 50006
PROBE_PAYLOAD = b"TVREMOTE_DISCOVER"
DEFAULT_AUDIO_PORT = 50005
DEFAULT_WEBCAM_PORT = 8080
SAMPLE_RATE = 48000
CHANNELS = 2
CHUNK_FRAMES = 360  # 7.5 ms per packet -> 1440 bytes (fits cleanly in one Ethernet/Wi-Fi MTU)


def discover_phone(retries: int = 3, timeout_s: float = 1.2):
    """Broadcasts a tiny UDP discovery probe and returns (ip, info_dict) or None."""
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
                    return addr[0], info
            except socket.timeout:
                continue
            except Exception:
                continue
    finally:
        sock.close()
    return None


def stream_audio(phone_ip: str, port: int):
    try:
        import pyaudiowpatch as pyaudio
    except ImportError:
        print("Missing dependency: pyaudiowpatch")
        print("Install once with:  pip install pyaudiowpatch")
        sys.exit(1)

    p = pyaudio.PyAudio()
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)

    try:
        wasapi_info = p.get_host_api_info_by_type(pyaudio.paWASAPI)
        default_speakers = p.get_device_info_by_index(wasapi_info["defaultOutputDevice"])

        if not default_speakers.get("isLoopbackDevice", False):
            loopback = None
            for dev in p.get_loopback_device_info_generator():
                if default_speakers["name"] in dev["name"]:
                    loopback = dev
                    break
            if loopback is None:
                print("Could not find a WASAPI loopback device for:", default_speakers["name"])
                sys.exit(1)
            default_speakers = loopback

        rate = int(default_speakers["defaultSampleRate"])
        channels = min(int(default_speakers["maxInputChannels"]), CHANNELS)
        if rate != SAMPLE_RATE:
            print(f"Note: Windows output is {rate} Hz (TvRemote expects {SAMPLE_RATE} Hz).")
            print("If pitch sounds off, set Windows default playback format to 48000 Hz in Sound Settings.")

        print(f"Streaming PC audio from '{default_speakers['name']}' -> {phone_ip}:{port}")
        print("Press Ctrl+C to stop.")

        stream = p.open(
            format=pyaudio.paInt16,
            channels=channels,
            rate=rate,
            input=True,
            frames_per_buffer=CHUNK_FRAMES,
            input_device_index=default_speakers["index"],
        )

        while True:
            data = stream.read(CHUNK_FRAMES, exception_on_overflow=False)
            sock.sendto(data, (phone_ip, port))
    except KeyboardInterrupt:
        print("\nStopped.")
    finally:
        sock.close()
        p.terminate()


def main():
    args = [a for a in sys.argv[1:] if a != "--open-webcam"]
    open_webcam = "--open-webcam" in sys.argv[1:]

    phone_ip = None
    audio_port = DEFAULT_AUDIO_PORT
    webcam_port = DEFAULT_WEBCAM_PORT
    info = {}

    if args:
        phone_ip = args[0]
        if len(args) > 1:
            audio_port = int(args[1])
    else:
        found = discover_phone()
        if found is None:
            print("\nNo TvRemote phone found on Wi-Fi.")
            print("Make sure:")
            print("  1. Phone and PC are on the same Wi-Fi network.")
            print("  2. In TvRemote -> Tools tab, tap 'Start webcam' or 'Start Wi-Fi speaker' first.")
            sys.exit(1)
        phone_ip, info = found
        audio_port = int(info.get("audio", DEFAULT_AUDIO_PORT))
        webcam_port = int(info.get("webcam", DEFAULT_WEBCAM_PORT))
        print(f"Found {info.get('name', 'Phone')} at {phone_ip}!")

    if open_webcam or info.get("webcamRunning"):
        url = f"http://{phone_ip}:{webcam_port}"
        print(f"Opening Webcam Control Hub: {url}")
        webbrowser.open(url)
        if info and not info.get("speakerRunning"):
            print("Wi-Fi Speaker is currently off on the phone. Webcam Hub is open in your browser.")
            time.sleep(2)
            return

    stream_audio(phone_ip, audio_port)


if __name__ == "__main__":
    main()
