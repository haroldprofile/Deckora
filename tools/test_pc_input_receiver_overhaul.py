#!/usr/bin/env python3
"""Acceptance & regression tests for R4 companion extensions in pc_input_receiver.py."""

import base64
import hashlib
import hmac
import io
import json
import os
from pathlib import Path
import socket
import sys
import tempfile
import types
import unittest
from unittest import mock

TOOLS_DIR = os.path.dirname(os.path.abspath(__file__))
if TOOLS_DIR not in sys.path:
    sys.path.insert(0, TOOLS_DIR)

import pc_input_receiver as rx
import pc_relay_server as relay


def _ws_connect(host: str, port: int, path: str = "/") -> socket.socket:
    sock = socket.create_connection((host, port), timeout=5.0)
    key = base64.b64encode(os.urandom(16)).decode("ascii")
    req = (
        f"GET {path} HTTP/1.1\r\n"
        f"Host: {host}:{port}\r\n"
        "Upgrade: websocket\r\n"
        "Connection: Upgrade\r\n"
        f"Sec-WebSocket-Key: {key}\r\n"
        "Sec-WebSocket-Version: 13\r\n\r\n"
    ).encode("ascii")
    sock.sendall(req)
    buf = bytearray()
    while b"\r\n\r\n" not in buf:
        chunk = sock.recv(4096)
        if not chunk:
            raise ConnectionError("EOF waiting for WS upgrade")
        buf.extend(chunk)
    head = bytes(buf).split(b"\r\n\r\n", 1)[0].decode("iso-8859-1")
    if " 101 " not in head.split("\r\n", 1)[0]:
        sock.close()
        raise ConnectionError(f"WS upgrade rejected: {head}")
    return sock


def _ws_send_json(sock: socket.socket, obj: dict) -> None:
    payload = json.dumps(obj).encode("utf-8")
    sock.sendall(relay.ws_encode_frame(relay.OP_TEXT, payload, mask=True))


def _ws_recv_json(sock: socket.socket) -> dict:
    while True:
        frame = relay.ws_read_frame(sock)
        if frame is None:
            raise EOFError("WebSocket closed")
        opcode, payload = frame
        if opcode == relay.OP_PING:
            sock.sendall(relay.ws_encode_frame(relay.OP_PONG, payload, mask=True))
            continue
        if opcode == relay.OP_TEXT:
            return json.loads(payload.decode("utf-8"))
        if opcode == relay.OP_CLOSE:
            raise EOFError("WebSocket close frame")


