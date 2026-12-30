#!/usr/bin/env python3
"""Comprehensive unit & integration test suite for TvRemote PC Companion Suite."""

import base64
import hashlib
import hmac
import json
import os
from pathlib import Path
import socket
import sys
import tempfile
import threading
import time
import unittest

TOOLS_DIR = os.path.dirname(os.path.abspath(__file__))
if TOOLS_DIR not in sys.path:
    sys.path.insert(0, TOOLS_DIR)

import pc_input_receiver as rx
import pc_media_helper as mh
import pc_qr
import pc_relay_server as relay
import pc_spotlight as sp


def _ws_client_connect(host: str, port: int, path: str = "/ws") -> socket.socket:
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
    expected_accept = relay.ws_accept_key(key)
    if expected_accept not in head:
        sock.close()
        raise AssertionError("Missing/invalid Sec-WebSocket-Accept")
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


class PcQrTests(unittest.TestCase):
    def test_qr_matrix_versions_1_to_10_and_capacity_bounds(self):
        lengths = [5, 25, 45, 70, 95, 125, 148, 180, 215, 260]
        for expected_ver, n in enumerate(lengths, start=1):
            mat = pc_qr.encode_qr("a" * n)
            self.assertEqual(expected_ver, mat.version)
            self.assertEqual(17 + 4 * expected_ver, mat.size)
            # Top-left finder corners and dark module check
            self.assertTrue(mat.get(0, 0))
            self.assertTrue(mat.get(0, 6))
            self.assertTrue(mat.get(6, 0))
            self.assertTrue(mat.get(mat.size - 8, 8))

        # Check BCH version constants for V7..V10
        self.assertEqual(0x07C94, pc_qr.compute_version_bits(7))
        self.assertEqual(0x085BC, pc_qr.compute_version_bits(8))
        self.assertEqual(0x09A99, pc_qr.compute_version_bits(9))
        self.assertEqual(0x0A4D3, pc_qr.compute_version_bits(10))

        with self.assertRaises(ValueError):
            pc_qr.encode_qr("")
        with self.assertRaises(ValueError):
            pc_qr.encode_qr("x" * 272)

    def test_terminal_qr_half_block_render(self):
        rendered = pc_qr.render_terminal_qr("tvremote://pair?v=1&h=192.168.1.42&p=50007&t=AbCd1234")
        lines = rendered.splitlines()
        self.assertGreater(len(lines), 12)
        allowed_chars = set(" \u2588\u2580\u2584")
        for line in lines:
            self.assertTrue(set(line).issubset(allowed_chars))
            self.assertEqual(len(line), len(lines[0]))

    def test_pair_uri_build_parse_and_token_storage(self):
        uri = pc_qr.build_pair_uri(
            lan_host="192.168.1.42",
            port=50007,
            token="AbC_123-xyz9",
            pc_name="Harold Desk PC",
            remote_endpoint="https://amber-sky.trycloudflare.com/ws?room=42",
        )
        self.assertTrue(uri.startswith("tvremote://pair?"))
        parsed = pc_qr.parse_pair_uri(uri)
        self.assertIsNotNone(parsed)
        self.assertEqual("192.168.1.42", parsed["lan_host"])
        self.assertEqual(50007, parsed["port"])
        self.assertEqual("AbC_123-xyz9", parsed["token"])
        self.assertEqual("Harold Desk PC", parsed["pc_name"])
        self.assertEqual("wss://amber-sky.trycloudflare.com/ws?room=42", parsed["remote_endpoint"])

        # Reject invalid URIs
        self.assertIsNone(pc_qr.parse_pair_uri(""))
        self.assertIsNone(pc_qr.parse_pair_uri("http://pair?v=1&h=192.168.1.1&t=abcd1234"))
        self.assertIsNone(pc_qr.parse_pair_uri("tvremote://pair?v=2&h=192.168.1.1&t=abcd1234"))
        self.assertIsNone(pc_qr.parse_pair_uri("tvremote://pair?v=1&t=abcd1234"))
        self.assertIsNone(pc_qr.parse_pair_uri("tvremote://pair?v=1&h=192.168.1.1&t=ab"))
        self.assertIsNone(pc_qr.parse_pair_uri("tvremote://pair?v=1&r=javascript:alert(1)&t=abcd1234"))

        # Token generator / loader
        with tempfile.TemporaryDirectory() as td:
            cfg = Path(td) / "receiver_config.json"
            t1 = pc_qr.load_or_create_token(config_path=cfg)
            self.assertTrue(pc_qr.is_valid_token(t1))
            t2 = pc_qr.load_or_create_token(config_path=cfg)
            self.assertEqual(t1, t2)
            t3 = pc_qr.load_or_create_token(rotate=True, config_path=cfg)
            self.assertTrue(pc_qr.is_valid_token(t3))
            self.assertNotEqual(t1, t3)


