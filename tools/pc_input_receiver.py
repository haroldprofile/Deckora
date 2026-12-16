#!/usr/bin/env python3
"""
TvRemote PC Input Receiver (Windows, macOS, Linux):
- Receives Wi-Fi & Wi-Fi Direct NDJSON keyboard/mouse events on TCP port 50007.
- Replies to UDP port 50006 TVREMOTE_DISCOVER probes so the phone finds this PC automatically.
- Uses native Windows SendInput (no extra dependencies required on Windows) or pynput on macOS/Linux.

Usage:
    python tools/pc_input_receiver.py
    python tools/pc_input_receiver.py --pin 1234
    python tools/pc_input_receiver.py --port 50007
"""

import argparse
import ctypes
from ctypes import wintypes
import json
import platform
import socket
import sys
import threading

DISCOVERY_PORT = 50006
PROBE_PAYLOAD = b"TVREMOTE_DISCOVER"
DEFAULT_INPUT_PORT = 50007
DEFAULT_WEBCAM_PORT = 8080
DEFAULT_AUDIO_PORT = 50005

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

# F1..F12 (0x3A..0x45 -> VK 0x70..0x7B)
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
        "home": (0xAC, True),  # VK_BROWSER_HOME
        "browser_back": (0xA6, True),
        "menu": (0x5D, True),
        "volume_up": (0xAF, True),
        "volume_down": (0xAE, True),
        "volume_mute": (0xAD, True),
        "media_play_pause": (0xB3, True),
        "media_next": (0xB0, True),
        "media_previous": (0xB1, True),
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
            # Canonical sign: delta > 0 = scroll up -> positive WHEEL_DELTA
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
                # With non-shift modifiers, send as VK combo for the first character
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
                    cu = int.from_bytes(utf16[idx:idx + 2], "little")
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
        return int(val)
    except (TypeError, ValueError):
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
        if pc_key in PC_KEY_MAP:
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


class PcInputReceiverServer:
    def __init__(
        self,
        host: str = "0.0.0.0",
        port: int = DEFAULT_INPUT_PORT,
        discovery_port: int = DISCOVERY_PORT,
        pin: str = "",
        backend=None,
        enable_discovery: bool = True,
    ):
        self.host = host
        self.port = port
        self.discovery_port = discovery_port
        self.pin = pin.strip()
        self.backend = backend or create_backend(dry_run=False)
        self.enable_discovery = enable_discovery
        self.pc_name = socket.gethostname() or "TvRemote-PC"
        self.platform_name = detect_platform()
        self._running = threading.Event()
        self._tcp_sock = None
        self._udp_sock = None
        self.actual_port = port

    def start(self):
        self._running.set()
        tcp_sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        tcp_sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        tcp_sock.bind((self.host, self.port))
        tcp_sock.listen(8)
        tcp_sock.settimeout(0.5)
        self._tcp_sock = tcp_sock
        self.actual_port = tcp_sock.getsockname()[1]

        if self.enable_discovery:
            udp_thread = threading.Thread(target=self._run_discovery, daemon=True)
            udp_thread.start()

        tcp_thread = threading.Thread(target=self._accept_loop, daemon=True)
        tcp_thread.start()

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
                t = threading.Thread(target=self._handle_client, args=(client, addr), daemon=True)
                t.start()
            except socket.timeout:
                continue
            except OSError:
                break

    def _handle_client(self, client: socket.socket, addr):
        try:
            f = client.makefile("r", encoding="utf-8", errors="ignore")
            first = f.readline()
            if not first:
                return
            try:
                hello = json.loads(first.strip())
            except json.JSONDecodeError:
                self._send_ack(client, False, "Malformed handshake")
                return

            if not isinstance(hello, dict) or hello.get("type") != "hello":
                self._send_ack(client, False, "Expected hello")
                return

            if self.pin and str(hello.get("pin", "")).strip() != self.pin:
                self._send_ack(client, False, "Invalid PIN")
                return

            self._send_ack(client, True, "")
            print(f"[Input] Connected: {addr[0]}:{addr[1]}")

            for raw_line in f:
                if not self._running.is_set():
                    break
                line = raw_line.strip()
                if not line:
                    continue
                try:
                    msg = json.loads(line)
                except json.JSONDecodeError:
                    continue
                if not isinstance(msg, dict):
                    continue
                if msg.get("type") == "ping":
                    client.sendall((json.dumps({"type": "pong"}) + "\n").encode("utf-8"))
                    continue
                dispatch_input_message(msg, self.backend)
        except OSError:
            pass
        finally:
            try:
                self.backend.release_all()
            except Exception:
                pass
            try:
                self.backend.mouse_up(0)
            except Exception:
                pass
            try:
                client.close()
            except OSError:
                pass

    def _send_ack(self, client: socket.socket, ok: bool, error: str):
        ack = {
            "type": "hello_ack",
            "ok": ok,
            "name": self.pc_name,
            "platform": self.platform_name,
            "error": error,
        }
        client.sendall((json.dumps(ack) + "\n").encode("utf-8"))

    def stop(self):
        self._running.clear()
        for s in (self._tcp_sock, self._udp_sock):
            if s is not None:
                try:
                    s.close()
                except OSError:
                    pass


def main():
    parser = argparse.ArgumentParser(description="TvRemote PC Keyboard & Mouse Receiver")
    parser.add_argument("--port", type=int, default=DEFAULT_INPUT_PORT, help="TCP port (default 50007)")
    parser.add_argument("--pin", type=str, default="", help="Optional pairing PIN")
    parser.add_argument("--dry-run", action="store_true", help="Log events instead of injecting OS input")
    args = parser.parse_args()

    backend = create_backend(dry_run=args.dry_run)
    server = PcInputReceiverServer(port=args.port, pin=args.pin, backend=backend)
    server.start()
    print(f"TvRemote PC Input Receiver listening on TCP {server.actual_port} ({server.platform_name})")
    print(f"Auto-discovery responder active on UDP {DISCOVERY_PORT}")
    if args.pin:
        print("PIN protection enabled.")
    print("Press Ctrl+C to stop.")

    try:
        while True:
            threading.Event().wait(1.0)
    except KeyboardInterrupt:
        print("\nStopping...")
        server.stop()


if __name__ == "__main__":
    main()
