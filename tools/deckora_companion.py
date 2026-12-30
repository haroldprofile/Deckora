#!/usr/bin/env python3
"""
Deckora Windows Pairing & Tools Companion (GUI)
Categorized Pixel Teal & Indigo Expressive desktop suite:
- Pairing & QR: Instant scannable Pairing QR, LAN IP selector, Receiver control, and Phone Auto-Discovery
- Webcam & Audio Bridge: Built-in 1-click Virtual Webcam (MJPEG -> OBS Virtual Camera) & PC Speaker (WASAPI loopback -> Phone)
- Clipboard & Files: Live Bidirectional Auto-Clipboard Sync (Text + Screenshots/Images), Web Hub launchers, Received Files folder
- Remote & Media: Connected phone status, active media player readout, and quick media test triggers
- Settings: Light/Dark theme, Windows Startup, System Tray minimization, and bundled module diagnostics
"""

from __future__ import annotations

import io
import json
import os
import socket
import sys
import threading
import time
import urllib.request
import webbrowser
from dataclasses import dataclass, asdict
from pathlib import Path
from typing import Callable

# Ensure sibling modules in tools/ or PyInstaller _MEIPASS are importable
_BASE_DIR = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
if str(_BASE_DIR) not in sys.path:
    sys.path.insert(0, str(_BASE_DIR))

import pc_qr
import pc_input_receiver

APP_NAME = "DeckoraCompanion"
DEFAULT_HUB_PORT = 8080
DEFAULT_AUDIO_PORT = 50005

COMPANION_CATEGORIES = (
    ("pairing", "Pairing & QR"),
    ("bridges", "Webcam & Audio"),
    ("clipboard", "Clipboard & Files"),
    ("media", "Remote & Media"),
    ("settings", "Settings"),
)

THEMES = {
    "dark": {
        "bg": "#0B111E",
        "sidebar": "#101827",
        "surface": "#151E2E",
        "elevated": "#1E293B",
        "key": "#243247",
        "primary": "#14B8A6",
        "on_primary": "#042F2E",
        "secondary": "#818CF8",
        "on_secondary": "#0B111E",
        "danger": "#FB7185",
        "good": "#34D399",
        "text": "#F1F5F9",
        "muted": "#94A3B8",
        "border": "#2D3B50",
    },
    "light": {
        "bg": "#F6F8FB",
        "sidebar": "#EEF3F9",
        "surface": "#FFFFFF",
        "elevated": "#EDF2F7",
        "key": "#E2E9F2",
        "primary": "#0F766E",
        "on_primary": "#FFFFFF",
        "secondary": "#4F46E5",
        "on_secondary": "#FFFFFF",
        "danger": "#BE123C",
        "good": "#047857",
        "text": "#0F172A",
        "muted": "#475569",
        "border": "#CBD5E1",
    },
}


@dataclass
class CompanionConfig:
    theme: str = "dark"
    port: int = pc_input_receiver.DEFAULT_INPUT_PORT
    preferred_ip: str = ""
    run_at_startup: bool = False
    minimize_to_tray: bool = True
    auto_clipboard_sync: bool = True

    @staticmethod
    def default_path() -> Path:
        appdata = os.environ.get("APPDATA")
        base = Path(appdata) / "Deckora" if appdata else Path.home() / ".deckora"
        return base / "companion.json"

    @classmethod
    def load(cls, path: Path | None = None) -> "CompanionConfig":
        target = path or cls.default_path()
        try:
            if target.is_file():
                raw = json.loads(target.read_text(encoding="utf-8"))
                return cls(
                    theme="light" if raw.get("theme") == "light" else "dark",
                    port=int(raw.get("port", pc_input_receiver.DEFAULT_INPUT_PORT)),
                    preferred_ip=str(raw.get("preferred_ip", "")).strip(),
                    run_at_startup=bool(raw.get("run_at_startup", False)),
                    minimize_to_tray=bool(raw.get("minimize_to_tray", True)),
                    auto_clipboard_sync=bool(raw.get("auto_clipboard_sync", True)),
                )
        except Exception:
            pass
        return cls()

    def save(self, path: Path | None = None) -> None:
        target = path or self.default_path()
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(asdict(self), indent=2), encoding="utf-8")


@dataclass
class DiscoveredPhone:
    ip: str
    name: str
    hub_port: int = DEFAULT_HUB_PORT
    audio_port: int = DEFAULT_AUDIO_PORT
    webcam_running: bool = False
    speaker_running: bool = False


def detect_lan_ipv4_candidates() -> list[str]:
    """Returns deduplicated non-loopback IPv4 addresses with primary LAN IP first."""
    candidates: list[str] = []
    primary = pc_input_receiver.detect_lan_ipv4()
    if primary and not primary.startswith("127."):
        candidates.append(primary)
    try:
        hostname = socket.gethostname()
        for info in socket.getaddrinfo(hostname, None, socket.AF_INET):
            ip = info[4][0]
            if ip and not ip.startswith("127.") and ip not in candidates:
                candidates.append(ip)
    except Exception:
        pass
    if not candidates:
        candidates.append("127.0.0.1")
    return candidates


def build_companion_pair_uri(ip: str, port: int, token: str, pc_name: str | None = None) -> str:
    return pc_qr.build_pair_uri(
        lan_host=ip.strip() or "127.0.0.1",
        port=int(port),
        token=token.strip(),
        pc_name=(pc_name or socket.gethostname() or "Deckora-PC"),
    )


def build_startup_command(executable_path: str | None = None, script_path: str | None = None) -> str:
    """Returns the Windows Run registry command string for either frozen .exe or Python script."""
    if getattr(sys, "frozen", False) or (executable_path and executable_path.lower().endswith(".exe") and not script_path):
        exe = executable_path or sys.executable
        return f'"{exe}"'
    exe = executable_path or sys.executable
    if exe.lower().endswith("python.exe"):
        pyw = exe[:-10] + "pythonw.exe"
        if Path(pyw).is_file():
            exe = pyw
    script = script_path or str(Path(__file__).resolve())
    return f'"{exe}" "{script}"'


