#!/usr/bin/env python3
"""
TvRemote PC Media, Volume, Cover Art & Presentation Helper.

- Spawns a persistent background PowerShell 5.1 worker (-NoProfile -ExecutionPolicy Bypass)
  communicating asynchronously over UTF-8 JSON lines so WinRT/COM calls NEVER block input injection.
- Uses System.Runtime.WindowsRuntime (AsTask<TResult> reflection + AsStreamForRead) — never .GetAwaiter().GetResult().
- Detects YouTube / Netflix / Spotify / VLC inside Chrome/Edge/Firefox via EnumWindows + GetForegroundWindow + SMTC.
- Resizes/caps cover art (<=160x160 JPEG, <=48 KB binary / <=65536 single-line base64 chars), computes 16-hex SHA-256
  artworkHash, and omits artworkBase64 when unchanged.
- Implements Core Audio IAudioEndpointVolume (get_volume / set_volume 0..100 + mute) with VK fallback.
- Implements adaptive media actions (youtube, netflix, vlc, spotify, generic, auto) & PowerPoint/Browser presentation control.

Zero third-party pip packages required.
"""

from __future__ import annotations

import base64
import ctypes
from ctypes import wintypes
import hashlib
import json
import math
import os
import queue
import subprocess
import sys
import threading
import time
from typing import Callable

MAX_ARTWORK_BYTES = 48 * 1024
MAX_ARTWORK_BASE64_CHARS = 65_536

MOD_CTRL = 0x01
MOD_SHIFT = 0x02
MOD_ALT = 0x04
MOD_META = 0x08

VALID_PLAYERS = {"auto", "youtube", "netflix", "vlc", "spotify", "generic"}
VALID_STATUSES = {"playing", "paused", "stopped"}


def _safe_nonneg_int(val, default: int = 0) -> int:
    try:
        if val is None:
            return default
        f = float(val)
        if not math.isfinite(f):
            return default
        return max(0, int(f))
    except (TypeError, ValueError, OverflowError):
        return default


def clamp_volume(level, default: int = 50) -> int:
    try:
        f = float(level)
    except (TypeError, ValueError, OverflowError):
        return default
    if not math.isfinite(f):
        return default
    return max(0, min(100, int(round(f))))


def classify_player(
    app_id: str = "",
    foreground_title: str = "",
    window_titles: list[str] | None = None,
) -> str:
    """Classify active media player from SMTC SourceAppUserModelId + Win32 window titles."""
    fg = (foreground_title or "").lower()
    if "youtube" in fg:
        return "youtube"
    if "netflix" in fg:
        return "netflix"
    if "spotify" in fg:
        return "spotify"
    if "vlc" in fg:
        return "vlc"

    aid = (app_id or "").lower()
    if "spotify" in aid:
        return "spotify"
    if "vlc" in aid:
        return "vlc"

    titles = [t.lower() for t in (window_titles or []) if t]
    for t in titles:
        if " - youtube" in t or "youtube" in t:
            return "youtube"
    for t in titles:
        if "netflix" in t:
            return "netflix"
    for t in titles:
        if "vlc media player" in t or t.endswith(" - vlc"):
            return "vlc"
    for t in titles:
        if "spotify" in t:
            return "spotify"

    return "generic"


def get_windows_titles() -> tuple[str, list[str]]:
    """Return (foreground_window_title, visible_window_titles) on Windows; empty elsewhere."""
    if sys.platform != "win32":
        return "", []
    try:
        user32 = ctypes.windll.user32
        fg_hwnd = user32.GetForegroundWindow()

        def read_title(hwnd) -> str:
            if not hwnd:
                return ""
            length = user32.GetWindowTextLengthW(hwnd)
            if length <= 0:
                return ""
            buf = ctypes.create_unicode_buffer(length + 1)
            user32.GetWindowTextW(hwnd, buf, length + 1)
            return buf.value.strip()

        fg_title = read_title(fg_hwnd)
        titles: list[str] = []

        WNDENUMPROC = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)

        def enum_cb(hwnd, _lparam):
            try:
                if user32.IsWindowVisible(hwnd):
                    t = read_title(hwnd)
                    if t:
                        titles.append(t)
            except Exception:
                pass
            return True

        cb = WNDENUMPROC(enum_cb)
        user32.EnumWindows(cb, 0)
        return fg_title, titles
    except Exception:
        return "", []


def sanitize_artwork_b64(raw_b64: str) -> str:
    clean = (raw_b64 or "").replace("\r", "").replace("\n", "").strip()
    if not clean or len(clean) > MAX_ARTWORK_BASE64_CHARS:
        return ""
    return clean


def compute_artwork_hash(raw_bytes: bytes) -> str:
    if not raw_bytes:
        return ""
    return hashlib.sha256(raw_bytes).hexdigest()[:16]


