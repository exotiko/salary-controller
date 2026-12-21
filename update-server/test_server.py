import hashlib
import json
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

import server as update_server
from sync_server import SyncService


class UpdateServerTest(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.apk_path = Path(self.temp_dir.name) / "salary-controller.apk"
        self.apk_bytes = b"fake apk payload for server tests"
        self.apk_path.write_bytes(self.apk_bytes)
        self.config = update_server.UpdateConfig(
            self.apk_path, 2, "1.1.0", "Notas da versão"
        )
        self.sync_service = SyncService(Path(self.temp_dir.name) / "data")
        self.httpd = ThreadingHTTPServer(
            ("127.0.0.1", 0),
            update_server.make_handler(self.config, sync_service=self.sync_service),
        )
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)
        self.thread.start()
        self.base_url = f"http://127.0.0.1:{self.httpd.server_address[1]}"

    def tearDown(self):
        self.httpd.shutdown()
        self.httpd.server_close()
        self.thread.join(timeout=2)
        self.sync_service.close()
        self.temp_dir.cleanup()

    def test_manifest_contains_expected_metadata_and_sha256(self):
        with urllib.request.urlopen(self.base_url + "/latest.json") as response:
            self.assertEqual(200, response.status)
            self.assertEqual("application/json", response.headers.get_content_type())
            data = json.loads(response.read().decode("utf-8"))
        self.assertEqual(2, data["versionCode"])
        self.assertEqual("1.1.0", data["versionName"])
        self.assertEqual("salary-controller.apk", data["apkFile"])
        self.assertEqual(hashlib.sha256(self.apk_bytes).hexdigest(), data["sha256"])
        self.assertEqual(len(self.apk_bytes), data["sizeBytes"])
        self.assertEqual("Notas da versão", data["notes"])

    def test_discover_endpoint_returns_service_identity_without_salary_data(self):
        with urllib.request.urlopen(self.base_url + "/discover") as response:
            self.assertEqual(200, response.status)
            self.assertEqual("application/json", response.headers.get_content_type())
            data = json.loads(response.read().decode("utf-8"))
        self.assertEqual(
            {
                "service": "salary-controller",
                "protocol": 1,
                "serverId": self.sync_service.server_id,
            },
            data,
        )

    def test_serves_apk_bytes(self):
        with urllib.request.urlopen(self.base_url + "/salary-controller.apk") as response:
            self.assertEqual(200, response.status)
            self.assertEqual(
                "application/vnd.android.package-archive",
                response.headers.get_content_type(),
            )
            self.assertEqual(self.apk_bytes, response.read())

    def test_no_directory_listing_or_unknown_paths(self):
        for path in ("/", "/other.apk", "/latest.json/extra", "/server.py"):
            with self.subTest(path=path):
                with self.assertRaises(urllib.error.HTTPError) as context:
                    urllib.request.urlopen(self.base_url + path)
                self.assertEqual(404, context.exception.code)
                context.exception.close()

    def test_invalid_config_is_rejected(self):
        with self.assertRaises(ValueError):
            update_server.UpdateConfig(Path(self.temp_dir.name) / "missing.apk", 2, "1.1.0")
        with self.assertRaises(ValueError):
            update_server.UpdateConfig(self.apk_path, 0, "1.1.0")
        with self.assertRaises(ValueError):
            update_server.UpdateConfig(self.apk_path, 2, "  ")


if __name__ == "__main__":
    unittest.main()
