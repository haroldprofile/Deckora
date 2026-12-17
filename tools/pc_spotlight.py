#!/usr/bin/env python3
"""
Click-through topmost Windows presentation spotlight & laser pointer overlay
using Python 3.13 stdlib tkinter + ctypes, with automatic HeadlessSpotlightBackend
fallback for unit tests and headless/non-Windows environments.
"""

from __future__ import annotations

import ctypes
from dataclasses import dataclass
import math
import os
import queue
import sys
import threading

TRANSPARENT_KEY = "#010203"

GWL_EXSTYLE = -20
WS_EX_TOPMOST = 0x00000008
WS_EX_TRANSPARENT = 0x00000020
WS_EX_TOOLWINDOW = 0x00000080
WS_EX_LAYERED = 0x00080000
WS_EX_NOACTIVATE = 0x08000000

SWP_NOSIZE = 0x0001
SWP_NOMOVE = 0x0002
SWP_NOACTIVATE = 0x0010
SWP_FRAMECHANGED = 0x0020
HWND_TOPMOST = -1


def clamp_unit(val, default: float = 0.5) -> float:
    try:
        f = float(val)
    except (TypeError, ValueError, OverflowError):
        return default
    if not math.isfinite(f):
        return default
    return max(0.0, min(1.0, f))


def clamp_delta_float(val, default: float = 0.0) -> float:
    try:
        f = float(val)
    except (TypeError, ValueError, OverflowError):
        return default
    if not math.isfinite(f):
        return default
    return max(-1.0, min(1.0, f))


def clamp_radius(val, default: int = 110) -> int:
    try:
        f = float(val)
    except (TypeError, ValueError, OverflowError):
        return default
    if not math.isfinite(f):
        return default
    return max(30, min(260, int(round(f))))


def clamp_opacity(val, default: float = 0.65) -> float:
    try:
        o = float(val)
    except (TypeError, ValueError, OverflowError):
        return default
    if not math.isfinite(o):
        return default
    return max(0.2, min(0.9, o))


def normalize_mode(raw: str | None) -> str:
    if str(raw or "").strip().lower() == "laser":
        return "laser"
    return "spotlight"


@dataclass
class SpotlightState:
    enabled: bool = False
    mode: str = "spotlight"
    x: float = 0.5
    y: float = 0.5
    radius: int = 110
    opacity: float = 0.65

    def to_message(self) -> dict:
        return {
            "type": "spotlight_state",
            "enabled": bool(self.enabled),
            "mode": normalize_mode(self.mode),
            "x": round(clamp_unit(self.x), 4),
            "y": round(clamp_unit(self.y), 4),
            "radius": clamp_radius(self.radius),
            "opacity": round(clamp_opacity(self.opacity), 3),
        }


class HeadlessSpotlightBackend:
    """Deterministic in-memory spotlight backend for tests and headless hosts."""

    is_headless = True

    def __init__(self):
        self.history: list[SpotlightState] = []
        self.last_state = SpotlightState()
        self.closed = False

    def apply(self, state: SpotlightState) -> None:
        snap = SpotlightState(
            enabled=state.enabled,
            mode=state.mode,
            x=state.x,
            y=state.y,
            radius=state.radius,
            opacity=state.opacity,
        )
        self.last_state = snap
        self.history.append(snap)

    def close(self) -> None:
        self.closed = True