class MultiplexingAndAuthTests(unittest.TestCase):
    def test_tunnel_and_relay_enforce_non_empty_token(self):
        with self.assertRaises(ValueError):
            rx.PcInputReceiverServer(
                host="127.0.0.1", port=0, pin="", tunnel_mode="cloudflared",
                enable_discovery=False, enable_media_worker=False, spotlight_headless=True, dry_run=True,
            )
        with self.assertRaises(ValueError):
            rx.PcInputReceiverServer(
                host="127.0.0.1", port=0, pin="", relay_url="ws://127.0.0.1:8765/ws",
                enable_discovery=False, enable_media_worker=False, spotlight_headless=True, dry_run=True,
            )

    def test_tcp_and_websocket_multiplexed_on_same_port_with_hmac_challenge(self):
        secret_token = "TopSecret_Token_42"
        backend = rx.DryRunBackend()
        srv = rx.PcInputReceiverServer(
            host="127.0.0.1",
            port=0,
            pin=secret_token,
            backend=backend,
            enable_discovery=False,
            enable_media_worker=False,
            spotlight_headless=True,
            dry_run=True,
        )
        srv.start()
        try:
            # 1) Raw TCP client with plain PIN (backward compatible)
            with socket.create_connection(("127.0.0.1", srv.actual_port), timeout=3.0) as tcp_sock:
                f = tcp_sock.makefile("r", encoding="utf-8")
                tcp_sock.sendall((json.dumps({"type": "hello", "pin": secret_token}) + "\n").encode("utf-8"))
                ack = json.loads(f.readline())
                self.assertTrue(ack["ok"])

                tcp_sock.sendall((json.dumps({"type": "mouse_move", "dx": 12, "dy": -7}) + "\n").encode("utf-8"))
                tcp_sock.sendall((json.dumps({"type": "ping"}) + "\n").encode("utf-8"))
                pong = json.loads(f.readline())
                self.assertEqual("pong", pong["type"])

            # 2) Raw TCP client with empty PIN -> HMAC challenge-response
            with socket.create_connection(("127.0.0.1", srv.actual_port), timeout=3.0) as tcp2:
                f2 = tcp2.makefile("r", encoding="utf-8")
                tcp2.sendall((json.dumps({"type": "hello", "pin": ""}) + "\n").encode("utf-8"))
                chal = json.loads(f2.readline())
                self.assertEqual("auth_challenge", chal["type"])
                sig = hmac.new(secret_token.encode(), chal["nonce"].encode(), hashlib.sha256).hexdigest()
                tcp2.sendall((json.dumps({"type": "auth_response", "hmac": sig}) + "\n").encode("utf-8"))
                ack2 = json.loads(f2.readline())
                self.assertTrue(ack2["ok"])

            # 3) RFC 6455 WebSocket client on the SAME port with HMAC challenge-response
            ws = _ws_client_connect("127.0.0.1", srv.actual_port, "/")
            try:
                _ws_send_json(ws, {"type": "hello", "pin": ""})
                chal = _ws_recv_json(ws)
                self.assertEqual("auth_challenge", chal["type"])
                sig = hmac.new(secret_token.encode(), chal["nonce"].encode(), hashlib.sha256).hexdigest()
                _ws_send_json(ws, {"type": "auth_response", "hmac": sig})
                ack = _ws_recv_json(ws)
                self.assertTrue(ack["ok"])

                _ws_send_json(ws, {"type": "set_volume", "level": 135, "muted": False})
                vol = _ws_recv_json(ws)
                self.assertEqual("volume_state", vol["type"])
                self.assertEqual(100, vol["level"])
                self.assertFalse(vol["muted"])
            finally:
                ws.close()

            # 4) Bad HMAC rejected
            ws_bad = _ws_client_connect("127.0.0.1", srv.actual_port, "/")
            try:
                _ws_send_json(ws_bad, {"type": "hello", "pin": ""})
                chal = _ws_recv_json(ws_bad)
                self.assertEqual("auth_challenge", chal["type"])
                _ws_send_json(ws_bad, {"type": "auth_response", "hmac": "deadbeef"})
                ack_bad = _ws_recv_json(ws_bad)
                self.assertFalse(ack_bad["ok"])
            finally:
                ws_bad.close()

            self.assertIn(("mouse_move", 12, -7), backend.events)
        finally:
            srv.stop()


