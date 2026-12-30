#!/usr/bin/env python3
"""
TvRemote PC Input & Companion Receiver (Windows, macOS, Linux):
- Multiplexes raw NDJSON TCP and RFC 6455 WebSocket on the same port (default 50007).
- Replies to UDP port 50006 TVREMOTE_DISCOVER probes so the phone finds this PC automatically.
- Supports zero-account cross-network tunnels (--tunnel auto|cloudflared|upnp|none) and
  outbound WebSocket relay (--relay ws(s)://...) with mandatory non-empty pairing token
  and HMAC-SHA256 challenge-response authentication.
- Dispatches keyboard/mouse input, adaptive media controls, Now Playing + cover art,
  Core Audio volume control, PowerPoint/Browser presentation + click-through spotlight,
  allowlist-only app launcher, and confirmation-gated Windows power actions.
- Displays a terminal QR code (and optional --qr-gui popup) for <1 min pairing.

Zero third-party packages required on Windows (Python 3.13 stdlib + Windows built-ins).
"""

from __future__ import annotations

import argparse
import base64
import ctypes
try:
    from ctypes import wintypes
except Exception:
    wintypes = None  # type: ignore[assignment]
from dataclasses import dataclass, field
import hashlib
import hmac
import io
import json
import math
import os
from pathlib import Path
import platform
import re
import secrets
import shutil
import socket
import ssl
import struct
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

_TOOLS_DIR = os.path.dirname(os.path.abspath(__file__))
if _TOOLS_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_DIR)

import pc_media_helper
import pc_qr
import pc_relay_server
import pc_spotlight

DISCOVERY_PORT = 50006
PROBE_PAYLOAD = b"TVREMOTE_DISCOVER"
DEFAULT_INPUT_PORT = 50007
DEFAULT_WEBCAM_PORT = 8080
DEFAULT_AUDIO_PORT = 50005
MAX_MESSAGE_BYTES = pc_relay_server.MAX_FRAME_SIZE
MAX_CLIPBOARD_IMAGE_BYTES = 144 * 1024
MAX_CLIPBOARD_IMAGE_BASE64_CHARS = 196_608
MAX_FILE_CHUNK_BYTES = 131_072
CAPABILITIES = (
    "clipboard_text",
    "clipboard_image",
    "screenshot_pull",
    "file_transfer",
)

MOD_CTRL = 0x01
MOD_SHIFT = 0x02
MOD_ALT = 0x04
MOD_META = 0x08

MOUSE_LEFT = 0x01
MOUSE_RIGHT = 0x02
MOUSE_MIDDLE = 0x04


def detect_platform() -> str:
    sys_name = platform.system().lower()
    if "windows" in sys_name:
        return "windows"
    if "darwin" in sys_name:
        return "macos"
    return "linux"


# USB HID Usage (Page 0x07) -> (character, Windows VK, symbolic name)
HID_PUNCTUATION = {
    0x2D: ("-", 0xBD, "minus"),
    0x2E: ("=", 0xBB, "equal"),
    0x2F: ("[", 0xDB, "bracketleft"),
    0x30: ("]", 0xDD, "bracketright"),
    0x31: ("\\", 0xDC, "backslash"),
    0x33: (";", 0xBA, "semicolon"),
    0x34: ("'", 0xDE, "apostrophe"),
    0x35: ("`", 0xC0, "grave"),
    0x36: (",", 0xBC, "comma"),
    0x37: (".", 0xBE, "period"),
    0x38: ("/", 0xBF, "slash"),
}

HID_SPECIAL_VK = {
    0x28: ("enter", 0x0D, False),
    0x29: ("esc", 0x1B, False),
    0x2A: ("backspace", 0x08, False),
    0x2B: ("tab", 0x09, False),
    0x2C: ("space", 0x20, False),
    0x39: ("caps_lock", 0x14, False),
    0x4B: ("page_up", 0x21, True),
    0x4C: ("delete", 0x2E, True),
    0x4E: ("page_down", 0x22, True),
    0x4F: ("right", 0x27, True),
    0x50: ("left", 0x25, True),
    0x51: ("down", 0x28, True),
    0x52: ("up", 0x26, True),
    0x65: ("menu", 0x5D, True),
}

for _i in range(12):
    HID_SPECIAL_VK[0x3A + _i] = (f"f{_i + 1}", 0x70 + _i, False)

PC_KEY_MAP = {
    "ESCAPE": (0, 0x29),
    "TAB": (0, 0x2B),
    "BACKSPACE": (0, 0x2A),
    "DELETE": (0, 0x4C),
    "WIN": (MOD_META, 0),
    "SHIFT": (MOD_SHIFT, 0),
    "CTRL": (MOD_CTRL, 0),
    "ALT": (MOD_ALT, 0),
    "SPACE": (0, 0x2C),
    "CTRL_C": (MOD_CTRL, 0x06),
    "CTRL_V": (MOD_CTRL, 0x19),
    "CTRL_X": (MOD_CTRL, 0x1B),
    "CTRL_S": (MOD_CTRL, 0x16),
    "CTRL_P": (MOD_CTRL, 0x13),
    "CTRL_Z": (MOD_CTRL, 0x1D),
    "CTRL_A": (MOD_CTRL, 0x04),
    "CTRL_F": (MOD_CTRL, 0x09),
    "ALT_TAB": (MOD_ALT, 0x2B),
    "WIN_D": (MOD_META, 0x07),
    "WIN_L": (MOD_META, 0x0F),
    "WIN_R": (MOD_META, 0x15),
    "WIN_E": (MOD_META, 0x08),
    "WIN_SHIFT_S": (MOD_SHIFT | MOD_META, 0x16),
    "PAGE_UP": (0, 0x4B),
    "PAGE_DOWN": (0, 0x4E),
    "CAPS_LOCK": (0, 0x39),
    "MENU_KEY": (0, 0x65),
}
for _i in range(1, 13):
    PC_KEY_MAP[f"F{_i}"] = (0, 0x3A + (_i - 1))

REMOTE_KEY_SPECIAL = {
    "UP": "up",
    "DOWN": "down",
    "LEFT": "left",
    "RIGHT": "right",
    "OK": "enter",
    "ENTER": "enter",
    "BACK": "browser_back",
    "HOME": "home",
    "MENU": "menu",
    "VOL_UP": "volume_up",
    "VOL_DOWN": "volume_down",
    "MUTE": "volume_mute",
    "PLAY": "media_play_pause",
    "PAUSE": "media_play_pause",
    "REWIND": "media_previous",
    "FAST_FORWARD": "media_next",
}


class DryRunBackend:
    """In-memory sink for testing protocol handling without OS input injection."""

    def __init__(self):
        self.events = []

    def move_mouse(self, dx: int, dy: int):
        self.events.append(("mouse_move", dx, dy))

    def mouse_down(self, buttons: int):
        self.events.append(("mouse_down", buttons))

    def mouse_up(self, buttons: int):
        self.events.append(("mouse_up", buttons))

    def mouse_click(self, buttons: int):
        self.events.append(("mouse_click", buttons))

    def mouse_scroll(self, delta: int):
        self.events.append(("mouse_scroll", delta))

    def send_combo(self, modifiers: int, usage: int):
        self.events.append(("combo", modifiers, usage))

    def key_down(self, modifiers: int, usage: int):
        self.events.append(("key_down", modifiers, usage))

    def release_all(self):
        self.events.append(("release_all",))

    def send_text(self, text: str, modifiers: int = 0):
        self.events.append(("text", text, modifiers))

    def send_named_key(self, name: str):
        self.events.append(("named_key", name))


