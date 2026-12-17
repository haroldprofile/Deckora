#!/usr/bin/env python3
"""
Pure-Python QR Code encoder (ISO/IEC 18004 Versions 1-10, EC Level L, Byte mode),
terminal half-block renderer, optional Tkinter QR popup, pairing URI codec,
and per-install token storage for TvRemote PC Companion.

Zero third-party packages required (Python 3.13 stdlib only).
"""

from __future__ import annotations

import json
import os
from pathlib import Path
import re
import secrets
import urllib.parse

DEFAULT_PORT = 50007
TOKEN_RE = re.compile(r"^[A-Za-z0-9_-]{4,32}$")
DEFAULT_CONFIG_DIR = Path.home() / ".tvremote"
DEFAULT_CONFIG_PATH = DEFAULT_CONFIG_DIR / "receiver_config.json"

# ISO/IEC 18004 Version 1..10 EC Level L specification:
# version: (total_cw, data_cw, blocks_tuple, align_centers, rem_bits)
# blocks_tuple is list of (block_count, data_cw_per_block, ec_cw_per_block)
_QR_V1_10_L = {
    1: (26, 19, [(1, 19, 7)], [], 0),
    2: (44, 34, [(1, 34, 10)], [6, 18], 7),
    3: (70, 55, [(1, 55, 15)], [6, 22], 7),
    4: (100, 80, [(1, 80, 20)], [6, 26], 7),
    5: (134, 108, [(1, 108, 26)], [6, 30], 7),
    6: (172, 136, [(2, 68, 18)], [6, 34], 7),
    7: (196, 156, [(2, 78, 20)], [6, 22, 38], 0),
    8: (242, 194, [(2, 97, 24)], [6, 24, 42], 0),
    9: (292, 232, [(2, 116, 30)], [6, 26, 46], 0),
    10: (346, 274, [(2, 68, 18), (2, 69, 18)], [6, 28, 50], 0),
}


class QrMatrix:
    """2D boolean matrix representing QR modules (True = dark, False = light)."""

    def __init__(self, version: int, size: int, modules: list[list[bool]]):
        self.version = version
        self.size = size
        self.modules = modules

    def __getitem__(self, pos: tuple[int, int]) -> bool:
        r, c = pos
        return self.modules[r][c]

    def get(self, r: int, c: int) -> bool:
        return self.modules[r][c]


def _gf_mul(a: int, b: int) -> int:
    x = a
    y = b
    res = 0
    while y > 0:
        if y & 1:
            res ^= x
        x <<= 1
        if x & 0x100:
            x ^= 0x11D
        y >>= 1
    return res


def _rs_generator(ec_count: int) -> list[int]:
    gen = [1]
    root = 1
    for _ in range(ec_count):
        nxt = [0] * (len(gen) + 1)
        for i, g in enumerate(gen):
            nxt[i] ^= g
            nxt[i + 1] ^= _gf_mul(g, root)
        gen = nxt
        root = _gf_mul(root, 2)
    return gen


def _reed_solomon(data: bytes | list[int], ec_count: int) -> list[int]:
    gen = _rs_generator(ec_count)
    rem = [0] * ec_count
    for b in data:
        factor = (b & 0xFF) ^ rem[0]
        for i in range(ec_count - 1):
            rem[i] = rem[i + 1]
        rem[ec_count - 1] = 0
        for i in range(ec_count):
            rem[i] ^= _gf_mul(gen[i + 1], factor)
    return rem


def compute_format_bits(ec_level_bits: int = 0b01, mask_id: int = 0) -> int:
    """15-bit BCH(15,5) format information with ISO mask 0x5412."""
    data = ((ec_level_bits & 0x03) << 3) | (mask_id & 0x07)
    rem = data << 10
    poly = 0x537
    for i in range(14, 9, -1):
        if (rem >> i) & 1:
            rem ^= poly << (i - 10)
    return ((data << 10) | rem) ^ 0x5412


def compute_version_bits(version: int) -> int:
    """18-bit BCH(18,6) version information for QR Versions >= 7."""
    rem = version << 12
    poly = 0x1F25
    for i in range(17, 11, -1):
        if (rem >> i) & 1:
            rem ^= poly << (i - 12)
    return (version << 12) | rem


