import hashlib
import json
import re
import socket
import sqlite3
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

import server as update_server
import sync_server
from sync_server import SyncService

SAMPLE_PDF = b"%PDF-1.4\n% fake receipt payload\n"
SAMPLE_PDF_2 = b"%PDF-1.4\n% second fake receipt payload\n"
SAMPLE_PNG = b"\x89PNG\r\n\x1a\n" + b"fake png payload"
SAMPLE_JPEG = b"\xff\xd8\xff\xe0" + b"fake jpeg payload"


class FakeClock:
    def __init__(self, now: float = 1_800_000_000.0) -> None:
        self.now = float(now)

    def __call__(self) -> float:
        return self.now

    def advance(self, seconds: float) -> None:
        self.now += seconds


def make_employee(entity_id="emp-1", name="Ana", **overrides):
    row = {
        "id": entity_id,
        "person_name": name,
        "first_expected_cents": 500000,
        "second_expected_cents": 400000,
        "transport_daily_cents": 1000,
        "reminder_hour": 9,
        "reminder_minute": 30,
        "calendar_dataset_id": "manaus-2027",
        "calendar_version": 1,
        "work_mode": "MONTHLY",
        "daily_rate_cents": 15000,
        "created_at": "2026-01-01T00:00:00Z",
        "updated_at": "2026-01-01T00:00:00Z",
    }
    row.update(overrides)
    return row


def make_installment(entity_id="inst-1", employee_id="emp-1", **overrides):
    row = {
        "id": entity_id,
        "employee_id": employee_id,
        "year": 2026,
        "month": 1,
        "sequence": 1,
        "nominal_date": "2026-01-05",
        "due_date": "2026-01-10",
        "expected_cents": 500000,
        "status": "UNPAID",
        "actual_cents": None,
        "received_date": None,
        "calendar_dataset_id": "manaus-2027",
        "calendar_version": 1,
        "transport_week_start": "2026-01-01",
        "transport_week_business_days": 10,
        "transport_daily_cents": 1000,
        "created_at": "2026-01-01T00:00:00Z",
        "updated_at": "2026-01-01T00:00:00Z",
    }
    row.update(overrides)
    return row


def make_work_day(entity_id="day-1", employee_id="emp-1", work_date="2026-01-05", status="WORKED", **overrides):
    row = {
        "id": entity_id,
        "employee_id": employee_id,
        "work_date": work_date,
        "status": status,
        "daily_rate_cents": 15000,
        "transport_daily_cents": 1000,
        "created_at": "2026-01-01T00:00:00Z",
        "updated_at": "2026-01-01T00:00:00Z",
    }
    row.update(overrides)
    return row


def make_payment(entity_id="pay-1", employee_id="emp-1", day_ids=None, **overrides):
    row = {
        "id": entity_id,
        "employee_id": employee_id,
        "actual_cents": 15000,
        "received_date": "2026-01-20",
        "day_ids": list(day_ids) if day_ids is not None else ["day-1"],
        "created_at": "2026-01-20T00:00:00Z",
        "updated_at": "2026-01-20T00:00:00Z",
    }
    row.update(overrides)
    return row


def make_reminder(entity_id="rem-1", installment_id="inst-1", **overrides):
    row = {
        "id": entity_id,
        "installment_id": installment_id,
        "kind": "DUE_DATE",
        "trigger_at": "2026-01-09T12:00:00Z",
        "enabled": 1,
    }
    row.update(overrides)
    return row


def make_receipt_metadata(
    entity_id="rcpt-1",
    data=SAMPLE_PDF,
    mime="application/pdf",
    installment_id=None,
    daily_payment_id=None,
    **overrides,
):
    sha = hashlib.sha256(data).hexdigest()
    row = {
        "id": entity_id,
        "installment_id": installment_id,
        "daily_payment_id": daily_payment_id,
        "display_name": "comprovante.pdf" if mime == "application/pdf" else "comprovante.img",
        "mime_type": mime,
        "relative_path": f"receipts/{sha}",
        "size_bytes": len(data),
        "content_sha256": sha,
        "created_at": "2026-01-20T00:00:00Z",
    }
    row.update(overrides)
    return row


def make_op(
    op_id,
    entity_type,
    entity_id,
    operation,
    base_revision,
    field_keys,
    payload=None,
):
    op = {
        "op_id": op_id,
        "entity_type": entity_type,
        "entity_id": entity_id,
        "operation": operation,
        "base_revision": base_revision,
        "field_keys": field_keys,
    }
    if payload is not None:
        op["payload"] = payload
    return op


def make_absence_payload(installment_id, absence_date):
    return {"installment_id": installment_id, "absence_date": absence_date}


