#!/usr/bin/env python3
"""
Deckora Windows Pairing & Tools Companion (GUI)
Modern Pixel Teal & Indigo Expressive desktop app that:
- Displays an instant scannable Pairing QR code for Deckora Android
- Runs the PC Input / Media / Clipboard / File Transfer receiver in the background
- Auto-discovers Deckora phones on Wi-Fi / Hotspot for 1-click Web Hub / Clipboard / Files launch
- Supports Light/Dark theme, Windows Startup registration, and optional System Tray minimization
"""

from __future__ import annotations

import json
import os
import socket
import sys
import threading
import time
import webbrowser
from dataclasses import dataclass, asdict
from pathlib import Path

# Ensure sibling modules in tools/ or PyInstaller _MEIPASS are importable
_BASE_DIR = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
if str(_BASE_DIR) not in sys.path:
    sys.path.insert(0, str(_BASE_DIR))

import pc_qr
import pc_input_receiver

APP_NAME = "DeckoraCompanion"
DEFAULT_HUB_PORT = 8080

THEMES = {
    "dark": {
        "bg": "#0B111E",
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
            if role == "phone" or platform == "android" or "webcamPort" in msg:
                ip = str(msg.get("ip") or addr[0]).strip()
                if not ip:
                    continue
                name = str(msg.get("name") or f"Deckora Phone ({ip})").strip()
                hub_port = int(msg.get("webcamPort") or DEFAULT_HUB_PORT)
                found[ip] = DiscoveredPhone(
                    ip=ip,
                    name=name,
                    hub_port=hub_port,
                    webcam_running=bool(msg.get("webcamRunning", False)),
                    speaker_running=bool(msg.get("speakerRunning", False)),
                )
    finally:
        try:
            sock.close()
        except Exception:
            pass
    return list(found.values())


class DeckoraCompanionApp:
    """Pixel Teal & Indigo Expressive Windows Desktop GUI for Deckora Pairing & Tools."""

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
        self._tray_icon = None

        self.root = tk.Tk()
        self.root.title("Deckora Companion — Windows Pairing & Tools")
        self.root.geometry("820x560")
        self.root.minsize(720, 500)
        self.root.protocol("WM_DELETE_WINDOW", self._on_close_window)

        self.ip_var = tk.StringVar(value=self.selected_ip)
        self.status_var = tk.StringVar(value="Starting receiver...")
        self.hub_url_var = tk.StringVar(value="http://192.168.1.20:8080")
        self.startup_var = tk.BooleanVar(value=self.config.run_at_startup)
        self.tray_var = tk.BooleanVar(value=self.config.minimize_to_tray)
        self.feedback_var = tk.StringVar(value="Scan the QR code in Deckora -> Scan PC QR to pair instantly.")

        self._build_ui()
        self._apply_theme()
        self.start_receiver()
        self.refresh_qr()
        self.scan_phones_async()
        self.root.after(1500, self._poll_status)

    def _pal(self) -> dict[str, str]:
        return THEMES.get(self.config.theme, THEMES["dark"])

    def _build_ui(self) -> None:
        tk = self.tk
        ttk = self.ttk

        self.top_bar = tk.Frame(self.root, padx=16, pady=12)
        self.top_bar.pack(fill="x")

        self.brand_lbl = tk.Label(self.top_bar, text="Deckora Companion", font=("Segoe UI", 16, "bold"))
        self.brand_lbl.pack(side="left")

        self.status_lbl = tk.Label(self.top_bar, textvariable=self.status_var, font=("Segoe UI", 10, "bold"), padx=12, pady=4)
        self.status_lbl.pack(side="left", padx=14)

        self.theme_btn = tk.Button(self.top_bar, text="☀ Theme", font=("Segoe UI", 10, "bold"), relief="flat", padx=12, pady=6, cursor="hand2", command=self.toggle_theme)
        self.theme_btn.pack(side="right")

        self.body = tk.Frame(self.root, padx=16, pady=6)
        self.body.pack(fill="both", expand=True)
        self.body.columnconfigure(0, weight=1)
        self.body.columnconfigure(1, weight=1)
        self.body.rowconfigure(0, weight=1)

        # Left Card: Instant Pairing QR
        self.qr_card = tk.Frame(self.body, padx=16, pady=16, highlightthickness=1)
        self.qr_card.grid(row=0, column=0, sticky="nsew", padx=(0, 8))

        self.qr_title = tk.Label(self.qr_card, text="Instant Phone Pairing", font=("Segoe UI", 13, "bold"))
        self.qr_title.pack(anchor="w")
        self.qr_sub = tk.Label(self.qr_card, text="Open Deckora on your phone -> Scan PC QR", font=("Segoe UI", 9))
        self.qr_sub.pack(anchor="w", pady=(2, 10))

        self.qr_canvas = tk.Canvas(self.qr_card, width=230, height=230, bg="#FFFFFF", highlightthickness=0)
        self.qr_canvas.pack(pady=6)

        ip_row = tk.Frame(self.qr_card)
        ip_row.pack(fill="x", pady=(10, 6))
        self.ip_row = ip_row
        self.ip_lbl = tk.Label(ip_row, text="LAN IP:", font=("Segoe UI", 9, "bold"))
        self.ip_lbl.pack(side="left")
        self.ip_combo = ttk.Combobox(ip_row, textvariable=self.ip_var, values=self.ip_candidates, state="readonly", width=18)
        self.ip_combo.pack(side="left", padx=8)
        self.ip_combo.bind("<<ComboboxSelected>>", lambda _e: self._on_ip_changed())

        btn_row = tk.Frame(self.qr_card)
        btn_row.pack(fill="x", pady=(6, 0))
        self.qr_btn_row = btn_row
        self.toggle_srv_btn = tk.Button(btn_row, text="Stop Receiver", font=("Segoe UI", 10, "bold"), relief="flat", padx=12, pady=8, cursor="hand2", command=self.toggle_receiver)
        self.toggle_srv_btn.pack(side="left", fill="x", expand=True, padx=(0, 6))
        self.copy_uri_btn = tk.Button(btn_row, text="Copy URI", font=("Segoe UI", 10, "bold"), relief="flat", padx=12, pady=8, cursor="hand2", command=self.copy_pair_uri)
        self.copy_uri_btn.pack(side="left", fill="x", expand=True)

        # Right Card: Discovered Phones & Quick Launchers
        self.tools_card = tk.Frame(self.body, padx=16, pady=16, highlightthickness=1)
        self.tools_card.grid(row=0, column=1, sticky="nsew", padx=(8, 0))

        hdr = tk.Frame(self.tools_card)
        hdr.pack(fill="x")
        self.tools_hdr = hdr
        self.tools_title = tk.Label(hdr, text="Deckora Phones on Wi-Fi", font=("Segoe UI", 13, "bold"))
        self.tools_title.pack(side="left")
        self.scan_btn = tk.Button(hdr, text="Scan", font=("Segoe UI", 9, "bold"), relief="flat", padx=12, pady=5, cursor="hand2", command=self.scan_phones_async)
        self.scan_btn.pack(side="right")

        self.phones_frame = tk.Frame(self.tools_card)
        self.phones_frame.pack(fill="x", pady=(10, 10))

        # Manual Web Hub quick-open
        self.manual_lbl = tk.Label(self.tools_card, text="Quick Open Phone Web Hub", font=("Segoe UI", 10, "bold"))
        self.manual_lbl.pack(anchor="w", pady=(8, 4))
        self.url_entry = tk.Entry(self.tools_card, textvariable=self.hub_url_var, font=("Segoe UI", 10), relief="flat")
        self.url_entry.pack(fill="x", ipady=6, pady=(0, 8))

        hub_btns = tk.Frame(self.tools_card)
        hub_btns.pack(fill="x")
        self.hub_btns = hub_btns
        self.open_hub_btn = tk.Button(hub_btns, text="Web Hub", font=("Segoe UI", 9, "bold"), relief="flat", padx=10, pady=7, cursor="hand2", command=lambda: self._open_hub_path("/"))
        self.open_hub_btn.pack(side="left", fill="x", expand=True, padx=(0, 4))
        self.open_clip_btn = tk.Button(hub_btns, text="Clipboard", font=("Segoe UI", 9, "bold"), relief="flat", padx=10, pady=7, cursor="hand2", command=lambda: self._open_hub_path("/clipboard"))
        self.open_clip_btn.pack(side="left", fill="x", expand=True, padx=4)
        self.open_files_btn = tk.Button(hub_btns, text="Files", font=("Segoe UI", 9, "bold"), relief="flat", padx=10, pady=7, cursor="hand2", command=lambda: self._open_hub_path("/files"))
        self.open_files_btn.pack(side="left", fill="x", expand=True, padx=(4, 0))

        # Windows options
        self.opts_frame = tk.Frame(self.tools_card, pady=12)
        self.opts_frame.pack(fill="x", side="bottom")
        self.startup_chk = tk.Checkbutton(self.opts_frame, text="Run at Windows Startup", variable=self.startup_var, font=("Segoe UI", 9), command=self._on_toggle_startup)
        self.startup_chk.pack(anchor="w")
        self.tray_chk = tk.Checkbutton(self.opts_frame, text="Minimize to System Tray on close", variable=self.tray_var, font=("Segoe UI", 9), command=self._on_toggle_tray)
        self.tray_chk.pack(anchor="w")

        self.footer = tk.Label(self.root, textvariable=self.feedback_var, font=("Segoe UI", 9), padx=16, pady=8, anchor="w")
        self.footer.pack(fill="x")

    def _apply_theme(self) -> None:
        p = self._pal()
        self.root.configure(bg=p["bg"])
        self.top_bar.configure(bg=p["surface"])
        self.brand_lbl.configure(bg=p["surface"], fg=p["text"])
        self.status_lbl.configure(bg=p["elevated"], fg=p["good"] if self.server_running else p["muted"])
        self.theme_btn.configure(bg=p["key"], fg=p["text"], text="☀ Light" if self.config.theme == "dark" else "☾ Dark")
        self.body.configure(bg=p["bg"])

        for card in (self.qr_card, self.tools_card):
            card.configure(bg=p["surface"], highlightbackground=p["border"], highlightcolor=p["border"])
        for frame in (self.ip_row, self.qr_btn_row, self.tools_hdr, self.phones_frame, self.hub_btns, self.opts_frame):
            frame.configure(bg=p["surface"])

        self.qr_title.configure(bg=p["surface"], fg=p["text"])
        self.qr_sub.configure(bg=p["surface"], fg=p["muted"])
        self.ip_lbl.configure(bg=p["surface"], fg=p["muted"])
        self.tools_title.configure(bg=p["surface"], fg=p["text"])
        self.manual_lbl.configure(bg=p["surface"], fg=p["text"])
        self.url_entry.configure(bg=p["elevated"], fg=p["text"], insertbackground=p["text"])

        self.toggle_srv_btn.configure(bg=p["primary"], fg=p["on_primary"])
        self.copy_uri_btn.configure(bg=p["key"], fg=p["text"])
        self.scan_btn.configure(bg=p["secondary"], fg=p["on_secondary"])
        self.open_hub_btn.configure(bg=p["primary"], fg=p["on_primary"])
        self.open_clip_btn.configure(bg=p["key"], fg=p["text"])
        self.open_files_btn.configure(bg=p["key"], fg=p["text"])

        for chk in (self.startup_chk, self.tray_chk):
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
        size = 230 - pad * 2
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

    def _poll_status(self) -> None:
        if self.server_running and self.server is not None:
            with self.server._clients_lock:
                count = len(self.server._clients)
            if count > 0:
                self.status_var.set(f"Connected ({count} phone{'s' if count != 1 else ''})")
            else:
                self.status_var.set(f"Listening :{self.server.actual_port}")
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