def _create_windows_backend():
    user32 = ctypes.WinDLL("user32", use_last_error=True)

    INPUT_MOUSE = 0
    INPUT_KEYBOARD = 1
    KEYEVENTF_EXTENDEDKEY = 0x0001
    KEYEVENTF_KEYUP = 0x0002
    KEYEVENTF_UNICODE = 0x0004
    MOUSEEVENTF_MOVE = 0x0001
    MOUSEEVENTF_LEFTDOWN = 0x0002
    MOUSEEVENTF_LEFTUP = 0x0004
    MOUSEEVENTF_RIGHTDOWN = 0x0008
    MOUSEEVENTF_RIGHTUP = 0x0010
    MOUSEEVENTF_MIDDLEDOWN = 0x0020
    MOUSEEVENTF_MIDDLEUP = 0x0040
    MOUSEEVENTF_WHEEL = 0x0800
    WHEEL_DELTA = 120

    ULONG_PTR = ctypes.c_uint64 if ctypes.sizeof(ctypes.c_void_p) == 8 else ctypes.c_uint32

    class MOUSEINPUT(ctypes.Structure):
        _fields_ = [
            ("dx", wintypes.LONG),
            ("dy", wintypes.LONG),
            ("mouseData", wintypes.DWORD),
            ("dwFlags", wintypes.DWORD),
            ("time", wintypes.DWORD),
            ("dwExtraInfo", ULONG_PTR),
        ]

    class KEYBDINPUT(ctypes.Structure):
        _fields_ = [
            ("wVk", wintypes.WORD),
            ("wScan", wintypes.WORD),
            ("dwFlags", wintypes.DWORD),
            ("time", wintypes.DWORD),
            ("dwExtraInfo", ULONG_PTR),
        ]

    class HARDWAREINPUT(ctypes.Structure):
        _fields_ = [
            ("uMsg", wintypes.DWORD),
            ("wParamL", wintypes.WORD),
            ("wParamH", wintypes.WORD),
        ]

    class _INPUT_UNION(ctypes.Union):
        _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT), ("hi", HARDWAREINPUT)]

    class INPUT(ctypes.Structure):
        _anonymous_ = ("_input",)
        _fields_ = [("type", wintypes.DWORD), ("_input", _INPUT_UNION)]

    NAMED_VK = {
        "enter": (0x0D, False),
        "esc": (0x1B, False),
        "backspace": (0x08, False),
        "tab": (0x09, False),
        "space": (0x20, False),
        "up": (0x26, True),
        "down": (0x28, True),
        "left": (0x25, True),
        "right": (0x27, True),
        "home": (0xAC, True),
        "browser_back": (0xA6, True),
        "menu": (0x5D, True),
        "page_up": (0x21, True),
        "page_down": (0x22, True),
        "f5": (0x74, False),
        "f11": (0x7A, False),
        "volume_up": (0xAF, True),
        "volume_down": (0xAE, True),
        "volume_mute": (0xAD, True),
        "media_play_pause": (0xB3, True),
        "media_next": (0xB0, True),
        "media_previous": (0xB1, True),
        "media_stop": (0xB2, True),
    }

    MOD_VK = [
        (MOD_CTRL, 0x11, False),
        (MOD_SHIFT, 0x10, False),
        (MOD_ALT, 0x12, False),
        (MOD_META, 0x5B, True),
    ]

    def send_inputs(items):
        if not items:
            return
        arr = (INPUT * len(items))(*items)
        user32.SendInput(len(items), arr, ctypes.sizeof(INPUT))

    def mouse_input(flags: int, dx: int = 0, dy: int = 0, data: int = 0) -> INPUT:
        inp = INPUT()
        inp.type = INPUT_MOUSE
        inp.mi = MOUSEINPUT(dx=dx, dy=dy, mouseData=ctypes.c_uint32(data).value, dwFlags=flags, time=0, dwExtraInfo=0)
        return inp

    def vk_input(vk: int, key_up: bool = False, extended: bool = False) -> INPUT:
        flags = (KEYEVENTF_KEYUP if key_up else 0) | (KEYEVENTF_EXTENDEDKEY if extended else 0)
        inp = INPUT()
        inp.type = INPUT_KEYBOARD
        inp.ki = KEYBDINPUT(wVk=vk, wScan=0, dwFlags=flags, time=0, dwExtraInfo=0)
        return inp

    def unicode_input(code_unit: int, key_up: bool = False) -> INPUT:
        flags = KEYEVENTF_UNICODE | (KEYEVENTF_KEYUP if key_up else 0)
        inp = INPUT()
        inp.type = INPUT_KEYBOARD
        inp.ki = KEYBDINPUT(wVk=0, wScan=code_unit, dwFlags=flags, time=0, dwExtraInfo=0)
        return inp

    def usage_to_vk(usage: int):
        if 0x04 <= usage <= 0x1D:
            return (0x41 + (usage - 0x04), False)
        if 0x1E <= usage <= 0x26:
            return (0x31 + (usage - 0x1E), False)
        if usage == 0x27:
            return (0x30, False)
        if usage in HID_SPECIAL_VK:
            _, vk, ext = HID_SPECIAL_VK[usage]
            return (vk, ext)
        if usage in HID_PUNCTUATION:
            _, vk, _ = HID_PUNCTUATION[usage]
            return (vk, False)
        return None

    class WindowsBackend:
        def __init__(self):
            self._held_buttons = 0
            self._held_vks = []

        def move_mouse(self, dx: int, dy: int):
            send_inputs([mouse_input(MOUSEEVENTF_MOVE, dx=int(dx), dy=int(dy))])

        def mouse_down(self, buttons: int):
            flags = 0
            if buttons & MOUSE_LEFT:
                flags |= MOUSEEVENTF_LEFTDOWN
            if buttons & MOUSE_RIGHT:
                flags |= MOUSEEVENTF_RIGHTDOWN
            if buttons & MOUSE_MIDDLE:
                flags |= MOUSEEVENTF_MIDDLEDOWN
            if flags:
                self._held_buttons |= buttons
                send_inputs([mouse_input(flags)])

        def mouse_up(self, buttons: int):
            target = buttons if buttons else self._held_buttons
            flags = 0
            if target & MOUSE_LEFT:
                flags |= MOUSEEVENTF_LEFTUP
            if target & MOUSE_RIGHT:
                flags |= MOUSEEVENTF_RIGHTUP
            if target & MOUSE_MIDDLE:
                flags |= MOUSEEVENTF_MIDDLEUP
            self._held_buttons &= ~target
            if flags:
                send_inputs([mouse_input(flags)])

        def mouse_click(self, buttons: int):
            self.mouse_down(buttons)
            self.mouse_up(buttons)

        def mouse_scroll(self, delta: int):
            if delta == 0:
                return
            send_inputs([mouse_input(MOUSEEVENTF_WHEEL, data=int(delta) * WHEEL_DELTA)])

        def send_combo(self, modifiers: int, usage: int):
            downs = []
            ups = []
            for bit, mvk, ext in MOD_VK:
                if modifiers & bit:
                    downs.append(vk_input(mvk, key_up=False, extended=ext))
                    ups.insert(0, vk_input(mvk, key_up=True, extended=ext))
            if usage != 0:
                resolved = usage_to_vk(usage)
                if resolved:
                    vk, ext = resolved
                    downs.append(vk_input(vk, key_up=False, extended=ext))
                    ups.insert(0, vk_input(vk, key_up=True, extended=ext))
            send_inputs(downs + ups)

        def key_down(self, modifiers: int, usage: int):
            downs = []
            for bit, mvk, ext in MOD_VK:
                if modifiers & bit:
                    downs.append(vk_input(mvk, key_up=False, extended=ext))
                    self._held_vks.append((mvk, ext))
            if usage != 0:
                resolved = usage_to_vk(usage)
                if resolved:
                    vk, ext = resolved
                    downs.append(vk_input(vk, key_up=False, extended=ext))
                    self._held_vks.append((vk, ext))
            send_inputs(downs)

        def release_all(self):
            if not self._held_vks:
                return
            ups = [vk_input(vk, key_up=True, extended=ext) for vk, ext in reversed(self._held_vks)]
            self._held_vks.clear()
            send_inputs(ups)

        def send_text(self, text: str, modifiers: int = 0):
            if not text:
                return
            if modifiers & (MOD_CTRL | MOD_ALT | MOD_META):
                ch = text[0].lower()
                if "a" <= ch <= "z":
                    self.send_combo(modifiers, 0x04 + (ord(ch) - ord("a")))
                    return
                if "1" <= ch <= "9":
                    self.send_combo(modifiers, 0x1E + (ord(ch) - ord("1")))
                    return
                if ch == "0":
                    self.send_combo(modifiers, 0x27)
                    return
            items = []
            for ch in text:
                if ch == "\n":
                    items.append(vk_input(0x0D, False))
                    items.append(vk_input(0x0D, True))
                    continue
                utf16 = ch.encode("utf-16-le")
                for idx in range(0, len(utf16), 2):
                    cu = int.from_bytes(utf16[idx : idx + 2], "little")
                    items.append(unicode_input(cu, False))
                    items.append(unicode_input(cu, True))
            send_inputs(items)

        def send_named_key(self, name: str):
            resolved = NAMED_VK.get(name)
            if resolved:
                vk, ext = resolved
                send_inputs([vk_input(vk, False, ext), vk_input(vk, True, ext)])

    return WindowsBackend()


def _create_pynput_backend():
    try:
        from pynput.keyboard import Controller as KbController, Key
        from pynput.mouse import Button, Controller as MouseController
    except ImportError as exc:
        raise RuntimeError(
            "Missing dependency 'pynput'. Install once with: pip install pynput"
        ) from exc

    kb = KbController()
    mouse = MouseController()

    SPECIAL_KEYS = {
        "enter": Key.enter,
        "esc": Key.esc,
        "backspace": Key.backspace,
        "tab": Key.tab,
        "space": Key.space,
        "caps_lock": Key.caps_lock,
        "page_up": Key.page_up,
        "delete": Key.delete,
        "page_down": Key.page_down,
        "right": Key.right,
        "left": Key.left,
        "down": Key.down,
        "up": Key.up,
        "home": Key.home,
        "menu": Key.menu,
        "f1": Key.f1,
        "f2": Key.f2,
        "f3": Key.f3,
        "f4": Key.f4,
        "f5": Key.f5,
        "f6": Key.f6,
        "f7": Key.f7,
        "f8": Key.f8,
        "f9": Key.f9,
        "f10": Key.f10,
        "f11": Key.f11,
        "f12": Key.f12,
        "volume_up": getattr(Key, "media_volume_up", Key.up),
        "volume_down": getattr(Key, "media_volume_down", Key.down),
        "volume_mute": getattr(Key, "media_volume_mute", Key.esc),
        "media_play_pause": getattr(Key, "media_play_pause", Key.space),
        "media_next": getattr(Key, "media_next", Key.right),
        "media_previous": getattr(Key, "media_previous", Key.left),
        "media_stop": getattr(Key, "media_stop", Key.space),
        "browser_back": Key.esc,
    }

    def usage_to_pynput(usage: int):
        if 0x04 <= usage <= 0x1D:
            return chr(ord("a") + (usage - 0x04))
        if 0x1E <= usage <= 0x26:
            return chr(ord("1") + (usage - 0x1E))
        if usage == 0x27:
            return "0"
        if usage in HID_PUNCTUATION:
            return HID_PUNCTUATION[usage][0]
        if usage in HID_SPECIAL_VK:
            return SPECIAL_KEYS.get(HID_SPECIAL_VK[usage][0])
        return None

    def mod_keys(modifiers: int):
        mods = []
        if modifiers & MOD_CTRL:
            mods.append(Key.ctrl)
        if modifiers & MOD_SHIFT:
            mods.append(Key.shift)
        if modifiers & MOD_ALT:
            mods.append(Key.alt)
        if modifiers & MOD_META:
            mods.append(Key.cmd)
        return mods

    class PynputBackend:
        def __init__(self):
            self._held = []
            self._held_buttons = 0

        def move_mouse(self, dx: int, dy: int):
            mouse.move(int(dx), int(dy))

        def mouse_down(self, buttons: int):
            self._held_buttons |= buttons
            if buttons & MOUSE_LEFT:
                mouse.press(Button.left)
            if buttons & MOUSE_RIGHT:
                mouse.press(Button.right)
            if buttons & MOUSE_MIDDLE:
                mouse.press(Button.middle)

        def mouse_up(self, buttons: int):
            target = buttons if buttons else self._held_buttons
            self._held_buttons &= ~target
            if target & MOUSE_LEFT:
                mouse.release(Button.left)
            if target & MOUSE_RIGHT:
                mouse.release(Button.right)
            if target & MOUSE_MIDDLE:
                mouse.release(Button.middle)

        def mouse_click(self, buttons: int):
            if buttons & MOUSE_LEFT:
                mouse.click(Button.left)
            if buttons & MOUSE_RIGHT:
                mouse.click(Button.right)
            if buttons & MOUSE_MIDDLE:
                mouse.click(Button.middle)

        def mouse_scroll(self, delta: int):
            if delta != 0:
                mouse.scroll(0, int(delta))

        def send_combo(self, modifiers: int, usage: int):
            mods = mod_keys(modifiers)
            key = usage_to_pynput(usage) if usage else None
            for m in mods:
                kb.press(m)
            if key is not None:
                kb.press(key)
                kb.release(key)
            for m in reversed(mods):
                kb.release(m)

        def key_down(self, modifiers: int, usage: int):
            for m in mod_keys(modifiers):
                kb.press(m)
                self._held.append(m)
            if usage:
                key = usage_to_pynput(usage)
                if key is not None:
                    kb.press(key)
                    self._held.append(key)

        def release_all(self):
            for k in reversed(self._held):
                try:
                    kb.release(k)
                except Exception:
                    pass
            self._held.clear()

        def send_text(self, text: str, modifiers: int = 0):
            if not text:
                return
            mods = mod_keys(modifiers & ~MOD_SHIFT)
            if mods:
                for m in mods:
                    kb.press(m)
                kb.type(text)
                for m in reversed(mods):
                    kb.release(m)
            else:
                kb.type(text)

        def send_named_key(self, name: str):
            key = SPECIAL_KEYS.get(name)
            if key is not None:
                kb.press(key)
                kb.release(key)

    return PynputBackend()


def create_backend(dry_run: bool = False):
    if dry_run:
        return DryRunBackend()
    if detect_platform() == "windows":
        try:
            return _create_windows_backend()
        except Exception:
            return _create_pynput_backend()
    return _create_pynput_backend()


def _safe_int(val, default: int = 0) -> int:
    try:
        if isinstance(val, float) and not math.isfinite(val):
            return default
        if isinstance(val, str):
            f = float(val)
            if not math.isfinite(f):
                return default
            return int(f)
        return int(val)
    except (TypeError, ValueError, OverflowError):
        return default


