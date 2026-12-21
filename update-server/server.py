#!/usr/bin/env python3
"""Small LAN-only update + sync server for Controle de salário.

Serves GET /latest.json and GET /<apk file name> from the APK passed on the
command line, plus optional authenticated /sync/* endpoints for paired phones.
Uses only the Python standard library.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from sync_server import (
    HEX64_RE,
    MAX_RECEIPT_BYTES,
    SUPPORTED_MIME_TYPES,
    AlreadyInitializedError,
    NotInitializedError,
    ReceiptError,
    SnapshotError,
    SyncService,
)

MAX_SYNC_JSON_BYTES = 4 * 1024 * 1024
MAX_PAIR_JSON_BYTES = 64 * 1024
# Drain moderately oversized bodies before replying 413 so HTTP clients finish
# writing and can read the error response instead of seeing a connection reset.
MAX_DRAIN_OVERSIZED_BYTES = 32 * 1024 * 1024
DISCOVERY_SERVICE = "salary-controller"
DISCOVERY_PROTOCOL = 1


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


class _HttpError(Exception):
    def __init__(self, status: int, error: str, message: str | None = None) -> None:
        super().__init__(message or error)
        self.status = status
        self.error = error
        self.message = message


def make_handler(config: UpdateConfig, sync_service: SyncService | None = None):
    class UpdateHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        # -- request routing -------------------------------------------------
        def do_GET(self) -> None:
            parts = urlsplit(self.path)
            path = parts.path
            if path == "/latest.json":
                payload = json.dumps(config.manifest).encode("utf-8")
                self._send_bytes(200, "application/json", payload)
            elif path == "/discover":
                if sync_service is None:
                    self._send_bytes(404, "text/plain; charset=utf-8", b"Not found\n")
                    return
                self._send_json(
                    200,
                    {
                        "service": DISCOVERY_SERVICE,
                        "protocol": DISCOVERY_PROTOCOL,
                        "serverId": sync_service.server_id,
                    },
                )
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
            elif path.startswith("/sync/"):
                if sync_service is None:
                    self._send_bytes(404, "text/plain; charset=utf-8", b"Not found\n")
                    return
                try:
                    self._handle_sync_get(parts)
                except _HttpError as error:
                    self._send_json_error(error.status, error.error, error.message)
            else:
                self._send_bytes(404, "text/plain; charset=utf-8", b"Not found\n")

        def do_POST(self) -> None:
            path = urlsplit(self.path).path
            if sync_service is None or not path.startswith("/sync/"):
                self._send_bytes(404, "text/plain; charset=utf-8", b"Not found\n")
                return
            try:
                self._handle_sync_post(path)
            except _HttpError as error:
                self._send_json_error(error.status, error.error, error.message)

        def do_PUT(self) -> None:
            path = urlsplit(self.path).path
            if sync_service is None or not path.startswith("/sync/"):
                self._send_bytes(404, "text/plain; charset=utf-8", b"Not found\n")
                return
            try:
                self._handle_sync_put(path)
            except _HttpError as error:
                self._send_json_error(error.status, error.error, error.message)

        # -- response/body helpers ------------------------------------------
        def _send_bytes(self, status: int, content_type: str, payload: bytes) -> None:
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(payload)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("Connection", "close")
            self.end_headers()
            try:
                self.wfile.write(payload)
            except (BrokenPipeError, ConnectionResetError):
                pass
            self.close_connection = True

        def _send_json(self, status: int, payload: object) -> None:
            data = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode(
                "utf-8"
            )
            self._send_bytes(status, "application/json", data)

        def _send_json_error(
            self, status: int, error: str, message: str | None = None
        ) -> None:
            payload: dict[str, object] = {"error": error}
            if message:
                payload["message"] = message
            self._send_json(status, payload)

        def _read_request_body(self, limit: int) -> bytes:
            transfer_encoding = self.headers.get("Transfer-Encoding")
            if transfer_encoding and transfer_encoding.strip().lower() != "identity":
                raise _HttpError(
                    400, "invalid_request", "Transfer-Encoding is not supported"
                )
            raw_length = self.headers.get("Content-Length")
            if raw_length is None:
                length = 0
            else:
                try:
                    length = int(raw_length.strip())
                except (TypeError, ValueError) as exc:
                    raise _HttpError(400, "invalid_request", "invalid Content-Length") from exc
                if length < 0:
                    raise _HttpError(400, "invalid_request", "invalid Content-Length")
            if length > limit:
                if length <= MAX_DRAIN_OVERSIZED_BYTES:
                    remaining = length
                    while remaining > 0:
                        chunk = self.rfile.read(min(remaining, 64 * 1024))
                        if not chunk:
                            break
                        remaining -= len(chunk)
                raise _HttpError(413, "too_large", "request body too large")
            if length == 0:
                return b""
            chunks: list[bytes] = []
            remaining = length
            while remaining > 0:
                chunk = self.rfile.read(min(remaining, 64 * 1024))
                if not chunk:
                    raise _HttpError(400, "invalid_request", "incomplete request body")
                chunks.append(chunk)
                remaining -= len(chunk)
            return b"".join(chunks)

        def _read_json_body(self, limit: int) -> object:
            data = self._read_request_body(limit)
            if not data:
                raise _HttpError(400, "invalid_json", "request body must be JSON")
            try:
                return json.loads(data.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError) as exc:
                raise _HttpError(400, "invalid_json", "request body must be JSON") from exc

        def _require_sync_auth(self) -> dict | None:
            header = self.headers.get("Authorization", "")
            parts = header.split(None, 1)
            token = None
            if len(parts) == 2 and parts[0].lower() == "bearer":
                token = parts[1].strip()
            device = sync_service.authenticate(token) if token else None
            if device is None:
                self._send_json_error(401, "unauthorized")
                return None
            return device

        # -- sync endpoints --------------------------------------------------
        def _handle_sync_post(self, path: str) -> None:
            if path == "/sync/pair":
                body = self._read_json_body(MAX_PAIR_JSON_BYTES)
                if not isinstance(body, dict):
                    raise _HttpError(
                        400, "invalid_request", "pairing body must be a JSON object"
                    )
                code = body.get("code")
                label = body.get("device_label")
                if (
                    not isinstance(code, str)
                    or not isinstance(label, str)
                    or not label.strip()
                ):
                    raise _HttpError(
                        400, "invalid_request", "code and device_label are required"
                    )
                result = sync_service.pair_device(code, label.strip())
                if result is None:
                    self._send_json_error(401, "invalid_pairing_code")
                    return
                self._send_json(200, result)
                return

            if path == "/sync/pairing-code":
                device = self._require_sync_auth()
                if device is None:
                    return
                self._read_request_body(MAX_PAIR_JSON_BYTES)
                code = sync_service.new_pairing_code()
                ttl = int(sync_service.pairing_code_ttl_seconds)
                minutes = max(1, (ttl + 59) // 60)
                print(
                    f"Sync pairing code: {code} (valid {minutes} minutes)",
                    flush=True,
                )
                self._send_json(200, {"code": code, "expiresInSeconds": ttl})
                return

            if path == "/sync/bootstrap":
                device = self._require_sync_auth()
                if device is None:
                    return
                if sync_service.initialized:
                    self._send_json_error(409, "already_initialized")
                    return
                body = self._read_json_body(MAX_SYNC_JSON_BYTES)
                if not isinstance(body, dict):
                    raise _HttpError(
                        400, "invalid_snapshot", "snapshot must be a JSON object"
                    )
                try:
                    result = sync_service.bootstrap(body, device["id"])
                except AlreadyInitializedError:
                    self._send_json_error(409, "already_initialized")
                    return
                except SnapshotError as error:
                    self._send_json_error(400, "invalid_snapshot", str(error))
                    return
                except OSError as error:
                    self._send_json_error(400, "invalid_snapshot", str(error))
                    return
                self._send_json(200, result)
                return

            if path == "/sync/push":
                device = self._require_sync_auth()
                if device is None:
                    return
                if not sync_service.initialized:
                    self._send_json_error(409, "not_initialized")
                    return
                body = self._read_json_body(MAX_SYNC_JSON_BYTES)
                if not isinstance(body, dict) or not isinstance(body.get("ops"), list):
                    raise _HttpError(
                        400, "invalid_request", "body must contain an ops list"
                    )
                try:
                    results = sync_service.push(body["ops"], device["id"])
                except NotInitializedError:
                    self._send_json_error(409, "not_initialized")
                    return
                self._send_json(200, {"results": results})
                return

            self._send_json_error(404, "not_found")

        def _handle_sync_get(self, parts) -> None:
            path = parts.path
            if path == "/sync/pull":
                device = self._require_sync_auth()
                if device is None:
                    return
                if not sync_service.initialized:
                    self._send_json_error(409, "not_initialized")
                    return
                query = parse_qs(parts.query, keep_blank_values=True)
                raw_since = query.get("since", ["0"])
                if len(raw_since) != 1:
                    raise _HttpError(
                        400, "invalid_since", "since must be a single integer"
                    )
                try:
                    since = int(raw_since[0])
                except ValueError as exc:
                    raise _HttpError(
                        400, "invalid_since", "since must be an integer"
                    ) from exc
                if since < 0:
                    raise _HttpError(400, "invalid_since", "since must be >= 0")
                try:
                    payload = sync_service.pull(since)
                except NotInitializedError:
                    self._send_json_error(409, "not_initialized")
                    return
                self._send_json(200, payload)
                return

            if path.startswith("/sync/receipts/"):
                device = self._require_sync_auth()
                if device is None:
                    return
                sha256_hex = path[len("/sync/receipts/") :]
                if not HEX64_RE.fullmatch(sha256_hex):
                    raise _HttpError(
                        400,
                        "invalid_hash",
                        "receipt hash must be 64 lowercase hex characters",
                    )
                try:
                    receipt_path = sync_service.receipt_path(sha256_hex)
                    file_size = receipt_path.stat().st_size
                    handle = receipt_path.open("rb")
                except ReceiptError as error:
                    raise _HttpError(400, error.code, error.message) from error
                except OSError:
                    self._send_json_error(404, "receipt_not_found")
                    return
                with handle:
                    self.send_response(200)
                    self.send_header("Content-Type", "application/octet-stream")
                    self.send_header("Content-Length", str(file_size))
                    self.send_header("Cache-Control", "no-store")
                    self.send_header("Connection", "close")
                    self.end_headers()
                    try:
                        shutil.copyfileobj(handle, self.wfile)
                    except (BrokenPipeError, ConnectionResetError):
                        pass
                self.close_connection = True
                return

            self._send_json_error(404, "not_found")

        def _handle_sync_put(self, path: str) -> None:
            if path.startswith("/sync/receipts/"):
                device = self._require_sync_auth()
                if device is None:
                    return
                sha256_hex = path[len("/sync/receipts/") :]
                if not HEX64_RE.fullmatch(sha256_hex):
                    raise _HttpError(
                        400,
                        "invalid_hash",
                        "receipt hash must be 64 lowercase hex characters",
                    )
                raw_mime = self.headers.get("X-Receipt-Mime")
                if not isinstance(raw_mime, str) or not raw_mime.strip():
                    raise _HttpError(
                        400, "invalid_mime", "X-Receipt-Mime header is required"
                    )
                mime_type = raw_mime.strip().lower()
                if mime_type not in SUPPORTED_MIME_TYPES:
                    raise _HttpError(400, "invalid_mime", "unsupported MIME type")
                data = self._read_request_body(MAX_RECEIPT_BYTES)
                try:
                    result = sync_service.put_receipt(sha256_hex, mime_type, data)
                except ReceiptError as error:
                    status = 413 if error.code == "too_large" else 400
                    raise _HttpError(status, error.code, error.message) from error
                self._send_json(200, result)
                return

            self._send_json_error(404, "not_found")

        # -- logging ---------------------------------------------------------
        def log_request(self, code="-", size="-") -> None:
            raw_path = getattr(self, "path", "")
            try:
                clean_path = urlsplit(raw_path).path
            except ValueError:
                clean_path = raw_path.split("?", 1)[0]
            method = getattr(self, "command", "")
            print(f'{self.address_string()} - "{method} {clean_path}" {code} {size}')

        def log_message(self, fmt: str, *args) -> None:
            print(f"{self.address_string()} - {fmt % args}")

    return UpdateHandler


def create_server(
    host: str,
    port: int,
    config: UpdateConfig,
    sync_service: SyncService | None = None,
) -> ThreadingHTTPServer:
    return ThreadingHTTPServer((host, port), make_handler(config, sync_service=sync_service))


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Serve a local APK update endpoint and optional LAN sync on the local network."
    )
    parser.add_argument("--apk", required=True, help="Path to the update APK file")
    parser.add_argument("--version-code", required=True, type=int, help="Integer APK versionCode")
    parser.add_argument("--version-name", required=True, help="Display versionName, e.g. 1.1.0")
    parser.add_argument("--notes", default="", help="Optional release notes shown in the app")
    parser.add_argument("--port", type=int, default=8080, help="TCP port (default: 8080)")
    parser.add_argument("--bind", default="0.0.0.0", help="Bind address (default: 0.0.0.0)")
    parser.add_argument(
        "--data-dir",
        default=str(Path(__file__).resolve().parent / "data"),
        help="Sync data directory (default: update-server/data)",
    )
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
    try:
        sync_service = SyncService(args.data_dir)
    except OSError as error:
        parser.error(f"Could not open sync data dir {args.data_dir}: {error}")
    httpd = create_server(args.bind, args.port, config, sync_service=sync_service)
    port = httpd.server_address[1]
    minutes = int(sync_service.pairing_code_ttl_seconds // 60)
    print(f"Serving {config.apk_file} ({config.size_bytes} bytes, sha256={config.sha256})", flush=True)
    print(f"Manifest URL: http://<LAN-IP>:{port}/latest.json", flush=True)
    print(f"Server ID: {sync_service.server_id}", flush=True)
    print(f"Sync data dir: {sync_service.data_dir}", flush=True)
    print(
        f"Sync pairing code: {sync_service.pairing_code} (valid {minutes} minutes)",
        flush=True,
    )
    print("Press Ctrl+C to stop.", flush=True)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\nStopping update server.")
    finally:
        httpd.server_close()
        sync_service.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