class RelayServerTests(unittest.TestCase):
    def test_relay_room_forwarding_host_token_auth_frame_cap_and_cleanup(self):
        srv = relay.PcRelayServer(host="127.0.0.1", port=0, ping_interval_s=20.0)
        srv.start()
        try:
            # Missing room -> 404
            with self.assertRaises(ConnectionError):
                _ws_client_connect("127.0.0.1", srv.actual_port, "/ws?role=client&room=missing")

            host_ws = _ws_client_connect("127.0.0.1", srv.actual_port, "/ws?role=host&room=room42&token=tokA")
            try:
                self.assertEqual(1, srv.room_count())

                # Wrong host token for existing room -> 403
                with self.assertRaises(ConnectionError):
                    _ws_client_connect("127.0.0.1", srv.actual_port, "/ws?role=host&room=room42&token=wrongTok")

                client_ws = _ws_client_connect("127.0.0.1", srv.actual_port, "/ws?role=client&room=room42")
                try:
                    _ws_send_json(client_ws, {"type": "ping"})
                    from_client = _ws_recv_json(host_ws)
                    self.assertEqual({"type": "ping"}, from_client)

                    _ws_send_json(host_ws, {"type": "pong"})
                    from_host = _ws_recv_json(client_ws)
                    self.assertEqual({"type": "pong"}, from_host)

                    # Frame cap > 262_144 bytes triggers close 1009
                    oversized = b"x" * (relay.MAX_FRAME_SIZE + 10)
                    client_ws.sendall(relay.ws_encode_frame(relay.OP_TEXT, oversized, mask=True))
                    frame = relay.ws_read_frame(client_ws)
                    self.assertIsNotNone(frame)
                    self.assertEqual(relay.OP_CLOSE, frame[0])
                finally:
                    client_ws.close()
            finally:
                # Closing host cleans up room
                host_ws.close()
            deadline = time.monotonic() + 2.0
            while time.monotonic() < deadline and srv.room_count() > 0:
                time.sleep(0.05)
            self.assertEqual(0, srv.room_count())
        finally:
            srv.stop()

    def test_receiver_through_relay_end_to_end_hmac_and_commands(self):
        relay_srv = relay.PcRelayServer(host="127.0.0.1", port=0, ping_interval_s=20.0)
        relay_srv.start()
        secret = "RelayPairToken_99"
        backend = rx.DryRunBackend()
        receiver = rx.PcInputReceiverServer(
            host="127.0.0.1",
            port=0,
            pin=secret,
            backend=backend,
            enable_discovery=False,
            relay_url=f"ws://127.0.0.1:{relay_srv.actual_port}/ws",
            enable_media_worker=False,
            spotlight_headless=True,
            dry_run=True,
        )
        receiver.start()
        try:
            # Wait for relay host registration
            deadline = time.monotonic() + 3.0
            while time.monotonic() < deadline and relay_srv.room_count() == 0:
                time.sleep(0.05)
            self.assertEqual(1, relay_srv.room_count())

            # Connect as client using the QR-embedded remote_endpoint path
            parsed_client_ws = receiver.remote_endpoint
            self.assertTrue(parsed_client_ws.startswith(f"ws://127.0.0.1:{relay_srv.actual_port}/ws?"))
            path_q = "/" + parsed_client_ws.split("/", 3)[3]
            cws = _ws_client_connect("127.0.0.1", relay_srv.actual_port, path_q)
            try:
                _ws_send_json(cws, {"type": "hello", "pin": ""})
                chal = _ws_recv_json(cws)
                self.assertEqual("auth_challenge", chal["type"])
                sig = hmac.new(secret.encode(), chal["nonce"].encode(), hashlib.sha256).hexdigest()
                _ws_send_json(cws, {"type": "auth_response", "hmac": sig})
                ack = _ws_recv_json(cws)
                self.assertTrue(ack["ok"])

                _ws_send_json(cws, {"type": "get_now_playing"})
                np = _ws_recv_json(cws)
                self.assertEqual("now_playing", np["type"])
                self.assertEqual("stopped", np["status"])
                vol = _ws_recv_json(cws)
                self.assertEqual("volume_state", vol["type"])

                _ws_send_json(cws, {"type": "spotlight", "enabled": True, "mode": "laser", "x": 0.4, "y": 0.6})
                spot = _ws_recv_json(cws)
                self.assertEqual("spotlight_state", spot["type"])
                self.assertTrue(spot["enabled"])
                self.assertEqual("laser", spot["mode"])

                _ws_send_json(cws, {"type": "presentation_action", "mode": "browser", "action": "next"})
                slide = _ws_recv_json(cws)
                self.assertEqual("slide_info", slide["type"])
                self.assertIn(("named_key", "right"), backend.events)

                _ws_send_json(cws, {"type": "list_pc_apps"})
                apps_msg = _ws_recv_json(cws)
                self.assertEqual("pc_apps", apps_msg["type"])

                _ws_send_json(cws, {"type": "launch_pc_app", "appId": "rm -rf /"})
                res = _ws_recv_json(cws)
                self.assertEqual("command_result", res["type"])
                self.assertFalse(res["ok"])
            finally:
                cws.close()
        finally:
            receiver.stop()
            relay_srv.stop()