class ArtworkCache:
    """Enforces cover art byte/char bounds and omits unchanged artworkBase64 across ticks."""

    def __init__(self):
        self.last_hash: str = ""

    def reset(self) -> None:
        self.last_hash = ""

    def prepare(self, raw_bytes: bytes | None = None, b64_str: str = "", force_include: bool = False) -> tuple[str, str]:
        """
        Return (artworkHash, artworkBase64_or_empty).
        Omits artworkBase64 if artworkHash matches last_hash (unless force_include=True).
        """
        data_bytes = raw_bytes or b""
        clean_b64 = sanitize_artwork_b64(b64_str)

        if not data_bytes and clean_b64:
            try:
                data_bytes = base64.b64decode(clean_b64, validate=True)
            except Exception:
                return "", ""

        if not data_bytes:
            self.last_hash = ""
            return "", ""

        if len(data_bytes) > MAX_ARTWORK_BYTES:
            return "", ""

        if not clean_b64:
            clean_b64 = base64.b64encode(data_bytes).decode("ascii")
            if len(clean_b64) > MAX_ARTWORK_BASE64_CHARS:
                return "", ""

        art_hash = compute_artwork_hash(data_bytes)
        if not force_include and art_hash == self.last_hash:
            return art_hash, ""

        self.last_hash = art_hash
        return art_hash, clean_b64


def format_now_playing_message(
    raw: dict | None = None,
    artwork_cache: ArtworkCache | None = None,
    force_artwork: bool = False,
) -> dict:
    """Normalize a now_playing payload and enforce SPEC §2.4.2 / §3.3 invariants."""
    data = raw or {}
    status = str(data.get("status", "stopped") or "stopped").strip().lower()
    if status not in VALID_STATUSES:
        status = "stopped"

    if status == "stopped":
        if artwork_cache is not None:
            artwork_cache.reset()
        return {
            "type": "now_playing",
            "player": str(data.get("player") or "generic").strip().lower() or "generic",
            "appName": str(data.get("appName") or ""),
            "title": "",
            "artist": "",
            "album": "",
            "status": "stopped",
            "positionMs": 0,
            "durationMs": 0,
            "artworkHash": "",
            "artworkMime": "",
        }

    player = str(data.get("player") or "generic").strip().lower()
    if player not in VALID_PLAYERS or player == "auto":
        player = "generic"

    art_hash = str(data.get("artworkHash") or "").strip()
    art_mime = str(data.get("artworkMime") or "").strip()
    art_b64 = sanitize_artwork_b64(str(data.get("artworkBase64") or ""))

    if artwork_cache is not None:
        if art_b64:
            computed_hash, out_b64 = artwork_cache.prepare(b64_str=art_b64, force_include=force_artwork)
            art_hash = computed_hash
            art_b64 = out_b64
        elif art_hash and art_hash == artwork_cache.last_hash and not force_artwork:
            art_b64 = ""
        elif not art_hash:
            artwork_cache.reset()
            art_b64 = ""

    msg = {
        "type": "now_playing",
        "player": player,
        "appName": str(data.get("appName") or ""),
        "title": str(data.get("title") or ""),
        "artist": str(data.get("artist") or ""),
        "album": str(data.get("album") or ""),
        "status": status,
        "positionMs": _safe_nonneg_int(data.get("positionMs"), 0),
        "durationMs": _safe_nonneg_int(data.get("durationMs"), 0),
        "artworkHash": art_hash,
        "artworkMime": art_mime if art_hash else "",
    }
    if art_b64:
        msg["artworkBase64"] = art_b64
    return msg