def _select_version(byte_len: int, max_version: int = 10) -> int:
    capped_max = min(max_version, 10)
    for ver in range(1, capped_max + 1):
        _, data_cw, _, _, _ = _QR_V1_10_L[ver]
        count_bits = 8 if ver <= 9 else 16
        # 4-bit mode indicator + count_bits + 8*byte_len <= data_cw*8
        if 4 + count_bits + byte_len * 8 <= data_cw * 8:
            return ver
    raise ValueError(
        f"Payload too large ({byte_len} bytes) for QR Version 1-{capped_max} EC Level L"
    )


def _encode_data_codewords(payload: bytes, version: int, data_cw: int) -> list[int]:
    bits: list[int] = []

    def append_bits(val: int, count: int) -> None:
        for i in range(count - 1, -1, -1):
            bits.append((val >> i) & 1)

    append_bits(0b0100, 4)  # Byte mode
    count_bits = 8 if version <= 9 else 16
    append_bits(len(payload), count_bits)
    for b in payload:
        append_bits(b, 8)

    cap_bits = data_cw * 8
    term = min(4, cap_bits - len(bits))
    bits.extend([0] * term)
    while len(bits) % 8 != 0:
        bits.append(0)

    out: list[int] = []
    for i in range(0, len(bits), 8):
        val = 0
        for j in range(8):
            val = (val << 1) | bits[i + j]
        out.append(val)

    pad_toggle = True
    while len(out) < data_cw:
        out.append(0xEC if pad_toggle else 0x11)
        pad_toggle = not pad_toggle
    return out


def _build_codeword_stream(data_bytes: list[int], blocks_spec: list[tuple[int, int, int]]) -> list[int]:
    data_blocks: list[list[int]] = []
    ec_blocks: list[list[int]] = []
    offset = 0
    for count, data_per_blk, ec_per_blk in blocks_spec:
        for _ in range(count):
            blk = data_bytes[offset : offset + data_per_blk]
            offset += data_per_blk
            data_blocks.append(blk)
            ec_blocks.append(_reed_solomon(blk, ec_per_blk))

    stream: list[int] = []
    max_data_len = max(len(b) for b in data_blocks)
    for idx in range(max_data_len):
        for blk in data_blocks:
            if idx < len(blk):
                stream.append(blk[idx])

    max_ec_len = max(len(b) for b in ec_blocks)
    for idx in range(max_ec_len):
        for blk in ec_blocks:
            if idx < len(blk):
                stream.append(blk[idx])

    return stream