class TkSpotlightBackend:
    """
    Windows click-through topmost Tkinter + ctypes overlay.
    Runs its own daemon Tk thread and consumes updates via a thread-safe queue.
    """

    is_headless = False

    def __init__(self):
        self._queue: queue.Queue[SpotlightState | None] = queue.Queue()
        self._ready = threading.Event()
        self._failed = False
        self._closed = False
        self._thread = threading.Thread(target=self._run_tk, name="tvremote-spotlight", daemon=True)
        self._thread.start()
        self._ready.wait(timeout=3.0)
        if self._failed:
            raise RuntimeError("Tk spotlight overlay initialization failed")

    def _enable_dpi_awareness(self) -> None:
        if sys.platform != "win32":
            return
        try:
            ctypes.windll.shcore.SetProcessDpiAwareness(1)
        except Exception:
            try:
                ctypes.windll.user32.SetProcessDPIAware()
            except Exception:
                pass

    def _get_screen_bounds(self, root) -> tuple[int, int, int, int]:
        if sys.platform == "win32":
            try:
                user32 = ctypes.windll.user32
                vx = int(user32.GetSystemMetrics(76))
                vy = int(user32.GetSystemMetrics(77))
                vw = int(user32.GetSystemMetrics(78))
                vh = int(user32.GetSystemMetrics(79))
                if vw > 0 and vh > 0:
                    return vx, vy, vw, vh
            except Exception:
                pass
        return 0, 0, int(root.winfo_screenwidth()), int(root.winfo_screenheight())

    def _make_click_through(self, root) -> None:
        if sys.platform != "win32":
            return
        try:
            user32 = ctypes.windll.user32
            hwnd = user32.GetParent(root.winfo_id())
            if not hwnd:
                hwnd = root.winfo_id()
            style = user32.GetWindowLongW(hwnd, GWL_EXSTYLE)
            new_style = (
                style
                | WS_EX_LAYERED
                | WS_EX_TRANSPARENT
                | WS_EX_TOPMOST
                | WS_EX_TOOLWINDOW
                | WS_EX_NOACTIVATE
            )
            user32.SetWindowLongW(hwnd, GWL_EXSTYLE, new_style)
            user32.SetWindowPos(
                hwnd,
                HWND_TOPMOST,
                0,
                0,
                0,
                0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_FRAMECHANGED,
            )
        except Exception:
            pass

    def _run_tk(self) -> None:
        try:
            import tkinter as tk
            self._enable_dpi_awareness()
            root = tk.Tk()
        except Exception:
            self._failed = True
            self._ready.set()
            return

        try:
            vx, vy, vw, vh = self._get_screen_bounds(root)
            root.overrideredirect(True)
            root.geometry(f"{vw}x{vh}+{vx}+{vy}")
            root.attributes("-topmost", True)
            root.attributes("-transparentcolor", TRANSPARENT_KEY)
            root.attributes("-alpha", 0.65)
            root.configure(bg="#000000")

            canvas = tk.Canvas(
                root,
                width=vw,
                height=vh,
                bg="#000000",
                highlightthickness=0,
                bd=0,
            )
            canvas.pack(fill=tk.BOTH, expand=True)
            root.update_idletasks()
            self._make_click_through(root)
            root.withdraw()
        except Exception:
            try:
                root.destroy()
            except Exception:
                pass
            self._failed = True
            self._ready.set()
            return

        self._ready.set()

        def render_state(st: SpotlightState) -> None:
            if not st.enabled:
                canvas.delete("all")
                root.withdraw()
                return

            cx = st.x * vw
            cy = st.y * vh
            canvas.delete("all")

            if st.mode == "laser":
                root.attributes("-alpha", 1.0)
                root.configure(bg=TRANSPARENT_KEY)
                canvas.configure(bg=TRANSPARENT_KEY)
                dot_r = max(7, min(20, int(round(st.radius * 0.12))))
                halo_r = dot_r + 6
                canvas.create_oval(
                    cx - halo_r,
                    cy - halo_r,
                    cx + halo_r,
                    cy + halo_r,
                    fill="#FF4500",
                    outline="#FF784F",
                    width=2,
                )
                canvas.create_oval(
                    cx - dot_r,
                    cy - dot_r,
                    cx + dot_r,
                    cy + dot_r,
                    fill="#FF1E1E",
                    outline="#FFFFFF",
                    width=1,
                )
                core_r = max(2, dot_r // 3)
                canvas.create_oval(
                    cx - core_r,
                    cy - core_r,
                    cx + core_r,
                    cy + core_r,
                    fill="#FFFFFF",
                    outline="",
                )
            else:
                root.attributes("-alpha", st.opacity)
                root.configure(bg="#000000")
                canvas.configure(bg="#000000")
                r = st.radius
                canvas.create_oval(
                    cx - r,
                    cy - r,
                    cx + r,
                    cy + r,
                    fill=TRANSPARENT_KEY,
                    outline="#38BDF8",
                    width=3,
                )
                canvas.create_oval(
                    cx - r - 2,
                    cy - r - 2,
                    cx + r + 2,
                    cy + r + 2,
                    outline="#E0F2FE",
                    width=1,
                )

            root.deiconify()
            root.attributes("-topmost", True)
            self._make_click_through(root)

        def poll() -> None:
            latest: SpotlightState | None = None
            should_quit = False
            while True:
                try:
                    item = self._queue.get_nowait()
                except queue.Empty:
                    break
                if item is None:
                    should_quit = True
                    break
                latest = item

            if should_quit:
                try:
                    root.destroy()
                except Exception:
                    pass
                return

            if latest is not None:
                render_state(latest)

            if not self._closed:
                root.after(16, poll)

        root.after(16, poll)
        try:
            root.mainloop()
        except Exception:
            pass

    def apply(self, state: SpotlightState) -> None:
        if self._closed:
            return
        self._queue.put(
            SpotlightState(
                enabled=state.enabled,
                mode=state.mode,
                x=state.x,
                y=state.y,
                radius=state.radius,
                opacity=state.opacity,
            )
        )

    def close(self) -> None:
        if self._closed:
            return
        self._closed = True
        self._queue.put(None)
        if self._thread.is_alive():
            self._thread.join(timeout=1.5)


def _should_use_headless(headless: bool | None) -> bool:
    if headless is True:
        return True
    if headless is False:
        return False
    if os.environ.get("TVREMOTE_HEADLESS", "").strip() == "1":
        return True
    if "unittest" in sys.modules:
        return True
    if sys.platform != "win32" and not os.environ.get("DISPLAY"):
        return True
    return False


class SpotlightController:
    """Thread-safe controller managing spotlight/laser state and clamping."""

    def __init__(self, headless: bool | None = None):
        self._lock = threading.Lock()
        self.state = SpotlightState()
        if _should_use_headless(headless):
            self.backend = HeadlessSpotlightBackend()
        else:
            try:
                self.backend = TkSpotlightBackend()
            except Exception:
                self.backend = HeadlessSpotlightBackend()

    def update(self, msg: dict) -> dict:
        with self._lock:
            enabled = bool(msg.get("enabled", self.state.enabled))
            mode = normalize_mode(msg.get("mode", self.state.mode))

            x = self.state.x
            y = self.state.y
            if msg.get("x") is not None:
                x = clamp_unit(msg.get("x"), x)
            if msg.get("y") is not None:
                y = clamp_unit(msg.get("y"), y)
            if msg.get("dx") is not None:
                x = clamp_unit(x + clamp_delta_float(msg.get("dx"), 0.0), x)
            if msg.get("dy") is not None:
                y = clamp_unit(y + clamp_delta_float(msg.get("dy"), 0.0), y)

            radius = (
                clamp_radius(msg.get("radius"), self.state.radius)
                if msg.get("radius") is not None
                else self.state.radius
            )
            opacity = (
                clamp_opacity(msg.get("opacity"), self.state.opacity)
                if msg.get("opacity") is not None
                else self.state.opacity
            )

            self.state = SpotlightState(
                enabled=enabled,
                mode=mode,
                x=x,
                y=y,
                radius=radius,
                opacity=opacity,
            )
            self.backend.apply(self.state)
            return self.state.to_message()

    def get_state_message(self) -> dict:
        with self._lock:
            return self.state.to_message()

    def close(self) -> None:
        with self._lock:
            self.state.enabled = False
            self.backend.close()