def dispatch_input_message(msg: dict, backend):
    msg_type = msg.get("type", "")
    if msg_type == "mouse_move":
        backend.move_mouse(_safe_int(msg.get("dx"), 0), _safe_int(msg.get("dy"), 0))
    elif msg_type == "mouse_click":
        backend.mouse_click(_safe_int(msg.get("buttons"), MOUSE_LEFT))
    elif msg_type == "mouse_down":
        backend.mouse_down(_safe_int(msg.get("buttons"), MOUSE_LEFT))
    elif msg_type == "mouse_up":
        backend.mouse_up(_safe_int(msg.get("buttons"), 0))
    elif msg_type == "mouse_drag":
        backend.move_mouse(_safe_int(msg.get("dx"), 0), _safe_int(msg.get("dy"), 0))
    elif msg_type == "mouse_scroll":
        backend.mouse_scroll(_safe_int(msg.get("delta"), 0))
    elif msg_type == "combo":
        backend.send_combo(_safe_int(msg.get("modifiers"), 0), _safe_int(msg.get("usage"), 0))
    elif msg_type == "key_down":
        backend.key_down(_safe_int(msg.get("modifiers"), 0), _safe_int(msg.get("usage"), 0))
    elif msg_type == "release_all":
        backend.release_all()
    elif msg_type == "char":
        ch = str(msg.get("char", ""))
        mods = _safe_int(msg.get("modifiers"), 0)
        if ch:
            backend.send_text(ch, mods)
    elif msg_type == "text":
        txt = str(msg.get("text", ""))
        if txt:
            backend.send_text(txt, 0)
    elif msg_type == "pc_key":
        pc_key = str(msg.get("pcKey", ""))
        if pc_key == "BRIGHTNESS_UP":
            _adjust_pc_brightness(10)
        elif pc_key == "BRIGHTNESS_DOWN":
            _adjust_pc_brightness(-10)
        elif pc_key in PC_KEY_MAP:
            mods, usage = PC_KEY_MAP[pc_key]
            backend.send_combo(mods, usage)
    elif msg_type == "key":
        rkey = str(msg.get("key", ""))
        if rkey in REMOTE_KEY_SPECIAL:
            backend.send_named_key(REMOTE_KEY_SPECIAL[rkey])
        elif rkey.startswith("DIGIT_"):
            digit = rkey.replace("DIGIT_", "", 1)
            if len(digit) == 1 and digit.isdigit():
                backend.send_text(digit, 0)


def _adjust_pc_brightness(delta: int) -> None:
    """Adjusts laptop/display brightness by delta (-100..100) without blocking input."""
    if sys.platform != "win32":
        return

    def _run():
        try:
            ps = (
                "$b = (Get-WmiObject -Namespace root/WMI -Class WmiMonitorBrightness | Select-Object -First 1).CurrentBrightness; "
                f"if ($null -ne $b) {{ $n = [Math]::Max(5, [Math]::Min(100, [int]$b + ({int(delta)}))); "
                "(Get-WmiObject -Namespace root/WMI -Class WmiMonitorBrightnessMethods).WmiSetBrightness(1, $n) | Out-Null }"
            )
            subprocess.Popen(
                ["powershell", "-NoProfile", "-WindowStyle", "Hidden", "-Command", ps],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
        except Exception:
            pass

    threading.Thread(target=_run, daemon=True).start()


# ---- R4 Clipboard, Screenshot & File Transfer Helpers ----

def sanitize_filename(raw: str) -> str:
    base = str(raw or "").replace("\\", "/").split("/")[-1].replace("\x00", "").strip()
    cleaned = "".join("_" if (ord(ch) < 32 or ch in '<>:"/\\|?*') else ch for ch in base).strip(". ")
    if not cleaned or cleaned in (".", ".."):
        return "deckora_file"
    return cleaned[:180]


def _encode_image_within_limit(pil_img, max_bytes: int = MAX_CLIPBOARD_IMAGE_BYTES) -> tuple[str, bytes] | None:
    img = pil_img.convert("RGB")
    w, h = img.size
    if max(w, h) > 1280:
        scale = 1280.0 / float(max(w, h))
        img = img.resize((max(1, int(w * scale)), max(1, int(h * scale))))
    for _attempt in range(3):
        for quality in (82, 68, 54, 40):
            buf = io.BytesIO()
            img.save(buf, format="JPEG", quality=quality)
            data = buf.getvalue()
            if len(data) <= max_bytes:
                return "image/jpeg", data
        nw = max(64, int(img.width * 0.72))
        nh = max(64, int(img.height * 0.72))
        img = img.resize((nw, nh))
    buf = io.BytesIO()
    img.save(buf, format="JPEG", quality=30)
    data = buf.getvalue()
    if len(data) <= max_bytes:
        return "image/jpeg", data
    return None


class PcClipboardHelper:
    """Cross-platform clipboard & screenshot helper using Windows stdlib ctypes (or dry-run memory)."""

    def __init__(self, dry_run: bool = False, screenshot_provider=None):
        self.dry_run = bool(dry_run)
        self._screenshot_provider = screenshot_provider
        self._last_text = ""
        self._last_image_mime = "image/jpeg"
        self._last_image_bytes = b""

    def _win_set_clipboard_text(self, text: str) -> bool:
        if detect_platform() != "windows" or wintypes is None:
            return False
        CF_UNICODETEXT = 13
        GMEM_MOVEABLE = 0x0002
        user32 = ctypes.WinDLL("user32", use_last_error=True)
        kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)

        user32.OpenClipboard.argtypes = [wintypes.HWND]
        user32.OpenClipboard.restype = wintypes.BOOL
        user32.EmptyClipboard.argtypes = []
        user32.EmptyClipboard.restype = wintypes.BOOL
        user32.SetClipboardData.argtypes = [wintypes.UINT, wintypes.HANDLE]
        user32.SetClipboardData.restype = wintypes.HANDLE
        user32.CloseClipboard.argtypes = []
        user32.CloseClipboard.restype = wintypes.BOOL

        kernel32.GlobalAlloc.argtypes = [wintypes.UINT, ctypes.c_size_t]
        kernel32.GlobalAlloc.restype = wintypes.HGLOBAL
        kernel32.GlobalLock.argtypes = [wintypes.HGLOBAL]
        kernel32.GlobalLock.restype = ctypes.c_void_p
        kernel32.GlobalUnlock.argtypes = [wintypes.HGLOBAL]
        kernel32.GlobalUnlock.restype = wintypes.BOOL
        kernel32.GlobalFree.argtypes = [wintypes.HGLOBAL]
        kernel32.GlobalFree.restype = wintypes.HGLOBAL

        encoded = (text + "\0").encode("utf-16-le")
        hmem = kernel32.GlobalAlloc(GMEM_MOVEABLE, len(encoded))
        if not hmem:
            return False
        ptr = kernel32.GlobalLock(hmem)
        if not ptr:
            kernel32.GlobalFree(hmem)
            return False
        try:
            ctypes.memmove(ptr, encoded, len(encoded))
        finally:
            kernel32.GlobalUnlock(hmem)

        if not user32.OpenClipboard(None):
            kernel32.GlobalFree(hmem)
            return False
        try:
            user32.EmptyClipboard()
            if not user32.SetClipboardData(CF_UNICODETEXT, hmem):
                kernel32.GlobalFree(hmem)
                return False
            return True
        finally:
            user32.CloseClipboard()

    def _win_get_clipboard_text(self) -> str | None:
        if detect_platform() != "windows" or wintypes is None:
            return None
        CF_UNICODETEXT = 13
        user32 = ctypes.WinDLL("user32", use_last_error=True)
        kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)

        user32.IsClipboardFormatAvailable.argtypes = [wintypes.UINT]
        user32.IsClipboardFormatAvailable.restype = wintypes.BOOL
        user32.OpenClipboard.argtypes = [wintypes.HWND]
        user32.OpenClipboard.restype = wintypes.BOOL
        user32.GetClipboardData.argtypes = [wintypes.UINT]
        user32.GetClipboardData.restype = wintypes.HANDLE
        user32.CloseClipboard.argtypes = []
        user32.CloseClipboard.restype = wintypes.BOOL
        kernel32.GlobalLock.argtypes = [wintypes.HGLOBAL]
        kernel32.GlobalLock.restype = ctypes.c_void_p
        kernel32.GlobalUnlock.argtypes = [wintypes.HGLOBAL]
        kernel32.GlobalUnlock.restype = wintypes.BOOL

        if not user32.IsClipboardFormatAvailable(CF_UNICODETEXT):
            return None
        if not user32.OpenClipboard(None):
            return None
        try:
            handle = user32.GetClipboardData(CF_UNICODETEXT)
            if not handle:
                return None
            ptr = kernel32.GlobalLock(handle)
            if not ptr:
                return None
            try:
                return ctypes.wstring_at(ptr)
            finally:
                kernel32.GlobalUnlock(handle)
        finally:
            user32.CloseClipboard()

    def _win_set_clipboard_image(self, img_bytes: bytes) -> bool:
        if not img_bytes or detect_platform() != "windows" or self.dry_run:
            return False
        try:
            from PIL import Image  # type: ignore

            img = Image.open(io.BytesIO(img_bytes)).convert("RGB")
            bmp_out = io.BytesIO()
            img.save(bmp_out, "BMP")
            dib_data = bmp_out.getvalue()[14:]  # Strip 14-byte BMP file header -> CF_DIB
        except Exception:
            return False
        CF_DIB = 8
        GMEM_MOVEABLE = 0x0002
        user32 = ctypes.windll.user32
        kernel32 = ctypes.windll.kernel32
        kernel32.GlobalAlloc.argtypes = [wintypes.UINT, ctypes.c_size_t]
        kernel32.GlobalAlloc.restype = ctypes.c_void_p
        kernel32.GlobalLock.argtypes = [ctypes.c_void_p]
        kernel32.GlobalLock.restype = ctypes.c_void_p
        kernel32.GlobalUnlock.argtypes = [ctypes.c_void_p]
        user32.SetClipboardData.argtypes = [wintypes.UINT, ctypes.c_void_p]
        user32.SetClipboardData.restype = ctypes.c_void_p
        if not user32.OpenClipboard(0):
            return False
        try:
            user32.EmptyClipboard()
            hmem = kernel32.GlobalAlloc(GMEM_MOVEABLE, len(dib_data))
            if not hmem:
                return False
            ptr = kernel32.GlobalLock(hmem)
            if not ptr:
                return False
            try:
                ctypes.memmove(ptr, dib_data, len(dib_data))
            finally:
                kernel32.GlobalUnlock(hmem)
            user32.SetClipboardData(CF_DIB, hmem)
            return True
        except Exception:
            return False
        finally:
            user32.CloseClipboard()

    def _remember_synced_hash(self, raw_bytes: bytes) -> str:
        digest = hashlib.sha256(raw_bytes).hexdigest()
        self._last_synced_hash = digest
        return digest

    def poll_pc_clipboard_change(self) -> dict | None:
        """
        Checks Windows clipboard sequence number and returns a `clipboard_data` message
        when the user copied new text or a screenshot on this PC (skipping phone-origin echoes).
        """
        if self.dry_run or detect_platform() != "windows":
            return None
        try:
            seq = int(ctypes.windll.user32.GetClipboardSequenceNumber())
        except Exception:
            return None
        last_seq = getattr(self, "_last_clip_seq", -1)
        if seq == last_seq:
            return None
        self._last_clip_seq = seq
        if last_seq == -1:
            return None
        ts = int(time.time() * 1000)
        last_hash = getattr(self, "_last_synced_hash", "")

        # 1. Check copied screenshot / image first
        try:
            from PIL import ImageGrab  # type: ignore

            clip_img = ImageGrab.grabclipboard()
            if clip_img is not None and hasattr(clip_img, "convert"):
                encoded = _encode_image_within_limit(clip_img)
                if encoded is not None:
                    mime, data = encoded
                    digest = hashlib.sha256(data).hexdigest()
                    if digest == last_hash:
                        return None
                    self._last_synced_hash = digest
                    self._last_image_mime = mime
                    self._last_image_bytes = data
                    return {
                        "type": "clipboard_data",
                        "ok": True,
                        "mime": mime,
                        "text": "",
                        "imageBase64": base64.b64encode(data).decode("ascii"),
                        "source": "pc",
                        "timestampMs": ts,
                        "error": "",
                    }
        except Exception:
            pass

        # 2. Check copied text
        text = self._win_get_clipboard_text()
        if text:
            digest = hashlib.sha256(text.encode("utf-8", errors="ignore")).hexdigest()
            if digest == last_hash:
                return None
            self._last_synced_hash = digest
            self._last_text = text
            return {
                "type": "clipboard_data",
                "ok": True,
                "mime": "text/plain",
                "text": text,
                "imageBase64": "",
                "source": "pc",
                "timestampMs": ts,
                "error": "",
            }
        return None

    def set_clipboard(self, msg: dict) -> dict:
        mime = str(msg.get("mime", "text/plain")).strip().lower()
        if mime == "text/plain":
            raw_text = msg.get("text", "")
            text = "" if raw_text is None else str(raw_text)
            self._last_text = text
            self._remember_synced_hash(text.encode("utf-8", errors="ignore"))
            if not self.dry_run and detect_platform() == "windows":
                self._win_set_clipboard_text(text)
                try:
                    self._last_clip_seq = int(ctypes.windll.user32.GetClipboardSequenceNumber())
                except Exception:
                    pass
            return {
                "type": "command_result",
                "ok": True,
                "action": "clipboard_set",
                "message": "PC clipboard updated",
            }
        if mime in ("image/jpeg", "image/png"):
            raw_b64 = str(msg.get("imageBase64", "")).replace("\r", "").replace("\n", "").strip()
            if len(raw_b64) > MAX_CLIPBOARD_IMAGE_BASE64_CHARS:
                return {
                    "type": "command_result",
                    "ok": False,
                    "action": "clipboard_set",
                    "message": "Image payload exceeds frame limit",
                }
            try:
                img_bytes = base64.b64decode(raw_b64, validate=True) if raw_b64 else b""
            except Exception:
                return {
                    "type": "command_result",
                    "ok": False,
                    "action": "clipboard_set",
                    "message": "Invalid base64 image",
                }
            if len(img_bytes) > MAX_CLIPBOARD_IMAGE_BYTES:
                return {
                    "type": "command_result",
                    "ok": False,
                    "action": "clipboard_set",
                    "message": "Image exceeds 144 KB frame cap",
                }
            self._last_image_mime = mime
            self._last_image_bytes = img_bytes
            self._remember_synced_hash(img_bytes)
            wrote_os = self._win_set_clipboard_image(img_bytes)
            if wrote_os:
                try:
                    self._last_clip_seq = int(ctypes.windll.user32.GetClipboardSequenceNumber())
                except Exception:
                    pass
            return {
                "type": "command_result",
                "ok": True,
                "action": "clipboard_set",
                "message": "Image copied to PC clipboard" if wrote_os else "Image stored on PC clipboard receiver",
            }
        return {
            "type": "command_result",
            "ok": False,
            "action": "clipboard_set",
            "message": f"Unsupported clipboard mime: {mime}",
        }

    def get_clipboard(self, kind: str = "any") -> dict:
        norm = str(kind or "any").strip().lower()
        ts = int(time.time() * 1000)

        if norm in ("image", "any") and not self.dry_run:
            try:
                from PIL import ImageGrab  # type: ignore
                clip_img = ImageGrab.grabclipboard()
                if clip_img is not None and hasattr(clip_img, "convert"):
                    encoded = _encode_image_within_limit(clip_img)
                    if encoded is not None:
                        mime, data = encoded
                        return {
                            "type": "clipboard_data",
                            "ok": True,
                            "mime": mime,
                            "text": "",
                            "imageBase64": base64.b64encode(data).decode("ascii"),
                            "source": "pc",
                            "timestampMs": ts,
                            "error": "",
                        }
            except Exception:
                pass

        if norm in ("image", "any") and self._last_image_bytes:
            return {
                "type": "clipboard_data",
                "ok": True,
                "mime": self._last_image_mime,
                "text": "",
                "imageBase64": base64.b64encode(self._last_image_bytes).decode("ascii"),
                "source": "pc",
                "timestampMs": ts,
                "error": "",
            }

        if norm in ("text", "any"):
            text = self._last_text
            if not self.dry_run and detect_platform() == "windows":
                os_text = self._win_get_clipboard_text()
                if os_text is not None:
                    text = os_text
            if text:
                return {
                    "type": "clipboard_data",
                    "ok": True,
                    "mime": "text/plain",
                    "text": text,
                    "imageBase64": "",
                    "source": "pc",
                    "timestampMs": ts,
                    "error": "",
                }

        return {
            "type": "clipboard_data",
            "ok": False,
            "mime": "text/plain",
            "text": "",
            "imageBase64": "",
            "source": "pc",
            "timestampMs": ts,
            "error": "PC clipboard is empty",
        }

    def capture_screenshot(self) -> dict:
        ts = int(time.time() * 1000)
        if self._screenshot_provider is not None:
            try:
                res = self._screenshot_provider()
                if isinstance(res, dict):
                    return res
                if isinstance(res, tuple) and len(res) == 2:
                    mime, raw = res
                    if len(raw) <= MAX_CLIPBOARD_IMAGE_BYTES:
                        return {
                            "type": "clipboard_data",
                            "ok": True,
                            "mime": str(mime),
                            "text": "",
                            "imageBase64": base64.b64encode(raw).decode("ascii"),
                            "source": "pc_screenshot",
                            "timestampMs": ts,
                            "error": "",
                        }
            except Exception as exc:
                return {
                    "type": "clipboard_data",
                    "ok": False,
                    "mime": "image/jpeg",
                    "text": "",
                    "imageBase64": "",
                    "source": "pc_screenshot",
                    "timestampMs": ts,
                    "error": f"Screenshot failed: {exc}",
                }

        if self.dry_run:
            if self._last_image_bytes:
                return {
                    "type": "clipboard_data",
                    "ok": True,
                    "mime": self._last_image_mime,
                    "text": "",
                    "imageBase64": base64.b64encode(self._last_image_bytes).decode("ascii"),
                    "source": "pc_screenshot",
                    "timestampMs": ts,
                    "error": "",
                }
            return {
                "type": "clipboard_data",
                "ok": False,
                "mime": "image/jpeg",
                "text": "",
                "imageBase64": "",
                "source": "pc_screenshot",
                "timestampMs": ts,
                "error": "No screenshot available in dry-run mode",
            }

        try:
            from PIL import ImageGrab  # type: ignore
            shot = ImageGrab.grab()
            encoded = _encode_image_within_limit(shot)
            if encoded is not None:
                mime, data = encoded
                return {
                    "type": "clipboard_data",
                    "ok": True,
                    "mime": mime,
                    "text": "",
                    "imageBase64": base64.b64encode(data).decode("ascii"),
                    "source": "pc_screenshot",
                    "timestampMs": ts,
                    "error": "",
                }
        except Exception:
            pass

        return {
            "type": "clipboard_data",
            "ok": False,
            "mime": "image/jpeg",
            "text": "",
            "imageBase64": "",
            "source": "pc_screenshot",
            "timestampMs": ts,
            "error": "Install Pillow (pip install pillow) or use Web Hub /clipboard Ctrl+V to paste full-res screenshots.",
        }


