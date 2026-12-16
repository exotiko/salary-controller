#!/usr/bin/env python3
"""Small LAN-only update server for Controle de salário.

Serves GET /latest.json and GET /<apk file name> from the APK passed on the
command line. Uses only the Python standard library.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit


class UpdateConfig:
    def __init__(
        self,
        apk_path: str | Path,
        version_code: int,
        version_name: str,
        notes: str | None = None,
    ) -> None:
        path = Path(apk_path)
        if not path.is_file():
            raise ValueError(f"APK not found: {path}")
        if version_code <= 0:
            raise ValueError("version-code must be positive")
        name = (version_name or "").strip()
        if not name:
            raise ValueError("version-name must not be empty")
        self.apk_path = path.resolve()
        self.apk_file = self.apk_path.name
        self.size_bytes = self.apk_path.stat().st_size
        self.sha256 = _sha256(self.apk_path)
        self.manifest = {
            "versionCode": version_code,
            "versionName": name,
            "apkFile": self.apk_file,
            "sha256": self.sha256,
            "sizeBytes": self.size_bytes,
            "notes": (notes or "").strip(),
        }


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def make_handler(config: UpdateConfig):
    class UpdateHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def do_GET(self) -> None:
            path = urlsplit(self.path).path
            if path == "/latest.json":
                payload = json.dumps(config.manifest).encode("utf-8")
                self._send_bytes(200, "application/json", payload)
            elif path == "/" + config.apk_file:
                self.send_response(200)
                self.send_header("Content-Type", "application/vnd.android.package-archive")
                self.send_header("Content-Length", str(config.size_bytes))
                self.send_header("Cache-Control", "no-store")
                self.send_header("Connection", "close")
                self.end_headers()
                with config.apk_path.open("rb") as handle:
                    shutil.copyfileobj(handle, self.wfile)
                self.close_connection = True
            else:
                self._send_bytes(404, "text/plain; charset=utf-8", b"Not found\n")

        def _send_bytes(self, status: int, content_type: str, payload: bytes) -> None:
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(payload)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(payload)
            self.close_connection = True

        def log_message(self, fmt: str, *args) -> None:
            print(f"{self.address_string()} - {fmt % args}")

    return UpdateHandler


def create_server(
    host: str,
    port: int,
    config: UpdateConfig,
) -> ThreadingHTTPServer:
    return ThreadingHTTPServer((host, port), make_handler(config))


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Serve a local APK update endpoint on the local network."
    )
    parser.add_argument("--apk", required=True, help="Path to the update APK file")
    parser.add_argument("--version-code", required=True, type=int, help="Integer APK versionCode")
    parser.add_argument("--version-name", required=True, help="Display versionName, e.g. 1.1.0")
    parser.add_argument("--notes", default="", help="Optional release notes shown in the app")
    parser.add_argument("--port", type=int, default=8080, help="TCP port (default: 8080)")
    parser.add_argument("--bind", default="0.0.0.0", help="Bind address (default: 0.0.0.0)")
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if not 1 <= args.port <= 65535:
        parser.error("--port must be between 1 and 65535")
    try:
        config = UpdateConfig(args.apk, args.version_code, args.version_name, args.notes)
    except ValueError as error:
        parser.error(str(error))
    httpd = create_server(args.bind, args.port, config)
    port = httpd.server_address[1]
    print(f"Serving {config.apk_file} ({config.size_bytes} bytes, sha256={config.sha256})")
    print(f"Manifest URL: http://<LAN-IP>:{port}/latest.json")
    print("Press Ctrl+C to stop.")
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\nStopping update server.")
    finally:
        httpd.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