def set_windows_startup(enabled: bool) -> tuple[bool, str]:
    if sys.platform != "win32":
        return False, "Startup registration is only available on Windows."
    try:
        import winreg  # type: ignore

        key_path = r"Software\Microsoft\Windows\CurrentVersion\Run"
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, key_path, 0, winreg.KEY_SET_VALUE) as key:
            if enabled:
                cmd = build_startup_command()
                winreg.SetValueEx(key, APP_NAME, 0, winreg.REG_SZ, cmd)
                return True, "Enabled Run at Windows Startup."
            try:
                winreg.DeleteValue(key, APP_NAME)
            except FileNotFoundError:
                pass
            return True, "Disabled Run at Windows Startup."
    except Exception as exc:
        return False, f"Could not update Windows Startup: {exc}"


def probe_deckora_phones(
    discovery_port: int = pc_input_receiver.DISCOVERY_PORT,
    timeout_s: float = 1.1,
) -> list[DiscoveredPhone]:
    """Broadcasts Deckora discovery ping (TVREMOTE_DISCOVER) over UDP and returns responding Android phones."""
    found: dict[str, DiscoveredPhone] = {}
    probe_payload = b"TVREMOTE_DISCOVER"
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        sock.settimeout(0.25)
        try:
            sock.sendto(probe_payload, ("255.255.255.255", discovery_port))
        except OSError:
            pass
        deadline = time.monotonic() + max(0.2, timeout_s)
        while time.monotonic() < deadline:
            try:
                data, addr = sock.recvfrom(4096)
            except socket.timeout:
                continue
            except OSError:
                break
            try:
                msg = json.loads(data.decode("utf-8", errors="ignore"))
            except Exception:
                continue
            role = str(msg.get("role", "")).lower()
            platform = str(msg.get("platform", "")).lower()
            app_name = str(msg.get("app", "")).lower()
            if role == "phone" or platform == "android" or app_name == "tvremote" or "webcamPort" in msg or "webcam" in msg:
                ip = str(msg.get("ip") or addr[0]).strip()
                if not ip:
                    continue
                name = str(msg.get("name") or f"Deckora Phone ({ip})").strip()
                hub_port = int(msg.get("webcamPort") or msg.get("webcam") or DEFAULT_HUB_PORT)
                audio_port = int(msg.get("audioPort") or msg.get("audio") or DEFAULT_AUDIO_PORT)
                found[ip] = DiscoveredPhone(
                    ip=ip,
                    name=name,
                    hub_port=hub_port,
                    audio_port=audio_port,
                    webcam_running=bool(msg.get("webcamRunning", False)),
                    speaker_running=bool(msg.get("speakerRunning", False)),
                )
    finally:
        try:
            sock.close()
        except Exception:
            pass
    return list(found.values())


def probe_optional_modules() -> dict[str, bool]:
    """Checks availability of optional desktop bridge modules."""
    results: dict[str, bool] = {}
    for mod in ("PIL", "pystray", "pyvirtualcam", "numpy", "pyaudiowpatch"):
        try:
            __import__(mod)
            results[mod] = True
        except Exception:
            results[mod] = False
    return results


class VirtualWebcamBridgeController:
    """Stoppable background bridge: Phone MJPEG /video -> OS Virtual Camera (OBS Virtual Camera)."""

    def __init__(self, on_status: Callable[[str, bool], None] | None = None):
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self._on_status = on_status
        self.running = False

    def _emit(self, text: str, active: bool) -> None:
        self.running = active
        if self._on_status:
            self._on_status(text, active)

    def start(self, phone_ip: str, hub_port: int = DEFAULT_HUB_PORT) -> tuple[bool, str]:
        if self.running:
            return True, "Virtual Webcam Bridge is already running."
        ip = phone_ip.strip()
        if not ip:
            return False, "Enter or scan a Deckora phone IP first."
        try:
            import numpy as _np  # noqa: F401
            from PIL import Image as _img  # noqa: F401
            import pyvirtualcam as _pvc  # noqa: F401
        except ImportError:
            return False, "Install pyvirtualcam, pillow, numpy + OBS Virtual Camera driver to enable Virtual Webcam."

        self._stop.clear()
        self._emit(f"Connecting to http://{ip}:{hub_port}/video...", True)
        self._thread = threading.Thread(
            target=self._run_loop,
            args=(ip, int(hub_port)),
            name="deckora-webcam-bridge",
            daemon=True,
        )
        self._thread.start()
        return True, f"Starting Virtual Webcam Bridge ({ip}:{hub_port})..."

    def stop(self) -> None:
        self._stop.set()
        self._emit("Virtual Webcam Bridge stopped.", False)

    def _run_loop(self, ip: str, port: int) -> None:
        import numpy as np
        from PIL import Image
        import pyvirtualcam

        url = f"http://{ip}:{port}/video"
        cam = None
        resp = None
        try:
            resp = urllib.request.urlopen(url, timeout=8)
            buf = bytearray()
            frames = 0
            while not self._stop.is_set():
                chunk = resp.read(8192)
                if not chunk:
                    break
                buf.extend(chunk)
                start = buf.find(b"\xff\xd8")
                end = buf.find(b"\xff\xd9", start + 2) if start != -1 else -1
                if start != -1 and end != -1:
                    jpg = bytes(buf[start : end + 2])
                    del buf[: end + 2]
                    frame = np.asarray(Image.open(io.BytesIO(jpg)).convert("RGB"))
                    h, w = frame.shape[:2]
                    if cam is None:
                        cam = pyvirtualcam.Camera(width=w, height=h, fps=30)
                        self._emit(f"Virtual Webcam LIVE ({cam.device} · {w}x{h})", True)
                    if frame.shape[1] != cam.width or frame.shape[0] != cam.height:
                        frame = np.asarray(Image.fromarray(frame).resize((cam.width, cam.height)))
                    cam.send(frame)
                    cam.sleep_until_next_frame()
                    frames += 1
        except Exception as exc:
            if not self._stop.is_set():
                self._emit(f"Webcam bridge error: {exc}", False)
                return
        finally:
            if cam is not None:
                try:
                    cam.close()
                except Exception:
                    pass
            if resp is not None:
                try:
                    resp.close()
                except Exception:
                    pass
        self._emit("Virtual Webcam Bridge stopped.", False)