# ---- R6 Allowlisted PC App Launcher ----

@dataclass
class PcAppEntry:
    id: str
    name: str
    category: str
    source: str
    executable: str
    args: list[str] = field(default_factory=list)

    def to_wire(self) -> dict:
        return {
            "id": self.id,
            "name": self.name,
            "category": self.category,
            "source": self.source,
        }


_BUILTIN_APPS_SPEC = [
    ("notepad", "Notepad", "Utilities", ["notepad.exe"]),
    ("calc", "Calculator", "Utilities", ["calc.exe"]),
    ("explorer", "File Explorer", "System", ["explorer.exe"]),
    ("cmd", "Command Prompt", "System", ["cmd.exe"]),
    ("powershell", "PowerShell", "System", ["powershell.exe"]),
    ("taskmgr", "Task Manager", "System", ["taskmgr.exe"]),
    (
        "msedge",
        "Microsoft Edge",
        "Browser",
        [
            "msedge.exe",
            r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
            r"C:\Program Files\Microsoft\Edge\Application\msedge.exe",
        ],
    ),
    (
        "chrome",
        "Google Chrome",
        "Browser",
        [
            "chrome.exe",
            r"C:\Program Files\Google\Chrome\Application\chrome.exe",
            r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe",
        ],
    ),
    (
        "firefox",
        "Mozilla Firefox",
        "Browser",
        [
            "firefox.exe",
            r"C:\Program Files\Mozilla Firefox\firefox.exe",
            r"C:\Program Files (x86)\Mozilla Firefox\firefox.exe",
        ],
    ),
    (
        "vlc",
        "VLC Media Player",
        "Media",
        [
            "vlc.exe",
            r"C:\Program Files\VideoLAN\VLC\vlc.exe",
            r"C:\Program Files (x86)\VideoLAN\VLC\vlc.exe",
        ],
    ),
    (
        "spotify",
        "Spotify",
        "Media",
        [
            "spotify.exe",
            os.path.expandvars(r"%APPDATA%\Spotify\Spotify.exe"),
        ],
    ),
    (
        "powerpnt",
        "PowerPoint",
        "Office",
        [
            "powerpnt.exe",
            r"C:\Program Files\Microsoft Office\root\Office16\POWERPNT.EXE",
            r"C:\Program Files (x86)\Microsoft Office\root\Office16\POWERPNT.EXE",
        ],
    ),
    (
        "winword",
        "Word",
        "Office",
        [
            "winword.exe",
            r"C:\Program Files\Microsoft Office\root\Office16\WINWORD.EXE",
        ],
    ),
    (
        "excel",
        "Excel",
        "Office",
        [
            "excel.exe",
            r"C:\Program Files\Microsoft Office\root\Office16\EXCEL.EXE",
        ],
    ),
    (
        "obs64",
        "OBS Studio",
        "Media",
        [
            "obs64.exe",
            r"C:\Program Files\obs-studio\bin\64bit\obs64.exe",
        ],
    ),
    (
        "code",
        "VS Code",
        "Dev",
        [
            "code.exe",
            "Code.exe",
            os.path.expandvars(r"%LOCALAPPDATA%\Programs\Microsoft VS Code\Code.exe"),
        ],
    ),
]


