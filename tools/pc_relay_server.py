#!/usr/bin/env python3
"""
TvRemote Zero-Account WebSocket Rendezvous Relay Server.

Allows a PC behind NAT/CGNAT and an Android phone on any network to exchange
end-to-end HMAC-authenticated NDJSON frames without user accounts or databases.

Protocol:
  Host connects:   ws(s)://<relay>/ws?role=host&room=<roomId>&token=<hostToken>
  Client connects: ws(s)://<relay>/ws?role=client&room=<roomId>

Security & Limits:
  - Host token required and verified via constant-time compare on room ownership.
  - Max WebSocket frame payload capped at 262,144 bytes (close code 1009 if exceeded).
  - 20s WebSocket ping/pong keepalive.
  - Room expires immediately when host disconnects.

Zero third-party packages required (Python 3.13 stdlib only).
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import os
import socket
import struct
import threading
import time
import urllib.parse

WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
MAX_FRAME_SIZE = 262_144
PING_INTERVAL_S = 20.0

OP_CONT = 0x0
OP_TEXT = 0x1
OP_BIN = 0x2
OP_CLOSE = 0x8
OP_PING = 0x9
OP_PONG = 0xA


def ws_accept_key(sec_key: str) -> str:
    digest = hashlib.sha1((sec_key.strip() + WS_GUID).encode("ascii")).digest()
    return base64.b64encode(digest).decode("ascii")


def ws_encode_frame(opcode: int, payload: bytes = b"", mask: bool = False) -> bytes:
    """Encode an RFC 6455 WebSocket frame."""
    length = len(payload)
    header = bytearray([0x80 | (opcode & 0x0F)])
    mask_bit = 0x80 if mask else 0x00
    if length < 126:
        header.append(mask_bit | length)
    elif length <= 0xFFFF:
        header.append(mask_bit | 126)
        header.extend(struct.pack("!H", length))
    else:
        header.append(mask_bit | 127)
        header.extend(struct.pack("!Q", length))

    if mask:
        mask_key = os.urandom(4)
        header.extend(mask_key)
        masked = bytes(b ^ mask_key[i & 3] for i, b in enumerate(payload))
        return bytes(header) + masked
    return bytes(header) + payload


def _recv_exact(sock: socket.socket, n: int) -> bytes | None:
    chunks = []
    remaining = n
    while remaining > 0:
        try:
            chunk = sock.recv(remaining)
        except OSError:
            return None
        if not chunk:
            return None
        chunks.append(chunk)
        remaining -= len(chunk)
    return b"".join(chunks)


def ws_read_frame(sock: socket.socket, max_size: int = MAX_FRAME_SIZE) -> tuple[int, bytes] | None:
    """
    Read one complete RFC 6455 message (handling fragmented continuation frames).
    Raises ValueError("frame_too_large") if payload exceeds max_size.
    Returns (opcode, payload_bytes) or None on EOF/socket error.
    """
    msg_opcode: int | None = None
    fragments: list[bytes] = []
    total_len = 0

    while True:
        hdr = _recv_exact(sock, 2)
        if hdr is None:
            return None
        b0, b1 = hdr[0], hdr[1]
        fin = bool(b0 & 0x80)
        opcode = b0 & 0x0F
        masked = bool(b1 & 0x80)
        length = b1 & 0x7F

        if length == 126:
            ext = _recv_exact(sock, 2)
            if ext is None:
                return None
            length = struct.unpack("!H", ext)[0]
        elif length == 127:
            ext = _recv_exact(sock, 8)
            if ext is None:
                return None
            length = struct.unpack("!Q", ext)[0]

        if length > max_size or (total_len + length) > max_size:
            raise ValueError("frame_too_large")

        mask_key = b""
        if masked:
            mask_key = _recv_exact(sock, 4) or b""
            if len(mask_key) != 4:
                return None

        payload = _recv_exact(sock, length) if length > 0 else b""
        if payload is None:
            return None
        if masked and payload:
            payload = bytes(b ^ mask_key[i & 3] for i, b in enumerate(payload))

        # Control frames (ping/pong/close) may arrive between fragments
        if opcode >= 0x8:
            return opcode, payload

        if msg_opcode is None:
            msg_opcode = opcode
        fragments.append(payload)
        total_len += len(payload)
        if fin:
            return msg_opcode, b"".join(fragments)


def read_http_upgrade_request(sock: socket.socket, max_header_bytes: int = 16_384) -> tuple[str, dict[str, str]] | None:
    """Read HTTP GET request line + headers from a freshly accepted socket."""
    buf = bytearray()
    while b"\r\n\r\n" not in buf:
        if len(buf) >= max_header_bytes:
            return None
        try:
            chunk = sock.recv(4096)
        except OSError:
            return None
        if not chunk:
            return None
        buf.extend(chunk)
    raw_head, _ = bytes(buf).split(b"\r\n\r\n", 1)
    lines = raw_head.decode("iso-8859-1", errors="ignore").split("\r\n")
    if not lines:
        return None
    req_parts = lines[0].split(" ")
    if len(req_parts) < 2 or req_parts[0].upper() != "GET":
        return None
    path = req_parts[1]
    headers: dict[str, str] = {}
    for line in lines[1:]:
        if ":" in line:
            k, v = line.split(":", 1)
            headers[k.strip().lower()] = v.strip()
    return path, headers


def send_http_error(sock: socket.socket, code: int, reason: str, body: str = "") -> None:
    payload = body.encode("utf-8")
    resp = (
        f"HTTP/1.1 {code} {reason}\r\n"
        f"Content-Type: text/plain; charset=utf-8\r\n"
        f"Content-Length: {len(payload)}\r\n"
        f"Connection: close\r\n\r\n"
    ).encode("ascii") + payload
    try:
        sock.sendall(resp)
    except OSError:
        pass


class _WsPeer:
    def __init__(self, sock: socket.socket, role: str, room_id: str):
        self.sock = sock
        self.role = role
        self.room_id = room_id
        self.send_lock = threading.Lock()
        self.closed = False

    def send_frame(self, opcode: int, payload: bytes = b"") -> bool:
        if self.closed:
            return False
        frame = ws_encode_frame(opcode, payload, mask=False)
        with self.send_lock:
            if self.closed:
                return False
            try:
                self.sock.sendall(frame)
                return True
            except OSError:
                self.closed = True
                return False

    def close(self, code: int = 1000, reason: str = "") -> None:
        if self.closed:
            return
        try:
            payload = struct.pack("!H", code) + reason.encode("utf-8")[:120]
            with self.send_lock:
                self.sock.sendall(ws_encode_frame(OP_CLOSE, payload, mask=False))
                try:
                    self.sock.shutdown(socket.SHUT_WR)
                except OSError:
                    pass
        except OSError:
            pass
        self.closed = True
        try:
            time.sleep(0.02)
            self.sock.close()
        except OSError:
            pass


class _Room:
    def __init__(self, room_id: str, host_token: str, host: _WsPeer):
        self.room_id = room_id
        self.host_token = host_token
        self.host: _WsPeer | None = host
        self.clients: set[_WsPeer] = set()
        self.created_at = time.monotonic()


class PcRelayServer:
    """Zero-account WebSocket rendezvous server with room token auth and 20s keepalive."""

    def __init__(
        self,
        host: str = "0.0.0.0",
        port: int = 8765,
        ping_interval_s: float = PING_INTERVAL_S,
        max_frame_size: int = MAX_FRAME_SIZE,
    ):
        self.host = host
        self.port = port
        self.ping_interval_s = ping_interval_s
        self.max_frame_size = max_frame_size
        self.actual_port = port
        self._sock: socket.socket | None = None
        self._running = threading.Event()
        self._rooms_lock = threading.Lock()
        self._rooms: dict[str, _Room] = {}

    def start(self) -> None:
        self._running.set()
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind((self.host, self.port))
        s.listen(32)
        s.settimeout(0.5)
        self._sock = s
        self.actual_port = s.getsockname()[1]

        threading.Thread(target=self._accept_loop, name="relay-accept", daemon=True).start()
        threading.Thread(target=self._keepalive_loop, name="relay-keepalive", daemon=True).start()

    def _accept_loop(self) -> None:
        while self._running.is_set() and self._sock is not None:
            try:
                client, _addr = self._sock.accept()
                client.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                threading.Thread(
                    target=self._handle_connection,
                    args=(client,),
                    daemon=True,
                ).start()
            except socket.timeout:
                continue
            except OSError:
                break

    def _keepalive_loop(self) -> None:
        interval = max(1.0, float(self.ping_interval_s))
        while self._running.is_set():
            time.sleep(min(1.0, interval))
            if not self._running.is_set():
                break
            now = time.monotonic()
            # Send pings roughly every ping_interval_s
            if int(now) % max(1, int(round(interval))) != 0:
                continue
            peers: list[_WsPeer] = []
            with self._rooms_lock:
                for room in self._rooms.values():
                    if room.host is not None:
                        peers.append(room.host)
                    peers.extend(room.clients)
            for peer in peers:
                peer.send_frame(OP_PING, b"tvremote-ka")

    def _handle_connection(self, sock: socket.socket) -> None:
        peer: _WsPeer | None = None
        try:
            sock.settimeout(10.0)
            req = read_http_upgrade_request(sock)
            if req is None:
                send_http_error(sock, 400, "Bad Request", "Expected HTTP WebSocket upgrade")
                return
            path, headers = req
            ws_key = headers.get("sec-websocket-key", "")
            upgrade = headers.get("upgrade", "").lower()
            if not ws_key or upgrade != "websocket":
                send_http_error(sock, 400, "Bad Request", "Missing WebSocket upgrade headers")
                return

            parsed = urllib.parse.urlparse(path)
            qs = urllib.parse.parse_qs(parsed.query)
            role = (qs.get("role", [""])[0] or "").strip().lower()
            room_id = (qs.get("room", [""])[0] or "").strip()
            token = (qs.get("token", [""])[0] or "").strip()

            if role not in ("host", "client") or not room_id or len(room_id) > 64:
                send_http_error(sock, 400, "Bad Request", "Invalid role or room")
                return

            accept = ws_accept_key(ws_key)
            resp = (
                "HTTP/1.1 101 Switching Protocols\r\n"
                "Upgrade: websocket\r\n"
                "Connection: Upgrade\r\n"
                f"Sec-WebSocket-Accept: {accept}\r\n\r\n"
            ).encode("ascii")

            if role == "host":
                if not token:
                    send_http_error(sock, 403, "Forbidden", "Host token required")
                    return
                candidate_peer = _WsPeer(sock, "host", room_id)
                old_host: _WsPeer | None = None
                with self._rooms_lock:
                    existing = self._rooms.get(room_id)
                    if existing is not None:
                        if not hmac.compare_digest(existing.host_token, token):
                            send_http_error(sock, 403, "Forbidden", "Room token mismatch")
                            return
                        old_host = existing.host
                        existing.host = candidate_peer
                    else:
                        self._rooms[room_id] = _Room(room_id, token, candidate_peer)
                peer = candidate_peer
                if old_host is not None:
                    old_host.close(1000, "Replaced by new host")
            else:
                candidate_peer = _WsPeer(sock, "client", room_id)
                with self._rooms_lock:
                    room = self._rooms.get(room_id)
                    if room is None or room.host is None:
                        send_http_error(sock, 404, "Not Found", "Room unavailable")
                        return
                    room.clients.add(candidate_peer)
                peer = candidate_peer

            sock.sendall(resp)
            sock.settimeout(None)

            while self._running.is_set() and not peer.closed:
                try:
                    frame = ws_read_frame(sock, max_size=self.max_frame_size)
                except ValueError:
                    peer.close(1009, "Frame too large")
                    break
                if frame is None:
                    break
                opcode, payload = frame
                if opcode == OP_CLOSE:
                    break
                if opcode == OP_PING:
                    peer.send_frame(OP_PONG, payload)
                    continue
                if opcode == OP_PONG:
                    continue
                if opcode in (OP_TEXT, OP_BIN):
                    self._forward_frame(peer, opcode, payload)
        except OSError:
            pass
        finally:
            if peer is not None:
                self._cleanup_peer(peer)
            try:
                sock.close()
            except OSError:
                pass

    def _forward_frame(self, sender: _WsPeer, opcode: int, payload: bytes) -> None:
        targets: list[_WsPeer] = []
        with self._rooms_lock:
            room = self._rooms.get(sender.room_id)
            if room is None:
                return
            if sender.role == "host":
                targets = list(room.clients)
            else:
                if room.host is not None:
                    targets = [room.host]
        for t in targets:
            t.send_frame(opcode, payload)

    def _cleanup_peer(self, peer: _WsPeer) -> None:
        to_close: list[_WsPeer] = []
        with self._rooms_lock:
            room = self._rooms.get(peer.room_id)
            if room is None:
                peer.close(1000)
                return
            if peer.role == "host":
                if room.host is peer:
                    self._rooms.pop(peer.room_id, None)
                    to_close.extend(room.clients)
                    room.clients.clear()
            else:
                room.clients.discard(peer)
        peer.close(1000)
        for c in to_close:
            c.close(1001, "Host disconnected")

    def room_count(self) -> int:
        with self._rooms_lock:
            return len(self._rooms)

    def stop(self) -> None:
        self._running.clear()
        if self._sock is not None:
            try:
                self._sock.close()
            except OSError:
                pass
            self._sock = None
        peers: list[_WsPeer] = []
        with self._rooms_lock:
            for room in self._rooms.values():
                if room.host is not None:
                    peers.append(room.host)
                peers.extend(room.clients)
            self._rooms.clear()
        for p in peers:
            p.close(1001, "Relay stopping")


def main() -> None:
    parser = argparse.ArgumentParser(description="TvRemote Zero-Account WebSocket Relay Server")
    parser.add_argument("--host", default="0.0.0.0", help="Listen address (default 0.0.0.0)")
    parser.add_argument("--port", type=int, default=8765, help="Listen port (default 8765)")
    args = parser.parse_args()

    srv = PcRelayServer(host=args.host, port=args.port)
    srv.start()
    print(f"TvRemote Relay listening on ws://{args.host}:{srv.actual_port}/ws")
    print("Zero accounts, zero DB. Press Ctrl+C to stop.")
    try:
        while True:
            threading.Event().wait(1.0)
    except KeyboardInterrupt:
        print("\nStopping relay...")
        srv.stop()


if __name__ == "__main__":
    main()
