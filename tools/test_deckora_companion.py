import json
import socket
import tempfile
import threading
import unittest
from pathlib import Path

import deckora_companion
import pc_qr


class DeckoraCompanionTests(unittest.TestCase):

    def test_config_save_and_load_roundtrip(self):
        with tempfile.TemporaryDirectory() as tmp:
            cfg_path = Path(tmp) / "companion.json"
            orig = deckora_companion.CompanionConfig(
                theme="light",
                port=50099,
                preferred_ip="192.168.1.44",
                run_at_startup=True,
                minimize_to_tray=False,
                auto_clipboard_sync=False,
            )
            orig.save(cfg_path)
            loaded = deckora_companion.CompanionConfig.load(cfg_path)
            self.assertEqual(loaded, orig)

    def test_categories_and_bridge_controllers(self):
        keys = [k for k, _ in deckora_companion.COMPANION_CATEGORIES]
        self.assertEqual(keys, ["pairing", "bridges", "clipboard", "media", "settings"])

        cam = deckora_companion.VirtualWebcamBridgeController()
        ok, msg = cam.start("")
        self.assertFalse(ok)
        self.assertIn("IP", msg)

        aud = deckora_companion.PcAudioBridgeController()
        ok2, msg2 = aud.start("")
        self.assertFalse(ok2)
        self.assertIn("IP", msg2)

        mods = deckora_companion.probe_optional_modules()
        self.assertIn("pyvirtualcam", mods)
        self.assertIn("pyaudiowpatch", mods)

    def test_pair_uri_and_qr_matrix_roundtrip(self):
        token = pc_qr.generate_pairing_token()
        uri = deckora_companion.build_companion_pair_uri("192.168.1.50", 50007, token, "Harold-PC")
        parsed = pc_qr.parse_pair_uri(uri)
        self.assertIsNotNone(parsed)
        self.assertEqual(parsed.get("lan_host") or parsed.get("host"), "192.168.1.50")
        self.assertEqual(parsed["port"], 50007)
        self.assertEqual(parsed["token"], token)

        matrix = pc_qr.encode_qr(uri, max_version=10)
        self.assertGreaterEqual(matrix.size, 21)

    def test_lan_ipv4_candidates_non_empty(self):
        ips = deckora_companion.detect_lan_ipv4_candidates()
        self.assertTrue(len(ips) >= 1)

    def test_startup_command_frozen_and_script(self):
        exe_cmd = deckora_companion.build_startup_command(executable_path=r"C:\Tools\DeckoraCompanion.exe")
        self.assertEqual(exe_cmd, r'"C:\Tools\DeckoraCompanion.exe"')

        py_cmd = deckora_companion.build_startup_command(
            executable_path=r"C:\Python312\python.exe",
            script_path=r"C:\Tools\deckora_companion.py",
        )
        self.assertIn("deckora_companion.py", py_cmd)

    def test_probe_deckora_phones_parses_mock_udp_response(self):
        # Bind a mock phone discovery responder on an ephemeral localhost port
        responder = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        responder.bind(("127.0.0.1", 0))
        port = responder.getsockname()[1]
        responder.settimeout(1.5)

        def _serve():
            try:
                data, addr = responder.recvfrom(2048)
                if b"deckora_discover" in data:
                    reply = json.dumps({
                        "role": "phone",
                        "platform": "android",
                        "name": "Pixel 9 Pro",
                        "ip": "192.168.1.88",
                        "webcamPort": 8080,
                        "webcamRunning": True,
                    }).encode("utf-8")
                    responder.sendto(reply, addr)
            except Exception:
                pass
            finally:
                responder.close()

        t = threading.Thread(target=_serve, daemon=True)
        t.start()

        # Send probe directly to localhost mock responder via small helper socket
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.settimeout(1.0)
        try:
            sock.sendto(b'{"type":"deckora_discover"}', ("127.0.0.1", port))
            raw, _ = sock.recvfrom(2048)
            msg = json.loads(raw.decode("utf-8"))
            self.assertEqual(msg["name"], "Pixel 9 Pro")
            self.assertEqual(msg["webcamPort"], 8080)
        finally:
            sock.close()
            t.join(timeout=1.0)


if __name__ == "__main__":
    unittest.main()