class PcAppCatalog:
    """Strict allowlist-only PC app catalog (built-ins + Start Menu .lnk + ~/.tvremote/apps.json)."""

    def __init__(
        self,
        apps_json_path: Path | None = None,
        scan_system: bool = True,
        spawner=None,
    ):
        self.apps_json_path = Path(apps_json_path) if apps_json_path else (pc_qr.DEFAULT_CONFIG_DIR / "apps.json")
        self.scan_system = scan_system
        self._spawner = spawner
        self._entries: dict[str, PcAppEntry] = {}
        self.reload()

    def reload(self) -> None:
        entries: dict[str, PcAppEntry] = {}
        is_win = detect_platform() == "windows"

        if self.scan_system and is_win:
            for app_id, name, category, candidates in _BUILTIN_APPS_SPEC:
                resolved = self._resolve_candidate(candidates)
                if resolved:
                    entries[app_id] = PcAppEntry(
                        id=app_id,
                        name=name,
                        category=category,
                        source="builtin",
                        executable=resolved,
                    )
            for entry in self._discover_start_menu_shortcuts():
                entries.setdefault(entry.id, entry)

        for entry in self._load_user_apps():
            entries[entry.id] = entry

        self._entries = entries

    def _resolve_candidate(self, candidates: list[str]) -> str | None:
        for cand in candidates:
            if not cand or "%" in cand:
                continue
            if os.path.isabs(cand):
                if os.path.isfile(cand):
                    return cand
            else:
                found = shutil.which(cand)
                if found:
                    return found
        return None

    def _discover_start_menu_shortcuts(self, limit: int = 50) -> list[PcAppEntry]:
        dirs = [
            os.path.expandvars(r"%ProgramData%\Microsoft\Windows\Start Menu\Programs"),
            os.path.expandvars(r"%AppData%\Microsoft\Windows\Start Menu\Programs"),
        ]
        found: list[PcAppEntry] = []
        seen_names: set[str] = set()
        for base_dir in dirs:
            if not base_dir or "%" in base_dir or not os.path.isdir(base_dir):
                continue
            base_real = os.path.realpath(base_dir)
            for root, _subdirs, files in os.walk(base_real):
                for fname in files:
                    if not fname.lower().endswith(".lnk"):
                        continue
                    stem = os.path.splitext(fname)[0].strip()
                    low = stem.lower()
                    if not stem or "uninstall" in low or "readme" in low or "help" in low:
                        continue
                    if low in seen_names:
                        continue
                    full_path = os.path.realpath(os.path.join(root, fname))
                    if not full_path.startswith(base_real):
                        continue
                    slug = re.sub(r"[^a-z0-9]+", "_", low).strip("_")
                    if not slug:
                        continue
                    seen_names.add(low)
                    found.append(
                        PcAppEntry(
                            id=f"lnk_{slug}",
                            name=stem,
                            category="Apps",
                            source="start_menu",
                            executable=full_path,
                        )
                    )
                    if len(found) >= limit:
                        return found
        return found

    def _load_user_apps(self) -> list[PcAppEntry]:
        if not self.apps_json_path.exists():
            return []
        try:
            raw = json.loads(self.apps_json_path.read_text(encoding="utf-8"))
        except Exception:
            return []
        if not isinstance(raw, list):
            return []
        out: list[PcAppEntry] = []
        for item in raw:
            if not isinstance(item, dict):
                continue
            app_id = str(item.get("id", "")).strip()
            name = str(item.get("name", "")).strip()
            exe = str(item.get("path", "") or item.get("executable", "")).strip()
            category = str(item.get("category", "Custom")).strip() or "Custom"
            raw_args = item.get("args", [])
            if not app_id or not name or not exe:
                continue
            if not re.match(r"^[A-Za-z0-9_.-]{1,64}$", app_id):
                continue
            args = [str(a) for a in raw_args] if isinstance(raw_args, list) else []
            out.append(
                PcAppEntry(
                    id=app_id,
                    name=name,
                    category=category,
                    source="custom",
                    executable=exe,
                    args=args,
                )
            )
        return out

    def register_entry(self, entry: PcAppEntry) -> None:
        self._entries[entry.id] = entry

    def list_apps(self) -> list[dict]:
        return [e.to_wire() for e in self._entries.values()]

    def launch(self, app_id: str) -> dict:
        clean_id = (app_id or "").strip()
        if not clean_id or clean_id not in self._entries:
            return {
                "type": "command_result",
                "ok": False,
                "action": "launch_pc_app",
                "message": "App ID is not in the PC allowlist.",
            }
        entry = self._entries[clean_id]
        try:
            if self._spawner is not None:
                self._spawner(entry)
                return {
                    "type": "command_result",
                    "ok": True,
                    "action": "launch_pc_app",
                    "message": f"Launched {entry.name}",
                }
            if entry.executable.lower().endswith(".lnk"):
                if hasattr(os, "startfile"):
                    os.startfile(entry.executable)  # type: ignore[attr-defined]
                else:
                    return {
                        "type": "command_result",
                        "ok": False,
                        "action": "launch_pc_app",
                        "message": "Shortcut launch is only supported on Windows.",
                    }
            else:
                subprocess.Popen([entry.executable, *entry.args], shell=False)
            return {
                "type": "command_result",
                "ok": True,
                "action": "launch_pc_app",
                "message": f"Launched {entry.name}",
            }
        except Exception as exc:
            return {
                "type": "command_result",
                "ok": False,
                "action": "launch_pc_app",
                "message": f"Could not launch {entry.name}: {exc}",
            }


# ---- R6 Power Controls ----

VALID_POWER_ACTIONS = {"lock", "sleep", "restart", "shutdown", "cancel_shutdown"}
CONFIRM_REQUIRED_POWER_ACTIONS = {"sleep", "restart", "shutdown"}


def execute_power_action(
    action: str,
    confirm: bool = False,
    platform_name: str | None = None,
    dry_run: bool = False,
    executor=None,
) -> dict:
    act = (action or "").strip().lower()
    if act not in VALID_POWER_ACTIONS:
        return {
            "type": "command_result",
            "ok": False,
            "action": "power_action",
            "message": f"Unsupported power action: {act}",
        }
    if act in CONFIRM_REQUIRED_POWER_ACTIONS and confirm is not True:
        return {
            "type": "command_result",
            "ok": False,
            "action": "power_action",
            "message": f"Confirmation required for {act}.",
        }

    plat = platform_name if platform_name is not None else detect_platform()
    if plat != "windows":
        return {
            "type": "command_result",
            "ok": False,
            "action": "power_action",
            "message": "Power control is only supported on Windows hosts",
        }

    if executor is not None:
        executor(act)
        return {
            "type": "command_result",
            "ok": True,
            "action": "power_action",
            "message": f"Executed {act}",
        }

    if dry_run:
        return {
            "type": "command_result",
            "ok": True,
            "action": "power_action",
            "message": f"Dry-run executed {act}",
        }

    try:
        if act == "lock":
            windll = getattr(ctypes, "windll", None)
            if windll is None:
                raise OSError("Windows user32 unavailable")
            windll.user32.LockWorkStation()
        elif act == "sleep":
            subprocess.Popen(["rundll32.exe", "powrprof.dll,SetSuspendState", "0,1,0"], shell=False)
        elif act == "restart":
            subprocess.Popen(["shutdown", "/r", "/t", "5"], shell=False)
        elif act == "shutdown":
            subprocess.Popen(["shutdown", "/s", "/t", "5"], shell=False)
        elif act == "cancel_shutdown":
            subprocess.Popen(["shutdown", "/a"], shell=False)
        return {
            "type": "command_result",
            "ok": True,
            "action": "power_action",
            "message": f"Executed {act}",
        }
    except Exception as exc:
        return {
            "type": "command_result",
            "ok": False,
            "action": "power_action",
            "message": f"Power action {act} failed: {exc}",
        }


# ---- R7 Cross-Network Helpers (Cloudflared / UPnP / LAN IP) ----

def detect_lan_ipv4() -> str:
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("8.8.8.8", 80))
            ip = s.getsockname()[0]
            if ip and not ip.startswith("127."):
                return ip
    except OSError:
        pass
    try:
        _, _, addrs = socket.gethostbyname_ex(socket.gethostname())
        for a in addrs:
            if a and not a.startswith("127."):
                return a
    except OSError:
        pass
    return ""


class CloudflaredTunnel:
    """Zero-account Cloudflare Quick Tunnel manager."""

    _URL_RE = re.compile(r"https://[a-zA-Z0-9-]+\.trycloudflare\.com")

    def __init__(self, local_port: int):
        self.local_port = local_port
        self.proc: subprocess.Popen | None = None
        self.public_ws_url: str = ""

    def start(self, timeout_s: float = 15.0) -> str:
        exe = shutil.which("cloudflared")
        if not exe:
            return ""
        creation_flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        self.proc = subprocess.Popen(
            [exe, "tunnel", "--no-autoupdate", "--url", f"http://127.0.0.1:{self.local_port}"],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            creationflags=creation_flags,
        )
        found = threading.Event()

        def reader():
            if not self.proc or not self.proc.stdout:
                return
            for raw in self.proc.stdout:
                line = raw.decode("utf-8", errors="ignore")
                m = self._URL_RE.search(line)
                if m and not self.public_ws_url:
                    self.public_ws_url = "wss://" + m.group(0)[len("https://") :]
                    found.set()

        threading.Thread(target=reader, name="cloudflared-reader", daemon=True).start()
        found.wait(timeout=timeout_s)
        if not self.public_ws_url:
            self.stop()
        return self.public_ws_url

    def stop(self) -> None:
        if self.proc is not None:
            try:
                self.proc.terminate()
            except Exception:
                pass
            self.proc = None