class _FakePilImage:
    """Minimal Pillow Image stand-in for cross-platform screenshot/clipboard tests."""

    def __init__(self, width: int = 1920, height: int = 1080):
        self.width = width
        self.height = height
        self.size = (width, height)

    def convert(self, _mode: str):
        return self

    def resize(self, new_size):
        return _FakePilImage(new_size[0], new_size[1])

    def save(self, buf: io.BytesIO, format: str = "JPEG", quality: int = 80):
        # Write a compact synthetic JPEG-like payload bounded by quality
        payload_len = max(64, (self.width * self.height * quality) // 50000)
        buf.write(b"\xff\xd8\xff\xe0" + (b"J" * payload_len) + b"\xff\xd9")


class PcInputReceiverOverhaulTests(unittest.TestCase):
    def test_hello_ack_advertises_capabilities_over_tcp_and_websocket(self):
        secret = "CapToken_2026"
        srv = rx.PcInputReceiverServer(
            host="127.0.0.1",
            port=0,
            pin=secret,
            enable_discovery=False,
            enable_media_worker=False,
            spotlight_headless=True,
            dry_run=True,
        )
        srv.start()
        try:
            # TCP HelloAck
            with socket.create_connection(("127.0.0.1", srv.actual_port), timeout=4.0) as tcp:
                f = tcp.makefile("r", encoding="utf-8")
                tcp.sendall((json.dumps({"type": "hello", "pin": secret}) + "\n").encode("utf-8"))
                ack = json.loads(f.readline())
                self.assertTrue(ack["ok"])
                self.assertEqual(list(rx.CAPABILITIES), ack["capabilities"])

            # Bad PIN HelloAck -> empty capabilities
            with socket.create_connection(("127.0.0.1", srv.actual_port), timeout=4.0) as tcp_bad:
                f_bad = tcp_bad.makefile("r", encoding="utf-8")
                tcp_bad.sendall((json.dumps({"type": "hello", "pin": "wrong"}) + "\n").encode("utf-8"))
                bad_ack = json.loads(f_bad.readline())
                self.assertFalse(bad_ack["ok"])
                self.assertEqual([], bad_ack["capabilities"])

            # WebSocket HelloAck via HMAC challenge
            ws = _ws_connect("127.0.0.1", srv.actual_port, "/")
            try:
                _ws_send_json(ws, {"type": "hello", "pin": ""})
                chal = _ws_recv_json(ws)
                sig = hmac.new(secret.encode(), chal["nonce"].encode(), hashlib.sha256).hexdigest()
                _ws_send_json(ws, {"type": "auth_response", "hmac": sig})
                ws_ack = _ws_recv_json(ws)
                self.assertTrue(ws_ack["ok"])
                self.assertEqual(list(rx.CAPABILITIES), ws_ack["capabilities"])
            finally:
                ws.close()
        finally:
            srv.stop()

    def test_clipboard_set_get_and_screenshot_get_over_tcp_and_mocked_backends(self):
        shot_bytes = b"\x89PNG\r\n\x1a\nFAKE_SCREENSHOT"
        srv = rx.PcInputReceiverServer(
            host="127.0.0.1",
            port=0,
            pin="",
            enable_discovery=False,
            enable_media_worker=False,
            spotlight_headless=True,
            dry_run=True,
            screenshot_provider=lambda: ("image/png", shot_bytes),
        )
        srv.start()
        try:
            with socket.create_connection(("127.0.0.1", srv.actual_port), timeout=4.0) as tcp:
                f = tcp.makefile("r", encoding="utf-8")
                tcp.sendall((json.dumps({"type": "hello"}) + "\n").encode("utf-8"))
                self.assertTrue(json.loads(f.readline())["ok"])

                # Empty clipboard_get returns ok=False cleanly
                tcp.sendall((json.dumps({"type": "clipboard_get", "kind": "any"}) + "\n").encode("utf-8"))
                empty_clip = json.loads(f.readline())
                self.assertEqual("clipboard_data", empty_clip["type"])
                self.assertFalse(empty_clip["ok"])

                # clipboard_set text -> clipboard_get text
                tcp.sendall((json.dumps({
                    "type": "clipboard_set",
                    "mime": "text/plain",
                    "text": "Synced from phone!",
                }) + "\n").encode("utf-8"))
                res_txt = json.loads(f.readline())
                self.assertEqual("command_result", res_txt["type"])
                self.assertTrue(res_txt["ok"])

                tcp.sendall((json.dumps({"type": "clipboard_get", "kind": "text"}) + "\n").encode("utf-8"))
                got_txt = json.loads(f.readline())
                self.assertTrue(got_txt["ok"])
                self.assertEqual("text/plain", got_txt["mime"])
                self.assertEqual("Synced from phone!", got_txt["text"])

                # clipboard_set image -> clipboard_get image
                img_raw = b"\xff\xd8\xff\xe0MOCKJPEG"
                img_b64 = base64.b64encode(img_raw).decode("ascii")
                tcp.sendall((json.dumps({
                    "type": "clipboard_set",
                    "mime": "image/jpeg",
                    "imageBase64": img_b64,
                }) + "\n").encode("utf-8"))
                res_img = json.loads(f.readline())
                self.assertTrue(res_img["ok"])

                tcp.sendall((json.dumps({"type": "clipboard_get", "kind": "image"}) + "\n").encode("utf-8"))
                got_img = json.loads(f.readline())
                self.assertTrue(got_img["ok"])
                self.assertEqual("image/jpeg", got_img["mime"])
                self.assertEqual(img_b64, got_img["imageBase64"])

                # Oversized clipboard image (> 144 KB) rejected cleanly
                too_big_b64 = base64.b64encode(b"X" * (rx.MAX_CLIPBOARD_IMAGE_BYTES + 16)).decode("ascii")
                tcp.sendall((json.dumps({
                    "type": "clipboard_set",
                    "mime": "image/png",
                    "imageBase64": too_big_b64,
                }) + "\n").encode("utf-8"))
                res_big = json.loads(f.readline())
                self.assertFalse(res_big["ok"])

                # screenshot_get invokes provider and returns clipboard_data
                tcp.sendall((json.dumps({"type": "screenshot_get", "source": "pc"}) + "\n").encode("utf-8"))
                shot = json.loads(f.readline())
                self.assertEqual("clipboard_data", shot["type"])
                self.assertTrue(shot["ok"])
                self.assertEqual("image/png", shot["mime"])
                self.assertEqual("pc_screenshot", shot["source"])
                self.assertEqual(shot_bytes, base64.b64decode(shot["imageBase64"]))
        finally:
            srv.stop()

    def test_clipboard_helper_mocked_pillow_and_cross_platform_wintypes_guard(self):
        helper = rx.PcClipboardHelper(dry_run=False)
        fake_img = _FakePilImage(2560, 1440)
        fake_imagegrab = types.SimpleNamespace(
            grabclipboard=lambda: fake_img,
            grab=lambda: fake_img,
        )
        fake_pil = types.ModuleType("PIL")
        fake_pil.ImageGrab = fake_imagegrab

        with mock.patch.dict(sys.modules, {"PIL": fake_pil, "PIL.ImageGrab": fake_imagegrab}):
            clip_img = helper.get_clipboard("image")
            self.assertTrue(clip_img["ok"])
            self.assertEqual("image/jpeg", clip_img["mime"])
            self.assertLessEqual(len(base64.b64decode(clip_img["imageBase64"])), rx.MAX_CLIPBOARD_IMAGE_BYTES)

            shot = helper.capture_screenshot()
            self.assertTrue(shot["ok"])
            self.assertEqual("image/jpeg", shot["mime"])
            self.assertEqual("pc_screenshot", shot["source"])

        # Simulate non-Windows / missing wintypes -> must fail/fallback cleanly without AttributeError
        with mock.patch.object(rx, "detect_platform", return_value="linux"), mock.patch.object(rx, "wintypes", None):
            self.assertFalse(helper._win_set_clipboard_text("abc"))
            self.assertIsNone(helper._win_get_clipboard_text())
            res = helper.set_clipboard({"mime": "text/plain", "text": "hello linux"})
            self.assertTrue(res["ok"])
            got = helper.get_clipboard("text")
            self.assertTrue(got["ok"])
            self.assertEqual("hello linux", got["text"])

        # Invalid mime & invalid base64 rejected
        self.assertFalse(helper.set_clipboard({"mime": "application/octet-stream"})["ok"])
        self.assertFalse(helper.set_clipboard({"mime": "image/png", "imageBase64": "not-base64!!!"})["ok"])

    def test_file_offer_chunk_complete_sha256_and_traversal_sanitization(self):
        with tempfile.TemporaryDirectory() as td:
            rx_dir = Path(td) / "received"
            srv = rx.PcInputReceiverServer(
                host="127.0.0.1",
                port=0,
                pin="",
                enable_discovery=False,
                enable_media_worker=False,
                spotlight_headless=True,
                dry_run=True,
                receive_dir=rx_dir,
            )
            srv.start()
            try:
                with socket.create_connection(("127.0.0.1", srv.actual_port), timeout=4.0) as tcp:
                    f = tcp.makefile("r", encoding="utf-8")
                    tcp.sendall((json.dumps({"type": "hello"}) + "\n").encode("utf-8"))
                    self.assertTrue(json.loads(f.readline())["ok"])

                    # 1. Valid multi-chunk transfer with ../ traversal in offered filename
                    payload = b"DeckoraChunkOne-" * 1000 + b"DeckoraChunkTwo!"
                    expected_sha = hashlib.sha256(payload).hexdigest()
                    tid = "tx_valid_1"
                    tcp.sendall((json.dumps({
                        "type": "file_offer",
                        "transferId": tid,
                        "fileName": "../../subdir/demo.bin",
                        "sizeBytes": len(payload),
                        "sha256": expected_sha,
                    }) + "\n").encode("utf-8"))
                    accept = json.loads(f.readline())
                    self.assertEqual("file_accept", accept["type"])
                    self.assertTrue(accept["accepted"])
                    self.assertEqual(tid, accept["transferId"])

                    mid = len(payload) // 2
                    for seq, (offset, part) in enumerate([(0, payload[:mid]), (mid, payload[mid:])]):
                        tcp.sendall((json.dumps({
                            "type": "file_chunk",
                            "transferId": tid,
                            "seq": seq,
                            "offset": offset,
                            "dataBase64": base64.b64encode(part).decode("ascii"),
                        }) + "\n").encode("utf-8"))

                    tcp.sendall((json.dumps({
                        "type": "file_complete",
                        "transferId": tid,
                        "ok": True,
                        "sha256": expected_sha,
                    }) + "\n").encode("utf-8"))
                    complete = json.loads(f.readline())
                    self.assertEqual("file_complete", complete["type"])
                    self.assertTrue(complete["ok"])
                    self.assertEqual(expected_sha, complete["sha256"])

                    saved = rx_dir / "demo.bin"
                    self.assertTrue(saved.is_file())
                    self.assertEqual(payload, saved.read_bytes())
                    self.assertFalse((Path(td) / "subdir" / "demo.bin").exists())

                    # 2. SHA-256 mismatch rejected and temp file removed
                    bad_tid = "tx_bad_sha"
                    tcp.sendall((json.dumps({
                        "type": "file_offer",
                        "transferId": bad_tid,
                        "fileName": "bad.bin",
                        "sizeBytes": 4,
                        "sha256": "0" * 64,
                    }) + "\n").encode("utf-8"))
                    self.assertTrue(json.loads(f.readline())["accepted"])
                    tcp.sendall((json.dumps({
                        "type": "file_chunk",
                        "transferId": bad_tid,
                        "seq": 0,
                        "offset": 0,
                        "dataBase64": base64.b64encode(b"1234").decode("ascii"),
                    }) + "\n").encode("utf-8"))
                    tcp.sendall((json.dumps({
                        "type": "file_complete",
                        "transferId": bad_tid,
                        "ok": True,
                    }) + "\n").encode("utf-8"))
                    bad_done = json.loads(f.readline())
                    self.assertFalse(bad_done["ok"])
                    self.assertIn("SHA-256", bad_done["error"])
                    self.assertFalse((rx_dir / "bad.bin").exists())

                    # 3. Unknown transferId on file_complete
                    tcp.sendall((json.dumps({
                        "type": "file_complete",
                        "transferId": "no_such_tx",
                        "ok": True,
                    }) + "\n").encode("utf-8"))
                    unk = json.loads(f.readline())
                    self.assertFalse(unk["ok"])
                    self.assertIn("Unknown", unk["error"])
            finally:
                srv.stop()

    def test_challenger_adversarial_protocol_and_transfer_edge_cases(self):
        with tempfile.TemporaryDirectory() as td:
            rx_dir = Path(td) / "received"
            srv = rx.PcInputReceiverServer(
                host="127.0.0.1",
                port=0,
                pin="PinChallenger99",
                enable_discovery=False,
                enable_media_worker=False,
                spotlight_headless=True,
                dry_run=True,
                receive_dir=rx_dir,
            )
            srv.start()
            try:
                with socket.create_connection(("127.0.0.1", srv.actual_port), timeout=4.0) as tcp, \
                        tcp.makefile("r", encoding="utf-8") as f:
                    tcp.sendall((json.dumps({"type": "hello", "pin": "PinChallenger99"}) + "\n").encode("utf-8"))
                    self.assertTrue(json.loads(f.readline())["ok"])

                    # 1. Path traversal in transferId must be rejected cleanly
                    tcp.sendall((json.dumps({
                        "type": "file_offer",
                        "transferId": "../../outside/evil",
                        "fileName": "evil.txt",
                        "sizeBytes": 4,
                    }) + "\n").encode("utf-8"))
                    bad_tid_accept = json.loads(f.readline())
                    self.assertEqual("file_accept", bad_tid_accept["type"])
                    self.assertFalse(bad_tid_accept["accepted"])

                    # 2. Malformed JSON mid-session does not drop the connection; subsequent ping still works
                    tcp.sendall(b"{not-valid-json\n")
                    tcp.sendall((json.dumps({"type": "ping"}) + "\n").encode("utf-8"))
                    self.assertEqual("pong", json.loads(f.readline())["type"])

                    # 3. Oversized file_chunk (> 128 KB) is ignored without crashing or corrupting valid transfer
                    tid = "tx_oversize_guard"
                    payload = b"ABCD"
                    sha = hashlib.sha256(payload).hexdigest()
                    tcp.sendall((json.dumps({
                        "type": "file_offer",
                        "transferId": tid,
                        "fileName": "..\\..\\sub\\guard.bin",
                        "sizeBytes": len(payload),
                        "sha256": sha,
                    }) + "\n").encode("utf-8"))
                    self.assertTrue(json.loads(f.readline())["accepted"])

                    oversized_b64 = base64.b64encode(b"Z" * (rx.MAX_FILE_CHUNK_BYTES + 16)).decode("ascii")
                    tcp.sendall((json.dumps({
                        "type": "file_chunk",
                        "transferId": tid,
                        "seq": 0,
                        "offset": 0,
                        "dataBase64": oversized_b64,
                    }) + "\n").encode("utf-8"))
                    tcp.sendall((json.dumps({
                        "type": "file_chunk",
                        "transferId": tid,
                        "seq": 1,
                        "offset": 0,
                        "dataBase64": base64.b64encode(payload).decode("ascii"),
                    }) + "\n").encode("utf-8"))
                    tcp.sendall((json.dumps({
                        "type": "file_complete",
                        "transferId": tid,
                        "ok": True,
                        "sha256": sha,
                    }) + "\n").encode("utf-8"))
                    done = json.loads(f.readline())
                    self.assertTrue(done["ok"])
                    self.assertEqual(payload, (rx_dir / "guard.bin").read_bytes())

                    # 4. Negative sizeBytes in file_offer must be rejected
                    tcp.sendall((json.dumps({
                        "type": "file_offer",
                        "transferId": "tx_neg_size",
                        "fileName": "neg.bin",
                        "sizeBytes": -5,
                    }) + "\n").encode("utf-8"))
                    neg_accept = json.loads(f.readline())
                    self.assertFalse(neg_accept["accepted"], f"Negative sizeBytes should be rejected, got: {neg_accept}")

                    # 5. JSON null text in clipboard_set must not coerce to literal "None"
                    tcp.sendall((json.dumps({
                        "type": "clipboard_set",
                        "mime": "text/plain",
                        "text": None,
                    }) + "\n").encode("utf-8"))
                    null_res = json.loads(f.readline())
                    self.assertTrue(null_res["ok"])
                    tcp.sendall((json.dumps({"type": "clipboard_get", "kind": "text"}) + "\n").encode("utf-8"))
                    got_after_null = json.loads(f.readline())
                    self.assertNotEqual("None", got_after_null["text"])
            finally:
                srv.stop()


if __name__ == "__main__":
    unittest.main()