def dispatch_media_action(
    player: str,
    action: str,
    backend,
    detected_player: str = "generic",
) -> bool:
    """
    Adaptive media action dispatch matching SPEC.md §2.4.1.
    Returns True if an action was dispatched, False if safely ignored.
    """
    act = (action or "").strip().lower()
    if not act:
        return False

    prof = (player or "auto").strip().lower()
    if prof not in VALID_PLAYERS:
        return False
    if prof == "auto":
        prof = detected_player if detected_player in VALID_PLAYERS and detected_player != "auto" else "generic"

    # Global volume actions work uniformly across profiles
    if act == "vol_up":
        backend.send_named_key("volume_up")
        return True
    if act == "vol_down":
        backend.send_named_key("volume_down")
        return True

    if prof == "youtube":
        mapping = {
            "play_pause": ("named", "media_play_pause"),
            "seek_back": ("combo", (0, 0x0D)),           # J
            "seek_fwd": ("combo", (0, 0x0F)),            # L
            "fullscreen": ("combo", (0, 0x09)),          # F
            "theater": ("combo", (0, 0x17)),             # T
            "miniplayer": ("combo", (0, 0x0C)),          # I
            "captions": ("combo", (0, 0x06)),            # C
            "speed_down": ("combo", (MOD_SHIFT, 0x36)),  # Shift+,
            "speed_up": ("combo", (MOD_SHIFT, 0x37)),    # Shift+.
            "mute": ("combo", (0, 0x10)),                # M
            "next": ("combo", (MOD_SHIFT, 0x11)),        # Shift+N
            "prev": ("combo", (MOD_SHIFT, 0x13)),        # Shift+P
            "stop": ("named", "media_stop"),
        }
    elif prof == "netflix":
        mapping = {
            "play_pause": ("named", "space"),
            "seek_back": ("named", "left"),
            "seek_fwd": ("named", "right"),
            "fullscreen": ("combo", (0, 0x09)),          # F
            "skip_intro": ("combo", (0, 0x16)),          # S
            "mute": ("combo", (0, 0x10)),                # M
            "captions": ("combo", (0, 0x06)),            # C
            "audio_track": ("combo", (0, 0x04)),         # A
            "next": ("named", "media_next"),
            "prev": ("named", "media_previous"),
            "stop": ("named", "media_stop"),
        }
    elif prof == "vlc":
        mapping = {
            "play_pause": ("named", "space"),
            "seek_back": ("combo", (MOD_ALT, 0x50)),     # Alt+Left
            "seek_fwd": ("combo", (MOD_ALT, 0x4F)),      # Alt+Right
            "fullscreen": ("combo", (0, 0x09)),          # F
            "captions": ("combo", (0, 0x19)),            # V
            "audio_track": ("combo", (0, 0x05)),         # B
            "aspect_ratio": ("combo", (0, 0x04)),        # A
            "speed_down": ("combo", (0, 0x2F)),          # [
            "speed_up": ("combo", (0, 0x30)),            # ]
            "stop": ("combo", (0, 0x16)),                # S
            "next": ("combo", (0, 0x11)),                # N
            "prev": ("combo", (0, 0x13)),                # P
            "mute": ("combo", (0, 0x10)),                # M
        }
    elif prof == "spotify":
        mapping = {
            "play_pause": ("named", "space"),
            "next": ("combo", (MOD_CTRL, 0x4F)),         # Ctrl+Right
            "prev": ("combo", (MOD_CTRL, 0x50)),         # Ctrl+Left
            "like": ("combo", (MOD_ALT | MOD_SHIFT, 0x05)),  # Alt+Shift+B
            "shuffle": ("combo", (MOD_CTRL, 0x16)),      # Ctrl+S
            "repeat": ("combo", (MOD_CTRL, 0x15)),       # Ctrl+R
            "seek_back": ("combo", (MOD_SHIFT, 0x50)),   # Shift+Left
            "seek_fwd": ("combo", (MOD_SHIFT, 0x4F)),    # Shift+Right
            "mute": ("named", "volume_mute"),
            "stop": ("named", "media_stop"),
        }
    else:  # generic
        mapping = {
            "play_pause": ("named", "media_play_pause"),
            "next": ("named", "media_next"),
            "prev": ("named", "media_previous"),
            "stop": ("named", "media_stop"),
            "mute": ("named", "volume_mute"),
            "seek_back": ("named", "left"),
            "seek_fwd": ("named", "right"),
            "fullscreen": ("combo", (0, 0x09)),          # F (real VK_F)
        }

    spec = mapping.get(act)
    if not spec:
        return False
    kind, val = spec
    if kind == "named":
        backend.send_named_key(val)
    elif kind == "text":
        backend.send_text(val, 0)
    elif kind == "combo":
        mods, usage = val
        backend.send_combo(mods, usage)
    return True


def dispatch_presentation_key_fallback(mode: str, action: str, backend) -> bool:
    """Send PowerPoint or Browser presentation keystrokes via input backend."""
    m = "browser" if str(mode or "").strip().lower() == "browser" else "powerpoint"
    act = (action or "").strip().lower()
    if not act:
        return False

    if m == "browser":
        if act == "next":
            backend.send_named_key("right")
            return True
        if act == "prev":
            backend.send_named_key("left")
            return True
        if act in ("start", "start_current"):
            backend.send_named_key("f11")
            return True
        if act == "exit":
            backend.send_named_key("esc")
            return True
        if act == "black_screen":
            backend.send_combo(0, 0x05)  # B
            return True
        if act == "white_screen":
            backend.send_combo(0, 0x1A)  # W
            return True
        if act == "page_up":
            backend.send_named_key("page_up")
            return True
        if act == "page_down":
            backend.send_named_key("page_down")
            return True
        if act == "sync":
            return True
        return False

    # PowerPoint keyboard fallback
    if act == "next":
        backend.send_named_key("right")
        return True
    if act == "prev":
        backend.send_named_key("left")
        return True
    if act == "start":
        backend.send_combo(0, 0x3E)  # F5
        return True
    if act == "start_current":
        backend.send_combo(MOD_SHIFT, 0x3E)  # Shift+F5
        return True
    if act == "exit":
        backend.send_named_key("esc")
        return True
    if act == "black_screen":
        backend.send_text("b", 0)
        return True
    if act == "white_screen":
        backend.send_text("w", 0)
        return True
    if act == "sync":
        return True
    return False