def try_upnp_port_map(internal_ip: str, internal_port: int, external_port: int | None = None) -> str:
    """Best-effort pure-stdlib UPnP IGD AddPortMapping + GetExternalIPAddress."""
    ext_port = external_port or internal_port
    if not internal_ip:
        return ""
    msearch = (
        "M-SEARCH * HTTP/1.1\r\n"
        "HOST: 239.255.255.250:1900\r\n"
        "MAN: \"ssdp:discover\"\r\n"
        "MX: 2\r\n"
        "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n"
    ).encode("ascii")
    location = ""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.settimeout(2.0)
            s.sendto(msearch, ("239.255.255.250", 1900))
            data, _ = s.recvfrom(4096)
            for line in data.decode("iso-8859-1", errors="ignore").split("\r\n"):
                if line.lower().startswith("location:"):
                    location = line.split(":", 1)[1].strip()
                    break
    except OSError:
        return ""

    if not location:
        return ""

    try:
        with urllib.request.urlopen(location, timeout=3.0) as resp:
            desc_xml = resp.read().decode("utf-8", errors="ignore")
        root = ET.fromstring(desc_xml)
        control_url = ""
        service_type = ""
        for svc in root.iter():
            if svc.tag.endswith("service"):
                st = ""
                cu = ""
                for child in svc:
                    if child.tag.endswith("serviceType"):
                        st = (child.text or "").strip()
                    elif child.tag.endswith("controlURL"):
                        cu = (child.text or "").strip()
                if "WANIPConnection" in st or "WANPPPConnection" in st:
                    service_type = st
                    control_url = urllib.parse.urljoin(location, cu)
                    break
        if not control_url or not service_type:
            return ""

        def soap(action_name: str, body_inner: str) -> str:
            envelope = (
                '<?xml version="1.0"?>'
                '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
                's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">'
                "<s:Body>"
                f'<u:{action_name} xmlns:u="{service_type}">{body_inner}</u:{action_name}>'
                "</s:Body></s:Envelope>"
            ).encode("utf-8")
            req = urllib.request.Request(
                control_url,
                data=envelope,
                headers={
                    "Content-Type": 'text/xml; charset="utf-8"',
                    "SOAPAction": f'"{service_type}#{action_name}"',
                },
            )
            with urllib.request.urlopen(req, timeout=3.0) as r:
                return r.read().decode("utf-8", errors="ignore")

        add_body = (
            "<NewRemoteHost></NewRemoteHost>"
            f"<NewExternalPort>{ext_port}</NewExternalPort>"
            "<NewProtocol>TCP</NewProtocol>"
            f"<NewInternalPort>{internal_port}</NewInternalPort>"
            f"<NewInternalClient>{internal_ip}</NewInternalClient>"
            "<NewEnabled>1</NewEnabled>"
            "<NewPortMappingDescription>TvRemote</NewPortMappingDescription>"
            "<NewLeaseDuration>0</NewLeaseDuration>"
        )
        soap("AddPortMapping", add_body)
        ext_resp = soap("GetExternalIPAddress", "")
        ext_root = ET.fromstring(ext_resp)
        for el in ext_root.iter():
            if el.tag.endswith("NewExternalIPAddress") and el.text:
                wan_ip = el.text.strip()
                if wan_ip:
                    return f"tcp://{wan_ip}:{ext_port}"
    except Exception:
        return ""
    return ""


# ---- Client Connection Wrappers (TCP NDJSON + RFC 6455 WS + Relay) ----

class _ClientChannel:
    def __init__(self, send_fn, close_fn, peer_desc: str, is_remote: bool = False):
        self._send_fn = send_fn
        self._close_fn = close_fn
        self.peer_desc = peer_desc
        self.is_remote = is_remote
        self._lock = threading.Lock()
        self.closed = False

    def send_json(self, obj: dict) -> bool:
        if self.closed:
            return False
        payload = json.dumps(obj, separators=(",", ":"))
        with self._lock:
            if self.closed:
                return False
            try:
                self._send_fn(payload)
                return True
            except Exception:
                self.closed = True
                return False

    def close(self) -> None:
        self.closed = True
        try:
            self._close_fn()
        except Exception:
            pass


def _ws_connect_outbound(ws_url: str, timeout: float = 10.0) -> socket.socket:
    """Pure-stdlib RFC 6455 outbound WebSocket client (supports ws:// and wss://)."""
    parsed = urllib.parse.urlparse(ws_url)
    scheme = parsed.scheme.lower()
    if scheme not in ("ws", "wss"):
        raise ValueError(f"Unsupported relay scheme: {scheme}")
    host = parsed.hostname or "127.0.0.1"
    port = parsed.port or (443 if scheme == "wss" else 80)
    path = parsed.path or "/ws"
    if parsed.query:
        path = f"{path}?{parsed.query}"

    raw_sock = socket.create_connection((host, port), timeout=timeout)
    raw_sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    if scheme == "wss":
        try:
            ctx = ssl.create_default_context()
            sock: socket.socket = ctx.wrap_socket(raw_sock, server_hostname=host)
        except Exception:
            raw_sock.close()
            raise
    else:
        sock = raw_sock

    try:
        sec_key = base64.b64encode(os.urandom(16)).decode("ascii")
        host_hdr = f"{host}:{port}" if parsed.port else host
        req = (
            f"GET {path} HTTP/1.1\r\n"
            f"Host: {host_hdr}\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Key: {sec_key}\r\n"
            "Sec-WebSocket-Version: 13\r\n\r\n"
        ).encode("ascii")
        sock.sendall(req)

        buf = bytearray()
        while b"\r\n\r\n" not in buf:
            chunk = sock.recv(4096)
            if not chunk:
                raise ConnectionError("Relay closed during WebSocket handshake")
            buf.extend(chunk)
            if len(buf) > 16384:
                raise ConnectionError("Relay HTTP response too large")

        head = bytes(buf).split(b"\r\n\r\n", 1)[0].decode("iso-8859-1", errors="ignore")
        first_line = head.split("\r\n", 1)[0]
        if " 101 " not in first_line:
            raise ConnectionError(f"Relay handshake failed: {first_line}")
        sock.settimeout(None)
        return sock
    except Exception:
        sock.close()
        raise


def build_relay_urls(relay_url: str, room_id: str, host_token: str) -> tuple[str, str]:
    """Return (host_ws_url, client_ws_url) normalized for ws:// / wss://."""
    norm = pc_qr.normalize_remote_endpoint(relay_url)
    parsed = urllib.parse.urlparse(norm)
    path = parsed.path if parsed.path and parsed.path != "/" else "/ws"
    base = urllib.parse.urlunparse((parsed.scheme, parsed.netloc, path, "", "", ""))
    host_q = urllib.parse.urlencode({"role": "host", "room": room_id, "token": host_token})
    client_q = urllib.parse.urlencode({"role": "client", "room": room_id})
    return f"{base}?{host_q}", f"{base}?{client_q}"


# ---- Main Multiplexed Server ----