class PcAudioBridgeController:
    """Stoppable background bridge: Windows WASAPI loopback audio -> Deckora Phone Wi-Fi Speaker."""

    def __init__(self, on_status: Callable[[str, bool], None] | None = None):
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self._on_status = on_status
        self.running = False

    def _emit(self, text: str, active: bool) -> None:
        self.running = active
        if self._on_status:
            self._on_status(text, active)

    def start(self, phone_ip: str, audio_port: int = DEFAULT_AUDIO_PORT) -> tuple[bool, str]:
        if self.running:
            return True, "PC Audio Bridge is already running."
        ip = phone_ip.strip()
        if not ip:
            return False, "Enter or scan a Deckora phone IP first."
        try:
            import pyaudiowpatch as _pa  # noqa: F401
        except ImportError:
            return False, "Install pyaudiowpatch (`pip install pyaudiowpatch`) to stream PC system audio."

        self._stop.clear()
        self._emit(f"Starting PC Audio Bridge -> {ip}:{audio_port}...", True)
        self._thread = threading.Thread(
            target=self._run_loop,
            args=(ip, int(audio_port)),
            name="deckora-audio-bridge",
            daemon=True,
        )
        self._thread.start()
        return True, f"Streaming PC audio to {ip}:{audio_port}..."

    def stop(self) -> None:
        self._stop.set()
        self._emit("PC Audio Bridge stopped.", False)

    def _run_loop(self, ip: str, port: int) -> None:
        import pyaudiowpatch as pyaudio

        p = pyaudio.PyAudio()
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        stream = None
        try:
            wasapi = p.get_host_api_info_by_type(pyaudio.paWASAPI)
            dev = p.get_device_info_by_index(wasapi["defaultOutputDevice"])
            if not dev.get("isLoopbackDevice", False):
                dev = next(
                    (d for d in p.get_loopback_device_info_generator() if dev["name"] in d["name"]),
                    None,
                )
            if dev is None:
                self._emit("No Windows WASAPI loopback device found.", False)
                return
            rate = int(dev["defaultSampleRate"])
            ch = min(int(dev["maxInputChannels"]), 2)
            stream = p.open(
                format=pyaudio.paInt16,
                channels=ch,
                rate=rate,
                input=True,
                frames_per_buffer=360,
                input_device_index=dev["index"],
            )
            self._emit(f"PC Audio LIVE -> {ip}:{port} ({rate}Hz)", True)
            while not self._stop.is_set():
                data = stream.read(360, exception_on_overflow=False)
                sock.sendto(data, (ip, port))
        except Exception as exc:
            if not self._stop.is_set():
                self._emit(f"Audio bridge error: {exc}", False)
                return
        finally:
            if stream is not None:
                try:
                    stream.stop_stream()
                    stream.close()
                except Exception:
                    pass
            try:
                sock.close()
            except Exception:
                pass
            try:
                p.terminate()
            except Exception:
                pass
        self._emit("PC Audio Bridge stopped.", False)