class SyncServiceStorageTest(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.data_dir = Path(self.temp_dir.name) / "data"
        self.clock = FakeClock()
        self.services = []

    def tearDown(self):
        for service in self.services:
            try:
                service.close()
            except Exception:
                pass
        self.temp_dir.cleanup()

    def _service(self):
        service = SyncService(self.data_dir, clock=self.clock)
        self.services.append(service)
        return service

    def test_schema_initialization_and_public_state(self):
        service = self._service()
        self.assertTrue(self.data_dir.is_dir())
        self.assertTrue((self.data_dir / "receipts").is_dir())
        self.assertTrue((self.data_dir / "backups").is_dir())
        self.assertTrue((self.data_dir / "sync.sqlite3").is_file())
        self.assertFalse(service.initialized)
        self.assertEqual(0, service.latest_revision)
        self.assertEqual(600, service.pairing_code_ttl_seconds)
        self.assertRegex(service.pairing_code, r"^\d{6}$")

        conn = sqlite3.connect(str(self.data_dir / "sync.sqlite3"))
        try:
            tables = {
                row[0]
                for row in conn.execute(
                    "SELECT name FROM sqlite_master WHERE type='table'"
                ).fetchall()
            }
            expected_tables = {
                "employee",
                "installment",
                "installment_absence",
                "daily_work_day",
                "daily_payment",
                "daily_payment_day",
                "receipt",
                "reminder",
                "sync_change",
                "sync_tombstone",
                "applied_op",
                "devices",
                "server_state",
            }
            self.assertTrue(expected_tables.issubset(tables), tables)

            revision_tables = {
                "employee",
                "installment",
                "installment_absence",
                "daily_work_day",
                "daily_payment",
                "receipt",
                "reminder",
            }
            for table in revision_tables:
                columns = {
                    info[1] for info in conn.execute(f"PRAGMA table_info({table})").fetchall()
                }
                self.assertIn("revision", columns, table)

            state = dict(conn.execute("SELECT key, value FROM server_state").fetchall())
            server_id = state.pop("server_id")
            self.assertRegex(
                server_id,
                r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
            )
            self.assertEqual(server_id, service.server_id)
            self.assertEqual({"initialized": "0", "latest_revision": "0"}, state)

            self.assertEqual(
                {
                    "id",
                    "label",
                    "token_hash",
                    "revoked",
                    "created_at",
                },
                {
                    info[1] for info in conn.execute("PRAGMA table_info(devices)").fetchall()
                },
            )
            self.assertEqual(
                {"op_id", "device_id", "result_json", "created_at"},
                {
                    info[1]
                    for info in conn.execute("PRAGMA table_info(applied_op)").fetchall()
                },
            )
            self.assertEqual(
                {"entity_type", "entity_id", "revision"},
                {
                    info[1]
                    for info in conn.execute(
                        "PRAGMA table_info(sync_tombstone)"
                    ).fetchall()
                },
            )
        finally:
            conn.close()

        service.pairing_code_ttl_seconds = 30
        new_code = service.new_pairing_code()
        self.assertRegex(new_code, r"^\d{6}$")
        self.assertEqual(service.pairing_code, new_code)
        self.assertAlmostEqual(self.clock.now + 30, service.pairing_code_expires_at)

    def test_server_id_is_stable_for_existing_data_and_distinct_for_new_data_dir(self):
        service = self._service()
        server_id = service.server_id
        self.assertRegex(
            server_id,
            r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
        )
        service.close()
        self.services.remove(service)

        reopened = self._service()
        self.assertEqual(server_id, reopened.server_id)

        other = SyncService(Path(self.temp_dir.name) / "other-data", clock=self.clock)
        self.services.append(other)
        self.assertNotEqual(server_id, other.server_id)

    def test_backup_created_on_reopen_and_create_backup(self):
        service = self._service()
        paired = service.pair_device(service.pairing_code, "Reference phone")
        self.assertIsNotNone(paired)
        snapshot = {
            "employees": [make_employee("emp-1")],
            "installments": [],
            "absences": [],
            "dailyWorkDays": [],
            "dailyPayments": [],
            "receipts": [],
            "reminders": [],
        }
        result = service.bootstrap(snapshot, paired["deviceId"])
        self.assertTrue(result["initialized"])
        self.assertEqual(1, result["latestRevision"])
        self.assertTrue(service.initialized)
        self.assertEqual(1, service.latest_revision)
        self.assertEqual([], list((self.data_dir / "backups").iterdir()))
        service.close()
        self.services.remove(service)

        reopened = self._service()
        backups = sorted((self.data_dir / "backups").glob("*.sqlite3"))
        self.assertEqual(1, len(backups))
        backup_conn = sqlite3.connect(str(backups[0]))
        try:
            employee_count = backup_conn.execute("SELECT COUNT(*) FROM employee").fetchone()[0]
            state = dict(
                backup_conn.execute("SELECT key, value FROM server_state").fetchall()
            )
        finally:
            backup_conn.close()
        self.assertEqual(1, employee_count)
        self.assertEqual("1", state["initialized"])
        self.assertEqual("1", state["latest_revision"])
        self.assertTrue(reopened.initialized)
        self.assertEqual(1, reopened.latest_revision)

        explicit = reopened.create_backup()
        self.assertTrue(explicit.is_file())
        self.assertEqual(2, len(list((self.data_dir / "backups").glob("*.sqlite3"))))
        explicit_conn = sqlite3.connect(str(explicit))
        try:
            self.assertEqual(
                1, explicit_conn.execute("SELECT COUNT(*) FROM employee").fetchone()[0]
            )
        finally:
            explicit_conn.close()

        reopened.close()
        self.services.remove(reopened)
        third = self._service()
        self.assertEqual(3, len(list((self.data_dir / "backups").glob("*.sqlite3"))))
        self.assertTrue(third.initialized)


class SyncHttpTest(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        root = Path(self.temp_dir.name)
        apk_path = root / "salary-controller.apk"
        self.apk_bytes = b"fake apk payload for sync server tests"
        apk_path.write_bytes(self.apk_bytes)
        self.config = update_server.UpdateConfig(apk_path, 5, "1.4.0", "Notas")
        self.data_dir = root / "data"
        self.clock = FakeClock()
        self.service = SyncService(self.data_dir, clock=self.clock)
        self.httpd = ThreadingHTTPServer(
            ("127.0.0.1", 0),
            update_server.make_handler(self.config, sync_service=self.service),
        )
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)
        self.thread.start()
        self.port = self.httpd.server_address[1]
        self.base_url = f"http://127.0.0.1:{self.port}"

    def tearDown(self):
        self.httpd.shutdown()
        self.httpd.server_close()
        self.thread.join(timeout=2)
        self.service.close()
        self.temp_dir.cleanup()

    # -- helpers ---------------------------------------------------------
    def request(self, method, path, body=None, token=None, headers=None, raw=False):
        hdrs = dict(headers or {})
        data = None
        if body is not None:
            if isinstance(body, (dict, list)):
                data = json.dumps(body).encode("utf-8")
                hdrs.setdefault("Content-Type", "application/json")
            elif isinstance(body, bytes):
                data = body
            else:
                data = str(body).encode("utf-8")
        if token is not None:
            hdrs["Authorization"] = f"Bearer {token}"
        req = urllib.request.Request(
            self.base_url + path, data=data, headers=hdrs, method=method
        )
        try:
            with urllib.request.urlopen(req, timeout=15) as response:
                payload = response.read()
                status = response.status
                response_headers = dict(response.headers.items())
        except urllib.error.HTTPError as error:
            payload = error.read()
            status = error.code
            response_headers = dict(error.headers.items())
            error.close()
        if raw:
            return status, payload, response_headers
        if payload:
            try:
                parsed = json.loads(payload.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError):
                parsed = payload
        else:
            parsed = None
        return status, parsed, response_headers

    def pair_new(self, label="Phone"):
        code = self.service.new_pairing_code()
        status, data, _ = self.request(
            "POST", "/sync/pair", body={"code": code, "device_label": label}
        )
        self.assertEqual(200, status, data)
        self.assertIn("token", data)
        return data

    def upload_receipt(self, token, data, mime):
        sha = hashlib.sha256(data).hexdigest()
        status, body, _ = self.request(
            "PUT",
            f"/sync/receipts/{sha}",
            body=data,
            token=token,
            headers={"X-Receipt-Mime": mime},
        )
        self.assertEqual(200, status, body)
        return sha

    def bootstrap(self, token, snapshot):
        status, data, _ = self.request(
            "POST", "/sync/bootstrap", body=snapshot, token=token
        )
        return status, data

    def default_snapshot(self):
        return {
            "employees": [make_employee("emp-1"), make_employee("emp-2", "Bruno")],
            "installments": [make_installment("inst-1", "emp-1")],
            "absences": [],
            "dailyWorkDays": [
                make_work_day("day-1", "emp-1", "2026-01-05", "WORKED"),
                make_work_day("day-2", "emp-1", "2026-01-06", "WORKED"),
            ],
            "dailyPayments": [],
            "receipts": [],
            "reminders": [make_reminder("rem-1", "inst-1")],
        }

    def initialize_server(self, snapshot=None):
        token_info = self.pair_new("Reference phone")
        token = token_info["token"]
        if snapshot is None:
            snapshot = self.default_snapshot()
        status, data = self.bootstrap(token, snapshot)
        self.assertEqual(200, status, data)
        return token, data

    def push(self, token, ops):
        status, data, _ = self.request(
            "POST", "/sync/push", body={"ops": ops}, token=token
        )
        self.assertEqual(200, status, data)
        return data["results"]

    def pull(self, token, since=0):
        status, data, _ = self.request(
            "GET", f"/sync/pull?since={since}", token=token
        )
        self.assertEqual(200, status, data)
        return data

    @staticmethod
    def find_row(pull_data, key, entity_id):
        for row in pull_data[key]:
            if row["id"] == entity_id:
                return row
        return None

    # -- pairing/auth ----------------------------------------------------
    def test_pairing_valid_invalid_expired_one_time_and_auth_revocation(self):
        # Missing fields / malformed body.
        for body in (
            {"code": self.service.pairing_code},
            {"device_label": "Phone"},
            {"code": 123, "device_label": "Phone"},
            {"code": self.service.pairing_code, "device_label": "   "},
        ):
            status, data, _ = self.request("POST", "/sync/pair", body=body)
            self.assertEqual(400, status, data)
        status, data, _ = self.request("POST", "/sync/pair", body=b"not json", headers={"Content-Type": "application/json"})
        self.assertEqual(400, status, data)

        # Wrong code does not consume the valid one.
        status, data, _ = self.request(
            "POST",
            "/sync/pair",
            body={"code": "000000" if self.service.pairing_code != "000000" else "111111", "device_label": "Phone"},
        )
        self.assertEqual(401, status)
        self.assertEqual("invalid_pairing_code", data["error"])
        self.assertIsNotNone(self.service.pairing_code)

        # Valid code is one-time.
        code = self.service.pairing_code
        status, paired, _ = self.request(
            "POST", "/sync/pair", body={"code": code, "device_label": "Phone A"}
        )
        self.assertEqual(200, status, paired)
        self.assertFalse(paired["initialized"])
        self.assertTrue(paired["token"])
        self.assertTrue(paired["deviceId"])
        self.assertEqual(self.service.server_id, paired["serverId"])
        self.assertIsNone(self.service.pairing_code)
        status, data, _ = self.request(
            "POST", "/sync/pair", body={"code": code, "device_label": "Phone B"}
        )
        self.assertEqual(401, status)
        self.assertEqual("invalid_pairing_code", data["error"])

        # Token is stored hashed only.
        conn = sqlite3.connect(str(self.data_dir / "sync.sqlite3"))
        try:
            row = conn.execute(
                "SELECT label, token_hash, revoked FROM devices WHERE id=?",
                (paired["deviceId"],),
            ).fetchone()
        finally:
            conn.close()
        self.assertEqual("Phone A", row[0])
        self.assertEqual(hashlib.sha256(paired["token"].encode()).hexdigest(), row[1])
        self.assertNotEqual(paired["token"], row[1])
        self.assertEqual(0, row[2])

        # Unauthenticated / bad token requests are rejected.
        for headers in ({}, {"Authorization": "Bearer not-a-token"}, {"Authorization": "Basic abc"}):
            status, data, _ = self.request("GET", "/sync/pull?since=0", headers=headers)
            self.assertEqual(401, status, data)
            self.assertEqual({"error": "unauthorized"}, data)

        # Valid authenticated requests before initialization return 409.
        status, data, _ = self.request("GET", "/sync/pull?since=0", token=paired["token"])
        self.assertEqual(409, status)
        self.assertEqual("not_initialized", data["error"])
        status, data, _ = self.request(
            "POST", "/sync/push", body={"ops": []}, token=paired["token"]
        )
        self.assertEqual(409, status)
        self.assertEqual("not_initialized", data["error"])

        # Expired code is rejected; fresh code works.
        self.service.new_pairing_code()
        self.clock.advance(601)
        status, data, _ = self.request(
            "POST",
            "/sync/pair",
            body={"code": self.service.pairing_code, "device_label": "Phone B"},
        )
        self.assertEqual(401, status)
        self.assertEqual("invalid_pairing_code", data["error"])
        fresh_code = self.service.new_pairing_code()
        status, second, _ = self.request(
            "POST", "/sync/pair", body={"code": fresh_code, "device_label": "Phone B"}
        )
        self.assertEqual(200, status, second)

        # Revocation invalidates a token on data and receipt endpoints.
        self.assertTrue(self.service.revoke_device(paired["deviceId"]))
        status, data, _ = self.request("GET", "/sync/pull?since=0", token=paired["token"])
        self.assertEqual(401, status)
        self.assertEqual("unauthorized", data["error"])
        status, data, _ = self.request(
            "PUT",
            "/sync/receipts/" + "0" * 64,
            body=b"%PDF-1.4 test",
            token=paired["token"],
            headers={"X-Receipt-Mime": "application/pdf"},
        )
        self.assertEqual(401, status)
        self.assertEqual("unauthorized", data["error"])
        # The non-revoked second device still authenticates (409 because empty).
        status, data, _ = self.request("GET", "/sync/pull?since=0", token=second["token"])
        self.assertEqual(409, status)

    def test_discover_endpoint_exposes_identity_only(self):
        status, data, headers = self.request("GET", "/discover")
        self.assertEqual(200, status)
        self.assertEqual("application/json", headers.get("Content-Type"))
        self.assertEqual(
            {
                "service": "salary-controller",
                "protocol": 1,
                "serverId": self.service.server_id,
            },
            data,
        )

    def test_pairing_code_endpoint_requires_auth_rotates_code_and_pairs_new_phone(self):
        for headers in ({}, {"Authorization": "Bearer bad-token"}):
            status, data, _ = self.request(
                "POST", "/sync/pairing-code", headers=headers
            )
            self.assertEqual(401, status)
            self.assertEqual({"error": "unauthorized"}, data)

        device = self.pair_new("Reference phone")
        token = device["token"]
        status, first, _ = self.request("POST", "/sync/pairing-code", token=token)
        self.assertEqual(200, status, first)
        self.assertRegex(first["code"], r"^\d{6}$")
        self.assertEqual(600, first["expiresInSeconds"])
        self.assertEqual(first["code"], self.service.pairing_code)

        status, second, _ = self.request("POST", "/sync/pairing-code", token=token)
        self.assertEqual(200, status, second)
        self.assertEqual(second["code"], self.service.pairing_code)
        if first["code"] != second["code"]:
            status, data, _ = self.request(
                "POST",
                "/sync/pair",
                body={"code": first["code"], "device_label": "Old code phone"},
            )
            self.assertEqual(401, status)
            self.assertEqual("invalid_pairing_code", data["error"])

        status, paired, _ = self.request(
            "POST",
            "/sync/pair",
            body={"code": second["code"], "device_label": "Phone B"},
        )
        self.assertEqual(200, status, paired)
        self.assertEqual(self.service.server_id, paired["serverId"])
        status, data, _ = self.request(
            "POST",
            "/sync/pair",
            body={"code": second["code"], "device_label": "Phone C"},
        )
        self.assertEqual(401, status)
        self.assertEqual("invalid_pairing_code", data["error"])

        status, third, _ = self.request("POST", "/sync/pairing-code", token=token)
        self.assertEqual(200, status, third)
        self.clock.advance(601)
        status, data, _ = self.request(
            "POST",
            "/sync/pair",
            body={"code": third["code"], "device_label": "Phone D"},
        )
        self.assertEqual(401, status)
        self.assertEqual("invalid_pairing_code", data["error"])

        self.assertTrue(self.service.revoke_device(device["deviceId"]))
        status, data, _ = self.request("POST", "/sync/pairing-code", token=token)
        self.assertEqual(401, status)
        self.assertEqual({"error": "unauthorized"}, data)

    # -- bootstrap/pull --------------------------------------------------
    def test_bootstrap_success_receipt_consistency_join_pull_and_overwrite_rejection(self):
        device = self.pair_new("Reference phone")
        token = device["token"]
        pdf_sha = self.upload_receipt(token, SAMPLE_PDF, "application/pdf")
        png_sha = self.upload_receipt(token, SAMPLE_PNG, "image/png")
        snapshot = {
            "employees": [make_employee("emp-1")],
            "installments": [make_installment("inst-1", "emp-1")],
            "absences": [
                {
                    "installment_id": "inst-1",
                    "absence_date": "2026-01-07",
                    "created_at": "2026-01-02T00:00:00Z",
                    "revision": 999,
                }
            ],
            "dailyWorkDays": [
                make_work_day("day-1", "emp-1", "2026-01-05", "WORKED"),
                make_work_day("day-2", "emp-1", "2026-01-06", "WORKED"),
            ],
            "dailyPayments": [make_payment("pay-1", "emp-1", ["day-1", "day-2"])],
            "receipts": [
                make_receipt_metadata(
                    "rcpt-1", SAMPLE_PDF, "application/pdf", installment_id="inst-1"
                ),
                make_receipt_metadata(
                    "rcpt-2", SAMPLE_PNG, "image/png", daily_payment_id="pay-1"
                ),
            ],
            "reminders": [make_reminder("rem-1", "inst-1")],
        }
        # Client-supplied revisions are ignored.
        snapshot["employees"][0]["revision"] = 777
        status, result = self.bootstrap(token, snapshot)
        self.assertEqual(200, status, result)
        self.assertEqual({"initialized": True, "latestRevision": 9}, result)
        self.assertTrue(self.service.initialized)
        self.assertEqual(9, self.service.latest_revision)

        pulled = self.pull(token, 0)
        self.assertTrue(pulled["initialized"])
        self.assertEqual(9, pulled["latestRevision"])
        self.assertEqual(1, len(pulled["employees"]))
        self.assertEqual(1, len(pulled["installments"]))
        self.assertEqual(1, len(pulled["absences"]))
        self.assertEqual("inst-1:2026-01-07", pulled["absences"][0]["id"])
        self.assertEqual("2026-01-07", pulled["absences"][0]["absence_date"])
        self.assertEqual(2, len(pulled["dailyWorkDays"]))
        self.assertEqual(1, len(pulled["dailyPayments"]))
        self.assertEqual(["day-1", "day-2"], pulled["dailyPayments"][0]["day_ids"])
        self.assertEqual(2, len(pulled["receipts"]))
        self.assertEqual(1, len(pulled["reminders"]))
        self.assertEqual(1, pulled["reminders"][0]["enabled"])
        self.assertEqual([], pulled["tombstones"])
        revisions = sorted(
            [pulled["employees"][0]["revision"]]
            + [pulled["installments"][0]["revision"]]
            + [row["revision"] for row in pulled["absences"]]
            + [row["revision"] for row in pulled["dailyWorkDays"]]
            + [row["revision"] for row in pulled["dailyPayments"]]
            + [row["revision"] for row in pulled["receipts"]]
            + [row["revision"] for row in pulled["reminders"]]
        )
        self.assertEqual(list(range(1, 10)), revisions)

        # Incremental pull and pull beyond latest.
        empty_incremental = self.pull(token, 9)
        for key in (
            "employees",
            "installments",
            "absences",
            "dailyWorkDays",
            "dailyPayments",
            "receipts",
            "reminders",
            "tombstones",
        ):
            self.assertEqual([], empty_incremental[key], key)
        self.assertEqual(9, empty_incremental["latestRevision"])
        beyond = self.pull(token, 999)
        self.assertEqual(9, beyond["latestRevision"])
        self.assertEqual([], beyond["employees"])

        # Blob download works with authenticated device.
        status, body, headers = self.request(
            "GET", f"/sync/receipts/{pdf_sha}", token=token, raw=True
        )
        self.assertEqual(200, status)
        self.assertEqual(SAMPLE_PDF, body)
        self.assertEqual("application/octet-stream", headers.get("Content-Type"))
        self.assertEqual(str(len(SAMPLE_PDF)), headers.get("Content-Length"))
        status, body, _ = self.request(
            "GET", f"/sync/receipts/{png_sha}", token=token, raw=True
        )
        self.assertEqual(200, status)
        self.assertEqual(SAMPLE_PNG, body)

        # Second phone pairs, sees initialized=true, and joins snapshot.
        join = self.pair_new("Joining phone")
        self.assertTrue(join["initialized"])
        joined_pull = self.pull(join["token"], 0)
        self.assertEqual(pulled, joined_pull)

        # Initialized server rejects any overwrite attempt.
        overwrite = {
            "employees": [make_employee("emp-other", "Other")],
            "installments": [],
            "absences": [],
            "dailyWorkDays": [],
            "dailyPayments": [],
            "receipts": [],
            "reminders": [],
        }
        status, data = self.bootstrap(join["token"], overwrite)
        self.assertEqual(409, status)
        self.assertEqual("already_initialized", data["error"])
        self.assertEqual(9, self.service.latest_revision)
        after = self.pull(token, 0)
        self.assertEqual(1, len(after["employees"]))
        self.assertEqual("emp-1", after["employees"][0]["id"])

        # Bootstrap wrote sync_change entries with all field keys and device id.
        conn = sqlite3.connect(str(self.data_dir / "sync.sqlite3"))
        try:
            changes = conn.execute(
                "SELECT revision, entity_type, entity_id, field_keys, op_id, device_id "
                "FROM sync_change ORDER BY revision"
            ).fetchall()
        finally:
            conn.close()
        self.assertEqual(9, len(changes))
        self.assertEqual(1, changes[0][0])
        self.assertEqual(9, changes[-1][0])
        self.assertTrue(all(row[4] == "bootstrap" for row in changes))
        self.assertTrue(all(row[5] == device["deviceId"] for row in changes))
        for _, entity_type, _, field_keys, _, _ in changes:
            stored = json.loads(field_keys)
            self.assertIn("created_at", stored) if entity_type != "reminder" else self.assertIn("enabled", stored)

    def test_bootstrap_partial_failure_rolls_back_and_retry_succeeds(self):
        token = self.pair_new("Reference phone")["token"]

        # Invalid FK snapshot fails atomically.
        invalid_snapshot = {
            "employees": [make_employee("emp-1")],
            "installments": [make_installment("inst-missing", "does-not-exist")],
            "absences": [],
            "dailyWorkDays": [],
            "dailyPayments": [],
            "receipts": [],
            "reminders": [],
        }
        status, data = self.bootstrap(token, invalid_snapshot)
        self.assertEqual(400, status, data)
        self.assertEqual("invalid_snapshot", data["error"])
        self.assertFalse(self.service.initialized)
        self.assertEqual(0, self.service.latest_revision)
        conn = sqlite3.connect(str(self.data_dir / "sync.sqlite3"))
        try:
            for table in (
                "employee",
                "installment",
                "installment_absence",
                "daily_work_day",
                "daily_payment",
                "daily_payment_day",
                "receipt",
                "reminder",
                "sync_change",
                "sync_tombstone",
            ):
                self.assertEqual(
                    0, conn.execute(f"SELECT COUNT(*) FROM {table}").fetchone()[0], table
                )
            state = dict(conn.execute("SELECT key, value FROM server_state").fetchall())
            self.assertEqual("0", state["initialized"])
            self.assertEqual("0", state["latest_revision"])
        finally:
            conn.close()
        status, data, _ = self.request("GET", "/sync/pull?since=0", token=token)
        self.assertEqual(409, status)
        self.assertEqual("not_initialized", data["error"])

        # Receipt metadata without a stored blob fails and leaves no rows.
        receipt_meta = make_receipt_metadata(
            "rcpt-1", SAMPLE_PDF, "application/pdf", installment_id="inst-1"
        )
        snapshot = {
            "employees": [make_employee("emp-1")],
            "installments": [make_installment("inst-1", "emp-1")],
            "absences": [],
            "dailyWorkDays": [],
            "dailyPayments": [],
            "receipts": [receipt_meta],
            "reminders": [],
        }
        status, data = self.bootstrap(token, snapshot)
        self.assertEqual(400, status, data)
        self.assertEqual("invalid_snapshot", data["error"])
        self.assertFalse(self.service.initialized)
        self.assertEqual(0, self.service.latest_revision)

        # Uploading the blob but with wrong size still fails.
        self.upload_receipt(token, SAMPLE_PDF, "application/pdf")
        wrong_size_snapshot = json.loads(json.dumps(snapshot))
        wrong_size_snapshot["receipts"][0]["size_bytes"] = len(SAMPLE_PDF) + 1
        status, data = self.bootstrap(token, wrong_size_snapshot)
        self.assertEqual(400, status, data)
        self.assertFalse(self.service.initialized)

        # Fixing the snapshot allows the reference phone to retry successfully.
        status, result = self.bootstrap(token, snapshot)
        self.assertEqual(200, status, result)
        self.assertEqual(3, result["latestRevision"])
        pulled = self.pull(token, 0)
        self.assertEqual(1, len(pulled["employees"]))
        self.assertEqual(1, len(pulled["installments"]))
        self.assertEqual(1, len(pulled["receipts"]))

    # -- push/pull: accepted/idempotency/validation ----------------------
    def test_push_accepted_idempotent_retry_and_rejected_validation(self):
        token, boot = self.initialize_server()
        initial = self.pull(token, 0)
        emp1 = self.find_row(initial, "employees", "emp-1")
        r0 = emp1["revision"]

        results = self.push(
            token,
            [
                make_op(
                    "op-emp-name",
                    "employee",
                    "emp-1",
                    "upsert",
                    r0,
                    ["person_name"],
                    {"person_name": "Ana Maria"},
                )
            ],
        )
        self.assertEqual(1, len(results))
        first = results[0]
        self.assertEqual("accepted", first["status"], first)
        self.assertEqual("employee", first["entity_type"])
        self.assertEqual("emp-1", first["entity_id"])
        r1 = first["revision"]
        self.assertGreater(r1, r0)
        after = self.pull(token, r0)
        updated = self.find_row(after, "employees", "emp-1")
        self.assertEqual("Ana Maria", updated["person_name"])
        self.assertEqual(r1, updated["revision"])
        # Partial update left untouched fields intact.
        self.assertEqual(emp1["first_expected_cents"], updated["first_expected_cents"])
        self.assertEqual(emp1["reminder_hour"], updated["reminder_hour"])

        # Partial update only changing a different field.
        results = self.push(
            token,
            [
                make_op(
                    "op-emp-first",
                    "employee",
                    "emp-1",
                    "upsert",
                    r1,
                    ["first_expected_cents"],
                    {"first_expected_cents": 777777},
                )
            ],
        )
        self.assertEqual("accepted", results[0]["status"])
        r2 = results[0]["revision"]
        updated = self.find_row(self.pull(token, r1), "employees", "emp-1")
        self.assertEqual(777777, updated["first_expected_cents"])
        self.assertEqual("Ana Maria", updated["person_name"])

        # Payment creation and idempotent retry (same op_id must not duplicate).
        payment_payload = {
            "employee_id": "emp-1",
            "actual_cents": 15000,
            "received_date": "2026-01-20",
            "day_ids": ["day-1"],
        }
        payment_op = make_op(
            "op-pay-1",
            "daily_payment",
            "pay-1",
            "upsert",
            0,
            ["employee_id", "actual_cents", "received_date", "day_ids"],
            payment_payload,
        )
        first_result = self.push(token, [payment_op])
        self.assertEqual("accepted", first_result[0]["status"], first_result)
        pay_rev = first_result[0]["revision"]
        retry_result = self.push(token, [payment_op])
        self.assertEqual(first_result, retry_result)
        # Duplicate op_id in the same batch also returns the stored result.
        batch_duplicate = self.push(token, [payment_op, payment_op])
        self.assertEqual([first_result[0], first_result[0]], batch_duplicate)

        conn = sqlite3.connect(str(self.data_dir / "sync.sqlite3"))
        try:
            self.assertEqual(
                1,
                conn.execute(
                    "SELECT COUNT(*) FROM daily_payment WHERE id='pay-1'"
                ).fetchone()[0],
            )
            self.assertEqual(
                1,
                conn.execute(
                    "SELECT COUNT(*) FROM daily_payment_day WHERE payment_id='pay-1'"
                ).fetchone()[0],
            )
            applied_rows = conn.execute(
                "SELECT COUNT(*) FROM applied_op WHERE op_id='op-pay-1'"
            ).fetchone()[0]
            self.assertEqual(1, applied_rows)
        finally:
            conn.close()
        pulled = self.pull(token, 0)
        self.assertEqual(1, len([p for p in pulled["dailyPayments"] if p["id"] == "pay-1"]))
        self.assertEqual(["day-1"], pulled["dailyPayments"][0]["day_ids"])
        self.assertEqual(pay_rev, pulled["dailyPayments"][0]["revision"])

        # Field validation rejects invalid operations and stores the result.
        rejected_op = make_op(
            "op-bad-amount",
            "employee",
            "emp-1",
            "upsert",
            r2,
            ["first_expected_cents"],
            {"first_expected_cents": -1},
        )
        rejected = self.push(token, [rejected_op])
        self.assertEqual("rejected", rejected[0]["status"])
        self.assertEqual("op-bad-amount", rejected[0]["op_id"])
        self.assertIn("message", rejected[0])
        self.assertEqual(rejected, self.push(token, [rejected_op]))

        bad_mode = self.push(
            token,
            [
                make_op(
                    "op-bad-mode",
                    "employee",
                    "emp-1",
                    "upsert",
                    r2,
                    ["work_mode"],
                    {"work_mode": "HOURLY"},
                )
            ],
        )
        self.assertEqual("rejected", bad_mode[0]["status"])
        unknown_type = self.push(
            token,
            [make_op("op-bad-type", "nonsense", "x", "upsert", 0, ["*"], {})],
        )
        self.assertEqual("rejected", unknown_type[0]["status"])
        malformed = self.push(token, [{"op_id": "op-malformed"}])
        self.assertEqual("rejected", malformed[0]["status"])
        # Employee state unchanged after rejected operations.
        final = self.find_row(self.pull(token, 0), "employees", "emp-1")
        self.assertEqual(r2, final["revision"])
        self.assertEqual(777777, final["first_expected_cents"])

    # -- conflicts/auto-merge --------------------------------------------
    def test_overlap_conflict_and_auto_merge_non_overlapping_fields(self):
        token, _ = self.initialize_server()
        initial = self.pull(token, 0)
        emp = self.find_row(initial, "employees", "emp-1")
        r0 = emp["revision"]

        first = self.push(
            token,
            [
                make_op(
                    "op-a",
                    "employee",
                    "emp-1",
                    "upsert",
                    r0,
                    ["person_name"],
                    {"person_name": "Ana A"},
                )
            ],
        )[0]
        self.assertEqual("accepted", first["status"])
        r1 = first["revision"]

        overlap = self.push(
            token,
            [
                make_op(
                    "op-b",
                    "employee",
                    "emp-1",
                    "upsert",
                    r0,
                    ["person_name"],
                    {"person_name": "Ana B"},
                )
            ],
        )[0]
        self.assertEqual("conflict", overlap["status"])
        conflict = overlap["conflict"]
        self.assertEqual("overlap", conflict["kind"])
        self.assertEqual(["person_name"], conflict["conflicting_fields"])
        self.assertEqual(r1, conflict["server_revision"])
        self.assertFalse(conflict["server_deleted"])
        self.assertEqual("Ana A", conflict["server_row"]["person_name"])
        self.assertEqual("Ana A", self.find_row(self.pull(token, 0), "employees", "emp-1")["person_name"])

        # Non-overlapping stale edit auto-merges with partial payload.
        merged = self.push(
            token,
            [
                make_op(
                    "op-c",
                    "employee",
                    "emp-1",
                    "upsert",
                    r0,
                    ["daily_rate_cents"],
                    {"daily_rate_cents": 12345},
                )
            ],
        )[0]
        self.assertEqual("accepted", merged["status"], merged)
        after = self.find_row(self.pull(token, 0), "employees", "emp-1")
        self.assertEqual("Ana A", after["person_name"])
        self.assertEqual(12345, after["daily_rate_cents"])
        self.assertEqual(emp["first_expected_cents"], after["first_expected_cents"])
        self.assertEqual(merged["revision"], after["revision"])

        # Two more stale non-overlapping fields from the same old base merge.
        for op_id, field, value in (
            ("op-d", "reminder_hour", 7),
            ("op-e", "second_expected_cents", 300000),
        ):
            result = self.push(
                token,
                [
                    make_op(
                        op_id,
                        "employee",
                        "emp-1",
                        "upsert",
                        r0,
                        [field],
                        {field: value},
                    )
                ],
            )[0]
            self.assertEqual("accepted", result["status"], result)
        after = self.find_row(self.pull(token, 0), "employees", "emp-1")
        self.assertEqual(7, after["reminder_hour"])
        self.assertEqual(300000, after["second_expected_cents"])
        self.assertEqual("Ana A", after["person_name"])
        self.assertEqual(12345, after["daily_rate_cents"])

        # Wildcard incoming key conflicts with any changed field.
        wildcard = self.push(
            token,
            [
                make_op(
                    "op-f",
                    "employee",
                    "emp-1",
                    "upsert",
                    r0,
                    ["*"],
                    {"person_name": "X"},
                )
            ],
        )[0]
        self.assertEqual("conflict", wildcard["status"])
        self.assertEqual("overlap", wildcard["conflict"]["kind"])

    def test_absences_different_dates_auto_merge_and_rules(self):
        token, _ = self.initialize_server()
        date1 = "inst-1:2026-01-05"
        date2 = "inst-1:2026-01-06"
        op1 = make_op(
            "op-abs-1",
            "absence",
            date1,
            "upsert",
            0,
            ["absence_date"],
            make_absence_payload("inst-1", "2026-01-05"),
        )
        op2 = make_op(
            "op-abs-2",
            "absence",
            date2,
            "upsert",
            0,
            ["absence_date"],
            make_absence_payload("inst-1", "2026-01-06"),
        )
        results = self.push(token, [op1, op2])
        self.assertEqual(["accepted", "accepted"], [r["status"] for r in results], results)
        pulled = self.pull(token, 0)
        self.assertEqual({date1, date2}, {row["id"] for row in pulled["absences"]})

        # Adding the same absence again with a new op is a duplicate conflict.
        dup = self.push(
            token,
            [
                make_op(
                    "op-abs-dup",
                    "absence",
                    date1,
                    "upsert",
                    0,
                    ["absence_date"],
                    make_absence_payload("inst-1", "2026-01-05"),
                )
            ],
        )[0]
        self.assertEqual("conflict", dup["status"])
        self.assertEqual("duplicate", dup["conflict"]["kind"])

        # Outside period and invalid date.
        outside = self.push(
            token,
            [
                make_op(
                    "op-abs-out",
                    "absence",
                    "inst-1:2026-01-20",
                    "upsert",
                    0,
                    ["absence_date"],
                    make_absence_payload("inst-1", "2026-01-20"),
                )
            ],
        )[0]
        self.assertEqual("conflict", outside["status"])
        self.assertEqual("rule", outside["conflict"]["kind"])
        invalid_date = self.push(
            token,
            [
                make_op(
                    "op-abs-bad-date",
                    "absence",
                    "inst-1:not-a-date",
                    "upsert",
                    0,
                    ["absence_date"],
                    make_absence_payload("inst-1", "not-a-date"),
                )
            ],
        )[0]
        self.assertEqual("rejected", invalid_date["status"])
        bad_id = self.push(
            token,
            [
                make_op(
                    "op-abs-bad-id",
                    "absence",
                    "no-separator",
                    "upsert",
                    0,
                    ["absence_date"],
                    make_absence_payload("inst-1", "2026-01-05"),
                )
            ],
        )[0]
        self.assertEqual("rejected", bad_id["status"])
        mismatch = self.push(
            token,
            [
                make_op(
                    "op-abs-mismatch",
                    "absence",
                    "inst-1:2026-01-07",
                    "upsert",
                    0,
                    ["absence_date"],
                    make_absence_payload("inst-1", "2026-01-08"),
                )
            ],
        )[0]
        self.assertEqual("rejected", mismatch["status"])

        # Missing parent installment is a rule conflict.
        orphan = self.push(
            token,
            [
                make_op(
                    "op-abs-orphan",
                    "absence",
                    "inst-missing:2026-01-05",
                    "upsert",
                    0,
                    ["absence_date"],
                    make_absence_payload("inst-missing", "2026-01-05"),
                )
            ],
        )[0]
        self.assertEqual("conflict", orphan["status"])
        self.assertEqual("rule", orphan["conflict"]["kind"])

        # Absences on received installment cannot be added or removed.
        inst = self.find_row(pulled, "installments", "inst-1")
        received = self.push(
            token,
            [
                make_op(
                    "op-inst-received",
                    "installment",
                    "inst-1",
                    "upsert",
                    inst["revision"],
                    ["status", "actual_cents", "received_date"],
                    {
                        "status": "RECEIVED",
                        "actual_cents": 500000,
                        "received_date": "2026-01-15",
                    },
                )
            ],
        )[0]
        self.assertEqual("accepted", received["status"], received)

        add_after = self.push(
            token,
            [
                make_op(
                    "op-abs-after",
                    "absence",
                    "inst-1:2026-01-07",
                    "upsert",
                    0,
                    ["absence_date"],
                    make_absence_payload("inst-1", "2026-01-07"),
                )
            ],
        )[0]
        self.assertEqual("conflict", add_after["status"])
        self.assertEqual("rule", add_after["conflict"]["kind"])
        existing_absence = self.find_row(self.pull(token, 0), "absences", date1)
        delete_after = self.push(
            token,
            [
                make_op(
                    "op-abs-del-after",
                    "absence",
                    date1,
                    "delete",
                    existing_absence["revision"],
                    ["*"],
                )
            ],
        )[0]
        self.assertEqual("conflict", delete_after["status"])
        self.assertEqual("rule", delete_after["conflict"]["kind"])
        self.assertIsNotNone(self.find_row(self.pull(token, 0), "absences", date1))

    # -- tombstones ------------------------------------------------------
    def test_tombstones_delete_idempotency_and_no_resurrection(self):
        token, _ = self.initialize_server()
        initial = self.pull(token, 0)
        reminder = self.find_row(initial, "reminders", "rem-1")
        rev = reminder["revision"]
        latest_before = initial["latestRevision"]

        delete_op = make_op("op-del-rem", "reminder", "rem-1", "delete", rev, ["*"])
        result = self.push(token, [delete_op])[0]
        self.assertEqual("accepted", result["status"], result)
        tomb_rev = result["revision"]
        self.assertGreater(tomb_rev, latest_before)
        self.assertEqual(tomb_rev, self.service.latest_revision)

        pulled = self.pull(token, 0)
        self.assertEqual([], pulled["reminders"])
        self.assertEqual(
            [
                {
                    "entity_type": "reminder",
                    "entity_id": "rem-1",
                    "revision": tomb_rev,
                }
            ],
            pulled["tombstones"],
        )
        incremental = self.pull(token, latest_before)
        self.assertEqual(
            [{"entity_type": "reminder", "entity_id": "rem-1", "revision": tomb_rev}],
            incremental["tombstones"],
        )

        # Idempotent delete (new op_id) on already tombstoned entity returns
        # the existing tombstone revision without allocating a new one.
        idempotent = self.push(
            token,
            [make_op("op-del-rem-again", "reminder", "rem-1", "delete", tomb_rev, ["*"])],
        )[0]
        self.assertEqual("accepted", idempotent["status"])
        self.assertEqual(tomb_rev, idempotent["revision"])
        self.assertEqual(tomb_rev, self.service.latest_revision)

        # Stale upsert cannot resurrect the deleted row.
        resurrect = self.push(
            token,
            [
                make_op(
                    "op-resurrect",
                    "reminder",
                    "rem-1",
                    "upsert",
                    rev,
                    ["trigger_at"],
                    {"trigger_at": "2026-02-01T12:00:00Z"},
                )
            ],
        )[0]
        self.assertEqual("conflict", resurrect["status"])
        conflict = resurrect["conflict"]
        self.assertEqual("missing", conflict["kind"])
        self.assertTrue(conflict["server_deleted"])
        self.assertEqual(tomb_rev, conflict["server_revision"])
        self.assertIsNone(conflict["server_row"])
        self.assertEqual([], self.pull(token, 0)["reminders"])
        self.assertEqual(2, len(self.pull(token, 0)["employees"]))

        # base_revision=0 create on a tombstoned entity also cannot resurrect.
        resurrect_zero = self.push(
            token,
            [
                make_op(
                    "op-resurrect-zero",
                    "reminder",
                    "rem-1",
                    "upsert",
                    0,
                    ["*"],
                    make_reminder("rem-1", "inst-1"),
                )
            ],
        )[0]
        self.assertEqual("conflict", resurrect_zero["status"])
        self.assertTrue(resurrect_zero["conflict"]["server_deleted"])

        # Upsert requiring a missing row returns missing conflict.
        missing = self.push(
            token,
            [
                make_op(
                    "op-missing-row",
                    "reminder",
                    "rem-never",
                    "upsert",
                    5,
                    ["*"],
                    make_reminder("rem-never", "inst-1"),
                )
            ],
        )[0]
        self.assertEqual("conflict", missing["status"])
        self.assertEqual("missing", missing["conflict"]["kind"])
        self.assertFalse(missing["conflict"]["server_deleted"])
        self.assertEqual(0, missing["conflict"]["server_revision"])

        # Deleting a never-existing entity is a missing conflict.
        delete_missing = self.push(
            token,
            [make_op("op-del-missing", "reminder", "rem-never", "delete", 0, ["*"])],
        )[0]
        self.assertEqual("conflict", delete_missing["status"])
        self.assertEqual("missing", delete_missing["conflict"]["kind"])

    # -- entity rules ----------------------------------------------------
    def test_employee_delete_rules(self):
        snapshot = {
            "employees": [
                make_employee("emp-1", "Ana"),
                make_employee("emp-2", "Bruno"),
                make_employee("emp-3", "Carla"),
            ],
            "installments": [make_installment("inst-3", "emp-3")],
            "absences": [],
            "dailyWorkDays": [],
            "dailyPayments": [],
            "receipts": [],
            "reminders": [],
        }
        token, _ = self.initialize_server(snapshot)
        pulled = self.pull(token, 0)
        revs = {row["id"]: row["revision"] for row in pulled["employees"]}

        # Delete an employee with no dependencies while 3 are live -> accepted.
        deleted = self.push(
            token, [make_op("op-del-emp-1", "employee", "emp-1", "delete", revs["emp-1"], ["*"])]
        )[0]
        self.assertEqual("accepted", deleted["status"], deleted)
        pulled = self.pull(token, 0)
        self.assertIsNone(self.find_row(pulled, "employees", "emp-1"))
        tomb = [t for t in pulled["tombstones"] if t["entity_id"] == "emp-1"]
        self.assertEqual(1, len(tomb))
        self.assertEqual(deleted["revision"], tomb[0]["revision"])

        # Employee with references cannot be deleted while 2+ live.
        refs_conflict = self.push(
            token,
            [make_op("op-del-emp-3-refs", "employee", "emp-3", "delete", revs["emp-3"], ["*"])],
        )[0]
        self.assertEqual("conflict", refs_conflict["status"])
        self.assertEqual("rule", refs_conflict["conflict"]["kind"])
        self.assertIsNotNone(self.find_row(self.pull(token, 0), "employees", "emp-3"))

        # Deleting down to one live employee works; deleting the last fails.
        second_delete = self.push(
            token, [make_op("op-del-emp-2", "employee", "emp-2", "delete", revs["emp-2"], ["*"])]
        )[0]
        self.assertEqual("accepted", second_delete["status"], second_delete)
        last_delete = self.push(
            token,
            [make_op("op-del-emp-3-last", "employee", "emp-3", "delete", revs["emp-3"], ["*"])],
        )[0]
        self.assertEqual("conflict", last_delete["status"])
        self.assertEqual("rule", last_delete["conflict"]["kind"])
        self.assertIsNotNone(self.find_row(self.pull(token, 0), "employees", "emp-3"))

        # Prevent resurrection of deleted employee.
        resurrect = self.push(
            token,
            [
                make_op(
                    "op-res-emp-1",
                    "employee",
                    "emp-1",
                    "upsert",
                    revs["emp-1"],
                    ["*"],
                    make_employee("emp-1", "Ana"),
                )
            ],
        )[0]
        self.assertEqual("conflict", resurrect["status"])
        self.assertEqual("missing", resurrect["conflict"]["kind"])
        self.assertTrue(resurrect["conflict"]["server_deleted"])

    def test_installment_received_plan_conflict_and_payment_reopen(self):
        snapshot = {
            "employees": [make_employee("emp-1")],
            "installments": [
                make_installment(
                    "inst-1",
                    "emp-1",
                    status="RECEIVED",
                    actual_cents=500000,
                    received_date="2026-01-10",
                )
            ],
            "absences": [],
            "dailyWorkDays": [],
            "dailyPayments": [],
            "receipts": [],
            "reminders": [],
        }
        token, _ = self.initialize_server(snapshot)
        inst = self.find_row(self.pull(token, 0), "installments", "inst-1")
        r0 = inst["revision"]

        plan_conflict = self.push(
            token,
            [
                make_op(
                    "op-inst-plan",
                    "installment",
                    "inst-1",
                    "upsert",
                    r0,
                    ["expected_cents"],
                    {"expected_cents": 999999},
                )
            ],
        )[0]
        self.assertEqual("conflict", plan_conflict["status"])
        self.assertEqual("rule", plan_conflict["conflict"]["kind"])
        self.assertIn("received", plan_conflict["conflict"]["message"].lower())
        self.assertEqual(500000, plan_conflict["conflict"]["server_row"]["expected_cents"])
        # Wildcard field key touches plan fields too.
        wildcard_plan = self.push(
            token,
            [
                make_op(
                    "op-inst-wild",
                    "installment",
                    "inst-1",
                    "upsert",
                    r0,
                    ["*"],
                    {"expected_cents": 999999},
                )
            ],
        )[0]
        self.assertEqual("conflict", wildcard_plan["status"])
        self.assertEqual("rule", wildcard_plan["conflict"]["kind"])

        # Payment fields can update/reopen a received installment.
        reopen = self.push(
            token,
            [
                make_op(
                    "op-inst-reopen",
                    "installment",
                    "inst-1",
                    "upsert",
                    r0,
                    ["status", "actual_cents", "received_date"],
                    {"status": "UNPAID", "actual_cents": None, "received_date": None},
                )
            ],
        )[0]
        self.assertEqual("accepted", reopen["status"], reopen)
        reopened = self.find_row(self.pull(token, 0), "installments", "inst-1")
        self.assertEqual("UNPAID", reopened["status"])
        self.assertIsNone(reopened["actual_cents"])

        # Plan can now change.
        plan_ok = self.push(
            token,
            [
                make_op(
                    "op-inst-plan-ok",
                    "installment",
                    "inst-1",
                    "upsert",
                    reopen["revision"],
                    ["expected_cents"],
                    {"expected_cents": 999999},
                )
            ],
        )[0]
        self.assertEqual("accepted", plan_ok["status"], plan_ok)
        self.assertEqual(
            999999, self.find_row(self.pull(token, 0), "installments", "inst-1")["expected_cents"]
        )

        # Unique constraint and employee FK + invalid status validation.
        duplicate = self.push(
            token,
            [
                make_op(
                    "op-inst-dup",
                    "installment",
                    "inst-2",
                    "upsert",
                    0,
                    ["*"],
                    make_installment("inst-2", "emp-1"),
                )
            ],
        )[0]
        self.assertEqual("conflict", duplicate["status"])
        self.assertEqual("rule", duplicate["conflict"]["kind"])
        missing_emp = self.push(
            token,
            [
                make_op(
                    "op-inst-noemp",
                    "installment",
                    "inst-3",
                    "upsert",
                    0,
                    ["*"],
                    make_installment("inst-3", "emp-none"),
                )
            ],
        )[0]
        self.assertEqual("conflict", missing_emp["status"])
        self.assertEqual("rule", missing_emp["conflict"]["kind"])
        bad_status = self.push(
            token,
            [
                make_op(
                    "op-inst-badstatus",
                    "installment",
                    "inst-4",
                    "upsert",
                    0,
                    ["*"],
                    make_installment("inst-4", "emp-1", status="PARTIAL"),
                )
            ],
        )[0]
        self.assertEqual("rejected", bad_status["status"])

    def test_daily_payment_double_pay_and_delete_behavior(self):
        snapshot = {
            "employees": [make_employee("emp-1"), make_employee("emp-2", "Bruno")],
            "installments": [],
            "absences": [],
            "dailyWorkDays": [
                make_work_day("day-1", "emp-1", "2026-01-05", "WORKED"),
                make_work_day("day-2", "emp-1", "2026-01-06", "WORKED"),
                make_work_day("day-3", "emp-2", "2026-01-05", "WORKED"),
                make_work_day("day-4", "emp-1", "2026-01-07", "PLANNED"),
                make_work_day("day-5", "emp-1", "2026-01-08", "CANCELLED"),
            ],
            "dailyPayments": [],
            "receipts": [],
            "reminders": [],
        }
        token, _ = self.initialize_server(snapshot)

        def pay_op(
            op_id,
            payment_id,
            employee_id,
            day_ids,
            base=0,
            payload_overrides=None,
        ):
            payload = {
                "employee_id": employee_id,
                "actual_cents": 15000,
                "received_date": "2026-01-20",
                "day_ids": day_ids,
            }
            if payload_overrides:
                payload.update(payload_overrides)
            return make_op(
                op_id,
                "daily_payment",
                payment_id,
                "upsert",
                base,
                ["employee_id", "actual_cents", "received_date", "day_ids"],
                payload,
            )

        first = self.push(token, [pay_op("op-p1", "pay-1", "emp-1", ["day-1"])])[0]
        self.assertEqual("accepted", first["status"], first)

        doubled = self.push(
            token, [pay_op("op-p2", "pay-2", "emp-1", ["day-1", "day-2"])]
        )[0]
        self.assertEqual("conflict", doubled["status"])
        self.assertEqual("rule", doubled["conflict"]["kind"])
        self.assertEqual("day already paid", doubled["conflict"]["message"])
        pulled = self.pull(token, 0)
        self.assertEqual(["pay-1"], [p["id"] for p in pulled["dailyPayments"]])

        other_emp = self.push(
            token, [pay_op("op-p3", "pay-3", "emp-1", ["day-3"])]
        )[0]
        self.assertEqual("conflict", other_emp["status"])
        self.assertEqual("rule", other_emp["conflict"]["kind"])
        planned = self.push(
            token, [pay_op("op-p4", "pay-4", "emp-1", ["day-4"])]
        )[0]
        self.assertEqual("conflict", planned["status"])
        self.assertEqual("rule", planned["conflict"]["kind"])
        empty_days = self.push(
            token, [pay_op("op-p5", "pay-5", "emp-1", [])]
        )[0]
        self.assertEqual("rejected", empty_days["status"])
        duplicate_days = self.push(
            token, [pay_op("op-p6", "pay-6", "emp-1", ["day-2", "day-2"])]
        )[0]
        self.assertEqual("rejected", duplicate_days["status"])
        missing_day = self.push(
            token, [pay_op("op-p7", "pay-7", "emp-1", ["day-missing"])]
        )[0]
        self.assertEqual("conflict", missing_day["status"])
        self.assertEqual("rule", missing_day["conflict"]["kind"])
        missing_emp = self.push(
            token, [pay_op("op-p8", "pay-8", "emp-none", ["day-2"])]
        )[0]
        self.assertEqual("conflict", missing_emp["status"])
        self.assertEqual("rule", missing_emp["conflict"]["kind"])

        second = self.push(token, [pay_op("op-p9", "pay-9", "emp-1", ["day-2"])])[0]
        self.assertEqual("accepted", second["status"], second)

        # Updating one payment to take another payment's day is rejected.
        pay1 = self.find_row(self.pull(token, 0), "dailyPayments", "pay-1")
        steal = self.push(
            token,
            [
                make_op(
                    "op-p1-steal",
                    "daily_payment",
                    "pay-1",
                    "upsert",
                    pay1["revision"],
                    ["day_ids"],
                    {"day_ids": ["day-2"]},
                )
            ],
        )[0]
        self.assertEqual("conflict", steal["status"])
        self.assertEqual("rule", steal["conflict"]["kind"])

        # Partial update of payment amount keeps its day links.
        amount_update = self.push(
            token,
            [
                make_op(
                    "op-p1-amount",
                    "daily_payment",
                    "pay-1",
                    "upsert",
                    pay1["revision"],
                    ["actual_cents"],
                    {"actual_cents": 16000},
                )
            ],
        )[0]
        self.assertEqual("accepted", amount_update["status"], amount_update)
        pay1_after = self.find_row(self.pull(token, 0), "dailyPayments", "pay-1")
        self.assertEqual(16000, pay1_after["actual_cents"])
        self.assertEqual(["day-1"], pay1_after["day_ids"])

        # Deleting a payment removes day links and tombstones it.
        pay9 = self.find_row(self.pull(token, 0), "dailyPayments", "pay-9")
        deleted = self.push(
            token,
            [make_op("op-del-p9", "daily_payment", "pay-9", "delete", pay9["revision"], ["*"])],
        )[0]
        self.assertEqual("accepted", deleted["status"], deleted)
        pulled = self.pull(token, 0)
        self.assertIsNone(self.find_row(pulled, "dailyPayments", "pay-9"))
        self.assertIsNotNone(
            [t for t in pulled["tombstones"] if t["entity_id"] == "pay-9"]
        )
        # Day-2 is free again after deleting its payment.
        repaid = self.push(token, [pay_op("op-p10", "pay-10", "emp-1", ["day-2"])])[0]
        self.assertEqual("accepted", repaid["status"], repaid)

    def test_daily_work_day_rules_transitions_and_delete(self):
        snapshot = {
            "employees": [make_employee("emp-1"), make_employee("emp-2", "Bruno")],
            "installments": [],
            "absences": [],
            "dailyWorkDays": [
                make_work_day("day-1", "emp-1", "2026-01-05", "WORKED"),
                make_work_day("day-2", "emp-1", "2026-01-06", "PLANNED"),
                make_work_day("day-3", "emp-1", "2026-01-07", "CANCELLED"),
                make_work_day("day-4", "emp-1", "2026-01-08", "WORKED"),
            ],
            "dailyPayments": [make_payment("pay-1", "emp-1", ["day-4"])],
            "receipts": [],
            "reminders": [],
        }
        token, _ = self.initialize_server(snapshot)
        pulled = self.pull(token, 0)
        days = {row["id"]: row for row in pulled["dailyWorkDays"]}

        # Duplicate employee/date is a rule conflict.
        duplicate = self.push(
            token,
            [
                make_op(
                    "op-day-dup",
                    "daily_work_day",
                    "day-dup",
                    "upsert",
                    0,
                    ["*"],
                    make_work_day("day-dup", "emp-1", "2026-01-06", "PLANNED"),
                )
            ],
        )[0]
        self.assertEqual("conflict", duplicate["status"])
        self.assertEqual("rule", duplicate["conflict"]["kind"])
        # Missing employee / bad status / bad amount.
        missing_emp = self.push(
            token,
            [
                make_op(
                    "op-day-noemp",
                    "daily_work_day",
                    "day-x",
                    "upsert",
                    0,
                    ["*"],
                    make_work_day("day-x", "emp-none", "2026-01-09", "PLANNED"),
                )
            ],
        )[0]
        self.assertEqual("conflict", missing_emp["status"])
        self.assertEqual("rule", missing_emp["conflict"]["kind"])
        bad_status = self.push(
            token,
            [
                make_op(
                    "op-day-badstatus",
                    "daily_work_day",
                    "day-y",
                    "upsert",
                    0,
                    ["*"],
                    make_work_day("day-y", "emp-1", "2026-01-09", "BOGUS"),
                )
            ],
        )[0]
        self.assertEqual("rejected", bad_status["status"])
        bad_amount = self.push(
            token,
            [
                make_op(
                    "op-day-badamount",
                    "daily_work_day",
                    "day-z",
                    "upsert",
                    0,
                    ["*"],
                    make_work_day("day-z", "emp-1", "2026-01-09", "PLANNED", daily_rate_cents=-1),
                )
            ],
        )[0]
        self.assertEqual("rejected", bad_amount["status"])

        # PLANNED -> WORKED allowed; then date/status changes are blocked.
        planned = days["day-2"]
        to_worked = self.push(
            token,
            [
                make_op(
                    "op-day-2-work",
                    "daily_work_day",
                    "day-2",
                    "upsert",
                    planned["revision"],
                    ["status"],
                    {"status": "WORKED"},
                )
            ],
        )[0]
        self.assertEqual("accepted", to_worked["status"], to_worked)
        change_date = self.push(
            token,
            [
                make_op(
                    "op-day-2-date",
                    "daily_work_day",
                    "day-2",
                    "upsert",
                    to_worked["revision"],
                    ["work_date"],
                    {"work_date": "2026-01-09"},
                )
            ],
        )[0]
        self.assertEqual("conflict", change_date["status"])
        self.assertEqual("rule", change_date["conflict"]["kind"])
        reopen_status = self.push(
            token,
            [
                make_op(
                    "op-day-2-cancel",
                    "daily_work_day",
                    "day-2",
                    "upsert",
                    to_worked["revision"],
                    ["status"],
                    {"status": "CANCELLED"},
                )
            ],
        )[0]
        self.assertEqual("conflict", reopen_status["status"])
        self.assertEqual("rule", reopen_status["conflict"]["kind"])

        # CANCELLED cannot go directly to WORKED; must go through PLANNED.
        cancelled = days["day-3"]
        direct = self.push(
            token,
            [
                make_op(
                    "op-day-3-direct",
                    "daily_work_day",
                    "day-3",
                    "upsert",
                    cancelled["revision"],
                    ["status"],
                    {"status": "WORKED"},
                )
            ],
        )[0]
        self.assertEqual("conflict", direct["status"])
        self.assertEqual("rule", direct["conflict"]["kind"])
        reschedule = self.push(
            token,
            [
                make_op(
                    "op-day-3-plan",
                    "daily_work_day",
                    "day-3",
                    "upsert",
                    cancelled["revision"],
                    ["status"],
                    {"status": "PLANNED"},
                )
            ],
        )[0]
        self.assertEqual("accepted", reschedule["status"], reschedule)
        worked = self.push(
            token,
            [
                make_op(
                    "op-day-3-work",
                    "daily_work_day",
                    "day-3",
                    "upsert",
                    reschedule["revision"],
                    ["status"],
                    {"status": "WORKED"},
                )
            ],
        )[0]
        self.assertEqual("accepted", worked["status"], worked)

        # New workday may be created directly as WORKED.
        new_worked = self.push(
            token,
            [
                make_op(
                    "op-day-new",
                    "daily_work_day",
                    "day-5",
                    "upsert",
                    0,
                    ["*"],
                    make_work_day("day-5", "emp-1", "2026-01-10", "WORKED"),
                )
            ],
        )[0]
        self.assertEqual("accepted", new_worked["status"], new_worked)

        # Linked workday rate changes and deletes are blocked.
        linked = days["day-4"]
        rate_change = self.push(
            token,
            [
                make_op(
                    "op-day-4-rate",
                    "daily_work_day",
                    "day-4",
                    "upsert",
                    linked["revision"],
                    ["daily_rate_cents"],
                    {"daily_rate_cents": 1},
                )
            ],
        )[0]
        self.assertEqual("conflict", rate_change["status"])
        self.assertEqual("rule", rate_change["conflict"]["kind"])
        delete_linked = self.push(
            token,
            [make_op("op-day-4-del", "daily_work_day", "day-4", "delete", linked["revision"], ["*"])],
        )[0]
        self.assertEqual("conflict", delete_linked["status"])
        self.assertEqual("rule", delete_linked["conflict"]["kind"])

        # Unlinked workday can be deleted.
        unlinked = days["day-1"]
        delete_ok = self.push(
            token,
            [make_op("op-day-1-del", "daily_work_day", "day-1", "delete", unlinked["revision"], ["*"])],
        )[0]
        self.assertEqual("accepted", delete_ok["status"], delete_ok)
        self.assertIsNone(
            self.find_row(self.pull(token, 0), "dailyWorkDays", "day-1")
        )

    # -- receipts --------------------------------------------------------
    def test_receipt_rules_cascade_delete_and_cleanup(self):
        snapshot = {
            "employees": [make_employee("emp-1")],
            "installments": [make_installment("inst-1", "emp-1")],
            "absences": [],
            "dailyWorkDays": [
                make_work_day("day-1", "emp-1", "2026-01-05", "WORKED"),
                make_work_day("day-2", "emp-1", "2026-01-06", "WORKED"),
            ],
            "dailyPayments": [make_payment("pay-1", "emp-1", ["day-1"])],
            "receipts": [],
            "reminders": [],
        }
        token, _ = self.initialize_server(snapshot)
        pdf1_sha = self.upload_receipt(token, SAMPLE_PDF, "application/pdf")
        pdf2_sha = self.upload_receipt(token, SAMPLE_PDF_2, "application/pdf")
        png_sha = self.upload_receipt(token, SAMPLE_PNG, "image/png")
        unref_sha = hashlib.sha256(SAMPLE_PDF + b"unref").hexdigest()
        self.upload_receipt(token, SAMPLE_PDF + b"unref", "application/pdf")

        # Distinct receipts attached to the same payment auto-merge.
        r1 = make_receipt_metadata(
            "rcpt-1", SAMPLE_PDF, "application/pdf", daily_payment_id="pay-1"
        )
        r2 = make_receipt_metadata(
            "rcpt-2", SAMPLE_PDF_2, "application/pdf", daily_payment_id="pay-1"
        )
        r3 = make_receipt_metadata(
            "rcpt-3", SAMPLE_PNG, "image/png", installment_id="inst-1"
        )
        results = self.push(
            token,
            [
                make_op("op-r1", "receipt", "rcpt-1", "upsert", 0, ["*"], r1),
                make_op("op-r2", "receipt", "rcpt-2", "upsert", 0, ["*"], r2),
                make_op("op-r3", "receipt", "rcpt-3", "upsert", 0, ["*"], r3),
            ],
        )
        self.assertEqual(["accepted", "accepted", "accepted"], [r["status"] for r in results], results)
        pulled = self.pull(token, 0)
        self.assertEqual({"rcpt-1", "rcpt-2", "rcpt-3"}, {r["id"] for r in pulled["receipts"]})

        # Re-creating an existing receipt id is a duplicate conflict.
        dup = self.push(
            token,
            [make_op("op-r1-dup", "receipt", "rcpt-1", "upsert", 0, ["*"], r1)],
        )[0]
        self.assertEqual("conflict", dup["status"])
        self.assertEqual("duplicate", dup["conflict"]["kind"])

        # Missing blob blocks metadata creation.
        missing_blob = make_receipt_metadata(
            "rcpt-missing",
            SAMPLE_PDF,
            "application/pdf",
            installment_id="inst-1",
            content_sha256="a" * 64,
            relative_path="receipts/" + "a" * 64,
        )
        missing = self.push(
            token,
            [make_op("op-rmiss", "receipt", "rcpt-missing", "upsert", 0, ["*"], missing_blob)],
        )[0]
        self.assertEqual("conflict", missing["status"])
        self.assertEqual("missing", missing["conflict"]["kind"])
        self.assertIsNone(self.find_row(self.pull(token, 0), "receipts", "rcpt-missing"))

        # Wrong size, wrong signature/MIME, invalid hash, bad parents.
        wrong_size = dict(r3)
        wrong_size["id"] = "rcpt-size"
        wrong_size["size_bytes"] = len(SAMPLE_PNG) + 1
        ws = self.push(
            token,
            [make_op("op-rsize", "receipt", "rcpt-size", "upsert", 0, ["*"], wrong_size)],
        )[0]
        self.assertEqual("conflict", ws["status"])
        self.assertEqual("rule", ws["conflict"]["kind"])

        wrong_mime = dict(
            make_receipt_metadata(
                "rcpt-mime",
                SAMPLE_PNG,
                "application/pdf",
                installment_id="inst-1",
            )
        )
        wm = self.push(
            token,
            [make_op("op-rmime", "receipt", "rcpt-mime", "upsert", 0, ["*"], wrong_mime)],
        )[0]
        self.assertEqual("conflict", wm["status"])
        self.assertEqual("rule", wm["conflict"]["kind"])

        bad_hash = make_receipt_metadata(
            "rcpt-hash", SAMPLE_PDF, "application/pdf", installment_id="inst-1"
        )
        bad_hash["content_sha256"] = pdf1_sha.upper()
        bh = self.push(
            token,
            [make_op("op-rhash", "receipt", "rcpt-hash", "upsert", 0, ["*"], bad_hash)],
        )[0]
        self.assertEqual("conflict", bh["status"])
        self.assertEqual("rule", bh["conflict"]["kind"])

        both_parents = dict(r3)
        both_parents["id"] = "rcpt-both"
        both_parents["daily_payment_id"] = "pay-1"
        bp = self.push(
            token,
            [make_op("op-rboth", "receipt", "rcpt-both", "upsert", 0, ["*"], both_parents)],
        )[0]
        self.assertEqual("conflict", bp["status"])
        self.assertEqual("rule", bp["conflict"]["kind"])
        no_parent = dict(r3)
        no_parent["id"] = "rcpt-none"
        no_parent["installment_id"] = None
        np = self.push(
            token,
            [make_op("op-rnone", "receipt", "rcpt-none", "upsert", 0, ["*"], no_parent)],
        )[0]
        self.assertEqual("conflict", np["status"])
        self.assertEqual("rule", np["conflict"]["kind"])
        bad_parent = dict(r3)
        bad_parent["id"] = "rcpt-badparent"
        bad_parent["installment_id"] = "inst-none"
        badp = self.push(
            token,
            [make_op("op-rbadparent", "receipt", "rcpt-badparent", "upsert", 0, ["*"], bad_parent)],
        )[0]
        self.assertEqual("conflict", badp["status"])
        self.assertEqual("rule", badp["conflict"]["kind"])

        # Deleting the daily payment cascades tombstones to its receipts.
        pay = self.find_row(self.pull(token, 0), "dailyPayments", "pay-1")
        before_delete = self.service.latest_revision
        deleted = self.push(
            token,
            [make_op("op-del-pay", "daily_payment", "pay-1", "delete", pay["revision"], ["*"])],
        )[0]
        self.assertEqual("accepted", deleted["status"], deleted)
        pay_tomb_rev = deleted["revision"]
        self.assertEqual(before_delete + 3, self.service.latest_revision)

        pulled = self.pull(token, 0)
        self.assertIsNone(self.find_row(pulled, "dailyPayments", "pay-1"))
        self.assertEqual({"rcpt-3"}, {r["id"] for r in pulled["receipts"]})
        tombstones = {(t["entity_type"], t["entity_id"]): t["revision"] for t in pulled["tombstones"]}
        self.assertEqual(pay_tomb_rev, tombstones[("daily_payment", "pay-1")])
        self.assertIn(("receipt", "rcpt-1"), tombstones)
        self.assertIn(("receipt", "rcpt-2"), tombstones)
        cascade_revs = {tombstones[("receipt", "rcpt-1")], tombstones[("receipt", "rcpt-2")]}
        self.assertEqual(2, len(cascade_revs))
        self.assertNotIn(pay_tomb_rev, cascade_revs)
        self.assertTrue(all(rev > pay_tomb_rev for rev in cascade_revs))

        conn = sqlite3.connect(str(self.data_dir / "sync.sqlite3"))
        try:
            cascade_changes = conn.execute(
                "SELECT revision, entity_type, entity_id, field_keys, op_id "
                "FROM sync_change WHERE entity_type='receipt' AND op_id='op-del-pay' "
                "ORDER BY revision"
            ).fetchall()
        finally:
            conn.close()
        self.assertEqual(2, len(cascade_changes))
        self.assertEqual({"rcpt-1", "rcpt-2"}, {row[2] for row in cascade_changes})
        for row in cascade_changes:
            self.assertEqual('["*"]', row[3])

        # Attaching a receipt to the deleted payment is rejected.
        r4 = make_receipt_metadata(
            "rcpt-4", SAMPLE_PDF, "application/pdf", daily_payment_id="pay-1"
        )
        attach_deleted = self.push(
            token,
            [make_op("op-r4", "receipt", "rcpt-4", "upsert", 0, ["*"], r4)],
        )[0]
        self.assertEqual("conflict", attach_deleted["status"])
        self.assertEqual("rule", attach_deleted["conflict"]["kind"])
        self.assertIsNone(self.find_row(self.pull(token, 0), "receipts", "rcpt-4"))
        self.assertNotIn(
            ("receipt", "rcpt-4"),
            {(t["entity_type"], t["entity_id"]) for t in self.pull(token, 0)["tombstones"]},
        )

        # Idempotent re-delete of payment returns existing tombstone revision.
        again = self.push(
            token,
            [make_op("op-del-pay-2", "daily_payment", "pay-1", "delete", pay["revision"], ["*"])],
        )[0]
        self.assertEqual("accepted", again["status"])
        self.assertEqual(pay_tomb_rev, again["revision"])

        # Cleanup removes only unreferenced blobs (rcpt-3's PNG stays).
        removed = self.service.cleanup_unreferenced_receipts()
        self.assertEqual(
            {pdf1_sha, pdf2_sha, unref_sha}, set(removed)
        )
        self.assertNotIn(png_sha, removed)
        self.assertTrue((self.data_dir / "receipts" / png_sha).is_file())
        for sha in removed:
            self.assertFalse((self.data_dir / "receipts" / sha).is_file())
        self.assertEqual([], self.service.cleanup_unreferenced_receipts())

    def test_receipt_http_upload_download_errors_and_auth(self):
        token = self.pair_new("Phone")["token"]

        # Valid upload, idempotent retry, download.
        sha_pdf = hashlib.sha256(SAMPLE_PDF).hexdigest()
        status, body, _ = self.request(
            "PUT",
            f"/sync/receipts/{sha_pdf}",
            body=SAMPLE_PDF,
            token=token,
            headers={"X-Receipt-Mime": "application/pdf"},
        )
        self.assertEqual(200, status, body)
        self.assertEqual({"sha256": sha_pdf, "sizeBytes": len(SAMPLE_PDF)}, body)
        status, body, _ = self.request(
            "PUT",
            f"/sync/receipts/{sha_pdf}",
            body=SAMPLE_PDF,
            token=token,
            headers={"X-Receipt-Mime": "application/pdf"},
        )
        self.assertEqual(200, status, body)
        status, payload, headers = self.request(
            "GET", f"/sync/receipts/{sha_pdf}", token=token, raw=True
        )
        self.assertEqual(200, status)
        self.assertEqual(SAMPLE_PDF, payload)
        self.assertEqual("application/octet-stream", headers.get("Content-Type"))
        self.assertEqual(str(len(SAMPLE_PDF)), headers.get("Content-Length"))

        # Missing blob download -> 404.
        status, body, _ = self.request("GET", "/sync/receipts/" + "b" * 64, token=token)
        self.assertEqual(404, status)
        self.assertEqual("receipt_not_found", body["error"])

        # Hash mismatch, bad hash path, bad/missing MIME, bad signature.
        wrong_sha = hashlib.sha256(SAMPLE_PDF_2).hexdigest()
        status, body, _ = self.request(
            "PUT",
            f"/sync/receipts/{wrong_sha}",
            body=SAMPLE_PDF,
            token=token,
            headers={"X-Receipt-Mime": "application/pdf"},
        )
        self.assertEqual(400, status)
        self.assertEqual("hash_mismatch", body["error"])
        status, body, _ = self.request(
            "PUT",
            f"/sync/receipts/{sha_pdf.upper()}",
            body=SAMPLE_PDF,
            token=token,
            headers={"X-Receipt-Mime": "application/pdf"},
        )
        self.assertEqual(400, status)
        self.assertEqual("invalid_hash", body["error"])
        status, body, _ = self.request(
            "PUT",
            "/sync/receipts/not-a-hash",
            body=SAMPLE_PDF,
            token=token,
            headers={"X-Receipt-Mime": "application/pdf"},
        )
        self.assertEqual(400, status)
        self.assertEqual("invalid_hash", body["error"])
        status, body, _ = self.request(
            "PUT",
            f"/sync/receipts/{sha_pdf}",
            body=SAMPLE_PDF,
            token=token,
            headers={"X-Receipt-Mime": "text/plain"},
        )
        self.assertEqual(400, status)
        self.assertEqual("invalid_mime", body["error"])
        status, body, _ = self.request(
            "PUT",
            f"/sync/receipts/{sha_pdf}",
            body=SAMPLE_PDF,
            token=token,
        )
        self.assertEqual(400, status)
        self.assertEqual("invalid_mime", body["error"])
        bad_bytes = b"this is definitely not a pdf"
        bad_sha = hashlib.sha256(bad_bytes).hexdigest()
        status, body, _ = self.request(
            "PUT",
            f"/sync/receipts/{bad_sha}",
            body=bad_bytes,
            token=token,
            headers={"X-Receipt-Mime": "application/pdf"},
        )
        self.assertEqual(400, status)
        self.assertEqual("invalid_signature", body["error"])

        # Unauthenticated / bad-token upload/download -> 401.
        for headers in ({}, {"Authorization": "Bearer nope"}):
            status, body, _ = self.request(
                "PUT",
                f"/sync/receipts/{sha_pdf}",
                body=SAMPLE_PDF,
                headers={**headers, "X-Receipt-Mime": "application/pdf"},
            )
            self.assertEqual(401, status)
            self.assertEqual("unauthorized", body["error"])
            status, body, _ = self.request(
                "GET", f"/sync/receipts/{sha_pdf}", headers=headers
            )
            self.assertEqual(401, status)
            self.assertEqual("unauthorized", body["error"])

        # Too-large body is rejected with 413 based on Content-Length.
        oversized_body = b"%PDF-" + b"x" * (15 * 1024 * 1024)
        oversized_sha = hashlib.sha256(oversized_body).hexdigest()
        status, body, _ = self.request(
            "PUT",
            f"/sync/receipts/{oversized_sha}",
            body=oversized_body,
            token=token,
            headers={"X-Receipt-Mime": "application/pdf"},
        )
        self.assertEqual(413, status)
        self.assertEqual("too_large", body["error"])

        # A declared Content-Length over the limit is also rejected.
        raw_request = (
            f"PUT /sync/receipts/{'c' * 64} HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{self.port}\r\n"
            f"Authorization: Bearer {token}\r\n"
            "X-Receipt-Mime: application/pdf\r\n"
            f"Content-Length: {15 * 1024 * 1024 + 1}\r\n"
            "Connection: close\r\n"
            "\r\n"
        ).encode("ascii")
        with socket.create_connection(("127.0.0.1", self.port), timeout=5) as sock:
            sock.sendall(raw_request)
            sock.shutdown(socket.SHUT_WR)
            sock.settimeout(2)
            response = b""
            while True:
                try:
                    chunk = sock.recv(4096)
                except socket.timeout:
                    break
                if not chunk:
                    break
                response += chunk
        self.assertIn(b" 413 ", response)
        self.assertIn(b"too_large", response)

    # -- update endpoints / unknown routes -------------------------------
    def test_update_endpoints_still_work_and_unknown_sync_paths_404(self):
        with urllib.request.urlopen(self.base_url + "/latest.json") as response:
            self.assertEqual(200, response.status)
            manifest = json.loads(response.read().decode("utf-8"))
        self.assertEqual(5, manifest["versionCode"])
        self.assertEqual("1.4.0", manifest["versionName"])
        with urllib.request.urlopen(self.base_url + "/salary-controller.apk") as response:
            self.assertEqual(200, response.status)
            self.assertEqual(self.apk_bytes, response.read())

        for method, path in (
            ("GET", "/sync/unknown"),
            ("POST", "/sync/unknown"),
            ("PUT", "/sync/unknown"),
        ):
            with self.subTest(method=method, path=path):
                status, body, _ = self.request(
                    method, path, body=b"" if method != "GET" else None
                )
                self.assertEqual(404, status)
                self.assertEqual("not_found", body["error"])
        for method, path in (
            ("GET", "/sync"),
            ("GET", "/other"),
            ("POST", "/other"),
            ("PUT", "/other"),
        ):
            with self.subTest(method=method, path=path):
                status, body, _ = self.request(
                    method, path, body=b"" if method != "GET" else None
                )
                self.assertEqual(404, status)
                self.assertEqual(b"Not found\n", body)

        # Auth is still required for known endpoints.
        status, body, _ = self.request("GET", "/sync/pull?since=0")
        self.assertEqual(401, status)
        status, body, _ = self.request("POST", "/sync/push", body={"ops": []})
        self.assertEqual(401, status)
        status, body, _ = self.request("POST", "/sync/bootstrap", body={})
        self.assertEqual(401, status)

    def test_make_handler_without_sync_service_returns_404_for_sync_paths(self):
        apk_path = Path(self.temp_dir.name) / "salary-controller.apk"
        server = ThreadingHTTPServer(
            ("127.0.0.1", 0),
            update_server.make_handler(self.config),
        )
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            base = f"http://127.0.0.1:{server.server_address[1]}"
            for method, path, data in (
                ("GET", "/sync/pull?since=0", None),
                ("POST", "/sync/pair", b"{}"),
                ("PUT", "/sync/receipts/" + "0" * 64, b""),
            ):
                request = urllib.request.Request(
                    base + path, data=data, method=method
                )
                with self.assertRaises(urllib.error.HTTPError) as context:
                    urllib.request.urlopen(request, timeout=5)
                self.assertEqual(404, context.exception.code)
                context.exception.close()
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=2)


if __name__ == "__main__":
    unittest.main()
