#!/usr/bin/env python3
"""
TvRemote Wi-Fi Speaker Sender (Windows WASAPI Loopback -> Phone UDP PCM).

Captures your PC's desktop audio and streams 48 kHz 16-bit stereo PCM over UDP
to TvRemote's Wi-Fi Speaker receiver (default port 50005).

One-time setup (Windows):
    pip install pyaudiowpatch

Usage:
    python tools/pc_audio_sender.py <phone-ip> [port]
    python tools/pc_audio_sender.py 192.168.1.42 50005
"""

import socket
import sys

try:
    import pyaudiowpatch as pyaudio
except ImportError:
    print("Missing dependency: install with `pip install pyaudiowpatch`")
    sys.exit(1)

SAMPLE_RATE = 48000
CHANNELS = 2
CHUNK_FRAMES = 360  # 360 frames * 4 bytes = 1440 bytes (fits cleanly in one LAN MTU)


def main():
    if len(sys.argv) < 2:
        print("Usage: python tools/pc_audio_sender.py <phone-ip> [port]")
        sys.exit(1)

    target_ip = sys.argv[1]
    target_port = int(sys.argv[2]) if len(sys.argv) >= 3 else 50005

    p = pyaudio.PyAudio()
    try:
        wasapi_info = p.get_host_api_info_by_type(pyaudio.paWASAPI)
        default_speakers = p.get_device_info_by_index(wasapi_info["defaultOutputDevice"])
        if not default_speakers.get("isLoopbackDevice", False):
            for loopback in p.get_loopback_device_info_generator():
                if default_speakers["name"] in loopback["name"]:
                    default_speakers = loopback
                    break

        print(f"Capturing: {default_speakers['name']}")
        print(f"Streaming 48kHz stereo PCM -> {target_ip}:{target_port} (Ctrl+C to stop)")

        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        stream = p.open(
            format=pyaudio.paInt16,
            channels=CHANNELS,
            rate=SAMPLE_RATE,
            frames_per_buffer=CHUNK_FRAMES,
            input=True,
            input_device_index=default_speakers["index"],
        )

        try:
            while True:
                data = stream.read(CHUNK_FRAMES, exception_on_overflow=False)
                sock.sendto(data, (target_ip, target_port))
        except KeyboardInterrupt:
            print("\nStopped.")
        finally:
            stream.stop_stream()
            stream.close()
            sock.close()
    finally:
        p.terminate()


if __name__ == "__main__":
    main()