def _mask_condition(mask_id: int, r: int, c: int) -> bool:
    if mask_id == 0:
        return (r + c) % 2 == 0
    if mask_id == 1:
        return r % 2 == 0
    if mask_id == 2:
        return c % 3 == 0
    if mask_id == 3:
        return (r + c) % 3 == 0
    if mask_id == 4:
        return ((r // 2) + (c // 3)) % 2 == 0
    if mask_id == 5:
        return ((r * c) % 2) + ((r * c) % 3) == 0
    if mask_id == 6:
        return (((r * c) % 2) + ((r * c) % 3)) % 2 == 0
    return (((r + c) % 2) + ((r * c) % 3)) % 2 == 0


def _penalty_score(modules: list[list[bool]]) -> int:
    size = len(modules)
    score = 0

    # N1: 5+ consecutive same-color modules in row or column
    for r in range(size):
        run = 1
        prev = modules[r][0]
        for c in range(1, size):
            cur = modules[r][c]
            if cur == prev:
                run += 1
            else:
                if run >= 5:
                    score += 3 + (run - 5)
                run = 1
                prev = cur
        if run >= 5:
            score += 3 + (run - 5)

    for c in range(size):
        run = 1
        prev = modules[0][c]
        for r in range(1, size):
            cur = modules[r][c]
            if cur == prev:
                run += 1
            else:
                if run >= 5:
                    score += 3 + (run - 5)
                run = 1
                prev = cur
        if run >= 5:
            score += 3 + (run - 5)

    # N2: 2x2 same-color blocks
    for r in range(size - 1):
        row0 = modules[r]
        row1 = modules[r + 1]
        for c in range(size - 1):
            v = row0[c]
            if row0[c + 1] == v and row1[c] == v and row1[c + 1] == v:
                score += 3

    # N3: finder-like patterns 1011101 with 4 light modules before or after
    p1 = (True, False, True, True, True, False, True, False, False, False, False)
    p2 = (False, False, False, False, True, False, True, True, True, False, True)
    for r in range(size):
        row = modules[r]
        for c in range(size - 10):
            sl = tuple(row[c : c + 11])
            if sl == p1 or sl == p2:
                score += 40
    for c in range(size):
        for r in range(size - 10):
            sl = tuple(modules[r + k][c] for k in range(11))
            if sl == p1 or sl == p2:
                score += 40

    # N4: dark module proportion deviation from 50%
    dark = sum(1 for r in range(size) for c in range(size) if modules[r][c])
    pct = (dark * 100) // (size * size)
    prev_mult = abs((pct // 5) * 5 - 50) // 5
    next_mult = abs(((pct // 5) * 5 + 5) - 50) // 5
    score += min(prev_mult, next_mult) * 10
    return score


def encode_qr(text: str, max_version: int = 10) -> QrMatrix:
    """Encode UTF-8 text into a QR matrix (Versions 1-10, EC Level L, Byte mode)."""
    if not text:
        raise ValueError("QR payload cannot be empty")
    payload = text.encode("utf-8")
    version = _select_version(len(payload), max_version=max_version)
    _, data_cw, blocks_spec, align_centers, rem_bits = _QR_V1_10_L[version]
    size = 17 + 4 * version

    data_bytes = _encode_data_codewords(payload, version, data_cw)
    stream = _build_codeword_stream(data_bytes, blocks_spec)

    bits: list[bool] = []
    for cw in stream:
        for b in range(7, -1, -1):
            bits.append(bool((cw >> b) & 1))
    bits.extend([False] * rem_bits)

    base = [[False] * size for _ in range(size)]
    reserved = [[False] * size for _ in range(size)]

    def set_mod(r: int, c: int, dark: bool) -> None:
        if 0 <= r < size and 0 <= c < size:
            base[r][c] = dark
            reserved[r][c] = True

    def draw_finder(top: int, left: int) -> None:
        for dr in range(-1, 8):
            for dc in range(-1, 8):
                r, c = top + dr, left + dc
                if not (0 <= r < size and 0 <= c < size):
                    continue
                dark = (
                    0 <= dr <= 6
                    and 0 <= dc <= 6
                    and (dr in (0, 6) or dc in (0, 6) or (2 <= dr <= 4 and 2 <= dc <= 4))
                )
                set_mod(r, c, dark)

    draw_finder(0, 0)
    draw_finder(0, size - 7)
    draw_finder(size - 7, 0)

    # Alignment patterns
    for ar in align_centers:
        for ac in align_centers:
            # Skip positions overlapping the 3 finder patterns
            if (ar <= 8 and ac <= 8) or (ar <= 8 and ac >= size - 9) or (ar >= size - 9 and ac <= 8):
                continue
            for dr in range(-2, 3):
                for dc in range(-2, 3):
                    set_mod(ar + dr, ac + dc, max(abs(dr), abs(dc)) != 1)

    # Timing patterns
    for i in range(8, size - 8):
        dark = (i % 2) == 0
        set_mod(6, i, dark)
        set_mod(i, 6, dark)

    # Dark module
    set_mod(size - 8, 8, True)

    # Reserve format info regions
    for i in range(9):
        if i != 6:
            reserved[8][i] = True
            reserved[i][8] = True
    for i in range(8):
        reserved[8][size - 1 - i] = True
        reserved[size - 1 - i][8] = True

    # Version info for V7..V10
    if version >= 7:
        ver_bits = compute_version_bits(version)
        for i in range(18):
            bit = bool((ver_bits >> i) & 1)
            row_tr = i // 3
            col_tr = size - 11 + (i % 3)
            set_mod(row_tr, col_tr, bit)

            row_bl = size - 11 + (i % 3)
            col_bl = i // 3
            set_mod(row_bl, col_bl, bit)

    # Evaluate all 8 masks and choose lowest penalty
    best_modules: list[list[bool]] | None = None
    best_score = 1 << 30

    top_left_coords = [
        (8, 0), (8, 1), (8, 2), (8, 3), (8, 4), (8, 5), (8, 7), (8, 8),
        (7, 8), (5, 8), (4, 8), (3, 8), (2, 8), (1, 8), (0, 8),
    ]

    for mask_id in range(8):
        grid = [row[:] for row in base]
        bit_idx = 0
        total_bits = len(bits)
        upward = True
        col = size - 1
        while col > 0:
            if col == 6:
                col -= 1
            for step in range(size):
                row = (size - 1 - step) if upward else step
                for dc in (0, 1):
                    c = col - dc
                    if not reserved[row][c]:
                        b = bits[bit_idx] if bit_idx < total_bits else False
                        bit_idx += 1
                        if _mask_condition(mask_id, row, c):
                            b = not b
                        grid[row][c] = b
            upward = not upward
            col -= 2

        fmt = compute_format_bits(0b01, mask_id)
        for i, (r, c) in enumerate(top_left_coords):
            grid[r][c] = bool((fmt >> (14 - i)) & 1)
        for i in range(7):
            grid[size - 1 - i][8] = bool((fmt >> (14 - i)) & 1)
        for i in range(8):
            grid[8][size - 8 + i] = bool((fmt >> (7 - i)) & 1)

        score = _penalty_score(grid)
        if score < best_score:
            best_score = score
            best_modules = grid

    assert best_modules is not None
    return QrMatrix(version=version, size=size, modules=best_modules)


def render_terminal_qr(data: str | QrMatrix, quiet: int = 2, invert: bool = True) -> str:
    """
    Render a QR matrix using Unicode half-blocks so 2 vertical modules fit per line.

    When invert=True (default, ideal for dark terminal backgrounds), light modules and
    the quiet zone are drawn with bright block characters and dark modules with spaces.
    """
    matrix = encode_qr(data) if isinstance(data, str) else data
    total = matrix.size + quiet * 2

    def is_dark(r: int, c: int) -> bool:
        mr, mc = r - quiet, c - quiet
        if 0 <= mr < matrix.size and 0 <= mc < matrix.size:
            return matrix.get(mr, mc)
        return False

    lines: list[str] = []
    for r in range(0, total, 2):
        chars: list[str] = []
        for c in range(total):
            top = is_dark(r, c)
            bot = is_dark(r + 1, c) if (r + 1) < total else False
            if invert:
                top = not top
                bot = not bot
            if top and bot:
                chars.append("\u2588")
            elif top and not bot:
                chars.append("\u2580")
            elif not top and bot:
                chars.append("\u2584")
            else:
                chars.append(" ")
        lines.append("".join(chars))
    return "\n".join(lines)


def is_valid_token(token: str) -> bool:
    return bool(TOKEN_RE.match((token or "").strip()))


def generate_pairing_token() -> str:
    # 12 bytes -> 16 URL-safe chars [A-Za-z0-9_-]
    return secrets.token_urlsafe(12)


def normalize_remote_endpoint(raw: str) -> str:
    trimmed = (raw or "").strip()
    if not trimmed:
        return ""
    low = trimmed.lower()
    if low.startswith("https://"):
        return "wss://" + trimmed[len("https://") :]
    if low.startswith("http://"):
        return "ws://" + trimmed[len("http://") :]
    return trimmed


def build_pair_uri(
    lan_host: str = "",
    port: int = DEFAULT_PORT,
    token: str = "",
    pc_name: str = "",
    remote_endpoint: str = "",
    version: int = 1,
) -> str:
    params: list[tuple[str, str]] = [("v", str(int(version)))]
    if lan_host.strip():
        params.append(("h", lan_host.strip()))
    safe_port = max(1, min(65535, int(port)))
    params.append(("p", str(safe_port)))
    if token.strip():
        params.append(("t", token.strip()))
    if pc_name.strip():
        params.append(("n", pc_name.strip()))
    norm_remote = normalize_remote_endpoint(remote_endpoint)
    if norm_remote:
        params.append(("r", norm_remote))
    return "tvremote://pair?" + urllib.parse.urlencode(params, quote_via=urllib.parse.quote)


def parse_pair_uri(raw: str | None) -> dict | None:
    """Parse tvremote://pair?... URI matching PcPairingQrCodec in PcControlModels.kt."""
    text = (raw or "").strip()
    if not text:
        return None
    try:
        parsed = urllib.parse.urlparse(text)
    except Exception:
        return None
    if parsed.scheme.lower() != "tvremote" or parsed.netloc.lower() != "pair":
        return None
    if not parsed.query:
        return None

    params = {}
    for pair in parsed.query.split("&"):
        if not pair:
            continue
        if "=" in pair:
            k, v = pair.split("=", 1)
        else:
            k, v = pair, ""
        dk = urllib.parse.unquote_plus(k).strip()
        dv = urllib.parse.unquote_plus(v).strip()
        if dk:
            params[dk] = dv

    try:
        version = int(params.get("v", ""))
    except ValueError:
        return None
    if version != 1:
        return None

    port_raw = params.get("p", "")
    if not port_raw:
        port = DEFAULT_PORT
    else:
        try:
            port = int(port_raw)
        except ValueError:
            return None
        if not (1 <= port <= 65535):
            return None

    lan_host = params.get("h", "").strip()
    remote = normalize_remote_endpoint(params.get("r", "").strip())
    if remote:
        low_r = remote.lower()
        if not (low_r.startswith("wss://") or low_r.startswith("ws://") or low_r.startswith("tcp://")):
            return None

    if not lan_host and not remote:
        return None

    token = params.get("t", "").strip()
    if not is_valid_token(token):
        return None

    pc_name = params.get("n", "").strip()
    return {
        "version": version,
        "lan_host": lan_host,
        "port": port,
        "token": token,
        "pc_name": pc_name,
        "remote_endpoint": remote,
    }


def load_or_create_token(
    pin: str = "",
    rotate: bool = False,
    config_path: Path | None = None,
) -> str:
    """
    Load or generate the per-install pairing token in ~/.tvremote/receiver_config.json.
    Never logs or prints the token.
    """
    explicit = (pin or "").strip()
    if explicit:
        return explicit

    cfg_path = Path(config_path) if config_path else DEFAULT_CONFIG_PATH
    data: dict = {}
    if cfg_path.exists():
        try:
            loaded = json.loads(cfg_path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                data = loaded
        except Exception:
            data = {}

    existing = str(data.get("token", "")).strip()
    if existing and is_valid_token(existing) and not rotate:
        return existing

    token = generate_pairing_token()
    data["token"] = token
    cfg_path.parent.mkdir(parents=True, exist_ok=True)
    cfg_path.write_text(json.dumps(data, indent=2), encoding="utf-8")
    try:
        os.chmod(cfg_path, 0o600)
    except OSError:
        pass
    return token


def show_qr_window(
    uri: str,
    summary: str = "",
    title: str = "TvRemote — Scan to Pair",
    cell_px: int = 6,
) -> bool:
    """
    Display a Tkinter popup window containing the QR code.
    Returns True if displayed, False if Tkinter/display is unavailable.
    """
    try:
        import tkinter as tk
    except Exception:
        return False

    try:
        matrix = encode_qr(uri)
    except ValueError:
        parsed = parse_pair_uri(uri)
        if parsed is not None:
            compact_uri = build_pair_uri(
                lan_host=parsed["lan_host"],
                port=parsed["port"],
                token=parsed["token"],
                pc_name="",
                remote_endpoint=parsed["remote_endpoint"],
                version=parsed["version"],
            )
            try:
                matrix = encode_qr(compact_uri)
            except ValueError:
                return False
        else:
            return False
    quiet = 3
    dim = (matrix.size + quiet * 2) * cell_px

    try:
        root = tk.Tk()
    except Exception:
        return False

    root.title(title)
    root.configure(bg="#0F172A")
    root.resizable(False, False)

    canvas = tk.Canvas(
        root,
        width=dim,
        height=dim,
        bg="#FFFFFF",
        highlightthickness=0,
    )
    canvas.pack(padx=18, pady=(18, 10))

    for r in range(matrix.size):
        for c in range(matrix.size):
            if matrix.get(r, c):
                x0 = (c + quiet) * cell_px
                y0 = (r + quiet) * cell_px
                canvas.create_rectangle(
                    x0,
                    y0,
                    x0 + cell_px,
                    y0 + cell_px,
                    fill="#0F172A",
                    outline="#0F172A",
                )

    info_text = summary or "Open TvRemote -> Tools / Devices -> Scan PC QR"
    lbl = tk.Label(
        root,
        text=info_text,
        fg="#E2E8F0",
        bg="#0F172A",
        font=("Segoe UI", 10),
        wraplength=max(dim, 260),
        justify="center",
    )
    lbl.pack(padx=16, pady=(0, 10))

    btn = tk.Button(
        root,
        text="Close",
        command=root.destroy,
        bg="#38BDF8",
        fg="#0F172A",
        relief="flat",
        padx=18,
        pady=6,
    )
    btn.pack(pady=(0, 16))
    root.mainloop()
    return True