class MediaVolumeAndCoverArtTests(unittest.TestCase):
    def test_adaptive_media_dispatch_and_player_classification(self):
        self.assertEqual("youtube", mh.classify_player("chrome.exe", "Rick Astley - YouTube - Google Chrome"))
        self.assertEqual("netflix", mh.classify_player("msedge.exe", "", ["Inbox", "Netflix - Watch TV"]))
        self.assertEqual("spotify", mh.classify_player("Spotify.exe", ""))
        self.assertEqual("vlc", mh.classify_player("", "Movie.mkv - VLC media player"))
        self.assertEqual("generic", mh.classify_player("chrome.exe", "Wikipedia"))

        backend = rx.DryRunBackend()
        self.assertTrue(mh.dispatch_media_action("youtube", "seek_back", backend))
        self.assertTrue(mh.dispatch_media_action("youtube", "seek_fwd", backend))
        self.assertTrue(mh.dispatch_media_action("youtube", "speed_up", backend))
        self.assertTrue(mh.dispatch_media_action("youtube", "next", backend))
        self.assertTrue(mh.dispatch_media_action("netflix", "skip_intro", backend))
        self.assertTrue(mh.dispatch_media_action("vlc", "seek_fwd", backend))
        self.assertTrue(mh.dispatch_media_action("vlc", "speed_up", backend))
        self.assertTrue(mh.dispatch_media_action("spotify", "like", backend))
        self.assertTrue(mh.dispatch_media_action("auto", "theater", backend, detected_player="youtube"))
        self.assertTrue(mh.dispatch_media_action("youtube", "fullscreen", backend))
        self.assertTrue(mh.dispatch_media_action("netflix", "fullscreen", backend))
        self.assertTrue(mh.dispatch_media_action("vlc", "fullscreen", backend))
        self.assertTrue(mh.dispatch_media_action("generic", "fullscreen", backend))
        self.assertFalse(mh.dispatch_media_action("youtube", "nonexistent_action", backend))

        # Single-key media shortcuts must emit real HID combo events (real Windows VKs), not KEYEVENTF_UNICODE text
        self.assertIn(("combo", 0, 0x0D), backend.events)  # J (YouTube seek_back)
        self.assertIn(("combo", 0, 0x0F), backend.events)  # L (YouTube seek_fwd)
        self.assertIn(("combo", 0, 0x09), backend.events)  # F (Fullscreen)
        self.assertIn(("combo", mh.MOD_SHIFT, 0x37), backend.events)
        self.assertIn(("combo", mh.MOD_SHIFT, 0x11), backend.events)
        self.assertIn(("combo", 0, 0x16), backend.events)  # S (Netflix skip_intro)
        self.assertIn(("combo", mh.MOD_ALT, 0x4F), backend.events)
        self.assertIn(("combo", 0, 0x30), backend.events)  # ] (VLC speed_up)
        self.assertIn(("combo", mh.MOD_ALT | mh.MOD_SHIFT, 0x05), backend.events)
        self.assertIn(("combo", 0, 0x17), backend.events)  # T (YouTube theater)

    def test_now_playing_stopped_and_cover_art_bounds_and_hash_caching(self):
        cache = mh.ArtworkCache()
        stopped = mh.format_now_playing_message({"status": "stopped"}, cache)
        self.assertEqual("stopped", stopped["status"])
        self.assertEqual("", stopped["title"])
        self.assertNotIn("artworkBase64", stopped)

        img_bytes = b"\xff\xd8\xff\xe0" + b"JPEGDATA" * 100
        b64 = base64.b64encode(img_bytes).decode("ascii")
        first = mh.format_now_playing_message(
            {
                "player": "spotify",
                "title": "Midnight City",
                "artist": "M83",
                "status": "playing",
                "artworkMime": "image/jpeg",
                "artworkBase64": b64,
            },
            cache,
        )
        self.assertEqual(16, len(first["artworkHash"]))
        self.assertEqual(b64, first["artworkBase64"])
        self.assertNotIn("\n", first["artworkBase64"])

        # Same artwork on next tick -> artworkBase64 omitted while artworkHash preserved
        second = mh.format_now_playing_message(
            {
                "player": "spotify",
                "title": "Midnight City",
                "artist": "M83",
                "status": "paused",
                "positionMs": 5000,
                "artworkMime": "image/jpeg",
                "artworkBase64": b64,
            },
            cache,
        )
        self.assertEqual(first["artworkHash"], second["artworkHash"])
        self.assertNotIn("artworkBase64", second)

        # Force include (e.g. get_now_playing) restores artworkBase64
        forced = mh.format_now_playing_message(
            {
                "player": "spotify",
                "title": "Midnight City",
                "status": "playing",
                "artworkMime": "image/jpeg",
                "artworkBase64": b64,
            },
            cache,
            force_artwork=True,
        )
        self.assertEqual(b64, forced["artworkBase64"])

        # Oversized artwork (> 48 KB) dropped safely
        huge_b64 = base64.b64encode(b"A" * (mh.MAX_ARTWORK_BYTES + 1024)).decode("ascii")
        oversized = mh.format_now_playing_message(
            {"title": "Big", "status": "playing", "artworkBase64": huge_b64},
            mh.ArtworkCache(),
        )
        self.assertEqual("Big", oversized["title"])
        self.assertNotIn("artworkBase64", oversized)

    def test_volume_clamping_fallback(self):
        backend = rx.DryRunBackend()
        helper = mh.WindowsMediaHelper(backend=backend, enable_worker=False)
        v_high = helper.set_volume(level=250, muted=False)
        self.assertEqual(100, v_high["level"])
        self.assertFalse(v_high["muted"])

        v_low = helper.set_volume(level=-40, muted=True)
        self.assertEqual(0, v_low["level"])
        self.assertTrue(v_low["muted"])
        self.assertIn(("named_key", "volume_up"), backend.events)
        self.assertIn(("named_key", "volume_down"), backend.events)
        self.assertIn(("named_key", "volume_mute"), backend.events)