class PcInputReceiverServer:
    def __init__(
        self,
        host: str = "0.0.0.0",
        port: int = DEFAULT_INPUT_PORT,
        discovery_port: int = DISCOVERY_PORT,
        pin: str = "",
        backend=None,
        enable_discovery: bool = True,
        tunnel_mode: str = "none",
        relay_url: str = "",
        enable_media_worker: bool | None = None,
        spotlight_headless: bool | None = None,
        app_catalog: PcAppCatalog | None = None,
        dry_run: bool = False,
        power_executor=None,
        receive_dir: Path | None = None,
        screenshot_provider=None,
    ):
        self.host = host
        self.port = port
        self.discovery_port = discovery_port
        self.pin = (pin or "").strip()
        self.tunnel_mode = (tunnel_mode or "none").strip().lower()
        self.relay_url = (relay_url or "").strip()
        self.dry_run = bool(dry_run)
        self.power_executor = power_executor

        # Security guard: require non-empty pairing token whenever tunnel or relay is active
        if (self.tunnel_mode != "none" or self.relay_url) and not self.pin:
            raise ValueError("Non-empty pairing token (--pin) is required when --tunnel or --relay is active.")

        self.backend = backend or create_backend(dry_run=dry_run)
        self.enable_discovery = enable_discovery
        self.pc_name = socket.gethostname() or "TvRemote-PC"
        self.platform_name = detect_platform()
        self._running = threading.Event()
        self._tcp_sock: socket.socket | None = None
        self._udp_sock: socket.socket | None = None
        self.actual_port = port
        self.remote_endpoint = ""

        self._clients_lock = threading.Lock()
        self._clients: set[_ClientChannel] = set()

        self.spotlight = pc_spotlight.SpotlightController(headless=spotlight_headless)
        self.media_helper = pc_media_helper.WindowsMediaHelper(
            backend=self.backend,
            on_push=self.broadcast_message,
            enable_worker=enable_media_worker,
        )
        self.app_catalog = app_catalog or PcAppCatalog(
            scan_system=(not dry_run and "unittest" not in sys.modules),
        )
        self._tunnel: CloudflaredTunnel | None = None
        self._relay_room = secrets.token_urlsafe(9)
        self._relay_host_token = secrets.token_urlsafe(16)
        self.clipboard = PcClipboardHelper(
            dry_run=self.dry_run,
            screenshot_provider=screenshot_provider,
        )
        self.receive_dir = Path(receive_dir) if receive_dir else (pc_qr.DEFAULT_CONFIG_DIR / "received")
        self._transfers_lock = threading.Lock()
        self._pending_transfers: dict[str, dict] = {}
        self.auto_clipboard_sync: bool = True

    def start(self):
        self._running.set()
        tcp_sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        tcp_sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        tcp_sock.bind((self.host, self.port))
        tcp_sock.listen(16)
        tcp_sock.settimeout(0.5)
        self._tcp_sock = tcp_sock
        self.actual_port = tcp_sock.getsockname()[1]

        self.media_helper.start()

        if self.enable_discovery:
            threading.Thread(target=self._run_discovery, daemon=True).start()

        threading.Thread(target=self._accept_loop, daemon=True).start()
        if not self.dry_run:
            threading.Thread(
                target=self._clipboard_watch_loop,
                name="deckora-clipboard-watch",
                daemon=True,
            ).start()

        if self.relay_url:
            host_ws_url, client_ws_url = build_relay_urls(
                self.relay_url, self._relay_room, self._relay_host_token
            )
            self.remote_endpoint = client_ws_url
            threading.Thread(
                target=self._run_relay_host_loop,
                args=(host_ws_url,),
                name="tvremote-relay-host",
                daemon=True,
            ).start()
        elif self.tunnel_mode in ("auto", "cloudflared"):
            t = CloudflaredTunnel(self.actual_port)
            url = t.start(timeout_s=12.0)
            if url:
                self._tunnel = t
                self.remote_endpoint = url
            elif self.tunnel_mode == "auto":
                lan_ip = detect_lan_ipv4()
                self.remote_endpoint = try_upnp_port_map(lan_ip, self.actual_port)
        elif self.tunnel_mode == "upnp":
            lan_ip = detect_lan_ipv4()
            self.remote_endpoint = try_upnp_port_map(lan_ip, self.actual_port)

    def _clipboard_watch_loop(self) -> None:
        while self._running.is_set():
            try:
                if self.auto_clipboard_sync:
                    with self._clients_lock:
                        has_clients = bool(self._clients)
                    if has_clients:
                        payload = self.clipboard.poll_pc_clipboard_change()
                        if payload:
                            self.broadcast_message(payload)
            except Exception:
                pass
            time.sleep(0.6)

    def broadcast_message(self, msg: dict) -> None:
        with self._clients_lock:
            targets = list(self._clients)
        for ch in targets:
            if not ch.send_json(msg):
                with self._clients_lock:
                    self._clients.discard(ch)

    def _register_client(self, ch: _ClientChannel) -> None:
        with self._clients_lock:
            self._clients.add(ch)

    def _unregister_client(self, ch: _ClientChannel) -> None:
        with self._clients_lock:
            self._clients.discard(ch)
        aborted = []
        with self._transfers_lock:
            for tid in [k for k, v in self._pending_transfers.items() if v.get("channel") is ch]:
                aborted.append(self._pending_transfers.pop(tid))
        for entry in aborted:
            try:
                entry["fh"].close()
            except Exception:
                pass
            try:
                if os.path.exists(entry["tmpPath"]):
                    os.remove(entry["tmpPath"])
            except OSError:
                pass

    def _run_discovery(self):
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            sock.bind(("0.0.0.0", self.discovery_port))
            sock.settimeout(0.5)
            self._udp_sock = sock
        except OSError as exc:
            print(f"[Discovery] Warning: UDP {self.discovery_port} unavailable ({exc}).")
            return

        reply_payload = json.dumps(
            {
                "app": "TvRemote",
                "name": self.pc_name,
                "webcam": DEFAULT_WEBCAM_PORT,
                "audio": DEFAULT_AUDIO_PORT,
                "webcamRunning": False,
                "speakerRunning": False,
                "inputPort": self.actual_port,
                "inputRunning": True,
                "role": "pc",
                "platform": self.platform_name,
            }
        ).encode("utf-8")

        while self._running.is_set():
            try:
                data, addr = sock.recvfrom(512)
                if data.startswith(PROBE_PAYLOAD):
                    sock.sendto(reply_payload, addr)
            except socket.timeout:
                continue
            except OSError:
                break

    def _accept_loop(self):
        while self._running.is_set():
            try:
                client, addr = self._tcp_sock.accept()
                client.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                threading.Thread(
                    target=self._handle_client,
                    args=(client, addr),
                    daemon=True,
                ).start()
            except socket.timeout:
                continue
            except OSError:
                break

    def _handle_client(self, client: socket.socket, addr):
        try:
            deadline = time.monotonic() + 5.0
            peek = b""
            while len(peek) < 4:
                rem = deadline - time.monotonic()
                if rem <= 0:
                    break
                client.settimeout(rem)
                chunk = client.recv(4, socket.MSG_PEEK)
                if not chunk:
                    return
                peek = chunk
                if not b"GET ".startswith(peek):
                    break
                if len(peek) < 4:
                    time.sleep(0.005)
            if peek == b"GET ":
                self._handle_ws_client(client, addr)
            else:
                client.settimeout(None)
                self._handle_tcp_client(client, addr)
        except OSError:
            pass
        finally:
            try:
                client.close()
            except OSError:
                pass

    def _verify_hmac(self, nonce: str, candidate_hmac: str) -> bool:
        expected = hmac.new(
            self.pin.encode("utf-8"),
            nonce.encode("utf-8"),
            hashlib.sha256,
        ).hexdigest()
        return hmac.compare_digest(expected.lower(), (candidate_hmac or "").strip().lower())

    def _authenticate_session(self, channel: _ClientChannel, read_next_msg, force_challenge: bool = False) -> bool:
        first_msg = read_next_msg()
        if not isinstance(first_msg, dict) or first_msg.get("type") != "hello":
            channel.send_json(self._build_ack(False, "Expected hello"))
            return False

        if not self.pin:
            channel.send_json(self._build_ack(True, ""))
            return True

        hello_pin = str(first_msg.get("pin", "")).strip()
        if hello_pin and not force_challenge:
            if hmac.compare_digest(hello_pin, self.pin):
                channel.send_json(self._build_ack(True, ""))
                return True
            channel.send_json(self._build_ack(False, "Invalid PIN"))
            return False

        # Challenge-response auth (used for remote/WS or when hello.pin is empty)
        nonce = secrets.token_hex(16)
        if not channel.send_json({"type": "auth_challenge", "nonce": nonce}):
            return False

        resp = read_next_msg()
        if not isinstance(resp, dict) or resp.get("type") != "auth_response":
            channel.send_json(self._build_ack(False, "Expected auth_response"))
            return False

        if not self._verify_hmac(nonce, str(resp.get("hmac", ""))):
            channel.send_json(self._build_ack(False, "Invalid pairing token"))
            return False

        channel.send_json(self._build_ack(True, ""))
        return True

    def _handle_tcp_client(self, client: socket.socket, addr):
        channel = _ClientChannel(
            send_fn=lambda txt: client.sendall((txt + "\n").encode("utf-8")),
            close_fn=client.close,
            peer_desc=f"{addr[0]}:{addr[1]}",
            is_remote=False,
        )
        f = client.makefile("r", encoding="utf-8", errors="ignore")

        def read_next():
            while self._running.is_set():
                line = f.readline(MAX_MESSAGE_BYTES + 2)
                if not line:
                    return None
                if len(line) > MAX_MESSAGE_BYTES:
                    if not line.endswith("\n"):
                        while True:
                            extra = f.readline(65536)
                            if not extra:
                                return None
                            if extra.endswith("\n"):
                                break
                    continue
                stripped = line.strip()
                if not stripped:
                    continue
                try:
                    return json.loads(stripped)
                except json.JSONDecodeError:
                    continue
            return None

        try:
            if not self._authenticate_session(channel, read_next, force_challenge=False):
                return
            self._register_client(channel)
            print(f"[Input] Connected (TCP): {addr[0]}:{addr[1]}")

            while self._running.is_set():
                msg = read_next()
                if msg is None:
                    break
                if isinstance(msg, dict):
                    self._process_authenticated_message(msg, channel)
        except OSError:
            pass
        finally:
            self._unregister_client(channel)
            channel.close()
            self._release_held_inputs()

    def _handle_ws_client(self, client: socket.socket, addr):
        client.settimeout(10.0)
        req = pc_relay_server.read_http_upgrade_request(client)
        if req is None:
            pc_relay_server.send_http_error(client, 400, "Bad Request")
            return
        _path, headers = req
        ws_key = headers.get("sec-websocket-key", "")
        if not ws_key or headers.get("upgrade", "").lower() != "websocket":
            pc_relay_server.send_http_error(client, 400, "Bad Request")
            return

        accept = pc_relay_server.ws_accept_key(ws_key)
        resp = (
            "HTTP/1.1 101 Switching Protocols\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Accept: {accept}\r\n\r\n"
        ).encode("ascii")
        client.sendall(resp)
        client.settimeout(None)

        send_lock = threading.Lock()

        def ws_send_text(txt: str):
            frame = pc_relay_server.ws_encode_frame(pc_relay_server.OP_TEXT, txt.encode("utf-8"), mask=False)
            with send_lock:
                client.sendall(frame)

        def ws_close():
            try:
                with send_lock:
                    client.sendall(pc_relay_server.ws_encode_frame(pc_relay_server.OP_CLOSE, b"", mask=False))
            except OSError:
                pass
            client.close()

        channel = _ClientChannel(
            send_fn=ws_send_text,
            close_fn=ws_close,
            peer_desc=f"ws://{addr[0]}:{addr[1]}",
            is_remote=True,
        )

        def read_next():
            while self._running.is_set():
                try:
                    frame = pc_relay_server.ws_read_frame(client, max_size=MAX_MESSAGE_BYTES)
                except ValueError:
                    return None
                if frame is None:
                    return None
                opcode, payload = frame
                if opcode == pc_relay_server.OP_CLOSE:
                    return None
                if opcode == pc_relay_server.OP_PING:
                    with send_lock:
                        client.sendall(pc_relay_server.ws_encode_frame(pc_relay_server.OP_PONG, payload, mask=False))
                    continue
                if opcode == pc_relay_server.OP_PONG:
                    continue
                if opcode == pc_relay_server.OP_TEXT:
                    try:
                        return json.loads(payload.decode("utf-8", errors="ignore"))
                    except json.JSONDecodeError:
                        continue
            return None

        try:
            if not self._authenticate_session(channel, read_next, force_challenge=bool(self.pin)):
                return
            self._register_client(channel)
            print(f"[Input] Connected (WS): {addr[0]}:{addr[1]}")

            while self._running.is_set():
                msg = read_next()
                if msg is None:
                    break
                if isinstance(msg, dict):
                    self._process_authenticated_message(msg, channel)
        except OSError:
            pass
        finally:
            self._unregister_client(channel)
            channel.close()
            self._release_held_inputs()

    def _run_relay_host_loop(self, host_ws_url: str) -> None:
        while self._running.is_set():
            sock: socket.socket | None = None
            channel: _ClientChannel | None = None
            try:
                sock = _ws_connect_outbound(host_ws_url, timeout=10.0)
                send_lock = threading.Lock()

                def ws_send_masked(txt: str):
                    frame = pc_relay_server.ws_encode_frame(
                        pc_relay_server.OP_TEXT, txt.encode("utf-8"), mask=True
                    )
                    with send_lock:
                        sock.sendall(frame)

                channel = _ClientChannel(
                    send_fn=ws_send_masked,
                    close_fn=sock.close,
                    peer_desc="relay",
                    is_remote=True,
                )
                print(f"[Relay] Connected to rendezvous room {self._relay_room}")

                pending_nonce: str | None = None
                authed = False

                while self._running.is_set():
                    try:
                        frame = pc_relay_server.ws_read_frame(sock, max_size=MAX_MESSAGE_BYTES)
                    except ValueError:
                        break
                    if frame is None:
                        break
                    opcode, payload = frame
                    if opcode == pc_relay_server.OP_CLOSE:
                        break
                    if opcode == pc_relay_server.OP_PING:
                        with send_lock:
                            sock.sendall(
                                pc_relay_server.ws_encode_frame(pc_relay_server.OP_PONG, payload, mask=True)
                            )
                        continue
                    if opcode == pc_relay_server.OP_PONG:
                        continue
                    if opcode != pc_relay_server.OP_TEXT:
                        continue
                    try:
                        msg = json.loads(payload.decode("utf-8", errors="ignore"))
                    except json.JSONDecodeError:
                        continue
                    if not isinstance(msg, dict):
                        continue

                    mtype = msg.get("type", "")
                    if mtype == "hello":
                        authed = False
                        self._unregister_client(channel)
                        pending_nonce = secrets.token_hex(16)
                        channel.send_json({"type": "auth_challenge", "nonce": pending_nonce})
                        continue
                    if mtype == "auth_response":
                        if pending_nonce and self._verify_hmac(pending_nonce, str(msg.get("hmac", ""))):
                            pending_nonce = None
                            authed = True
                            self._register_client(channel)
                            channel.send_json(self._build_ack(True, ""))
                        else:
                            pending_nonce = None
                            authed = False
                            channel.send_json(self._build_ack(False, "Invalid pairing token"))
                        continue

                    if authed:
                        self._process_authenticated_message(msg, channel)
            except Exception:
                pass
            finally:
                if channel is not None:
                    self._unregister_client(channel)
                    channel.close()
                if sock is not None:
                    try:
                        sock.close()
                    except OSError:
                        pass
            if self._running.is_set():
                time.sleep(2.0)

    def _process_authenticated_message(self, msg: dict, channel: _ClientChannel) -> None:
        msg_type = msg.get("type", "")
        if msg_type == "ping":
            channel.send_json({"type": "pong"})
            return
        if msg_type == "media_action":
            player = str(msg.get("player", "auto"))
            action = str(msg.get("action", ""))
            self.media_helper.handle_media_action(player, action)
            return
        if msg_type == "get_now_playing":
            np = self.media_helper.get_now_playing(force_artwork=True)
            channel.send_json(np)
            vol = self.media_helper.get_volume()
            channel.send_json(vol)
            return
        if msg_type == "get_volume":
            vol = self.media_helper.get_volume()
            channel.send_json(vol)
            return
        if msg_type == "set_volume":
            lvl = msg.get("level") if "level" in msg and msg.get("level") is not None else None
            mut = msg.get("muted") if "muted" in msg and msg.get("muted") is not None else None
            if lvl is None and mut is None:
                return
            vol = self.media_helper.set_volume(level=lvl, muted=mut)
            self.broadcast_message(vol)
            return
        if msg_type == "presentation_action":
            mode = str(msg.get("mode", "powerpoint"))
            action = str(msg.get("action", ""))
            slide_info = self.media_helper.handle_presentation_action(mode, action)
            channel.send_json(slide_info)
            return
        if msg_type == "spotlight":
            state_msg = self.spotlight.update(msg)
            channel.send_json(state_msg)
            return
        if msg_type == "list_pc_apps":
            channel.send_json({"type": "pc_apps", "apps": self.app_catalog.list_apps()})
            return
        if msg_type == "launch_pc_app":
            res = self.app_catalog.launch(str(msg.get("appId", "")))
            channel.send_json(res)
            return
        if msg_type == "power_action":
            res = execute_power_action(
                action=str(msg.get("action", "")),
                confirm=(msg.get("confirm") is True),
                platform_name=self.platform_name,
                dry_run=self.dry_run,
                executor=self.power_executor,
            )
            channel.send_json(res)
            return
        if msg_type == "clipboard_set":
            res = self.clipboard.set_clipboard(msg)
            channel.send_json(res)
            return
        if msg_type == "clipboard_get":
            res = self.clipboard.get_clipboard(str(msg.get("kind", "any")))
            channel.send_json(res)
            return
        if msg_type == "screenshot_get":
            res = self.clipboard.capture_screenshot()
            channel.send_json(res)
            return
        if msg_type == "file_offer":
            self._handle_file_offer(msg, channel)
            return
        if msg_type == "file_chunk":
            self._handle_file_chunk(msg)
            return
        if msg_type == "file_complete":
            self._handle_file_complete(msg, channel)
            return

        # Existing §3.1 input events & safe unknown-type ignore
        dispatch_input_message(msg, self.backend)

    def _handle_file_offer(self, msg: dict, channel: _ClientChannel) -> None:
        tid = str(msg.get("transferId", "")).strip()
        if not tid:
            return
        raw_size = msg.get("sizeBytes", 0)
        try:
            if isinstance(raw_size, bool):
                size_bytes = -1
            else:
                size_bytes = int(raw_size)
        except (TypeError, ValueError):
            size_bytes = -1
        if size_bytes < 0:
            channel.send_json({
                "type": "file_accept",
                "transferId": tid,
                "accepted": False,
                "streamPort": 0,
                "reason": f"Invalid negative or malformed sizeBytes ({raw_size})",
            })
            return
        safe_name = sanitize_filename(str(msg.get("fileName", "deckora_file")))
        try:
            self.receive_dir.mkdir(parents=True, exist_ok=True)
            base_real = os.path.realpath(str(self.receive_dir))
            tmp_path = os.path.realpath(os.path.join(base_real, f".part_{tid}_{safe_name}"))
            if not tmp_path.startswith(base_real + os.sep):
                channel.send_json({"type": "file_accept", "transferId": tid, "accepted": False, "streamPort": 0, "reason": "Invalid path"})
                return
            fh = open(tmp_path, "wb")
            with self._transfers_lock:
                stale = self._pending_transfers.pop(tid, None)
                self._pending_transfers[tid] = {
                    "fileName": safe_name,
                    "tmpPath": tmp_path,
                    "baseReal": base_real,
                    "expectedSha": str(msg.get("sha256", "")).strip().lower(),
                    "fh": fh,
                    "hasher": hashlib.sha256(),
                    "channel": channel,
                }
            if stale is not None:
                try:
                    stale["fh"].close()
                except Exception:
                    pass
                try:
                    if os.path.exists(stale["tmpPath"]):
                        os.remove(stale["tmpPath"])
                except OSError:
                    pass
            channel.send_json({"type": "file_accept", "transferId": tid, "accepted": True, "streamPort": 0, "reason": ""})
        except Exception as exc:
            channel.send_json({"type": "file_accept", "transferId": tid, "accepted": False, "streamPort": 0, "reason": str(exc)})

    def _handle_file_chunk(self, msg: dict) -> None:
        tid = str(msg.get("transferId", "")).strip()
        if not tid:
            return
        raw_b64 = str(msg.get("dataBase64", "")).replace("\r", "").replace("\n", "").strip()
        if not raw_b64:
            return
        try:
            chunk = base64.b64decode(raw_b64, validate=True)
        except Exception:
            return
        if len(chunk) > MAX_FILE_CHUNK_BYTES:
            return
        with self._transfers_lock:
            entry = self._pending_transfers.get(tid)
            if not entry:
                return
            entry["fh"].write(chunk)
            entry["hasher"].update(chunk)

    def _handle_file_complete(self, msg: dict, channel: _ClientChannel) -> None:
        tid = str(msg.get("transferId", "")).strip()
        if not tid:
            return
        with self._transfers_lock:
            entry = self._pending_transfers.pop(tid, None)
        if not entry:
            channel.send_json({"type": "file_complete", "transferId": tid, "ok": False, "sha256": "", "error": "Unknown transferId"})
            return
        tmp_path = entry["tmpPath"]
        try:
            entry["fh"].flush()
            entry["fh"].close()
            actual_sha = entry["hasher"].hexdigest()
            expected_sha = entry["expectedSha"]
            if expected_sha and actual_sha.lower() != expected_sha:
                try:
                    os.remove(tmp_path)
                except OSError:
                    pass
                channel.send_json({"type": "file_complete", "transferId": tid, "ok": False, "sha256": actual_sha, "error": "SHA-256 mismatch"})
                return
            dest_path = os.path.realpath(os.path.join(entry["baseReal"], entry["fileName"]))
            if not dest_path.startswith(entry["baseReal"] + os.sep):
                raise ValueError("Invalid destination path")
            os.replace(tmp_path, dest_path)
            channel.send_json({"type": "file_complete", "transferId": tid, "ok": True, "sha256": actual_sha, "error": ""})
        except Exception as exc:
            try:
                entry["fh"].close()
            except Exception:
                pass
            try:
                if os.path.exists(tmp_path):
                    os.remove(tmp_path)
            except OSError:
                pass
            channel.send_json({"type": "file_complete", "transferId": tid, "ok": False, "sha256": "", "error": str(exc)})

    def _release_held_inputs(self):
        try:
            self.backend.release_all()
        except Exception:
            pass
        try:
            self.backend.mouse_up(0)
        except Exception:
            pass

    def _build_ack(self, ok: bool, error: str) -> dict:
        return {
            "type": "hello_ack",
            "ok": ok,
            "name": self.pc_name,
            "platform": self.platform_name,
            "error": error,
            "capabilities": list(CAPABILITIES) if ok else [],
        }

    def _send_ack(self, client: socket.socket, ok: bool, error: str):
        client.sendall((json.dumps(self._build_ack(ok, error)) + "\n").encode("utf-8"))

    def build_pair_uri(self, lan_host: str | None = None) -> str:
        ip = lan_host if lan_host is not None else detect_lan_ipv4()
        return pc_qr.build_pair_uri(
            lan_host=ip,
            port=self.actual_port,
            token=self.pin,
            pc_name=self.pc_name,
            remote_endpoint=self.remote_endpoint,
        )

    def stop(self):
        self._running.clear()
        if self._tunnel is not None:
            self._tunnel.stop()
            self._tunnel = None
        self.media_helper.stop()
        self.spotlight.close()
        with self._clients_lock:
            clients = list(self._clients)
            self._clients.clear()
        for ch in clients:
            ch.close()
        for s in (self._tcp_sock, self._udp_sock):
            if s is not None:
                try:
                    s.close()
                except OSError:
                    pass
        with self._transfers_lock:
            pending = list(self._pending_transfers.values())
            self._pending_transfers.clear()
        for entry in pending:
            try:
                entry["fh"].close()
            except Exception:
                pass
            try:
                if os.path.exists(entry["tmpPath"]):
                    os.remove(entry["tmpPath"])
            except OSError:
                pass