class DeckoraCompanionApp:
    """Categorized Pixel Teal & Indigo Expressive Windows Desktop Suite for Deckora."""

    def __init__(self, dry_run: bool = False):
        import tkinter as tk
        from tkinter import ttk

        self.tk = tk
        self.ttk = ttk
        self.dry_run = dry_run
        self.config = CompanionConfig.load()
        self.token = pc_qr.load_or_create_token()
        self.ip_candidates = detect_lan_ipv4_candidates()
        if self.config.preferred_ip in self.ip_candidates:
            self.selected_ip = self.config.preferred_ip
        else:
            self.selected_ip = self.ip_candidates[0]

        self.server: pc_input_receiver.PcInputReceiverServer | None = None
        self.server_running = False
        self.discovered_phones: list[DiscoveredPhone] = []
        self.active_category = "pairing"
        self._tray_icon = None

        self.root = tk.Tk()
        self.root.title("Deckora Companion — Windows Pairing & Tools Suite")
        self.root.geometry("940x620")
        self.root.minsize(800, 540)
        self.root.protocol("WM_DELETE_WINDOW", self._on_close_window)

        self.ip_var = tk.StringVar(value=self.selected_ip)
        self.status_var = tk.StringVar(value="Starting receiver...")
        self.phone_ip_var = tk.StringVar(value="")
        self.hub_url_var = tk.StringVar(value="http://192.168.1.20:8080")
        self.startup_var = tk.BooleanVar(value=self.config.run_at_startup)
        self.tray_var = tk.BooleanVar(value=self.config.minimize_to_tray)
        self.auto_clip_var = tk.BooleanVar(value=self.config.auto_clipboard_sync)
        self.webcam_status_var = tk.StringVar(value="Idle — start PC Webcam on your phone, then click Start Bridge.")
        self.audio_status_var = tk.StringVar(value="Idle — start Wi-Fi Speaker on your phone, then click Start Bridge.")
        self.media_status_var = tk.StringVar(value="Waiting for phone connection...")
        self.clip_status_var = tk.StringVar(value="Bidirectional Auto-Sync is ON (Text & Screenshots).")
        self.feedback_var = tk.StringVar(value="Scan the QR code in Deckora -> Scan PC QR to pair instantly.")

        self.webcam_bridge = VirtualWebcamBridgeController(
            on_status=lambda msg, active: self.root.after(0, lambda: self._on_webcam_status(msg, active))
        )
        self.audio_bridge = PcAudioBridgeController(
            on_status=lambda msg, active: self.root.after(0, lambda: self._on_audio_status(msg, active))
        )

        self._nav_buttons: dict[str, tk.Button] = {}
        self._pages: dict[str, tk.Frame] = {}
        self._cards: list[tk.Frame] = []
        self._subframes: list[tk.Frame] = []
        self._text_labels: list[tk.Label] = []
        self._muted_labels: list[tk.Label] = []
        self._primary_btns: list[tk.Button] = []
        self._secondary_btns: list[tk.Button] = []
        self._neutral_btns: list[tk.Button] = []
        self._entries: list[tk.Entry] = []
        self._checkbuttons: list[tk.Checkbutton] = []

        self._build_ui()
        self.select_category("pairing")
        self._apply_theme()
        self.start_receiver()
        self.refresh_qr()
        self.scan_phones_async()
        self.root.after(1500, self._poll_status)

    def _pal(self) -> dict[str, str]:
        return THEMES.get(self.config.theme, THEMES["dark"])

    def _card(self, parent, **pack_kw):
        f = self.tk.Frame(parent, padx=16, pady=14, highlightthickness=1)
        f.pack(**pack_kw)
        self._cards.append(f)
        return f

    def _build_ui(self) -> None:
        tk = self.tk
        ttk = self.ttk

        # Top header bar
        self.top_bar = tk.Frame(self.root, padx=16, pady=12)
        self.top_bar.pack(fill="x")

        self.brand_lbl = tk.Label(self.top_bar, text="Deckora Companion", font=("Segoe UI", 16, "bold"))
        self.brand_lbl.pack(side="left")

        self.status_lbl = tk.Label(self.top_bar, textvariable=self.status_var, font=("Segoe UI", 10, "bold"), padx=12, pady=4)
        self.status_lbl.pack(side="left", padx=14)

        self.theme_btn = tk.Button(
            self.top_bar, text="☀ Light", font=("Segoe UI", 10, "bold"), relief="flat",
            padx=12, pady=6, cursor="hand2", command=self.toggle_theme
        )
        self.theme_btn.pack(side="right")

        # Main workspace: Left sidebar + Right content stack
        self.main_wrap = tk.Frame(self.root)
        self.main_wrap.pack(fill="both", expand=True)

        self.sidebar = tk.Frame(self.main_wrap, width=196, padx=10, pady=12)
        self.sidebar.pack(side="left", fill="y")
        self.sidebar.pack_propagate(False)

        self.nav_hdr = tk.Label(self.sidebar, text="CATEGORIES", font=("Segoe UI", 8, "bold"), anchor="w", padx=10)
        self.nav_hdr.pack(fill="x", pady=(0, 8))

        for key, label in COMPANION_CATEGORIES:
            btn = tk.Button(
                self.sidebar,
                text=label,
                font=("Segoe UI", 10, "bold"),
                anchor="w",
                relief="flat",
                padx=12,
                pady=10,
                cursor="hand2",
                command=lambda k=key: self.select_category(k),
            )
            btn.pack(fill="x", pady=3)
            self._nav_buttons[key] = btn

        self.content = tk.Frame(self.main_wrap, padx=16, pady=12)
        self.content.pack(side="left", fill="both", expand=True)

        self._build_pairing_page()
        self._build_bridges_page()
        self._build_clipboard_page()
        self._build_media_page()
        self._build_settings_page()

        self.footer = tk.Label(self.root, textvariable=self.feedback_var, font=("Segoe UI", 9), padx=16, pady=8, anchor="w")
        self.footer.pack(fill="x")

    def _build_pairing_page(self) -> None:
        tk, ttk = self.tk, self.ttk
        page = tk.Frame(self.content)
        page.columnconfigure(0, weight=1)
        page.columnconfigure(1, weight=1)
        page.rowconfigure(0, weight=1)
        self._pages["pairing"] = page

        # Left: QR Card
        qr_card = tk.Frame(page, padx=16, pady=14, highlightthickness=1)
        qr_card.grid(row=0, column=0, sticky="nsew", padx=(0, 8))
        self._cards.append(qr_card)

        t1 = tk.Label(qr_card, text="Instant Phone Pairing", font=("Segoe UI", 13, "bold"))
        t1.pack(anchor="w")
        self._text_labels.append(t1)
        s1 = tk.Label(qr_card, text="Open Deckora on your phone -> Scan PC QR", font=("Segoe UI", 9))
        s1.pack(anchor="w", pady=(2, 8))
        self._muted_labels.append(s1)

        self.qr_canvas = tk.Canvas(qr_card, width=220, height=220, bg="#FFFFFF", highlightthickness=0)
        self.qr_canvas.pack(pady=6)

        ip_row = tk.Frame(qr_card)
        ip_row.pack(fill="x", pady=(8, 6))
        self._subframes.append(ip_row)
        ip_lbl = tk.Label(ip_row, text="LAN IP:", font=("Segoe UI", 9, "bold"))
        ip_lbl.pack(side="left")
        self._muted_labels.append(ip_lbl)
        self.ip_combo = ttk.Combobox(ip_row, textvariable=self.ip_var, values=self.ip_candidates, state="readonly", width=18)
        self.ip_combo.pack(side="left", padx=8)
        self.ip_combo.bind("<<ComboboxSelected>>", lambda _e: self._on_ip_changed())

        btn_row = tk.Frame(qr_card)
        btn_row.pack(fill="x", pady=(6, 0))
        self._subframes.append(btn_row)
        self.toggle_srv_btn = tk.Button(btn_row, text="Stop Receiver", font=("Segoe UI", 10, "bold"), relief="flat", padx=10, pady=8, cursor="hand2", command=self.toggle_receiver)
        self.toggle_srv_btn.pack(side="left", fill="x", expand=True, padx=(0, 6))
        self._primary_btns.append(self.toggle_srv_btn)
        copy_uri_btn = tk.Button(btn_row, text="Copy Pair URI", font=("Segoe UI", 10, "bold"), relief="flat", padx=10, pady=8, cursor="hand2", command=self.copy_pair_uri)
        copy_uri_btn.pack(side="left", fill="x", expand=True)
        self._neutral_btns.append(copy_uri_btn)

        # Right: Discovered Phones
        ph_card = tk.Frame(page, padx=16, pady=14, highlightthickness=1)
        ph_card.grid(row=0, column=1, sticky="nsew", padx=(8, 0))
        self._cards.append(ph_card)

        hdr = tk.Frame(ph_card)
        hdr.pack(fill="x")
        self._subframes.append(hdr)
        t2 = tk.Label(hdr, text="Deckora Phones on Wi-Fi", font=("Segoe UI", 13, "bold"))
        t2.pack(side="left")
        self._text_labels.append(t2)
        scan_btn = tk.Button(hdr, text="Scan", font=("Segoe UI", 9, "bold"), relief="flat", padx=12, pady=5, cursor="hand2", command=self.scan_phones_async)
        scan_btn.pack(side="right")
        self._secondary_btns.append(scan_btn)

        self.phones_frame = tk.Frame(ph_card)
        self.phones_frame.pack(fill="x", pady=(10, 10))
        self._subframes.append(self.phones_frame)

        m_lbl = tk.Label(ph_card, text="Quick Open Phone Web Hub", font=("Segoe UI", 10, "bold"))
        m_lbl.pack(anchor="w", pady=(8, 4))
        self._text_labels.append(m_lbl)
        url_entry = tk.Entry(ph_card, textvariable=self.hub_url_var, font=("Segoe UI", 10), relief="flat")
        url_entry.pack(fill="x", ipady=6, pady=(0, 8))
        self._entries.append(url_entry)

        hub_btns = tk.Frame(ph_card)
        hub_btns.pack(fill="x")
        self._subframes.append(hub_btns)
        b_hub = tk.Button(hub_btns, text="Web Hub", font=("Segoe UI", 9, "bold"), relief="flat", padx=10, pady=7, cursor="hand2", command=lambda: self._open_hub_path("/"))
        b_hub.pack(side="left", fill="x", expand=True, padx=(0, 4))
        self._primary_btns.append(b_hub)
        b_clip = tk.Button(hub_btns, text="Clipboard", font=("Segoe UI", 9, "bold"), relief="flat", padx=10, pady=7, cursor="hand2", command=lambda: self._open_hub_path("/clipboard"))
        b_clip.pack(side="left", fill="x", expand=True, padx=4)
        self._neutral_btns.append(b_clip)
        b_files = tk.Button(hub_btns, text="Files", font=("Segoe UI", 9, "bold"), relief="flat", padx=10, pady=7, cursor="hand2", command=lambda: self._open_hub_path("/files"))
        b_files.pack(side="left", fill="x", expand=True, padx=(4, 0))
        self._neutral_btns.append(b_files)

    def _build_bridges_page(self) -> None:
        tk = self.tk
        page = tk.Frame(self.content)
        self._pages["bridges"] = page

        # Target Phone IP bar
        target_card = self._card(page, fill="x", pady=(0, 12))
        t0 = tk.Label(target_card, text="Target Deckora Phone IP (Auto-Filled from Scan)", font=("Segoe UI", 11, "bold"))
        t0.pack(anchor="w")
        self._text_labels.append(t0)
        row0 = tk.Frame(target_card)
        row0.pack(fill="x", pady=(6, 0))
        self._subframes.append(row0)
        e0 = tk.Entry(row0, textvariable=self.phone_ip_var, font=("Segoe UI", 10), relief="flat")
        e0.pack(side="left", fill="x", expand=True, ipady=6, padx=(0, 8))
        self._entries.append(e0)
        b_scan = tk.Button(row0, text="Auto-Discover Phone", font=("Segoe UI", 9, "bold"), relief="flat", padx=12, pady=6, cursor="hand2", command=self.scan_phones_async)
        b_scan.pack(side="right")
        self._secondary_btns.append(b_scan)

        # Virtual Webcam Bridge card
        cam_card = self._card(page, fill="x", pady=(0, 12))
        t1 = tk.Label(cam_card, text="Virtual Webcam Bridge (OBS Virtual Camera)", font=("Segoe UI", 13, "bold"))
        t1.pack(anchor="w")
        self._text_labels.append(t1)
        s1 = tk.Label(cam_card, textvariable=self.webcam_status_var, font=("Segoe UI", 9), anchor="w", justify="left")
        s1.pack(fill="x", pady=(4, 10))
        self._muted_labels.append(s1)
        row1 = tk.Frame(cam_card)
        row1.pack(fill="x")
        self._subframes.append(row1)
        self.webcam_btn = tk.Button(row1, text="Start Virtual Webcam", font=("Segoe UI", 10, "bold"), relief="flat", padx=14, pady=8, cursor="hand2", command=self.toggle_webcam_bridge)
        self.webcam_btn.pack(side="left", padx=(0, 8))
        self._primary_btns.append(self.webcam_btn)
        b_prev = tk.Button(row1, text="Open Browser Preview", font=("Segoe UI", 10, "bold"), relief="flat", padx=14, pady=8, cursor="hand2", command=lambda: self._open_hub_path("/"))
        b_prev.pack(side="left")
        self._neutral_btns.append(b_prev)

        # PC Speaker Audio Bridge card
        aud_card = self._card(page, fill="x")
        t2 = tk.Label(aud_card, text="PC Speaker Audio Bridge (WASAPI Loopback -> Phone)", font=("Segoe UI", 13, "bold"))
        t2.pack(anchor="w")
        self._text_labels.append(t2)
        s2 = tk.Label(aud_card, textvariable=self.audio_status_var, font=("Segoe UI", 9), anchor="w", justify="left")
        s2.pack(fill="x", pady=(4, 10))
        self._muted_labels.append(s2)
        row2 = tk.Frame(aud_card)
        row2.pack(fill="x")
        self._subframes.append(row2)
        self.audio_btn = tk.Button(row2, text="Start PC Audio Bridge", font=("Segoe UI", 10, "bold"), relief="flat", padx=14, pady=8, cursor="hand2", command=self.toggle_audio_bridge)
        self.audio_btn.pack(side="left")
        self._primary_btns.append(self.audio_btn)

    def _build_clipboard_page(self) -> None:
        tk = self.tk
        page = tk.Frame(self.content)
        self._pages["clipboard"] = page

        clip_card = self._card(page, fill="x", pady=(0, 12))
        t1 = tk.Label(clip_card, text="Bidirectional Auto-Clipboard Sync", font=("Segoe UI", 13, "bold"))
        t1.pack(anchor="w")
        self._text_labels.append(t1)
        s1 = tk.Label(clip_card, textvariable=self.clip_status_var, font=("Segoe UI", 9))
        s1.pack(anchor="w", pady=(4, 8))
        self._muted_labels.append(s1)

        chk = tk.Checkbutton(
            clip_card,
            text="Auto-Sync copied text & screenshots between this PC and connected Deckora phone",
            variable=self.auto_clip_var,
            font=("Segoe UI", 10),
            command=self._on_toggle_auto_clip,
        )
        chk.pack(anchor="w", pady=(0, 10))
        self._checkbuttons.append(chk)

        row = tk.Frame(clip_card)
        row.pack(fill="x")
        self._subframes.append(row)
        b_push = tk.Button(row, text="Push PC Clipboard Now", font=("Segoe UI", 10, "bold"), relief="flat", padx=14, pady=8, cursor="hand2", command=self.push_pc_clipboard_now)
        b_push.pack(side="left", padx=(0, 8))
        self._primary_btns.append(b_push)
        b_open = tk.Button(row, text="Open Web Hub Clipboard", font=("Segoe UI", 10, "bold"), relief="flat", padx=14, pady=8, cursor="hand2", command=lambda: self._open_hub_path("/clipboard"))
        b_open.pack(side="left")
        self._neutral_btns.append(b_open)

        files_card = self._card(page, fill="x")
        t2 = tk.Label(files_card, text="Fast File Transfer & Multi-File ZIP Download", font=("Segoe UI", 13, "bold"))
        t2.pack(anchor="w")
        self._text_labels.append(t2)
        s2 = tk.Label(files_card, text="Open /files to upload files to your phone or Select All and download a single .zip archive.", font=("Segoe UI", 9))
        s2.pack(anchor="w", pady=(4, 10))
        self._muted_labels.append(s2)
        frow = tk.Frame(files_card)
        frow.pack(fill="x")
        self._subframes.append(frow)
        b_files = tk.Button(frow, text="Open Web Hub Files (/files)", font=("Segoe UI", 10, "bold"), relief="flat", padx=14, pady=8, cursor="hand2", command=lambda: self._open_hub_path("/files"))
        b_files.pack(side="left", padx=(0, 8))
        self._primary_btns.append(b_files)
        b_dir = tk.Button(frow, text="Open Received Folder", font=("Segoe UI", 10, "bold"), relief="flat", padx=14, pady=8, cursor="hand2", command=self.open_received_folder)
        b_dir.pack(side="left")
        self._neutral_btns.append(b_dir)

    def _build_media_page(self) -> None:
        tk = self.tk
        page = tk.Frame(self.content)
        self._pages["media"] = page

        card = self._card(page, fill="x", pady=(0, 12))
        t1 = tk.Label(card, text="PC Remote, Adaptive Media & Presenter", font=("Segoe UI", 13, "bold"))
        t1.pack(anchor="w")
        self._text_labels.append(t1)
        s1 = tk.Label(card, textvariable=self.media_status_var, font=("Segoe UI", 10))
        s1.pack(anchor="w", pady=(6, 10))
        self._muted_labels.append(s1)

        info = tk.Label(
            card,
            text="Adaptive Media Remote uses native Windows Virtual Keys (VK) for Fullscreen (F), Seek (J/L), Captions (C), Mute (M), Theater (T), and Presentation Spotlight.",
            font=("Segoe UI", 9),
            wraplength=640,
            justify="left",
        )
        info.pack(anchor="w", pady=(0, 12))
        self._muted_labels.append(info)

        row = tk.Frame(card)
        row.pack(fill="x")
        self._subframes.append(row)
        for label, action in (("Test Play/Pause", "play_pause"), ("Test Mute", "mute"), ("Test Fullscreen (F)", "fullscreen")):
            btn = tk.Button(
                row, text=label, font=("Segoe UI", 9, "bold"), relief="flat",
                padx=12, pady=8, cursor="hand2", command=lambda a=action: self._test_media_action(a)
            )
            btn.pack(side="left", padx=(0, 8))
            self._neutral_btns.append(btn)

    def _build_settings_page(self) -> None:
        tk = self.tk
        page = tk.Frame(self.content)
        self._pages["settings"] = page

        card = self._card(page, fill="x", pady=(0, 12))
        t1 = tk.Label(card, text="Windows Companion Preferences", font=("Segoe UI", 13, "bold"))
        t1.pack(anchor="w", pady=(0, 8))
        self._text_labels.append(t1)

        chk1 = tk.Checkbutton(card, text="Run Deckora Companion automatically at Windows Startup", variable=self.startup_var, font=("Segoe UI", 10), command=self._on_toggle_startup)
        chk1.pack(anchor="w", pady=3)
        self._checkbuttons.append(chk1)

        chk2 = tk.Checkbutton(card, text="Minimize to Windows System Tray when closing window", variable=self.tray_var, font=("Segoe UI", 10), command=self._on_toggle_tray)
        chk2.pack(anchor="w", pady=3)
        self._checkbuttons.append(chk2)

        diag_card = self._card(page, fill="x")
        t2 = tk.Label(diag_card, text="Bundled Module Diagnostics", font=("Segoe UI", 12, "bold"))
        t2.pack(anchor="w", pady=(0, 6))
        self._text_labels.append(t2)
        mods = probe_optional_modules()
        summary = "  |  ".join(f"{k}: {'OK' if v else 'Optional'}" for k, v in mods.items())
        d_lbl = tk.Label(diag_card, text=summary, font=("Segoe UI", 9), wraplength=640, justify="left")
        d_lbl.pack(anchor="w")
        self._muted_labels.append(d_lbl)

    def select_category(self, key: str) -> None:
        if key not in self._pages:
            return
        self.active_category = key
        for k, frame in self._pages.items():
            if k == key:
                frame.pack(fill="both", expand=True)
            else:
                frame.pack_forget()
        self._apply_theme()

    def _apply_theme(self) -> None:
        p = self._pal()
        self.root.configure(bg=p["bg"])
        self.top_bar.configure(bg=p["surface"])
        self.brand_lbl.configure(bg=p["surface"], fg=p["text"])
        self.status_lbl.configure(bg=p["elevated"], fg=p["good"] if self.server_running else p["muted"])
        self.theme_btn.configure(bg=p["key"], fg=p["text"], text="☀ Light" if self.config.theme == "dark" else "☾ Dark")
        self.main_wrap.configure(bg=p["bg"])
        self.sidebar.configure(bg=p["sidebar"])
        self.nav_hdr.configure(bg=p["sidebar"], fg=p["muted"])
        self.content.configure(bg=p["bg"])

        for key, btn in self._nav_buttons.items():
            if key == self.active_category:
                btn.configure(bg=p["primary"], fg=p["on_primary"])
            else:
                btn.configure(bg=p["sidebar"], fg=p["text"])

        for page in self._pages.values():
            page.configure(bg=p["bg"])
        for card in self._cards:
            card.configure(bg=p["surface"], highlightbackground=p["border"], highlightcolor=p["border"])
        for frame in self._subframes:
            frame.configure(bg=p["surface"])
        for lbl in self._text_labels:
            lbl.configure(bg=p["surface"], fg=p["text"])
        for lbl in self._muted_labels:
            lbl.configure(bg=p["surface"], fg=p["muted"])
        for btn in self._primary_btns:
            btn.configure(bg=p["primary"], fg=p["on_primary"])
        for btn in self._secondary_btns:
            btn.configure(bg=p["secondary"], fg=p["on_secondary"])
        for btn in self._neutral_btns:
            btn.configure(bg=p["key"], fg=p["text"])
        for entry in self._entries:
            entry.configure(bg=p["elevated"], fg=p["text"], insertbackground=p["text"])
        for chk in self._checkbuttons:
            chk.configure(bg=p["surface"], fg=p["text"], selectcolor=p["elevated"], activebackground=p["surface"], activeforeground=p["text"])

        self.footer.configure(bg=p["bg"], fg=p["muted"])
        self._render_phone_list()

    def toggle_theme(self) -> None:
        self.config.theme = "light" if self.config.theme == "dark" else "dark"
        self.config.save()
        self._apply_theme()

    def _on_ip_changed(self) -> None:
        self.selected_ip = self.ip_var.get()
        self.config.preferred_ip = self.selected_ip
        self.config.save()
        self.refresh_qr()

    def refresh_qr(self) -> None:
        port = self.server.actual_port if self.server else self.config.port
        uri = build_companion_pair_uri(self.selected_ip, port, self.token)
        matrix = pc_qr.encode_qr(uri, max_version=10)
        self.qr_canvas.delete("all")
        pad = 12
        size = 220 - pad * 2
        cell = size / matrix.size
        for y in range(matrix.size):
            for x in range(matrix.size):
                if matrix.get(x, y):
                    x0 = pad + x * cell
                    y0 = pad + y * cell
                    self.qr_canvas.create_rectangle(x0, y0, x0 + cell + 0.5, y0 + cell + 0.5, fill="#000000", outline="")

    def copy_pair_uri(self) -> None:
        port = self.server.actual_port if self.server else self.config.port
        uri = build_companion_pair_uri(self.selected_ip, port, self.token)
        self.root.clipboard_clear()
        self.root.clipboard_append(uri)
        self.feedback_var.set("Copied pairing URI to Windows clipboard.")

    def start_receiver(self) -> None:
        if self.server_running:
            return
        try:
            self.server = pc_input_receiver.PcInputReceiverServer(
                port=self.config.port,
                pin=self.token,
                dry_run=self.dry_run,
            )
            self.server.auto_clipboard_sync = self.config.auto_clipboard_sync
            self.server.start()
            self.server_running = True
            self.toggle_srv_btn.configure(text="Stop Receiver")
            self.status_var.set(f"Listening :{self.server.actual_port}")
            self.refresh_qr()
        except Exception as exc:
            self.server_running = False
            self.status_var.set("Receiver error")
            self.feedback_var.set(f"Could not start receiver: {exc}")

    def stop_receiver(self) -> None:
        if self.server is not None:
            try:
                self.server.stop()
            except Exception:
                pass
            self.server = None
        self.server_running = False
        self.toggle_srv_btn.configure(text="Start Receiver")
        self.status_var.set("Stopped")

    def toggle_receiver(self) -> None:
        if self.server_running:
            self.stop_receiver()
        else:
            self.start_receiver()
        self._apply_theme()

    def _on_webcam_status(self, msg: str, active: bool) -> None:
        self.webcam_status_var.set(msg)
        self.webcam_btn.configure(text="Stop Virtual Webcam" if active else "Start Virtual Webcam")
        self.feedback_var.set(msg)

    def _on_audio_status(self, msg: str, active: bool) -> None:
        self.audio_status_var.set(msg)
        self.audio_btn.configure(text="Stop PC Audio Bridge" if active else "Start PC Audio Bridge")
        self.feedback_var.set(msg)

    def toggle_webcam_bridge(self) -> None:
        if self.webcam_bridge.running:
            self.webcam_bridge.stop()
            return
        ip = self.phone_ip_var.get().strip() or (self.discovered_phones[0].ip if self.discovered_phones else "")
        port = self.discovered_phones[0].hub_port if self.discovered_phones else DEFAULT_HUB_PORT
        ok, msg = self.webcam_bridge.start(ip, port)
        self.webcam_status_var.set(msg)
        self.feedback_var.set(msg)

    def toggle_audio_bridge(self) -> None:
        if self.audio_bridge.running:
            self.audio_bridge.stop()
            return
        ip = self.phone_ip_var.get().strip() or (self.discovered_phones[0].ip if self.discovered_phones else "")
        port = self.discovered_phones[0].audio_port if self.discovered_phones else DEFAULT_AUDIO_PORT
        ok, msg = self.audio_bridge.start(ip, port)
        self.audio_status_var.set(msg)
        self.feedback_var.set(msg)

    def _on_toggle_auto_clip(self) -> None:
        enabled = bool(self.auto_clip_var.get())
        self.config.auto_clipboard_sync = enabled
        self.config.save()
        if self.server is not None:
            self.server.auto_clipboard_sync = enabled
        self.clip_status_var.set(
            "Bidirectional Auto-Sync is ON (Text & Screenshots)."
            if enabled else "Auto-Sync paused (manual Push/Pull only)."
        )

    def push_pc_clipboard_now(self) -> None:
        if self.server is None:
            self.feedback_var.set("Start the receiver first to push PC clipboard.")
            return
        payload = self.server.clipboard.get_clipboard("any")
        self.server.broadcast_message(payload)
        self.feedback_var.set("Pushed current PC clipboard to connected phone(s).")

    def open_received_folder(self) -> None:
        folder = self.server.receive_dir if self.server is not None else (Path.home() / "Downloads" / "Deckora")
        folder.mkdir(parents=True, exist_ok=True)
        try:
            if sys.platform == "win32":
                os.startfile(str(folder))  # type: ignore[attr-defined]
            else:
                webbrowser.open(folder.as_uri())
        except Exception as exc:
            self.feedback_var.set(f"Could not open folder: {exc}")

    def _test_media_action(self, action: str) -> None:
        if self.server is None:
            self.feedback_var.set("Receiver not running.")
            return
        import pc_media_helper

        pc_media_helper.dispatch_media_action("auto", action, self.server.backend, "generic")
        self.feedback_var.set(f"Dispatched media action: {action}")

    def _poll_status(self) -> None:
        if self.server_running and self.server is not None:
            with self.server._clients_lock:
                count = len(self.server._clients)
            if count > 0:
                self.status_var.set(f"Connected ({count} phone{'s' if count != 1 else ''})")
                self.media_status_var.set(f"Receiver active on :{self.server.actual_port} · {count} phone(s) linked.")
            else:
                self.status_var.set(f"Listening :{self.server.actual_port}")
                self.media_status_var.set(f"Listening on :{self.server.actual_port} · waiting for phone connection.")
        self.root.after(1500, self._poll_status)

    def scan_phones_async(self) -> None:
        self.feedback_var.set("Scanning Wi-Fi / Hotspot for Deckora phones...")

        def _worker():
            phones = probe_deckora_phones()
            self.root.after(0, lambda: self._on_phones_found(phones))

        threading.Thread(target=_worker, daemon=True).start()

    def _on_phones_found(self, phones: list[DiscoveredPhone]) -> None:
        self.discovered_phones = phones
        if phones:
            first = phones[0]
            self.phone_ip_var.set(first.ip)
            self.hub_url_var.set(f"http://{first.ip}:{first.hub_port}")
            self.feedback_var.set(f"Found {len(phones)} Deckora phone(s) on local network.")
        else:
            self.feedback_var.set("No Deckora phone hubs found yet. Start Web Hub on phone or scan QR.")
        self._render_phone_list()

    def _render_phone_list(self) -> None:
        tk = self.tk
        p = self._pal()
        for child in self.phones_frame.winfo_children():
            child.destroy()
        if not self.discovered_phones:
            tk.Label(
                self.phones_frame,
                text="No active phone Web Hubs detected yet.\nTap Scan after opening Tools -> PC Hub on your phone.",
                bg=p["elevated"],
                fg=p["muted"],
                font=("Segoe UI", 9),
                justify="left",
                padx=12,
                pady=12,
            ).pack(fill="x")
            return
        for phone in self.discovered_phones[:4]:
            row = tk.Frame(self.phones_frame, bg=p["elevated"], padx=10, pady=8)
            row.pack(fill="x", pady=3)
            tk.Label(row, text=f"{phone.name} ({phone.ip})", bg=p["elevated"], fg=p["text"], font=("Segoe UI", 9, "bold")).pack(side="left")
            url = f"http://{phone.ip}:{phone.hub_port}"
            tk.Button(row, text="Hub", bg=p["primary"], fg=p["on_primary"], relief="flat", font=("Segoe UI", 8, "bold"), padx=8, pady=3, cursor="hand2", command=lambda u=url: webbrowser.open(u)).pack(side="right", padx=2)
            tk.Button(row, text="Files", bg=p["key"], fg=p["text"], relief="flat", font=("Segoe UI", 8, "bold"), padx=8, pady=3, cursor="hand2", command=lambda u=url: webbrowser.open(u + "/files")).pack(side="right", padx=2)
            tk.Button(row, text="Bridges", bg=p["secondary"], fg=p["on_secondary"], relief="flat", font=("Segoe UI", 8, "bold"), padx=8, pady=3, cursor="hand2", command=lambda ip=phone.ip: (self.phone_ip_var.set(ip), self.select_category("bridges"))).pack(side="right", padx=2)

    def _open_hub_path(self, path: str) -> None:
        base = self.hub_url_var.get().strip().rstrip("/")
        if not base.startswith("http://") and not base.startswith("https://"):
            base = "http://" + base
        webbrowser.open(base + path)

    def _on_toggle_startup(self) -> None:
        enabled = bool(self.startup_var.get())
        ok, msg = set_windows_startup(enabled)
        if ok:
            self.config.run_at_startup = enabled
            self.config.save()
        else:
            self.startup_var.set(self.config.run_at_startup)
        self.feedback_var.set(msg)

    def _on_toggle_tray(self) -> None:
        self.config.minimize_to_tray = bool(self.tray_var.get())
        self.config.save()

    def _on_close_window(self) -> None:
        if self.config.minimize_to_tray and self._minimize_to_tray():
            return
        self.shutdown()

    def _minimize_to_tray(self) -> bool:
        try:
            import pystray  # type: ignore
            from PIL import Image, ImageDraw  # type: ignore

            img = Image.new("RGBA", (64, 64), (11, 17, 30, 255))
            draw = ImageDraw.Draw(img)
            draw.rounded_rectangle((6, 6, 58, 58), radius=14, fill=(20, 184, 166, 255))
            draw.ellipse((20, 20, 44, 44), fill=(255, 255, 255, 255))

            def _show(_icon, _item):
                if self._tray_icon:
                    self._tray_icon.stop()
                    self._tray_icon = None
                self.root.after(0, self.root.deiconify)

            def _quit(_icon, _item):
                if self._tray_icon:
                    self._tray_icon.stop()
                    self._tray_icon = None
                self.root.after(0, self.shutdown)

            menu = pystray.Menu(
                pystray.MenuItem("Open Deckora Companion", _show, default=True),
                pystray.MenuItem("Quit", _quit),
            )
            self._tray_icon = pystray.Icon(APP_NAME, img, "Deckora Companion", menu)
            self.root.withdraw()
            threading.Thread(target=self._tray_icon.run, daemon=True).start()
            return True
        except Exception:
            return False

    def shutdown(self) -> None:
        self.webcam_bridge.stop()
        self.audio_bridge.stop()
        self.stop_receiver()
        try:
            self.root.destroy()
        except Exception:
            pass

    def run(self) -> None:
        self.root.mainloop()


def main() -> None:
    dry_run = "--dry-run" in sys.argv
    app = DeckoraCompanionApp(dry_run=dry_run)
    app.run()


if __name__ == "__main__":
    main()