class PresentationSpotlightAppsAndPowerTests(unittest.TestCase):
    def test_presentation_powerpoint_and_browser_fallback(self):
        backend = rx.DryRunBackend()
        self.assertTrue(mh.dispatch_presentation_key_fallback("powerpoint", "start", backend))
        self.assertTrue(mh.dispatch_presentation_key_fallback("powerpoint", "start_current", backend))
        self.assertTrue(mh.dispatch_presentation_key_fallback("powerpoint", "next", backend))
        self.assertTrue(mh.dispatch_presentation_key_fallback("powerpoint", "black_screen", backend))
        self.assertTrue(mh.dispatch_presentation_key_fallback("browser", "start", backend))
        self.assertTrue(mh.dispatch_presentation_key_fallback("browser", "prev", backend))

        self.assertIn(("combo", 0, 0x3E), backend.events)
        self.assertIn(("combo", mh.MOD_SHIFT, 0x3E), backend.events)
        self.assertIn(("named_key", "right"), backend.events)
        self.assertIn(("text", "b", 0), backend.events)
        self.assertIn(("named_key", "f11"), backend.events)
        self.assertIn(("named_key", "left"), backend.events)

    def test_spotlight_headless_clamping_and_modes(self):
        ctrl = sp.SpotlightController()
        self.assertTrue(ctrl.backend.is_headless)

        st1 = ctrl.update({
            "enabled": True,
            "mode": "spotlight",
            "x": 2.5,
            "y": -0.8,
            "radius": 999,
            "opacity": 0.05,
        })
        self.assertTrue(st1["enabled"])
        self.assertEqual("spotlight", st1["mode"])
        self.assertEqual(1.0, st1["x"])
        self.assertEqual(0.0, st1["y"])
        self.assertEqual(260, st1["radius"])
        self.assertEqual(0.2, st1["opacity"])

        st2 = ctrl.update({
            "mode": "laser",
            "dx": -0.4,
            "dy": 0.25,
            "radius": 10,
            "opacity": 1.5,
        })
        self.assertEqual("laser", st2["mode"])
        self.assertAlmostEqual(0.6, st2["x"], places=3)
        self.assertAlmostEqual(0.25, st2["y"], places=3)
        self.assertEqual(30, st2["radius"])
        self.assertEqual(0.9, st2["opacity"])
        ctrl.close()

    def test_app_catalog_allowlist_rejects_injection_and_unknown_ids(self):
        launched = []
        with tempfile.TemporaryDirectory() as td:
            apps_json = Path(td) / "apps.json"
            apps_json.write_text(
                json.dumps([
                    {"id": "my_editor", "name": "My Editor", "category": "Dev", "path": "C:\\Tools\\editor.exe"}
                ]),
                encoding="utf-8",
            )
            cat = rx.PcAppCatalog(
                apps_json_path=apps_json,
                scan_system=False,
                spawner=lambda entry: launched.append(entry.id),
            )
            apps = cat.list_apps()
            self.assertEqual(1, len(apps))
            self.assertEqual("my_editor", apps[0]["id"])

            ok_res = cat.launch("my_editor")
            self.assertTrue(ok_res["ok"])
            self.assertEqual(["my_editor"], launched)

            for bad_id in ("", "unknown_app", "notepad && calc.exe", "powershell -Command whoami", "../cmd"):
                bad_res = cat.launch(bad_id)
                self.assertFalse(bad_res["ok"])
                self.assertEqual("launch_pc_app", bad_res["action"])
            self.assertEqual(["my_editor"], launched)

    def test_power_action_confirmation_gate_and_non_windows_safety(self):
        executed = []
        for act in ("sleep", "restart", "shutdown"):
            denied = rx.execute_power_action(act, confirm=False, platform_name="windows", executor=executed.append)
            self.assertFalse(denied["ok"])
            self.assertIn("Confirmation required", denied["message"])

            allowed = rx.execute_power_action(act, confirm=True, platform_name="windows", executor=executed.append)
            self.assertTrue(allowed["ok"])

        lock_res = rx.execute_power_action("lock", confirm=False, platform_name="windows", executor=executed.append)
        self.assertTrue(lock_res["ok"])
        cancel_res = rx.execute_power_action("cancel_shutdown", confirm=False, platform_name="windows", executor=executed.append)
        self.assertTrue(cancel_res["ok"])
        self.assertEqual(["sleep", "restart", "shutdown", "lock", "cancel_shutdown"], executed)

        # Non-Windows returns clean command_result(ok=False) without AttributeError/FileNotFoundError
        for plat in ("linux", "macos"):
            res = rx.execute_power_action("lock", confirm=True, platform_name=plat)
            self.assertFalse(res["ok"])
            self.assertEqual("power_action", res["action"])
            self.assertIn("Windows", res["message"])