# PowerShell 5.1 persistent worker script:
# - WinRT SMTC via System.Runtime.WindowsRuntime AsTask<TResult> + AsStreamForRead
# - System.Drawing thumbnail resize <= 160x160 JPEG (<= 48 KB)
# - Core Audio IAudioEndpointVolume COM interop
# - PowerPoint.Application COM slideshow control & per-slide try/catch NotesPage reading
_PS_WORKER_SCRIPT = r"""
$ErrorActionPreference = 'SilentlyContinue'

Add-Type -AssemblyName System.Runtime.WindowsRuntime
Add-Type -AssemblyName System.Drawing

$csharp = @"
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Text;

namespace TvRemoteWin {
    [Guid("5CDF2C82-841E-4546-9722-0CF74078229A"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    public interface IAudioEndpointVolume {
        int RegisterControlChangeNotify(IntPtr pNotify);
        int UnregisterControlChangeNotify(IntPtr pNotify);
        int GetChannelCount(out uint pnChannelCount);
        int SetMasterVolumeLevel(float fLevelDB, ref Guid pguidEventContext);
        int SetMasterVolumeLevelScalar(float fLevel, ref Guid pguidEventContext);
        int GetMasterVolumeLevel(out float pfLevelDB);
        int GetMasterVolumeLevelScalar(out float pfLevel);
        int SetChannelVolumeLevel(uint nChannel, float fLevelDB, ref Guid pguidEventContext);
        int SetChannelVolumeLevelScalar(uint nChannel, float fLevel, ref Guid pguidEventContext);
        int GetChannelVolumeLevel(uint nChannel, out float pfLevelDB);
        int GetChannelVolumeLevelScalar(uint nChannel, out float pfLevel);
        int SetMute([MarshalAs(UnmanagedType.Bool)] bool bMute, ref Guid pguidEventContext);
        int GetMute([MarshalAs(UnmanagedType.Bool)] out bool pbMute);
    }

    [Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    public interface IMMDevice {
        int Activate(ref Guid id, int clsCtx, IntPtr activationParams, [MarshalAs(UnmanagedType.IUnknown)] out object ppInterface);
    }

    [Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    public interface IMMDeviceEnumerator {
        int EnumAudioEndpoints(int dataFlow, int dwStateMask, out IntPtr ppDevices);
        int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice ppEndpoint);
    }

    [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
    public class MMDeviceEnumerator {}

    public static class CoreAudio {
        private static IAudioEndpointVolume GetVolumeEndpoint() {
            var enumerator = (IMMDeviceEnumerator)(new MMDeviceEnumerator());
            IMMDevice dev;
            int hr = enumerator.GetDefaultAudioEndpoint(0, 1, out dev);
            if (hr != 0 || dev == null) return null;
            Guid iid = typeof(IAudioEndpointVolume).GUID;
            object epObj;
            hr = dev.Activate(ref iid, 23, IntPtr.Zero, out epObj);
            if (hr != 0 || epObj == null) return null;
            return epObj as IAudioEndpointVolume;
        }

        public static bool GetVolume(out int level, out bool muted) {
            level = 50;
            muted = false;
            try {
                var ep = GetVolumeEndpoint();
                if (ep == null) return false;
                float scalar = 0.5f;
                bool m = false;
                ep.GetMasterVolumeLevelScalar(out scalar);
                ep.GetMute(out m);
                level = Math.Max(0, Math.Min(100, (int)Math.Round(scalar * 100.0)));
                muted = m;
                return true;
            } catch {
                return false;
            }
        }

        public static bool SetVolume(int? level, bool? muted, out int outLevel, out bool outMuted) {
            outLevel = 50;
            outMuted = false;
            try {
                var ep = GetVolumeEndpoint();
                if (ep == null) return false;
                Guid ctx = Guid.Empty;
                if (level.HasValue) {
                    int clamped = Math.Max(0, Math.Min(100, level.Value));
                    ep.SetMasterVolumeLevelScalar((float)(clamped / 100.0), ref ctx);
                }
                if (muted.HasValue) {
                    ep.SetMute(muted.Value, ref ctx);
                }
                return GetVolume(out outLevel, out outMuted);
            } catch {
                return false;
            }
        }
    }

    public static class WindowScanner {
        private delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);
        [DllImport("user32.dll")] private static extern bool EnumWindows(EnumWindowsProc lpEnumFunc, IntPtr lParam);
        [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr hWnd);
        [DllImport("user32.dll")] private static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowText(IntPtr hWnd, StringBuilder lpString, int nMaxCount);
        [DllImport("user32.dll")] private static extern int GetWindowTextLength(IntPtr hWnd);

        private static string ReadTitle(IntPtr hWnd) {
            if (hWnd == IntPtr.Zero) return "";
            int len = GetWindowTextLength(hWnd);
            if (len <= 0) return "";
            var sb = new StringBuilder(len + 1);
            GetWindowText(hWnd, sb, sb.Capacity);
            return sb.ToString().Trim();
        }

        public static string GetForegroundTitle() {
            return ReadTitle(GetForegroundWindow());
        }

        public static string[] GetVisibleTitles() {
            var list = new List<string>();
            EnumWindows((hWnd, lParam) => {
                if (IsWindowVisible(hWnd)) {
                    string t = ReadTitle(hWnd);
                    if (!string.IsNullOrEmpty(t)) list.Add(t);
                }
                return true;
            }, IntPtr.Zero);
            return list.ToArray();
        }
    }
}
"@
Add-Type -TypeDefinition $csharp -Language CSharp

$null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType=WindowsRuntime]
$null = [Windows.Storage.Streams.IRandomAccessStreamWithContentType, Windows.Storage.Streams, ContentType=WindowsRuntime]

$script:AsTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
})[0]

function Await-WinRt($WinRtOp, [Type]$ResultType) {
    $netTask = $script:AsTaskGeneric.MakeGenericMethod($ResultType).Invoke($null, @($WinRtOp))
    $netTask.Wait(3000) | Out-Null
    if (-not $netTask.IsCompleted) { return $null }
    return $netTask.Result
}

$script:SmtcManager = $null
function Get-SmtcManager {
    if ($null -eq $script:SmtcManager) {
        try {
            $op = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()
            $script:SmtcManager = Await-WinRt $op ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])
        } catch {
            $script:SmtcManager = $null
        }
    }
    return $script:SmtcManager
}

function Detect-Player($appId) {
    $fg = ([TvRemoteWin.WindowScanner]::GetForegroundTitle()).ToLowerInvariant()
    if ($fg.Contains("youtube")) { return "youtube" }
    if ($fg.Contains("netflix")) { return "netflix" }
    if ($fg.Contains("spotify")) { return "spotify" }
    if ($fg.Contains("vlc")) { return "vlc" }

    $aid = if ($appId) { $appId.ToLowerInvariant() } else { "" }
    if ($aid.Contains("spotify")) { return "spotify" }
    if ($aid.Contains("vlc")) { return "vlc" }

    $titles = [TvRemoteWin.WindowScanner]::GetVisibleTitles()
    foreach ($t in $titles) {
        $tl = $t.ToLowerInvariant()
        if ($tl.Contains(" - youtube") -or $tl.Contains("youtube")) { return "youtube" }
    }
    foreach ($t in $titles) {
        if ($t.ToLowerInvariant().Contains("netflix")) { return "netflix" }
    }
    foreach ($t in $titles) {
        $tl = $t.ToLowerInvariant()
        if ($tl.Contains("vlc media player") -or $tl.EndsWith(" - vlc")) { return "vlc" }
    }
    foreach ($t in $titles) {
        if ($t.ToLowerInvariant().Contains("spotify")) { return "spotify" }
    }
    return "generic"
}

function Resize-ThumbnailJpeg([byte[]]$rawBytes) {
    if ($null -eq $rawBytes -or $rawBytes.Length -eq 0) { return $null }
    try {
        $inMs = New-Object System.IO.MemoryStream(, $rawBytes)
        $img = [System.Drawing.Image]::FromStream($inMs)
        $maxDim = 160
        $scale = [Math]::Min(1.0, [Math]::Min($maxDim / [double]$img.Width, $maxDim / [double]$img.Height))
        $w = [Math]::Max(1, [int][Math]::Round($img.Width * $scale))
        $h = [Math]::Max(1, [int][Math]::Round($img.Height * $scale))
        $bmp = New-Object System.Drawing.Bitmap($w, $h)
        $gfx = [System.Drawing.Graphics]::FromImage($bmp)
        $gfx.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
        $gfx.DrawImage($img, 0, 0, $w, $h)
        $jpegCodec = [System.Drawing.Imaging.ImageCodecInfo]::GetImageEncoders() | Where-Object { $_.MimeType -eq 'image/jpeg' } | Select-Object -First 1
        $encParams = New-Object System.Drawing.Imaging.EncoderParameters(1)
        $encParams.Param[0] = New-Object System.Drawing.Imaging.EncoderParameter([System.Drawing.Imaging.Encoder]::Quality, [long]80)
        $outMs = New-Object System.IO.MemoryStream
        if ($jpegCodec) {
            $bmp.Save($outMs, $jpegCodec, $encParams)
        } else {
            $bmp.Save($outMs, [System.Drawing.Imaging.ImageFormat]::Jpeg)
        }
        $bytes = $outMs.ToArray()
        $outMs.Dispose(); $gfx.Dispose(); $bmp.Dispose(); $img.Dispose(); $inMs.Dispose()
        if ($bytes.Length -le 49152) { return $bytes }
    } catch {}
    if ($rawBytes.Length -le 49152) { return $rawBytes }
    return $null
}

$script:LastThumbKey = ""
$script:LastArtHash = ""
$script:LastArtB64 = ""
$script:LastArtMime = ""

function Read-NowPlaying {
    $mgr = Get-SmtcManager
    if ($null -eq $mgr) {
        return @{ type = "now_playing"; player = "generic"; appName = ""; title = ""; artist = ""; album = ""; status = "stopped"; positionMs = 0; durationMs = 0; artworkHash = ""; artworkMime = "" }
    }
    $session = $mgr.GetCurrentSession()
    if ($null -eq $session) {
        return @{ type = "now_playing"; player = "generic"; appName = ""; title = ""; artist = ""; album = ""; status = "stopped"; positionMs = 0; durationMs = 0; artworkHash = ""; artworkMime = "" }
    }
    $appId = [string]$session.SourceAppUserModelId
    $pbInfo = $session.GetPlaybackInfo()
    $pbStatus = if ($pbInfo) { [string]$pbInfo.PlaybackStatus } else { "Stopped" }
    $status = switch ($pbStatus.ToLowerInvariant()) {
        "playing" { "playing" }
        "paused"  { "paused" }
        default   { "stopped" }
    }
    $props = $null
    try {
        $props = Await-WinRt ($session.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
    } catch { $props = $null }

    $title = if ($props -and $props.Title) { [string]$props.Title } else { "" }
    $artist = if ($props -and $props.Artist) { [string]$props.Artist } else { "" }
    $album = if ($props -and $props.AlbumTitle) { [string]$props.AlbumTitle } else { "" }
    $tl = $session.GetTimelineProperties()
    $posMs = if ($tl) { [long][Math]::Max(0, $tl.Position.TotalMilliseconds) } else { 0 }
    $durMs = if ($tl) { [long][Math]::Max(0, $tl.EndTime.TotalMilliseconds) } else { 0 }
    $player = Detect-Player $appId
    $appName = if ($appId) { ($appId -split '!' | Select-Object -First 1) -replace '\.exe$','' } else { "" }

    $thumbKey = "$appId|$title|$artist"
    $artHash = ""
    $artMime = ""
    $artB64 = ""

    if ($props -and $props.Thumbnail) {
        if ($thumbKey -eq $script:LastThumbKey -and $script:LastArtHash) {
            $artHash = $script:LastArtHash
            $artMime = $script:LastArtMime
            $artB64 = $script:LastArtB64
        } else {
            try {
                $ras = Await-WinRt ($props.Thumbnail.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType])
                if ($ras) {
                    $netStream = [System.IO.WindowsRuntimeStreamExtensions]::AsStreamForRead($ras)
                    $ms = New-Object System.IO.MemoryStream
                    $netStream.CopyTo($ms)
                    $raw = $ms.ToArray()
                    $ms.Dispose(); $netStream.Dispose(); $ras.Dispose()
                    $resized = Resize-ThumbnailJpeg $raw
                    if ($resized) {
                        $sha = [System.Security.Cryptography.SHA256]::Create()
                        $hashBytes = $sha.ComputeHash($resized)
                        $sha.Dispose()
                        $hex = ([BitConverter]::ToString($hashBytes) -replace '-','').ToLowerInvariant().Substring(0, 16)
                        $b64 = [Convert]::ToBase64String($resized)
                        if ($b64.Length -le 65536) {
                            $artHash = $hex
                            $artMime = "image/jpeg"
                            $artB64 = $b64
                            $script:LastThumbKey = $thumbKey
                            $script:LastArtHash = $artHash
                            $script:LastArtMime = $artMime
                            $script:LastArtB64 = $artB64
                        }
                    }
                }
            } catch {}
        }
    } else {
        $script:LastThumbKey = ""
        $script:LastArtHash = ""
        $script:LastArtB64 = ""
        $script:LastArtMime = ""
    }

    return @{
        type = "now_playing"
        player = $player
        appName = $appName
        title = $title
        artist = $artist
        album = $album
        status = $status
        positionMs = $posMs
        durationMs = $durMs
        artworkHash = $artHash
        artworkMime = $artMime
        artworkBase64 = $artB64
    }
}

function Handle-PowerPoint($action) {
    $res = @{ type = "slide_info"; slideIndex = 0; totalSlides = 0; title = ""; notes = ""; inSlideshow = $false; handled = $false }
    try {
        $ppt = [Runtime.InteropServices.Marshal]::GetActiveObject("PowerPoint.Application")
        if ($null -eq $ppt) { return $res }

        if ($action -eq "start" -and $ppt.ActivePresentation) {
            try { $null = $ppt.ActivePresentation.SlideShowSettings.Run(); $res.handled = $true } catch {}
        } elseif ($action -eq "start_current" -and $ppt.ActivePresentation) {
            try {
                $curIdx = 1
                try { $curIdx = [int]$ppt.ActiveWindow.View.Slide.SlideIndex } catch {}
                $ssw = $ppt.ActivePresentation.SlideShowSettings.Run()
                if ($curIdx -gt 1) { $ssw.View.GotoSlide($curIdx) }
                $res.handled = $true
            } catch {}
        }

        if ($ppt.SlideShowWindows.Count -gt 0) {
            $win = $ppt.SlideShowWindows.Item(1)
            $view = $win.View
            $res.inSlideshow = $true
            switch ($action) {
                "next"         { $view.Next(); $res.handled = $true }
                "prev"         { $view.Previous(); $res.handled = $true }
                "exit"         { $view.Exit(); $res.inSlideshow = $false; $res.handled = $true; return $res }
                "black_screen" {
                    if ($view.State -eq 3) { $view.State = 1 } else { $view.State = 3 }
                    $res.handled = $true
                }
                "white_screen" {
                    if ($view.State -eq 4) { $view.State = 1 } else { $view.State = 4 }
                    $res.handled = $true
                }
                "sync"         { $res.handled = $true }
            }
            $pres = $win.Presentation
            $slide = $view.Slide
            if ($pres) { $res.totalSlides = [int]$pres.Slides.Count }
            if ($slide) {
                $res.slideIndex = [int]$slide.SlideIndex
                try {
                    if ($slide.Shapes.HasTitle -and $slide.Shapes.Title.HasTextFrame) {
                        $res.title = [string]$slide.Shapes.Title.TextFrame.TextRange.Text
                    }
                } catch {}
                try {
                    $notesShapes = $slide.NotesPage.Shapes
                    foreach ($sh in $notesShapes) {
                        try {
                            if ($sh.HasTextFrame -and $sh.PlaceholderFormat.Type -eq 2) {
                                $res.notes = [string]$sh.TextFrame.TextRange.Text
                                break
                            }
                        } catch {}
                    }
                } catch {}
            }
        }
    } catch {}
    return $res
}

[Console]::Out.WriteLine((@{ type = "worker_ready" } | ConvertTo-Json -Compress))
[Console]::Out.Flush()

:outer while ($true) {
    $line = [Console]::In.ReadLine()
    if ($null -eq $line) { break }
    $trimmed = $line.Trim()
    if (-not $trimmed) { continue }
    $req = $null
    try { $req = $trimmed | ConvertFrom-Json } catch { continue }
    $cmd = [string]$req.cmd
    $reqId = $req.reqId
    $out = $null

    switch ($cmd) {
        "get_now_playing" {
            $out = Read-NowPlaying
        }
        "get_volume" {
            $lvl = 50; $mut = $false
            $ok = [TvRemoteWin.CoreAudio]::GetVolume([ref]$lvl, [ref]$mut)
            $out = @{ type = "volume_state"; level = $lvl; muted = $mut; supported = $ok }
        }
        "set_volume" {
            $lvlNullable = $null
            if ($null -ne $req.level) { $lvlNullable = [int]$req.level }
            $mutNullable = $null
            if ($null -ne $req.muted) { $mutNullable = [bool]$req.muted }
            $outLvl = 50; $outMut = $false
            $ok = [TvRemoteWin.CoreAudio]::SetVolume($lvlNullable, $mutNullable, [ref]$outLvl, [ref]$outMut)
            $out = @{ type = "volume_state"; level = $outLvl; muted = $outMut; supported = $ok }
        }
        "ppt_action" {
            $out = Handle-PowerPoint ([string]$req.action)
        }
        "detect_player" {
            $out = @{ type = "detected_player"; player = (Detect-Player "") }
        }
        "quit" {
            break outer
        }
    }
    if ($null -ne $out) {
        if ($null -ne $reqId) { $out["reqId"] = $reqId }
        [Console]::Out.WriteLine(($out | ConvertTo-Json -Compress))
        [Console]::Out.Flush()
    }
}
"""