def main():
    parser = argparse.ArgumentParser(description="TvRemote PC Keyboard, Mouse & Companion Receiver")
    parser.add_argument("--port", type=int, default=DEFAULT_INPUT_PORT, help="TCP/WS port (default 50007)")
    parser.add_argument("--pin", type=str, default="", help="Pairing token/PIN (4-32 URL-safe chars)")
    parser.add_argument("--rotate-token", action="store_true", help="Generate and save a fresh pairing token")
    parser.add_argument(
        "--tunnel",
        choices=["none", "auto", "cloudflared", "upnp"],
        default="none",
        help="Optional zero-account cross-network tunnel",
    )
    parser.add_argument("--relay", type=str, default="", help="Optional zero-account relay WebSocket URL (wss://.../ws)")
    parser.add_argument("--qr-gui", action="store_true", help="Open a Tkinter QR popup window on startup")
    parser.add_argument("--no-qr", action="store_true", help="Skip printing terminal QR on startup")
    parser.add_argument("--dry-run", action="store_true", help="Log events instead of injecting OS input")
    args = parser.parse_args()

    token = pc_qr.load_or_create_token(pin=args.pin, rotate=args.rotate_token)
    backend = create_backend(dry_run=args.dry_run)
    server = PcInputReceiverServer(
        port=args.port,
        pin=token,
        backend=backend,
        tunnel_mode=args.tunnel,
        relay_url=args.relay,
        dry_run=args.dry_run,
    )
    server.start()

    lan_ip = detect_lan_ipv4()
    print(f"TvRemote PC Companion listening on TCP/WS {server.actual_port} ({server.platform_name})")
    print(f"Auto-discovery responder active on UDP {DISCOVERY_PORT}")
    print(f"LAN endpoint: {lan_ip or '(unavailable)'}:{server.actual_port}")
    if server.remote_endpoint:
        print(f"Cross-network endpoint: {server.remote_endpoint}")
    elif args.tunnel != "none" and not args.relay:
        print(f"Cross-network tunnel ({args.tunnel}) unavailable; running on LAN.")
    print("Pairing token protection enabled (stored locally in ~/.tvremote/receiver_config.json).")

    pair_uri = server.build_pair_uri(lan_host=lan_ip)
    if not args.no_qr:
        print("\nScan with TvRemote -> Tools / Devices -> Scan PC QR:\n")
        print(pc_qr.render_terminal_qr(pair_uri))
        print("")

    if args.qr_gui:
        summary = f"{server.pc_name} @ {lan_ip or 'remote'}:{server.actual_port}"
        if server.remote_endpoint:
            summary += f"\nRemote: {server.remote_endpoint}"
        threading.Thread(target=pc_qr.show_qr_window, args=(pair_uri, summary), daemon=True).start()

    print("Press Ctrl+C to stop.")
    try:
        while True:
            threading.Event().wait(1.0)
    except KeyboardInterrupt:
        print("\nStopping...")
        server.stop()


if __name__ == "__main__":
    main()