class Gate2RegressionTests(unittest.TestCase):
    def test_tcp_oversized_line_drains_tail_and_survives_malformed_json(self):
        backend = rx.DryRunBackend()
        srv = rx.PcInputReceiverServer(
            host="127.0.0.1",
            port=0,
            pin="",
            backend=backend,
            enable_discovery=False,
            enable_media_worker=False,
            spotlight_headless=True,
            dry_run=True,
        )
        srv.start()
        try:
            with socket.create_connection(("127.0.0.1", srv.actual_port), timeout=5.0) as sock:
                f = sock.makefile("r", encoding="utf-8")
                sock.sendall((json.dumps({"type": "hello"}) + "\n").encode("utf-8"))
                ack = json.loads(f.readline())
                self.assertTrue(ack["ok"])

                # 1) Oversized single line containing smuggled JSON in its tail after MAX_MESSAGE_BYTES
                smuggled_tail = '{"type":"mouse_move","dx":99,"dy":99}'
                oversized = ("A" * (rx.MAX_MESSAGE_BYTES + 128)) + smuggled_tail + "\n"
                sock.sendall(oversized.encode("utf-8"))

                # 2) Malformed JSON line must be skipped without closing the TCP connection
                sock.sendall(b"{malformed json line\n")

                # 3) Subsequent valid command + ping must execute cleanly
                sock.sendall((json.dumps({"type": "mouse_move", "dx": 5, "dy": 6}) + "\n").encode("utf-8"))
                sock.sendall((json.dumps({"type": "ping"}) + "\n").encode("utf-8"))
                pong = json.loads(f.readline())
                self.assertEqual("pong", pong["type"])

            self.assertNotIn(("mouse_move", 99, 99), backend.events)
            self.assertIn(("mouse_move", 5, 6), backend.events)
        finally:
            srv.stop()

    def test_fragmented_get_prefix_upgrades_websocket_cleanly(self):
        secret = "FragWsSecret_1"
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
            sock = socket.create_connection(("127.0.0.1", srv.actual_port), timeout=5.0)
            try:
                key = base64.b64encode(os.urandom(16)).decode("ascii")
                # Split "GET " across two TCP writes ("GE" then "T ...")
                sock.sendall(b"GE")
                time.sleep(0.02)
                rest = (
                    f"T / HTTP/1.1\r\n"
                    f"Host: 127.0.0.1:{srv.actual_port}\r\n"
                    "Upgrade: websocket\r\n"
                    "Connection: Upgrade\r\n"
                    f"Sec-WebSocket-Key: {key}\r\n"
                    "Sec-WebSocket-Version: 13\r\n\r\n"
                ).encode("ascii")
                sock.sendall(rest)

                buf = bytearray()
                while b"\r\n\r\n" not in buf:
                    chunk = sock.recv(4096)
                    self.assertTrue(chunk)
                    buf.extend(chunk)
                head = bytes(buf).split(b"\r\n\r\n", 1)[0].decode("iso-8859-1")
                self.assertIn(" 101 ", head.split("\r\n", 1)[0])

                _ws_send_json(sock, {"type": "hello", "pin": ""})
                chal = _ws_recv_json(sock)
                self.assertEqual("auth_challenge", chal["type"])
                sig = hmac.new(secret.encode(), chal["nonce"].encode(), hashlib.sha256).hexdigest()
                _ws_send_json(sock, {"type": "auth_response", "hmac": sig})
                ack = _ws_recv_json(sock)
                self.assertTrue(ack["ok"])
            finally:
                sock.close()
        finally:
            srv.stop()

    def test_nan_infinity_overflow_safe_across_spotlight_media_and_input(self):
        ctrl = sp.SpotlightController()
        try:
            st = ctrl.update({
                "enabled": True,
                "x": float("nan"),
                "y": float("inf"),
                "dx": float("-inf"),
                "radius": 1e500,
                "opacity": float("nan"),
            })
            self.assertEqual(0.5, st["x"])
            self.assertEqual(0.5, st["y"])
            self.assertEqual(110, st["radius"])
            self.assertEqual(0.65, st["opacity"])
        finally:
            ctrl.close()

        self.assertEqual(110, sp.clamp_radius("1e500"))
        self.assertEqual(110, sp.clamp_radius(10 ** 400))
        self.assertEqual(50, mh.clamp_volume(float("nan")))
        self.assertEqual(50, mh.clamp_volume(1e500))
        self.assertEqual(50, mh.clamp_volume(10 ** 400))

        np = mh.format_now_playing_message({
            "status": "playing",
            "title": "Edge",
            "positionMs": float("inf"),
            "durationMs": float("nan"),
        })
        self.assertEqual(0, np["positionMs"])
        self.assertEqual(0, np["durationMs"])

        self.assertEqual(0, rx._safe_int(float("inf"), 0))
        self.assertEqual(0, rx._safe_int(float("nan"), 0))
        self.assertEqual(0, rx._safe_int("1e500", 0))
        backend = rx.DryRunBackend()
        rx.dispatch_input_message({"type": "mouse_move", "dx": 1e500, "dy": float("nan")}, backend)
        self.assertIn(("mouse_move", 0, 0), backend.events)

    def test_power_action_rejects_string_confirm_over_wire(self):
        executed = []
        srv = rx.PcInputReceiverServer(
            host="127.0.0.1",
            port=0,
            pin="",
            enable_discovery=False,
            enable_media_worker=False,
            spotlight_headless=True,
            dry_run=True,
            power_executor=executed.append,
        )
        # Force windows platform check to exercise strict confirm == True gate
        srv.platform_name = "windows"
        srv.start()
        try:
            with socket.create_connection(("127.0.0.1", srv.actual_port), timeout=3.0) as sock:
                f = sock.makefile("r", encoding="utf-8")
                sock.sendall((json.dumps({"type": "hello"}) + "\n").encode("utf-8"))
                self.assertTrue(json.loads(f.readline())["ok"])

                for bad_confirm in ("false", "true", 1, None):
                    sock.sendall((json.dumps({
                        "type": "power_action",
                        "action": "shutdown",
                        "confirm": bad_confirm,
                    }) + "\n").encode("utf-8"))
                    res = json.loads(f.readline())
                    self.assertFalse(res["ok"])
                    self.assertIn("Confirmation required", res["message"])

                sock.sendall((json.dumps({
                    "type": "power_action",
                    "action": "shutdown",
                    "confirm": True,
                }) + "\n").encode("utf-8"))
                ok_res = json.loads(f.readline())
                self.assertTrue(ok_res["ok"])
                self.assertEqual(["shutdown"], executed)
        finally:
            srv.stop()

    def test_relay_403_and_404_have_no_trailing_ws_close_frame(self):
        srv = relay.PcRelayServer(host="127.0.0.1", port=0, ping_interval_s=20.0)
        srv.start()
        try:
            host_ws = _ws_client_connect("127.0.0.1", srv.actual_port, "/ws?role=host&room=r1&token=good")
            try:
                def raw_http_ws_probe(path: str) -> bytes:
                    with socket.create_connection(("127.0.0.1", srv.actual_port), timeout=3.0) as s:
                        key = base64.b64encode(os.urandom(16)).decode("ascii")
                        req = (
                            f"GET {path} HTTP/1.1\r\n"
                            f"Host: 127.0.0.1:{srv.actual_port}\r\n"
                            "Upgrade: websocket\r\n"
                            "Connection: Upgrade\r\n"
                            f"Sec-WebSocket-Key: {key}\r\n"
                            "Sec-WebSocket-Version: 13\r\n\r\n"
                        ).encode("ascii")
                        s.sendall(req)
                        chunks = []
                        while True:
                            data = s.recv(4096)
                            if not data:
                                break
                            chunks.append(data)
                        return b"".join(chunks)

                raw_404 = raw_http_ws_probe("/ws?role=client&room=nonexistent")
                self.assertTrue(raw_404.startswith(b"HTTP/1.1 404 "))
                self.assertTrue(raw_404.endswith(b"Room unavailable"))
                self.assertNotIn(b"\x88", raw_404)

                raw_403 = raw_http_ws_probe("/ws?role=host&room=r1&token=wrong")
                self.assertTrue(raw_403.startswith(b"HTTP/1.1 403 "))
                self.assertTrue(raw_403.endswith(b"Room token mismatch"))
                self.assertNotIn(b"\x88", raw_403)
            finally:
                host_ws.close()
        finally:
            srv.stop()

    def test_show_qr_window_oversized_uri_does_not_raise(self):
        oversized_raw = "x" * 300
        self.assertFalse(pc_qr.show_qr_window(oversized_raw))
        oversized_pair = "tvremote://pair?v=1&p=50007&t=abcd1234&r=" + ("a" * 300)
        self.assertFalse(pc_qr.show_qr_window(oversized_pair))


if __name__ == "__main__":
    unittest.main()