class WindowsMediaHelper:
    """
    Non-blocking manager around the persistent PowerShell 5.1 WinRT/COM/CoreAudio worker.
    Falls back cleanly on non-Windows, headless/unit-test environments, or if PS hangs.
    """

    def __init__(
        self,
        backend,
        on_push: Callable[[dict], None] | None = None,
        enable_worker: bool | None = None,
        poll_interval_s: float = 2.0,
    ):
        self.backend = backend
        self.on_push = on_push
        self.poll_interval_s = poll_interval_s
        self.artwork_cache = ArtworkCache()
        self._lock = threading.Lock()
        self._req_seq = 0
        self._pending: dict[int, queue.Queue] = {}
        self._proc: subprocess.Popen | None = None
        self._write_queue: queue.Queue[str | None] = queue.Queue()
        self._running = False
        self._ready_event = threading.Event()
        self._fallback_volume = 50
        self._fallback_muted = False
        self._last_now_playing_sig = None
        self._last_player = "generic"

        if enable_worker is None:
            enable_worker = (
                sys.platform == "win32"
                and "unittest" not in sys.modules
                and os.environ.get("TVREMOTE_HEADLESS", "") != "1"
            )
        self.worker_enabled = bool(enable_worker)

    def start(self) -> None:
        if not self.worker_enabled or self._running:
            return
        self._running = True
        try:
            creation_flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
            bootstrap_cmd = (
                "[Console]::InputEncoding=[Text.Encoding]::UTF8;"
                "[Console]::OutputEncoding=[Text.Encoding]::UTF8;"
                "$b=[Console]::In.ReadLine();"
                "$s=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($b));"
                "Invoke-Expression $s"
            )
            self._proc = subprocess.Popen(
                ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", bootstrap_cmd],
                stdin=subprocess.PIPE,
                stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL,
                creationflags=creation_flags,
            )
            script_b64 = base64.b64encode(_PS_WORKER_SCRIPT.encode("utf-8")).decode("ascii") + "\n"
            assert self._proc.stdin is not None
            self._proc.stdin.write(script_b64.encode("ascii"))
            self._proc.stdin.flush()

            threading.Thread(target=self._reader_loop, name="tvremote-ps-reader", daemon=True).start()
            threading.Thread(target=self._writer_loop, name="tvremote-ps-writer", daemon=True).start()
            threading.Thread(target=self._poll_loop, name="tvremote-ps-poll", daemon=True).start()
        except Exception:
            self._running = False
            self._proc = None

    def _reader_loop(self) -> None:
        proc = self._proc
        if not proc or not proc.stdout:
            return
        try:
            while self._running:
                raw = proc.stdout.readline()
                if not raw:
                    break
                line = raw.decode("utf-8", errors="ignore").strip()
                if not line:
                    continue
                try:
                    msg = json.loads(line)
                except json.JSONDecodeError:
                    continue
                if not isinstance(msg, dict):
                    continue
                if msg.get("type") == "worker_ready":
                    self._ready_event.set()
                    continue
                req_id = msg.pop("reqId", None)
                if req_id is not None:
                    with self._lock:
                        q = self._pending.get(int(req_id))
                    if q is not None:
                        q.put(msg)
                        continue
                self._handle_async_push(msg)
        except Exception:
            pass

    def _writer_loop(self) -> None:
        proc = self._proc
        if not proc or not proc.stdin:
            return
        while self._running:
            item = self._write_queue.get()
            if item is None:
                break
            try:
                proc.stdin.write((item + "\n").encode("utf-8"))
                proc.stdin.flush()
            except Exception:
                break

    def _poll_loop(self) -> None:
        self._ready_event.wait(timeout=8.0)
        while self._running:
            try:
                if self.on_push is not None:
                    np = self.get_now_playing(force_artwork=False, timeout=1.5)
                    sig = (
                        np.get("status"),
                        np.get("player"),
                        np.get("title"),
                        np.get("artist"),
                        np.get("artworkHash"),
                    )
                    if sig != self._last_now_playing_sig:
                        self._last_now_playing_sig = sig
                        self.on_push(np)
            except Exception:
                pass
            time.sleep(self.poll_interval_s)

    def _handle_async_push(self, msg: dict) -> None:
        if self.on_push is None:
            return
        if msg.get("type") == "now_playing":
            self.on_push(format_now_playing_message(msg, self.artwork_cache, force_artwork=False))
        else:
            self.on_push(msg)

    def _request(self, payload: dict, timeout: float = 2.0) -> dict | None:
        if not self._running or not self._proc or not self._ready_event.is_set():
            return None
        q: queue.Queue = queue.Queue(maxsize=1)
        with self._lock:
            self._req_seq += 1
            req_id = self._req_seq
            self._pending[req_id] = q
        cmd = dict(payload)
        cmd["reqId"] = req_id
        self._write_queue.put(json.dumps(cmd, separators=(",", ":")))
        try:
            return q.get(timeout=timeout)
        except queue.Empty:
            return None
        finally:
            with self._lock:
                self._pending.pop(req_id, None)

    def detect_active_player(self) -> str:
        if sys.platform == "win32":
            fg, titles = get_windows_titles()
            detected = classify_player(foreground_title=fg, window_titles=titles)
            if detected != "generic":
                self._last_player = detected
                return detected
        return self._last_player

    def handle_media_action(self, player: str, action: str) -> bool:
        detected = self.detect_active_player()
        return dispatch_media_action(player, action, self.backend, detected_player=detected)

    def get_now_playing(self, force_artwork: bool = True, timeout: float = 2.0) -> dict:
        resp = self._request({"cmd": "get_now_playing"}, timeout=timeout)
        if resp is None:
            return format_now_playing_message({"status": "stopped"}, self.artwork_cache)
        msg = format_now_playing_message(resp, self.artwork_cache, force_artwork=force_artwork)
        if msg.get("player"):
            self._last_player = msg["player"]
        return msg

    def get_volume(self, timeout: float = 1.5) -> dict:
        resp = self._request({"cmd": "get_volume"}, timeout=timeout)
        if resp and resp.get("supported"):
            self._fallback_volume = clamp_volume(resp.get("level"), self._fallback_volume)
            self._fallback_muted = bool(resp.get("muted", False))
            return {"type": "volume_state", "level": self._fallback_volume, "muted": self._fallback_muted}
        return {"type": "volume_state", "level": self._fallback_volume, "muted": self._fallback_muted}

    def set_volume(self, level: int | None = None, muted: bool | None = None, timeout: float = 1.5) -> dict:
        clamped_level = clamp_volume(level) if level is not None else None
        resp = self._request({"cmd": "set_volume", "level": clamped_level, "muted": muted}, timeout=timeout)
        if resp and resp.get("supported"):
            self._fallback_volume = clamp_volume(resp.get("level"), self._fallback_volume)
            self._fallback_muted = bool(resp.get("muted", False))
            return {"type": "volume_state", "level": self._fallback_volume, "muted": self._fallback_muted}

        # Fallback to VK volume keys on non-Windows / headless / no audio device
        prev_level = self._fallback_volume
        if clamped_level is not None:
            if clamped_level > prev_level:
                self.backend.send_named_key("volume_up")
            elif clamped_level < prev_level:
                self.backend.send_named_key("volume_down")
            self._fallback_volume = clamped_level
        if muted is not None:
            if bool(muted) != self._fallback_muted:
                self.backend.send_named_key("volume_mute")
            self._fallback_muted = bool(muted)
        return {"type": "volume_state", "level": self._fallback_volume, "muted": self._fallback_muted}

    def handle_presentation_action(self, mode: str, action: str) -> dict:
        m = "browser" if str(mode or "").strip().lower() == "browser" else "powerpoint"
        act = (action or "").strip().lower()
        if m == "powerpoint":
            resp = self._request({"cmd": "ppt_action", "action": act}, timeout=2.0)
            if resp and resp.get("handled"):
                return {
                    "type": "slide_info",
                    "slideIndex": max(0, int(resp.get("slideIndex") or 0)),
                    "totalSlides": max(0, int(resp.get("totalSlides") or 0)),
                    "title": str(resp.get("title") or ""),
                    "notes": str(resp.get("notes") or ""),
                    "inSlideshow": bool(resp.get("inSlideshow", False)),
                }
        dispatch_presentation_key_fallback(m, act, self.backend)
        return {
            "type": "slide_info",
            "slideIndex": 0,
            "totalSlides": 0,
            "title": "",
            "notes": "",
            "inSlideshow": False,
        }

    def stop(self) -> None:
        self._running = False
        try:
            self._write_queue.put_nowait(json.dumps({"cmd": "quit"}))
            self._write_queue.put_nowait(None)
        except Exception:
            pass
        proc = self._proc
        self._proc = None
        if proc is not None:
            try:
                proc.terminate()
            except Exception:
                pass
