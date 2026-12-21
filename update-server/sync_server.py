#!/usr/bin/env python3
"""LAN sync storage and service for Controle de salário.

This module intentionally uses only the Python standard library.  It owns the
canonical SQLite database, receipt blobs, device tokens, and the push/pull
protocol used by paired Android phones.
"""

from __future__ import annotations

import calendar
import datetime as dt
import hashlib
import hmac
import json
import os
import re
import secrets
import shutil
import sqlite3
import threading
import time
import uuid
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Callable, Iterable

SUPPORTED_MIME_TYPES = frozenset(
    {
        "application/pdf",
        "image/jpeg",
        "image/png",
        "image/gif",
        "image/webp",
    }
)

MAX_RECEIPT_BYTES = 15 * 1024 * 1024
HEX64_RE = re.compile(r"^[0-9a-f]{64}$")
ABSENCE_ID_SEPARATOR = ":"

ENTITY_TYPES = (
    "employee",
    "installment",
    "absence",
    "daily_work_day",
    "daily_payment",
    "receipt",
    "reminder",
)

TABLE_BY_ENTITY = {
    "employee": "employee",
    "installment": "installment",
    "absence": "installment_absence",
    "daily_work_day": "daily_work_day",
    "daily_payment": "daily_payment",
    "receipt": "receipt",
    "reminder": "reminder",
}

EMPLOYEE_FIELDS = [
    "person_name",
    "first_expected_cents",
    "second_expected_cents",
    "transport_daily_cents",
    "reminder_hour",
    "reminder_minute",
    "calendar_dataset_id",
    "calendar_version",
    "work_mode",
    "daily_rate_cents",
]
EMPLOYEE_REQUIRED = list(EMPLOYEE_FIELDS)
EMPLOYEE_FIELD_KEYS = EMPLOYEE_FIELDS + ["created_at", "updated_at"]

INSTALLMENT_FIELDS = [
    "employee_id",
    "year",
    "month",
    "sequence",
    "nominal_date",
    "due_date",
    "expected_cents",
    "status",
    "actual_cents",
    "received_date",
    "calendar_dataset_id",
    "calendar_version",
    "transport_week_start",
    "transport_week_business_days",
    "transport_daily_cents",
]
INSTALLMENT_REQUIRED = [
    "employee_id",
    "year",
    "month",
    "sequence",
    "nominal_date",
    "due_date",
    "expected_cents",
    "status",
    "calendar_dataset_id",
    "calendar_version",
    "transport_week_business_days",
    "transport_daily_cents",
]
INSTALLMENT_DEFAULTS = {
    "actual_cents": None,
    "received_date": None,
    "transport_week_start": None,
}
INSTALLMENT_FIELD_KEYS = INSTALLMENT_FIELDS + ["created_at", "updated_at"]
INSTALLMENT_PAYMENT_FIELDS = frozenset({"status", "actual_cents", "received_date"})

ABSENCE_FIELDS = ["installment_id", "absence_date", "created_at"]
ABSENCE_REQUIRED = ["installment_id", "absence_date"]
ABSENCE_FIELD_KEYS = ["installment_id", "absence_date", "created_at"]

WORK_DAY_FIELDS = [
    "employee_id",
    "work_date",
    "status",
    "daily_rate_cents",
    "transport_daily_cents",
]
WORK_DAY_REQUIRED = list(WORK_DAY_FIELDS)
WORK_DAY_FIELD_KEYS = WORK_DAY_FIELDS + ["created_at", "updated_at"]

DAILY_PAYMENT_FIELDS = [
    "employee_id",
    "actual_cents",
    "received_date",
    "day_ids",
]
DAILY_PAYMENT_REQUIRED = list(DAILY_PAYMENT_FIELDS)
DAILY_PAYMENT_FIELD_KEYS = DAILY_PAYMENT_FIELDS + ["created_at", "updated_at"]

RECEIPT_FIELDS = [
    "installment_id",
    "daily_payment_id",
    "display_name",
    "mime_type",
    "relative_path",
    "size_bytes",
    "content_sha256",
    "created_at",
]
RECEIPT_REQUIRED = [
    "display_name",
    "mime_type",
    "size_bytes",
    "content_sha256",
]
RECEIPT_DEFAULTS = {
    "installment_id": None,
    "daily_payment_id": None,
}
RECEIPT_FIELD_KEYS = [
    "installment_id",
    "daily_payment_id",
    "display_name",
    "mime_type",
    "relative_path",
    "size_bytes",
    "content_sha256",
    "created_at",
]

REMINDER_FIELDS = ["installment_id", "kind", "trigger_at", "enabled"]
REMINDER_REQUIRED = list(REMINDER_FIELDS)
REMINDER_FIELD_KEYS = list(REMINDER_FIELDS)

ENTITY_FIELD_KEYS = {
    "employee": EMPLOYEE_FIELD_KEYS,
    "installment": INSTALLMENT_FIELD_KEYS,
    "absence": ABSENCE_FIELD_KEYS,
    "daily_work_day": WORK_DAY_FIELD_KEYS,
    "daily_payment": DAILY_PAYMENT_FIELD_KEYS,
    "receipt": RECEIPT_FIELD_KEYS,
    "reminder": REMINDER_FIELD_KEYS,
}

SELECT_COLUMNS = {
    "employee": [
        "id",
        "person_name",
        "first_expected_cents",
        "second_expected_cents",
        "transport_daily_cents",
        "reminder_hour",
        "reminder_minute",
        "calendar_dataset_id",
        "calendar_version",
        "work_mode",
        "daily_rate_cents",
        "created_at",
        "updated_at",
        "revision",
    ],
    "installment": [
        "id",
        "employee_id",
        "year",
        "month",
        "sequence",
        "nominal_date",
        "due_date",
        "expected_cents",
        "status",
        "actual_cents",
        "received_date",
        "calendar_dataset_id",
        "calendar_version",
        "transport_week_start",
        "transport_week_business_days",
        "transport_daily_cents",
        "created_at",
        "updated_at",
        "revision",
    ],
    "daily_work_day": [
        "id",
        "employee_id",
        "work_date",
        "status",
        "daily_rate_cents",
        "transport_daily_cents",
        "created_at",
        "updated_at",
        "revision",
    ],
    "daily_payment": [
        "id",
        "employee_id",
        "actual_cents",
        "received_date",
        "created_at",
        "updated_at",
        "revision",
    ],
    "receipt": [
        "id",
        "installment_id",
        "daily_payment_id",
        "display_name",
        "mime_type",
        "relative_path",
        "size_bytes",
        "content_sha256",
        "created_at",
        "revision",
    ],
    "reminder": [
        "id",
        "installment_id",
        "kind",
        "trigger_at",
        "enabled",
        "revision",
    ],
}

INSERT_COLUMNS = {
    "employee": SELECT_COLUMNS["employee"],
    "installment": SELECT_COLUMNS["installment"],
    "daily_work_day": SELECT_COLUMNS["daily_work_day"],
    "daily_payment": SELECT_COLUMNS["daily_payment"],
    "receipt": SELECT_COLUMNS["receipt"],
    "reminder": SELECT_COLUMNS["reminder"],
}

UPDATE_COLUMNS = {
    "employee": EMPLOYEE_FIELDS + ["updated_at", "revision"],
    "installment": INSTALLMENT_FIELDS + ["updated_at", "revision"],
    "daily_work_day": WORK_DAY_FIELDS + ["updated_at", "revision"],
    "daily_payment": ["employee_id", "actual_cents", "received_date", "updated_at", "revision"],
    "reminder": REMINDER_FIELDS + ["revision"],
}

SCHEMA_SQL = """
CREATE TABLE IF NOT EXISTS employee (
    id TEXT PRIMARY KEY,
    person_name TEXT NOT NULL DEFAULT '',
    first_expected_cents INTEGER NOT NULL DEFAULT 0,
    second_expected_cents INTEGER NOT NULL DEFAULT 0,
    transport_daily_cents INTEGER NOT NULL DEFAULT 0,
    reminder_hour INTEGER NOT NULL DEFAULT 9,
    reminder_minute INTEGER NOT NULL DEFAULT 0,
    calendar_dataset_id TEXT NOT NULL DEFAULT 'manaus-2027',
    calendar_version INTEGER NOT NULL DEFAULT 1,
    work_mode TEXT NOT NULL DEFAULT 'MONTHLY',
    daily_rate_cents INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    revision INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS installment (
    id TEXT PRIMARY KEY,
    employee_id TEXT NOT NULL,
    year INTEGER NOT NULL,
    month INTEGER NOT NULL,
    sequence INTEGER NOT NULL,
    nominal_date TEXT NOT NULL,
    due_date TEXT NOT NULL,
    expected_cents INTEGER NOT NULL DEFAULT 0,
    status TEXT NOT NULL DEFAULT 'UNPAID',
    actual_cents INTEGER,
    received_date TEXT,
    calendar_dataset_id TEXT NOT NULL DEFAULT 'manaus-2027',
    calendar_version INTEGER NOT NULL DEFAULT 1,
    transport_week_start TEXT,
    transport_week_business_days INTEGER NOT NULL DEFAULT 0,
    transport_daily_cents INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    revision INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS installment_absence (
    installment_id TEXT NOT NULL,
    absence_date TEXT NOT NULL,
    created_at TEXT NOT NULL,
    revision INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (installment_id, absence_date)
);

CREATE TABLE IF NOT EXISTS daily_work_day (
    id TEXT PRIMARY KEY,
    employee_id TEXT NOT NULL,
    work_date TEXT NOT NULL,
    status TEXT NOT NULL,
    daily_rate_cents INTEGER NOT NULL DEFAULT 0,
    transport_daily_cents INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    revision INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS daily_payment (
    id TEXT PRIMARY KEY,
    employee_id TEXT NOT NULL,
    actual_cents INTEGER NOT NULL DEFAULT 0,
    received_date TEXT NOT NULL,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    revision INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS daily_payment_day (
    payment_id TEXT NOT NULL,
    work_day_id TEXT NOT NULL UNIQUE,
    PRIMARY KEY (payment_id, work_day_id)
);

CREATE TABLE IF NOT EXISTS receipt (
    id TEXT PRIMARY KEY,
    installment_id TEXT,
    daily_payment_id TEXT,
    display_name TEXT NOT NULL,
    mime_type TEXT NOT NULL,
    relative_path TEXT NOT NULL,
    size_bytes INTEGER NOT NULL,
    content_sha256 TEXT NOT NULL,
    created_at TEXT NOT NULL,
    revision INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS reminder (
    id TEXT PRIMARY KEY,
    installment_id TEXT NOT NULL,
    kind TEXT NOT NULL,
    trigger_at TEXT NOT NULL,
    enabled INTEGER NOT NULL DEFAULT 1,
    revision INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS sync_change (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    revision INTEGER NOT NULL,
    entity_type TEXT NOT NULL,
    entity_id TEXT NOT NULL,
    field_keys TEXT NOT NULL,
    op_id TEXT,
    device_id TEXT
);

CREATE TABLE IF NOT EXISTS sync_tombstone (
    entity_type TEXT NOT NULL,
    entity_id TEXT NOT NULL,
    revision INTEGER NOT NULL,
    PRIMARY KEY (entity_type, entity_id)
);

CREATE TABLE IF NOT EXISTS applied_op (
    op_id TEXT PRIMARY KEY,
    device_id TEXT,
    result_json TEXT NOT NULL,
    created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS devices (
    id TEXT PRIMARY KEY,
    label TEXT NOT NULL,
    token_hash TEXT UNIQUE NOT NULL,
    revoked INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS server_state (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_sync_change_entity
    ON sync_change(entity_type, entity_id, revision);
CREATE INDEX IF NOT EXISTS idx_sync_change_revision
    ON sync_change(revision);
CREATE INDEX IF NOT EXISTS idx_installment_employee
    ON installment(employee_id);
CREATE INDEX IF NOT EXISTS idx_work_day_employee_date
    ON daily_work_day(employee_id, work_date);
CREATE INDEX IF NOT EXISTS idx_daily_payment_employee
    ON daily_payment(employee_id);
CREATE INDEX IF NOT EXISTS idx_receipt_installment
    ON receipt(installment_id);
CREATE INDEX IF NOT EXISTS idx_receipt_payment
    ON receipt(daily_payment_id);
"""


class AlreadyInitializedError(Exception):
    pass


class NotInitializedError(Exception):
    pass


class SnapshotError(Exception):
    pass


class ReceiptError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code
        self.message = message


class OpRejected(Exception):
    pass


class RuleConflict(Exception):
    def __init__(
        self,
        message: str,
        conflicting_fields: Iterable[str] | None = None,
        kind: str = "rule",
    ) -> None:
        super().__init__(message)
        self.message = message
        self.conflicting_fields = list(conflicting_fields or [])
        self.kind = kind


def _is_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _matches_signature(mime_type: str, data: bytes) -> bool:
    """Same basic signature checks as the Android ReceiptStore."""
    mime = (mime_type or "").lower()
    length = len(data)
    if mime == "application/pdf":
        return length >= 5 and data[:5] == b"%PDF-"
    if mime == "image/png":
        return length >= 8 and data[0] == 0x89 and data[1:4] == b"PNG"
    if mime == "image/jpeg":
        return length >= 3 and data[0] == 0xFF and data[1] == 0xD8 and data[2] == 0xFF
    if mime == "image/gif":
        return length >= 6 and data[:3] == b"GIF"
    if mime == "image/webp":
        return (
            length >= 12
            and data[:4] == b"RIFF"
            and data[8:12] == b"WEBP"
        )
    return False


def _absence_entity_id(installment_id: str, absence_date: str) -> str:
    return f"{installment_id}{ABSENCE_ID_SEPARATOR}{absence_date}"


def _parse_absence_entity_id(entity_id: str) -> tuple[str, str]:
    if not isinstance(entity_id, str) or ABSENCE_ID_SEPARATOR not in entity_id:
        raise OpRejected("absence entity_id must be '<installment_id>:<absence_date>'")
    installment_id, absence_date = entity_id.rsplit(ABSENCE_ID_SEPARATOR, 1)
    if not installment_id or not absence_date:
        raise OpRejected("absence entity_id must be '<installment_id>:<absence_date>'")
    return installment_id, absence_date


class SyncService:
    def __init__(self, data_dir: str | os.PathLike[str], clock: Callable[[], Any] | None = None) -> None:
        self.data_dir = Path(data_dir)
        self.receipts_dir = self.data_dir / "receipts"
        self.backups_dir = self.data_dir / "backups"
        self.db_path = self.data_dir / "sync.sqlite3"
        self._clock = clock if clock is not None else time.time
        self._lock = threading.RLock()
        self.pairing_code_ttl_seconds = 600
        self.pairing_code: str | None = None
        self.pairing_code_expires_at: float | None = None

        self.data_dir.mkdir(parents=True, exist_ok=True)
        self.receipts_dir.mkdir(parents=True, exist_ok=True)
        self.backups_dir.mkdir(parents=True, exist_ok=True)

        # Keep a copy of an existing canonical DB before opening/migrating it.
        self._backup_existing_file_before_open()

        self._conn = sqlite3.connect(
            str(self.db_path),
            check_same_thread=False,
            isolation_level=None,
            timeout=30,
        )
        self._conn.row_factory = sqlite3.Row
        self._conn.execute("PRAGMA journal_mode=WAL")
        self._conn.execute("PRAGMA synchronous=NORMAL")
        self._init_schema()
        self.new_pairing_code()

    # ------------------------------------------------------------------
    # Clock / backup / schema helpers
    # ------------------------------------------------------------------
    def _now_dt(self) -> dt.datetime:
        clock_value: Any
        if callable(self._clock):
            clock_value = self._clock()
        elif hasattr(self._clock, "now"):
            clock_value = self._clock.now()
        else:
            clock_value = self._clock
        if isinstance(clock_value, dt.datetime):
            if clock_value.tzinfo is None:
                return clock_value.replace(tzinfo=dt.timezone.utc)
            return clock_value.astimezone(dt.timezone.utc)
        if isinstance(clock_value, (int, float)):
            return dt.datetime.fromtimestamp(float(clock_value), tz=dt.timezone.utc)
        if isinstance(clock_value, str):
            parsed = dt.datetime.fromisoformat(clock_value.replace("Z", "+00:00"))
            if parsed.tzinfo is None:
                parsed = parsed.replace(tzinfo=dt.timezone.utc)
            return parsed.astimezone(dt.timezone.utc)
        raise TypeError("clock must return a datetime or epoch seconds")

    def _now_epoch(self) -> float:
        return self._now_dt().timestamp()

    def _now_iso(self) -> str:
        return self._now_dt().strftime("%Y-%m-%dT%H:%M:%SZ")

    def _next_backup_path(self) -> Path:
        stamp = self._now_dt().strftime("%Y%m%d-%H%M%S")
        candidate = self.backups_dir / f"sync-{stamp}.sqlite3"
        suffix = 1
        while candidate.exists():
            candidate = self.backups_dir / f"sync-{stamp}-{suffix}.sqlite3"
            suffix += 1
        return candidate

    def _backup_existing_file_before_open(self) -> Path | None:
        if not self.db_path.is_file():
            return None
        target = self._next_backup_path()
        shutil.copy2(self.db_path, target)
        return target

    def create_backup(self) -> Path:
        """Create a consistent SQLite snapshot in the backups directory."""
        with self._lock:
            target = self._next_backup_path()
            dest = sqlite3.connect(str(target))
            try:
                self._conn.backup(dest)
            finally:
                dest.close()
            return target

    def _init_schema(self) -> None:
        with self._lock:
            self._conn.executescript(SCHEMA_SQL)
            self._conn.execute(
                "INSERT OR IGNORE INTO server_state(key, value) VALUES('initialized', '0')"
            )
            self._conn.execute(
                "INSERT OR IGNORE INTO server_state(key, value) VALUES('latest_revision', '0')"
            )
            self._conn.execute(
                "INSERT OR IGNORE INTO server_state(key, value) VALUES('server_id', ?)",
                (str(uuid.uuid4()),),
            )

    def close(self) -> None:
        with self._lock:
            conn = getattr(self, "_conn", None)
            if conn is not None:
                try:
                    conn.close()
                finally:
                    self._conn = None  # type: ignore[assignment]

    @contextmanager
    def _tx(self):
        conn = self._conn
        conn.execute("BEGIN IMMEDIATE")
        try:
            yield conn
        except BaseException:
            try:
                conn.execute("ROLLBACK")
            except sqlite3.Error:
                pass
            raise
        else:
            conn.execute("COMMIT")

    # ------------------------------------------------------------------
    # Public state
    # ------------------------------------------------------------------
    def _server_id_locked(self) -> str:
        row = self._conn.execute(
            "SELECT value FROM server_state WHERE key='server_id'"
        ).fetchone()
        return str(row[0]) if row else ""

    @property
    def server_id(self) -> str:
        with self._lock:
            return self._server_id_locked()

    def _initialized_locked(self) -> bool:
        row = self._conn.execute(
            "SELECT value FROM server_state WHERE key='initialized'"
        ).fetchone()
        return bool(row and row[0] == "1")

    @property
    def initialized(self) -> bool:
        with self._lock:
            return self._initialized_locked()

    def _latest_revision_locked(self) -> int:
        row = self._conn.execute(
            "SELECT value FROM server_state WHERE key='latest_revision'"
        ).fetchone()
        return int(row[0]) if row else 0

    @property
    def latest_revision(self) -> int:
        with self._lock:
            return self._latest_revision_locked()

    def _allocate_revision(self, conn: sqlite3.Connection) -> int:
        row = conn.execute(
            "SELECT value FROM server_state WHERE key='latest_revision'"
        ).fetchone()
        current = int(row[0]) if row else 0
        new_revision = current + 1
        conn.execute(
            "UPDATE server_state SET value=? WHERE key='latest_revision'",
            (str(new_revision),),
        )
        return new_revision

    def _record_change(
        self,
        conn: sqlite3.Connection,
        revision: int,
        entity_type: str,
        entity_id: str,
        field_keys: Iterable[str],
        op_id: str | None,
        device_id: str | None,
    ) -> None:
        keys = list(field_keys)
        conn.execute(
            "INSERT INTO sync_change(id, revision, entity_type, entity_id, field_keys, op_id, device_id) "
            "VALUES (?, ?, ?, ?, ?, ?, ?)",
            (
                revision,
                revision,
                entity_type,
                entity_id,
                json.dumps(keys, separators=(",", ":")),
                op_id,
                device_id,
            ),
        )

    # ------------------------------------------------------------------
    # Pairing / auth / devices
    # ------------------------------------------------------------------
    def new_pairing_code(self) -> str:
        with self._lock:
            self.pairing_code = f"{secrets.randbelow(1_000_000):06d}"
            self.pairing_code_expires_at = (
                self._now_epoch() + float(self.pairing_code_ttl_seconds)
            )
            return self.pairing_code

    def pair_device(self, code: str, device_label: str) -> dict[str, Any] | None:
        with self._lock:
            now = self._now_epoch()
            if (
                self.pairing_code is None
                or self.pairing_code_expires_at is None
                or not isinstance(code, str)
            ):
                return None
            if now >= self.pairing_code_expires_at:
                return None
            if not hmac.compare_digest(self.pairing_code, code):
                return None
            device_id = str(uuid.uuid4())
            raw_token = secrets.token_urlsafe(32)
            token_hash = hashlib.sha256(raw_token.encode("utf-8")).hexdigest()
            now_iso = self._now_iso()
            with self._tx() as conn:
                conn.execute(
                    "INSERT INTO devices(id, label, token_hash, revoked, created_at) "
                    "VALUES (?, ?, ?, 0, ?)",
                    (device_id, str(device_label), token_hash, now_iso),
                )
                initialized = self._initialized_locked()
            self.pairing_code = None
            self.pairing_code_expires_at = None
            return {
                "token": raw_token,
                "deviceId": device_id,
                "initialized": initialized,
                "serverId": self._server_id_locked(),
            }

    # Convenience alias matching the endpoint name.
    pair = pair_device

    def authenticate(self, token: str | None) -> dict[str, Any] | None:
        if not isinstance(token, str) or not token:
            return None
        token_hash = hashlib.sha256(token.encode("utf-8")).hexdigest()
        with self._lock:
            row = self._conn.execute(
                "SELECT id, label, revoked FROM devices WHERE token_hash=?",
                (token_hash,),
            ).fetchone()
            if row is None or int(row["revoked"]) != 0:
                return None
            return {"id": row["id"], "label": row["label"]}

    def revoke_device(self, device_id: str) -> bool:
        with self._lock:
            with self._tx() as conn:
                cursor = conn.execute(
                    "UPDATE devices SET revoked=1 WHERE id=?", (device_id,)
                )
                return cursor.rowcount > 0

    # ------------------------------------------------------------------
    # Row helpers
    # ------------------------------------------------------------------
    def _fetch_live_row(
        self, conn: sqlite3.Connection, entity_type: str, entity_id: str
    ) -> dict[str, Any] | None:
        if entity_type == "absence":
            installment_id, absence_date = _parse_absence_entity_id(entity_id)
            row = conn.execute(
                "SELECT installment_id, absence_date, created_at, revision "
                "FROM installment_absence WHERE installment_id=? AND absence_date=?",
                (installment_id, absence_date),
            ).fetchone()
        else:
            table = TABLE_BY_ENTITY[entity_type]
            row = conn.execute(f"SELECT * FROM {table} WHERE id=?", (entity_id,)).fetchone()
        return dict(row) if row is not None else None

    def _fetch_tombstone(
        self, conn: sqlite3.Connection, entity_type: str, entity_id: str
    ) -> dict[str, Any] | None:
        row = conn.execute(
            "SELECT entity_type, entity_id, revision FROM sync_tombstone "
            "WHERE entity_type=? AND entity_id=?",
            (entity_type, entity_id),
        ).fetchone()
        return dict(row) if row is not None else None

    def _serialize_row(
        self, conn: sqlite3.Connection, entity_type: str, row: dict[str, Any]
    ) -> dict[str, Any]:
        if entity_type == "absence":
            return {
                "id": _absence_entity_id(row["installment_id"], row["absence_date"]),
                "installment_id": row["installment_id"],
                "absence_date": row["absence_date"],
                "created_at": row["created_at"],
                "revision": row["revision"],
            }
        data = {column: row[column] for column in SELECT_COLUMNS[entity_type]}
        if entity_type == "daily_payment":
            day_ids = [
                link[0]
                for link in conn.execute(
                    "SELECT work_day_id FROM daily_payment_day "
                    "WHERE payment_id=? ORDER BY work_day_id",
                    (row["id"],),
                ).fetchall()
            ]
            data["day_ids"] = day_ids
        return data

    def _server_state_for_conflict(
        self, conn: sqlite3.Connection, entity_type: str, entity_id: str
    ) -> tuple[dict[str, Any] | None, int, bool]:
        try:
            live = self._fetch_live_row(conn, entity_type, entity_id)
        except OpRejected:
            live = None
        if live is not None:
            return self._serialize_row(conn, entity_type, live), int(live["revision"]), False
        tomb = self._fetch_tombstone(conn, entity_type, entity_id)
        if tomb is not None:
            return None, int(tomb["revision"]), True
        return None, 0, False

    def _conflict_result(
        self,
        conn: sqlite3.Connection,
        op_id: str,
        entity_type: str,
        entity_id: str,
        kind: str,
        message: str,
        conflicting_fields: Iterable[str] | None = None,
    ) -> dict[str, Any]:
        server_row, server_revision, server_deleted = self._server_state_for_conflict(
            conn, entity_type, entity_id
        )
        return {
            "op_id": op_id,
            "status": "conflict",
            "entity_type": entity_type,
            "entity_id": entity_id,
            "conflict": {
                "kind": kind,
                "message": message,
                "server_revision": server_revision,
                "server_row": server_row,
                "server_deleted": server_deleted,
                "conflicting_fields": list(conflicting_fields or []),
            },
        }

    @staticmethod
    def _rejected_result(
        entity_type: str, entity_id: str, message: str, op_id: str = ""
    ) -> dict[str, Any]:
        return {
            "op_id": op_id,
            "status": "rejected",
            "entity_type": entity_type,
            "entity_id": entity_id,
            "message": message,
        }

    @staticmethod
    def _accepted_result(
        op_id: str, entity_type: str, entity_id: str, revision: int
    ) -> dict[str, Any]:
        return {
            "op_id": op_id,
            "status": "accepted",
            "entity_type": entity_type,
            "entity_id": entity_id,
            "revision": revision,
        }

    # ------------------------------------------------------------------
    # Validation primitives
    # ------------------------------------------------------------------
    @staticmethod
    def _require_str(value: Any, field: str, allow_empty: bool = False) -> str:
        if not isinstance(value, str):
            raise OpRejected(f"{field} must be a string")
        if not allow_empty and not value:
            raise OpRejected(f"{field} must not be empty")
        return value

    @staticmethod
    def _require_int(
        value: Any,
        field: str,
        minimum: int | None = None,
        maximum: int | None = None,
    ) -> int:
        if not _is_int(value):
            raise OpRejected(f"{field} must be an integer")
        if minimum is not None and value < minimum:
            raise OpRejected(f"{field} must be >= {minimum}")
        if maximum is not None and value > maximum:
            raise OpRejected(f"{field} must be <= {maximum}")
        return value

    @staticmethod
    def _require_date(value: Any, field: str) -> dt.date:
        if not isinstance(value, str) or not value:
            raise OpRejected(f"{field} must be an ISO date")
        try:
            return dt.date.fromisoformat(value)
        except ValueError as exc:
            raise OpRejected(f"{field} must be an ISO date") from exc

    def _require_enabled(self, value: Any) -> int:
        if isinstance(value, bool):
            return 1 if value else 0
        return self._require_int(value, "enabled", 0, 1)

    def _build_candidate(
        self,
        entity_type: str,
        entity_id: str,
        payload: dict[str, Any],
        existing: dict[str, Any] | None,
        now_iso: str,
        conn: sqlite3.Connection,
    ) -> dict[str, Any]:
        """Build a merged row candidate from payload and existing row."""
        if not isinstance(payload, dict):
            raise OpRejected("payload must be an object")

        if entity_type == "employee":
            fields = EMPLOYEE_FIELDS
            required = EMPLOYEE_REQUIRED
            defaults: dict[str, Any] = {}
            has_created = True
            has_updated = True
        elif entity_type == "installment":
            fields = INSTALLMENT_FIELDS
            required = INSTALLMENT_REQUIRED
            defaults = INSTALLMENT_DEFAULTS
            has_created = True
            has_updated = True
        elif entity_type == "absence":
            fields = ABSENCE_FIELDS
            required = ABSENCE_REQUIRED
            defaults = {}
            has_created = True
            has_updated = False
        elif entity_type == "daily_work_day":
            fields = WORK_DAY_FIELDS
            required = WORK_DAY_REQUIRED
            defaults = {}
            has_created = True
            has_updated = True
        elif entity_type == "daily_payment":
            fields = DAILY_PAYMENT_FIELDS
            required = DAILY_PAYMENT_REQUIRED
            defaults = {}
            has_created = True
            has_updated = True
        elif entity_type == "receipt":
            fields = RECEIPT_FIELDS
            required = RECEIPT_REQUIRED
            defaults = dict(RECEIPT_DEFAULTS)
            has_created = True
            has_updated = False
        elif entity_type == "reminder":
            fields = REMINDER_FIELDS
            required = REMINDER_REQUIRED
            defaults = {}
            has_created = False
            has_updated = False
        else:
            raise OpRejected(f"unknown entity_type: {entity_type}")

        if existing is None:
            missing = [field for field in required if field not in payload]
            if missing:
                raise OpRejected("missing required fields: " + ", ".join(missing))
            candidate: dict[str, Any] = {}
            for field in fields:
                if field in payload:
                    candidate[field] = payload[field]
                elif field in defaults:
                    candidate[field] = defaults[field]
                elif field == "relative_path" and entity_type == "receipt":
                    sha = payload.get("content_sha256")
                    candidate[field] = f"receipts/{sha}" if isinstance(sha, str) else ""
                else:
                    candidate[field] = None
            if entity_type == "receipt":
                if "relative_path" not in payload:
                    sha = candidate.get("content_sha256")
                    candidate["relative_path"] = (
                        f"receipts/{sha}" if isinstance(sha, str) and sha else ""
                    )
            if has_created:
                created = payload.get("created_at")
                if created is not None and not isinstance(created, str):
                    raise OpRejected("created_at must be a string")
                candidate["created_at"] = created if created else now_iso
            if has_updated:
                updated = payload.get("updated_at")
                if updated is not None and not isinstance(updated, str):
                    raise OpRejected("updated_at must be a string")
                candidate["updated_at"] = updated if updated else now_iso
        else:
            candidate = dict(existing)
            for field in fields:
                if field in payload:
                    candidate[field] = payload[field]
            if entity_type == "absence":
                # Identity fields cannot change for an existing natural key.
                if "installment_id" in payload and payload["installment_id"] != existing.get("installment_id"):
                    raise OpRejected("absence installment_id cannot change")
                if "absence_date" in payload and payload["absence_date"] != existing.get("absence_date"):
                    raise OpRejected("absence absence_date cannot change")
            if entity_type == "daily_payment" and "day_ids" not in payload:
                candidate["day_ids"] = [
                    link[0]
                    for link in conn.execute(
                        "SELECT work_day_id FROM daily_payment_day "
                        "WHERE payment_id=? ORDER BY work_day_id",
                        (entity_id,),
                    ).fetchall()
                ]
            if has_updated:
                candidate["updated_at"] = now_iso
        return candidate

    # ------------------------------------------------------------------
    # Entity validators (raise OpRejected / RuleConflict)
    # ------------------------------------------------------------------
    def _validate_employee_candidate(self, candidate: dict[str, Any]) -> None:
        self._require_str(candidate.get("person_name"), "person_name", allow_empty=True)
        for field in (
            "first_expected_cents",
            "second_expected_cents",
            "transport_daily_cents",
            "daily_rate_cents",
        ):
            self._require_int(candidate.get(field), field, minimum=0)
        self._require_int(candidate.get("reminder_hour"), "reminder_hour", 0, 23)
        self._require_int(candidate.get("reminder_minute"), "reminder_minute", 0, 59)
        self._require_str(candidate.get("calendar_dataset_id"), "calendar_dataset_id")
        self._require_int(candidate.get("calendar_version"), "calendar_version", minimum=0)
        if candidate.get("work_mode") not in ("MONTHLY", "DAILY"):
            raise OpRejected("work_mode must be MONTHLY or DAILY")

    def _validate_installment_candidate(
        self,
        conn: sqlite3.Connection,
        entity_id: str,
        candidate: dict[str, Any],
        existing: dict[str, Any] | None,
    ) -> None:
        employee_id = self._require_str(candidate.get("employee_id"), "employee_id")
        self._require_int(candidate.get("year"), "year", minimum=1)
        month = self._require_int(candidate.get("month"), "month", 1, 12)
        sequence = self._require_int(candidate.get("sequence"), "sequence", 1, 2)
        self._require_date(candidate.get("nominal_date"), "nominal_date")
        self._require_date(candidate.get("due_date"), "due_date")
        self._require_int(candidate.get("expected_cents"), "expected_cents", minimum=0)
        if candidate.get("status") not in ("UNPAID", "RECEIVED"):
            raise OpRejected("status must be UNPAID or RECEIVED")
        actual = candidate.get("actual_cents")
        if actual is not None:
            self._require_int(actual, "actual_cents", minimum=0)
        received_date = candidate.get("received_date")
        if received_date is not None:
            self._require_date(received_date, "received_date")
        self._require_str(candidate.get("calendar_dataset_id"), "calendar_dataset_id")
        self._require_int(candidate.get("calendar_version"), "calendar_version", minimum=0)
        week_start = candidate.get("transport_week_start")
        if week_start is not None:
            self._require_date(week_start, "transport_week_start")
        self._require_int(
            candidate.get("transport_week_business_days"),
            "transport_week_business_days",
            minimum=0,
        )
        self._require_int(
            candidate.get("transport_daily_cents"), "transport_daily_cents", minimum=0
        )
        year = candidate["year"]
        emp_row = conn.execute(
            "SELECT 1 FROM employee WHERE id=?", (employee_id,)
        ).fetchone()
        if emp_row is None:
            raise RuleConflict("employee does not exist", ["employee_id"])
        duplicate = conn.execute(
            "SELECT id FROM installment WHERE employee_id=? AND year=? AND month=? "
            "AND sequence=? AND id!=?",
            (employee_id, year, month, sequence, entity_id),
        ).fetchone()
        if duplicate is not None:
            raise RuleConflict(
                "installment already exists for employee/year/month/sequence",
                ["employee_id", "year", "month", "sequence"],
            )

    def _validate_absence_candidate(
        self,
        conn: sqlite3.Connection,
        entity_id: str,
        candidate: dict[str, Any],
        existing: dict[str, Any] | None,
    ) -> None:
        entity_installment, entity_date = _parse_absence_entity_id(entity_id)
        installment_id = self._require_str(candidate.get("installment_id"), "installment_id")
        absence_date_str = self._require_str(candidate.get("absence_date"), "absence_date")
        if installment_id != entity_installment or absence_date_str != entity_date:
            raise OpRejected("absence entity_id does not match payload")
        absence_date = self._require_date(absence_date_str, "absence_date")
        installment = conn.execute(
            "SELECT * FROM installment WHERE id=?", (installment_id,)
        ).fetchone()
        if installment is None:
            raise RuleConflict("parent installment is missing or deleted", ["installment_id"])
        if installment["status"] != "UNPAID":
            raise RuleConflict(
                "absences cannot change on a received installment",
                ["absence_date"],
            )
        try:
            year = int(installment["year"])
            month = int(installment["month"])
            sequence = int(installment["sequence"])
            period_start = dt.date(
                year, month, 1 if sequence == 1 else 16
            )
            if installment["transport_week_start"]:
                period_start = dt.date.fromisoformat(installment["transport_week_start"])
            if sequence == 1:
                period_end = dt.date(year, month, 15)
            else:
                period_end = dt.date(year, month, calendar.monthrange(year, month)[1])
        except (TypeError, ValueError) as exc:
            raise RuleConflict("parent installment has an invalid payment period", ["absence_date"]) from exc
        if absence_date < period_start or absence_date > period_end:
            raise RuleConflict(
                "absence date is outside the payment period", ["absence_date"]
            )

    def _validate_work_day_candidate(
        self,
        conn: sqlite3.Connection,
        entity_id: str,
        candidate: dict[str, Any],
        existing: dict[str, Any] | None,
    ) -> None:
        employee_id = self._require_str(candidate.get("employee_id"), "employee_id")
        self._require_date(candidate.get("work_date"), "work_date")
        status = candidate.get("status")
        if status not in ("PLANNED", "WORKED", "CANCELLED"):
            raise OpRejected("status must be PLANNED, WORKED, or CANCELLED")
        self._require_int(candidate.get("daily_rate_cents"), "daily_rate_cents", minimum=0)
        self._require_int(
            candidate.get("transport_daily_cents"), "transport_daily_cents", minimum=0
        )
        if conn.execute("SELECT 1 FROM employee WHERE id=?", (employee_id,)).fetchone() is None:
            raise RuleConflict("employee does not exist", ["employee_id"])
        duplicate = conn.execute(
            "SELECT id FROM daily_work_day WHERE employee_id=? AND work_date=? AND id!=?",
            (employee_id, candidate["work_date"], entity_id),
        ).fetchone()
        if duplicate is not None:
            raise RuleConflict("work day already exists for employee/date", ["employee_id", "work_date"])
        if existing is not None:
            if existing["status"] == "WORKED":
                changed = []
                if candidate["work_date"] != existing["work_date"]:
                    changed.append("work_date")
                if candidate["status"] != existing["status"]:
                    changed.append("status")
                if changed:
                    raise RuleConflict("worked day cannot change date or status", changed)
            if existing["status"] == "CANCELLED" and candidate["status"] == "WORKED":
                raise RuleConflict(
                    "cancelled day must be rescheduled to PLANNED before being marked worked",
                    ["status"],
                )
            linked = conn.execute(
                "SELECT 1 FROM daily_payment_day WHERE work_day_id=?", (entity_id,)
            ).fetchone()
            if linked is not None:
                locked = [
                    "employee_id",
                    "work_date",
                    "status",
                    "daily_rate_cents",
                    "transport_daily_cents",
                ]
                changed = [field for field in locked if candidate.get(field) != existing.get(field)]
                if changed:
                    raise RuleConflict("work day is already linked to a payment", changed)

    def _validate_daily_payment_candidate(
        self,
        conn: sqlite3.Connection,
        entity_id: str,
        candidate: dict[str, Any],
        existing: dict[str, Any] | None,
    ) -> None:
        employee_id = self._require_str(candidate.get("employee_id"), "employee_id")
        self._require_int(candidate.get("actual_cents"), "actual_cents", minimum=0)
        self._require_date(candidate.get("received_date"), "received_date")
        day_ids = candidate.get("day_ids")
        if not isinstance(day_ids, list):
            raise OpRejected("day_ids must be a list")
        if not day_ids:
            raise OpRejected("day_ids must not be empty")
        if any(not isinstance(day_id, str) or not day_id for day_id in day_ids):
            raise OpRejected("day_ids must contain non-empty strings")
        if len(set(day_ids)) != len(day_ids):
            raise OpRejected("day_ids must be distinct")
        if conn.execute("SELECT 1 FROM employee WHERE id=?", (employee_id,)).fetchone() is None:
            raise RuleConflict("employee does not exist", ["employee_id"])
        for day_id in day_ids:
            day = conn.execute(
                "SELECT * FROM daily_work_day WHERE id=?", (day_id,)
            ).fetchone()
            if day is None:
                raise RuleConflict("work day does not exist", ["day_ids"])
            if day["status"] != "WORKED":
                raise RuleConflict("work day is not marked as worked", ["day_ids"])
            if day["employee_id"] != employee_id:
                raise RuleConflict("work day belongs to another employee", ["day_ids"])
            link = conn.execute(
                "SELECT payment_id FROM daily_payment_day WHERE work_day_id=?", (day_id,)
            ).fetchone()
            if link is not None and link["payment_id"] != entity_id:
                raise RuleConflict("day already paid", ["day_ids"])

    def _validate_receipt_candidate(
        self,
        conn: sqlite3.Connection,
        entity_id: str,
        candidate: dict[str, Any],
    ) -> None:
        installment_id = candidate.get("installment_id")
        daily_payment_id = candidate.get("daily_payment_id")
        if (installment_id is None) == (daily_payment_id is None):
            raise RuleConflict(
                "receipt must reference exactly one parent",
                ["installment_id", "daily_payment_id"],
            )
        if installment_id is not None:
            if not isinstance(installment_id, str) or not installment_id:
                raise OpRejected("installment_id must be a non-empty string")
        if daily_payment_id is not None:
            if not isinstance(daily_payment_id, str) or not daily_payment_id:
                raise OpRejected("daily_payment_id must be a non-empty string")
        display_name = candidate.get("display_name")
        if not isinstance(display_name, str) or not display_name:
            raise OpRejected("display_name must be a non-empty string")
        mime_type = candidate.get("mime_type")
        if not isinstance(mime_type, str):
            raise OpRejected("mime_type must be a string")
        mime_lower = mime_type.lower()
        if mime_lower not in SUPPORTED_MIME_TYPES:
            raise RuleConflict("unsupported receipt MIME type", ["mime_type"])
        self._require_int(candidate.get("size_bytes"), "size_bytes", minimum=0)
        content_sha256 = candidate.get("content_sha256")
        if not isinstance(content_sha256, str) or not HEX64_RE.fullmatch(content_sha256):
            raise RuleConflict(
                "content_sha256 must be 64 lowercase hex characters",
                ["content_sha256"],
            )
        relative_path = candidate.get("relative_path")
        if not isinstance(relative_path, str) or not relative_path:
            raise OpRejected("relative_path must be a non-empty string")

        if installment_id is not None:
            parent = conn.execute(
                "SELECT 1 FROM installment WHERE id=?", (installment_id,)
            ).fetchone()
            if parent is None:
                raise RuleConflict(
                    "receipt parent installment is missing or deleted",
                    ["installment_id"],
                )
        else:
            parent = conn.execute(
                "SELECT 1 FROM daily_payment WHERE id=?", (daily_payment_id,)
            ).fetchone()
            if parent is None:
                raise RuleConflict(
                    "receipt parent daily payment is missing or deleted",
                    ["daily_payment_id"],
                )

        blob_path = self.receipts_dir / content_sha256
        if not blob_path.is_file():
            raise RuleConflict(
                "receipt blob is missing",
                ["content_sha256"],
                kind="missing",
            )
        size_bytes = int(candidate["size_bytes"])
        if blob_path.stat().st_size != size_bytes:
            raise RuleConflict(
                "receipt blob size does not match size_bytes",
                ["size_bytes"],
            )
        digest = hashlib.sha256()
        with blob_path.open("rb") as handle:
            head = handle.read(12)
            handle.seek(0)
            for chunk in iter(lambda: handle.read(1024 * 1024), b""):
                digest.update(chunk)
        if digest.hexdigest() != content_sha256:
            raise RuleConflict(
                "receipt blob content does not match content_sha256",
                ["content_sha256"],
            )
        if not _matches_signature(mime_lower, head):
            raise RuleConflict(
                "receipt blob signature does not match MIME type",
                ["mime_type"],
            )

    def _validate_reminder_candidate(
        self,
        conn: sqlite3.Connection,
        entity_id: str,
        candidate: dict[str, Any],
        existing: dict[str, Any] | None,
    ) -> None:
        installment_id = self._require_str(candidate.get("installment_id"), "installment_id")
        kind = candidate.get("kind")
        if kind not in ("DAY_BEFORE", "DUE_DATE"):
            raise OpRejected("kind must be DAY_BEFORE or DUE_DATE")
        self._require_str(candidate.get("trigger_at"), "trigger_at")
        enabled = self._require_enabled(candidate.get("enabled"))
        candidate["enabled"] = enabled
        if conn.execute(
            "SELECT 1 FROM installment WHERE id=?", (installment_id,)
        ).fetchone() is None:
            raise RuleConflict("installment does not exist", ["installment_id"])
        duplicate = conn.execute(
            "SELECT id FROM reminder WHERE installment_id=? AND kind=? AND id!=?",
            (installment_id, kind, entity_id),
        ).fetchone()
        if duplicate is not None:
            raise RuleConflict(
                "reminder already exists for installment and kind",
                ["installment_id", "kind"],
            )

    def _validate_candidate(
        self,
        conn: sqlite3.Connection,
        entity_type: str,
        entity_id: str,
        candidate: dict[str, Any],
        existing: dict[str, Any] | None,
    ) -> None:
        if entity_type == "employee":
            self._validate_employee_candidate(candidate)
        elif entity_type == "installment":
            self._validate_installment_candidate(conn, entity_id, candidate, existing)
        elif entity_type == "absence":
            self._validate_absence_candidate(conn, entity_id, candidate, existing)
        elif entity_type == "daily_work_day":
            self._validate_work_day_candidate(conn, entity_id, candidate, existing)
        elif entity_type == "daily_payment":
            self._validate_daily_payment_candidate(conn, entity_id, candidate, existing)
        elif entity_type == "receipt":
            self._validate_receipt_candidate(conn, entity_id, candidate)
        elif entity_type == "reminder":
            self._validate_reminder_candidate(conn, entity_id, candidate, existing)
        else:
            raise OpRejected(f"unknown entity_type: {entity_type}")

    # ------------------------------------------------------------------
    # Persistence helpers
    # ------------------------------------------------------------------
    def _insert_entity(
        self,
        conn: sqlite3.Connection,
        entity_type: str,
        entity_id: str,
        candidate: dict[str, Any],
        revision: int,
    ) -> None:
        if entity_type == "absence":
            conn.execute(
                "INSERT INTO installment_absence(installment_id, absence_date, created_at, revision) "
                "VALUES (?, ?, ?, ?)",
                (
                    candidate["installment_id"],
                    candidate["absence_date"],
                    candidate["created_at"],
                    revision,
                ),
            )
            return
        columns = INSERT_COLUMNS[entity_type]
        values: list[Any] = []
        for column in columns:
            if column == "id":
                values.append(entity_id)
            elif column == "revision":
                values.append(revision)
            else:
                values.append(candidate.get(column))
        placeholders = ", ".join("?" for _ in columns)
        conn.execute(
            f"INSERT INTO {TABLE_BY_ENTITY[entity_type]} ({', '.join(columns)}) "
            f"VALUES ({placeholders})",
            values,
        )
        if entity_type == "daily_payment":
            for day_id in candidate["day_ids"]:
                conn.execute(
                    "INSERT INTO daily_payment_day(payment_id, work_day_id) VALUES (?, ?)",
                    (entity_id, day_id),
                )

    def _update_entity(
        self,
        conn: sqlite3.Connection,
        entity_type: str,
        entity_id: str,
        candidate: dict[str, Any],
        revision: int,
    ) -> None:
        if entity_type == "absence":
            installment_id, absence_date = _parse_absence_entity_id(entity_id)
            conn.execute(
                "UPDATE installment_absence SET created_at=?, revision=? "
                "WHERE installment_id=? AND absence_date=?",
                (candidate["created_at"], revision, installment_id, absence_date),
            )
            return
        columns = UPDATE_COLUMNS[entity_type]
        assignments = []
        values: list[Any] = []
        for column in columns:
            if column == "revision":
                values.append(revision)
            else:
                values.append(candidate.get(column))
            assignments.append(f"{column}=?")
        values.append(entity_id)
        conn.execute(
            f"UPDATE {TABLE_BY_ENTITY[entity_type]} SET {', '.join(assignments)} WHERE id=?",
            values,
        )
        if entity_type == "daily_payment":
            conn.execute(
                "DELETE FROM daily_payment_day WHERE payment_id=?", (entity_id,)
            )
            for day_id in candidate["day_ids"]:
                conn.execute(
                    "INSERT INTO daily_payment_day(payment_id, work_day_id) VALUES (?, ?)",
                    (entity_id, day_id),
                )

    def _archive_tombstone(
        self,
        conn: sqlite3.Connection,
        entity_type: str,
        entity_id: str,
        revision: int,
        op_id: str,
        device_id: str | None,
    ) -> int:
        if entity_type == "absence":
            installment_id, absence_date = _parse_absence_entity_id(entity_id)
            conn.execute(
                "DELETE FROM installment_absence WHERE installment_id=? AND absence_date=?",
                (installment_id, absence_date),
            )
        else:
            conn.execute(
                f"DELETE FROM {TABLE_BY_ENTITY[entity_type]} WHERE id=?", (entity_id,)
            )
        conn.execute(
            "INSERT INTO sync_tombstone(entity_type, entity_id, revision) VALUES (?, ?, ?) "
            "ON CONFLICT(entity_type, entity_id) DO UPDATE SET revision=excluded.revision",
            (entity_type, entity_id, revision),
        )
        self._record_change(
            conn, revision, entity_type, entity_id, ["*"], op_id, device_id
        )
        return revision

    # ------------------------------------------------------------------
    # Bootstrap
    # ------------------------------------------------------------------
    def _bootstrap_id(self, row: Any, label: str) -> str:
        if not isinstance(row, dict):
            raise SnapshotError(f"{label} entry must be an object")
        row_id = row.get("id")
        if not isinstance(row_id, str) or not row_id:
            raise SnapshotError(f"{label} id is required")
        return row_id

    def bootstrap(self, snapshot: dict[str, Any], device_id: str) -> dict[str, Any]:
        with self._lock:
            if self._initialized_locked():
                raise AlreadyInitializedError("already initialized")
            if not isinstance(snapshot, dict):
                raise SnapshotError("snapshot must be an object")
            lists: dict[str, list[Any]] = {}
            for key in (
                "employees",
                "installments",
                "absences",
                "dailyWorkDays",
                "dailyPayments",
                "receipts",
                "reminders",
            ):
                value = snapshot.get(key, [])
                if value is None:
                    value = []
                if not isinstance(value, list):
                    raise SnapshotError(f"{key} must be a list")
                lists[key] = value

            conn = self._conn
            now_iso = self._now_iso()
            conn.execute("BEGIN IMMEDIATE")
            try:
                if self._initialized_locked():
                    raise AlreadyInitializedError("already initialized")

                def insert_bootstrap(
                    entity_type: str,
                    entity_id: str,
                    payload: dict[str, Any],
                ) -> None:
                    candidate = self._build_candidate(
                        entity_type, entity_id, payload, None, now_iso, conn
                    )
                    self._validate_candidate(conn, entity_type, entity_id, candidate, None)
                    revision = self._allocate_revision(conn)
                    self._insert_entity(conn, entity_type, entity_id, candidate, revision)
                    self._record_change(
                        conn,
                        revision,
                        entity_type,
                        entity_id,
                        ENTITY_FIELD_KEYS[entity_type],
                        "bootstrap",
                        device_id,
                    )

                for row in lists["employees"]:
                    entity_id = self._bootstrap_id(row, "employee")
                    try:
                        insert_bootstrap("employee", entity_id, row)
                    except (OpRejected, RuleConflict) as exc:
                        raise SnapshotError(f"employee {entity_id}: {exc}") from exc

                for row in lists["installments"]:
                    entity_id = self._bootstrap_id(row, "installment")
                    try:
                        insert_bootstrap("installment", entity_id, row)
                    except (OpRejected, RuleConflict) as exc:
                        raise SnapshotError(f"installment {entity_id}: {exc}") from exc

                for row in lists["absences"]:
                    if not isinstance(row, dict):
                        raise SnapshotError("absence entry must be an object")
                    installment_id = row.get("installment_id")
                    absence_date = row.get("absence_date")
                    if not isinstance(installment_id, str) or not installment_id:
                        raise SnapshotError("absence installment_id is required")
                    if not isinstance(absence_date, str) or not absence_date:
                        raise SnapshotError("absence absence_date is required")
                    entity_id = _absence_entity_id(installment_id, absence_date)
                    if "id" in row and row["id"] not in (None, entity_id):
                        raise SnapshotError(f"absence {entity_id}: id does not match key")
                    try:
                        insert_bootstrap("absence", entity_id, row)
                    except (OpRejected, RuleConflict) as exc:
                        raise SnapshotError(f"absence {entity_id}: {exc}") from exc

                for row in lists["dailyWorkDays"]:
                    entity_id = self._bootstrap_id(row, "daily_work_day")
                    try:
                        insert_bootstrap("daily_work_day", entity_id, row)
                    except (OpRejected, RuleConflict) as exc:
                        raise SnapshotError(f"daily_work_day {entity_id}: {exc}") from exc

                for row in lists["dailyPayments"]:
                    entity_id = self._bootstrap_id(row, "daily_payment")
                    if "day_ids" not in row and "dayIds" in row:
                        row = dict(row)
                        row["day_ids"] = row["dayIds"]
                    try:
                        insert_bootstrap("daily_payment", entity_id, row)
                    except (OpRejected, RuleConflict) as exc:
                        raise SnapshotError(f"daily_payment {entity_id}: {exc}") from exc

                for row in lists["receipts"]:
                    entity_id = self._bootstrap_id(row, "receipt")
                    try:
                        insert_bootstrap("receipt", entity_id, row)
                    except (OpRejected, RuleConflict) as exc:
                        raise SnapshotError(f"receipt {entity_id}: {exc}") from exc

                for row in lists["reminders"]:
                    entity_id = self._bootstrap_id(row, "reminder")
                    try:
                        insert_bootstrap("reminder", entity_id, row)
                    except (OpRejected, RuleConflict) as exc:
                        raise SnapshotError(f"reminder {entity_id}: {exc}") from exc

                conn.execute(
                    "UPDATE server_state SET value='1' WHERE key='initialized'"
                )
                latest = self._latest_revision_locked()
                conn.execute("COMMIT")
                return {"initialized": True, "latestRevision": latest}
            except AlreadyInitializedError:
                try:
                    conn.execute("ROLLBACK")
                except sqlite3.Error:
                    pass
                raise
            except SnapshotError:
                try:
                    conn.execute("ROLLBACK")
                except sqlite3.Error:
                    pass
                raise
            except Exception as exc:
                try:
                    conn.execute("ROLLBACK")
                except sqlite3.Error:
                    pass
                raise SnapshotError(str(exc)) from exc

    # ------------------------------------------------------------------
    # Push
    # ------------------------------------------------------------------
    def _normalize_field_keys(
        self, op: dict[str, Any], operation: str, payload: dict[str, Any]
    ) -> list[str]:
        if operation == "delete":
            raw = op.get("field_keys", ["*"])
            if raw is None:
                return ["*"]
            if not isinstance(raw, list):
                raise OpRejected("field_keys must be a list of strings")
            return ["*"]
        raw = op.get("field_keys")
        if not isinstance(raw, list) or not raw:
            raise OpRejected("field_keys must be a non-empty list of strings")
        if any(not isinstance(key, str) or not key for key in raw):
            raise OpRejected("field_keys must be a non-empty list of strings")
        if "*" in raw:
            return ["*"]
        seen: set[str] = set()
        result: list[str] = []
        for key in raw:
            if key not in seen:
                seen.add(key)
                result.append(key)
        return result

    @staticmethod
    def _intersect_fields(
        incoming: list[str], changed_key_sets: list[list[str]]
    ) -> list[str]:
        conflicting: list[str] = []
        for key in incoming:
            for changed in changed_key_sets:
                if key == "*" or "*" in changed or key in changed:
                    if key not in conflicting:
                        conflicting.append(key)
                    break
        return conflicting

    def _process_op(
        self,
        conn: sqlite3.Connection,
        op: Any,
        device_id: str,
        now_iso: str,
    ) -> dict[str, Any]:
        if not isinstance(op, dict):
            return self._rejected_result("", "", "operation must be an object")
        raw_op_id = op.get("op_id")
        op_id = raw_op_id if isinstance(raw_op_id, str) and raw_op_id else ""
        raw_entity_type = op.get("entity_type")
        raw_entity_id = op.get("entity_id")
        entity_type = raw_entity_type if isinstance(raw_entity_type, str) else ""
        entity_id = raw_entity_id if isinstance(raw_entity_id, str) else ""

        try:
            if not op_id:
                raise OpRejected("op_id must be a non-empty string")
            if entity_type not in ENTITY_TYPES:
                raise OpRejected("unknown entity_type")
            if not entity_id:
                raise OpRejected("entity_id must be a non-empty string")
            operation = op.get("operation")
            if operation not in ("upsert", "delete"):
                raise OpRejected("operation must be upsert or delete")
            base_revision = op.get("base_revision")
            if not _is_int(base_revision) or base_revision < 0:
                raise OpRejected("base_revision must be a non-negative integer")
            payload = op.get("payload")
            if operation == "delete":
                if payload is None:
                    payload = {}
                elif not isinstance(payload, dict):
                    raise OpRejected("payload must be an object")
            else:
                if not isinstance(payload, dict):
                    raise OpRejected("payload must be an object")
            field_keys = self._normalize_field_keys(op, operation, payload)

            if entity_type == "absence":
                parsed_installment, parsed_date = _parse_absence_entity_id(entity_id)
                if operation == "upsert":
                    if "installment_id" not in payload:
                        payload = dict(payload)
                        payload["installment_id"] = parsed_installment
                    if "absence_date" not in payload:
                        payload = dict(payload)
                        payload["absence_date"] = parsed_date
                    if (
                        payload.get("installment_id") != parsed_installment
                        or payload.get("absence_date") != parsed_date
                    ):
                        raise OpRejected("absence entity_id does not match payload")
            elif operation == "upsert" and "id" in payload:
                if payload["id"] not in (None, entity_id):
                    raise OpRejected("payload id does not match entity_id")

            existing = self._fetch_live_row(conn, entity_type, entity_id)
            tombstone = self._fetch_tombstone(conn, entity_type, entity_id)

            if operation == "delete":
                return self._process_delete(
                    conn,
                    op_id,
                    entity_type,
                    entity_id,
                    base_revision,
                    field_keys,
                    payload,
                    existing,
                    tombstone,
                    device_id,
                    now_iso,
                )
            return self._process_upsert(
                conn,
                op_id,
                entity_type,
                entity_id,
                base_revision,
                field_keys,
                payload,
                existing,
                tombstone,
                device_id,
                now_iso,
            )
        except OpRejected as exc:
            return self._rejected_result(entity_type, entity_id, str(exc), op_id)
        except RuleConflict as exc:
            return self._conflict_result(
                conn,
                op_id,
                entity_type,
                entity_id,
                exc.kind,
                exc.message,
                exc.conflicting_fields,
            )

    def _stale_field_sets(
        self,
        conn: sqlite3.Connection,
        entity_type: str,
        entity_id: str,
        base_revision: int,
    ) -> list[list[str]]:
        rows = conn.execute(
            "SELECT field_keys FROM sync_change WHERE entity_type=? AND entity_id=? "
            "AND revision>? ORDER BY revision",
            (entity_type, entity_id, base_revision),
        ).fetchall()
        result: list[list[str]] = []
        for row in rows:
            try:
                keys = json.loads(row["field_keys"])
            except (TypeError, ValueError):
                keys = []
            if isinstance(keys, list):
                result.append([str(key) for key in keys])
        return result

    def _process_upsert(
        self,
        conn: sqlite3.Connection,
        op_id: str,
        entity_type: str,
        entity_id: str,
        base_revision: int,
        field_keys: list[str],
        payload: dict[str, Any],
        existing: dict[str, Any] | None,
        tombstone: dict[str, Any] | None,
        device_id: str,
        now_iso: str,
    ) -> dict[str, Any]:
        if existing is None:
            if tombstone is not None:
                message = "entity was deleted"
                server_row = None
                return {
                    "op_id": op_id,
                    "status": "conflict",
                    "entity_type": entity_type,
                    "entity_id": entity_id,
                    "conflict": {
                        "kind": "missing",
                        "message": message,
                        "server_revision": int(tombstone["revision"]),
                        "server_row": server_row,
                        "server_deleted": True,
                        "conflicting_fields": [],
                    },
                }
            if base_revision > 0:
                return self._conflict_result(
                    conn,
                    op_id,
                    entity_type,
                    entity_id,
                    "missing",
                    "entity is missing on the server",
                    [],
                )
            candidate = self._build_candidate(
                entity_type, entity_id, payload, None, now_iso, conn
            )
            self._validate_candidate(conn, entity_type, entity_id, candidate, None)
            revision = self._allocate_revision(conn)
            self._insert_entity(conn, entity_type, entity_id, candidate, revision)
            self._record_change(
                conn, revision, entity_type, entity_id, field_keys, op_id, device_id
            )
            return self._accepted_result(op_id, entity_type, entity_id, revision)

        assert existing is not None
        current_revision = int(existing["revision"])
        if base_revision == 0:
            return self._conflict_result(
                conn,
                op_id,
                entity_type,
                entity_id,
                "duplicate",
                "entity already exists on the server",
                [],
            )
        if base_revision > current_revision:
            return self._conflict_result(
                conn,
                op_id,
                entity_type,
                entity_id,
                "rule",
                "base_revision is ahead of the server revision",
                field_keys,
            )
        if base_revision < current_revision:
            changed_sets = self._stale_field_sets(
                conn, entity_type, entity_id, base_revision
            )
            conflicting = self._intersect_fields(field_keys, changed_sets)
            if conflicting:
                return self._conflict_result(
                    conn,
                    op_id,
                    entity_type,
                    entity_id,
                    "overlap",
                    "fields were changed on the server since base_revision",
                    conflicting,
                )

        if entity_type == "receipt":
            return self._conflict_result(
                conn,
                op_id,
                entity_type,
                entity_id,
                "duplicate",
                "receipt already exists",
                [],
            )

        if entity_type == "installment" and existing.get("status") == "RECEIVED":
            plan_touched = [
                key
                for key in field_keys
                if key == "*"
                or key not in INSTALLMENT_PAYMENT_FIELDS
                and key != "updated_at"
            ]
            # Also catch payload plan fields that actually differ from the row.
            if not plan_touched:
                for key, value in payload.items():
                    if (
                        key in INSTALLMENT_FIELDS
                        and key not in INSTALLMENT_PAYMENT_FIELDS
                        and existing.get(key) != value
                    ):
                        plan_touched.append(key)
            if plan_touched:
                raise RuleConflict(
                    "received installment cannot change plan",
                    plan_touched,
                )

        candidate = self._build_candidate(
            entity_type, entity_id, payload, existing, now_iso, conn
        )
        self._validate_candidate(conn, entity_type, entity_id, candidate, existing)
        revision = self._allocate_revision(conn)
        self._update_entity(conn, entity_type, entity_id, candidate, revision)
        self._record_change(
            conn, revision, entity_type, entity_id, field_keys, op_id, device_id
        )
        return self._accepted_result(op_id, entity_type, entity_id, revision)

    def _process_delete(
        self,
        conn: sqlite3.Connection,
        op_id: str,
        entity_type: str,
        entity_id: str,
        base_revision: int,
        field_keys: list[str],
        payload: dict[str, Any],
        existing: dict[str, Any] | None,
        tombstone: dict[str, Any] | None,
        device_id: str,
        now_iso: str,
    ) -> dict[str, Any]:
        del payload, now_iso
        if existing is None:
            if tombstone is not None:
                return self._accepted_result(
                    op_id, entity_type, entity_id, int(tombstone["revision"])
                )
            return self._conflict_result(
                conn,
                op_id,
                entity_type,
                entity_id,
                "missing",
                "entity is missing on the server",
                [],
            )
        current_revision = int(existing["revision"])
        if base_revision > current_revision:
            return self._conflict_result(
                conn,
                op_id,
                entity_type,
                entity_id,
                "rule",
                "base_revision is ahead of the server revision",
                field_keys,
            )
        if base_revision < current_revision:
            changed_sets = self._stale_field_sets(
                conn, entity_type, entity_id, base_revision
            )
            conflicting = self._intersect_fields(field_keys, changed_sets)
            if conflicting:
                return self._conflict_result(
                    conn,
                    op_id,
                    entity_type,
                    entity_id,
                    "overlap",
                    "fields were changed on the server since base_revision",
                    conflicting,
                )

        # Entity-specific delete rules.
        if entity_type == "employee":
            live_count = conn.execute("SELECT COUNT(*) FROM employee").fetchone()[0]
            if live_count < 2:
                raise RuleConflict("cannot delete the last employee", ["*"])
            refs = (
                conn.execute(
                    "SELECT 1 FROM installment WHERE employee_id=? LIMIT 1", (entity_id,)
                ).fetchone()
                or conn.execute(
                    "SELECT 1 FROM daily_work_day WHERE employee_id=? LIMIT 1", (entity_id,)
                ).fetchone()
                or conn.execute(
                    "SELECT 1 FROM daily_payment WHERE employee_id=? LIMIT 1", (entity_id,)
                ).fetchone()
            )
            if refs is not None:
                raise RuleConflict(
                    "employee has dependent records and cannot be deleted", ["*"]
                )
        elif entity_type == "absence":
            try:
                installment_id, _ = _parse_absence_entity_id(entity_id)
            except OpRejected:
                raise
            parent = conn.execute(
                "SELECT status FROM installment WHERE id=?", (installment_id,)
            ).fetchone()
            if parent is None:
                raise RuleConflict(
                    "parent installment is missing or deleted", ["installment_id"]
                )
            if parent["status"] != "UNPAID":
                raise RuleConflict(
                    "absences cannot change on a received installment",
                    ["absence_date"],
                )
        elif entity_type == "daily_work_day":
            linked = conn.execute(
                "SELECT 1 FROM daily_payment_day WHERE work_day_id=?", (entity_id,)
            ).fetchone()
            if linked is not None:
                raise RuleConflict("work day is linked to a payment", ["*"])

        revision = self._allocate_revision(conn)
        if entity_type == "daily_payment":
            conn.execute(
                "DELETE FROM daily_payment_day WHERE payment_id=?", (entity_id,)
            )
        self._archive_tombstone(
            conn, entity_type, entity_id, revision, op_id, device_id
        )

        # Cascades for installment children and daily-payment receipts.
        if entity_type == "installment":
            child_absences = conn.execute(
                "SELECT installment_id, absence_date FROM installment_absence "
                "WHERE installment_id=?",
                (entity_id,),
            ).fetchall()
            for child in child_absences:
                child_id = _absence_entity_id(
                    child["installment_id"], child["absence_date"]
                )
                child_rev = self._allocate_revision(conn)
                self._archive_tombstone(
                    conn, "absence", child_id, child_rev, op_id, device_id
                )
            child_receipts = conn.execute(
                "SELECT id FROM receipt WHERE installment_id=?", (entity_id,)
            ).fetchall()
            for child in child_receipts:
                child_rev = self._allocate_revision(conn)
                self._archive_tombstone(
                    conn, "receipt", child["id"], child_rev, op_id, device_id
                )
            child_reminders = conn.execute(
                "SELECT id FROM reminder WHERE installment_id=?", (entity_id,)
            ).fetchall()
            for child in child_reminders:
                child_rev = self._allocate_revision(conn)
                self._archive_tombstone(
                    conn, "reminder", child["id"], child_rev, op_id, device_id
                )
        elif entity_type == "daily_payment":
            child_receipts = conn.execute(
                "SELECT id FROM receipt WHERE daily_payment_id=?", (entity_id,)
            ).fetchall()
            for child in child_receipts:
                child_rev = self._allocate_revision(conn)
                self._archive_tombstone(
                    conn, "receipt", child["id"], child_rev, op_id, device_id
                )

        return self._accepted_result(op_id, entity_type, entity_id, revision)

    def push(self, ops: list[Any], device_id: str) -> list[dict[str, Any]]:
        with self._lock:
            if not self._initialized_locked():
                raise NotInitializedError("not initialized")
            results: list[dict[str, Any]] = []
            for op in ops:
                results.append(self._push_one(op, device_id))
            return results

    def _push_one(self, op: Any, device_id: str) -> dict[str, Any]:
        op_id = ""
        if isinstance(op, dict) and isinstance(op.get("op_id"), str):
            op_id = op["op_id"]
        if op_id:
            cached = self._conn.execute(
                "SELECT result_json FROM applied_op WHERE op_id=?", (op_id,)
            ).fetchone()
            if cached is not None:
                return json.loads(cached["result_json"])

        now_iso = self._now_iso()
        entity_type = ""
        entity_id = ""
        if isinstance(op, dict):
            if isinstance(op.get("entity_type"), str):
                entity_type = op["entity_type"]
            if isinstance(op.get("entity_id"), str):
                entity_id = op["entity_id"]
        try:
            with self._tx() as conn:
                result = self._process_op(conn, op, device_id, now_iso)
                if op_id:
                    conn.execute(
                        "INSERT INTO applied_op(op_id, device_id, result_json, created_at) "
                        "VALUES (?, ?, ?, ?)",
                        (
                            op_id,
                            device_id,
                            json.dumps(result, ensure_ascii=False, separators=(",", ":")),
                            now_iso,
                        ),
                    )
                return result
        except (sqlite3.Error, OSError) as exc:
            result = self._rejected_result(
                entity_type, entity_id, f"storage error: {exc}", op_id
            )
        except Exception as exc:  # keep malformed operations from crashing a batch
            result = self._rejected_result(
                entity_type, entity_id, f"invalid operation: {exc}", op_id
            )
        if op_id:
            try:
                with self._tx() as conn:
                    conn.execute(
                        "INSERT OR IGNORE INTO applied_op(op_id, device_id, result_json, created_at) "
                        "VALUES (?, ?, ?, ?)",
                        (
                            op_id,
                            device_id,
                            json.dumps(result, ensure_ascii=False, separators=(",", ":")),
                            now_iso,
                        ),
                    )
            except sqlite3.Error:
                pass
        return result

    # ------------------------------------------------------------------
    # Pull
    # ------------------------------------------------------------------
    def pull(self, since: int = 0) -> dict[str, Any]:
        if not _is_int(since):
            raise ValueError("since must be an integer")
        with self._lock:
            if not self._initialized_locked():
                raise NotInitializedError("not initialized")
            conn = self._conn
            latest = self._latest_revision_locked()
            result: dict[str, Any] = {
                "initialized": True,
                "latestRevision": latest,
                "employees": [],
                "installments": [],
                "absences": [],
                "dailyWorkDays": [],
                "dailyPayments": [],
                "receipts": [],
                "reminders": [],
                "tombstones": [],
            }
            queries = [
                ("employee", "employees", "id"),
                ("installment", "installments", "id"),
                ("daily_work_day", "dailyWorkDays", "id"),
                ("daily_payment", "dailyPayments", "id"),
                ("receipt", "receipts", "id"),
                ("reminder", "reminders", "id"),
            ]
            for entity_type, key, order_column in queries:
                table = TABLE_BY_ENTITY[entity_type]
                rows = conn.execute(
                    f"SELECT * FROM {table} WHERE revision>? ORDER BY {order_column}",
                    (since,),
                ).fetchall()
                result[key] = [
                    self._serialize_row(conn, entity_type, dict(row)) for row in rows
                ]
            absence_rows = conn.execute(
                "SELECT installment_id, absence_date, created_at, revision "
                "FROM installment_absence WHERE revision>? "
                "ORDER BY installment_id, absence_date",
                (since,),
            ).fetchall()
            result["absences"] = [
                self._serialize_row(conn, "absence", dict(row)) for row in absence_rows
            ]
            tombstones = conn.execute(
                "SELECT entity_type, entity_id, revision FROM sync_tombstone "
                "WHERE revision>? ORDER BY revision, entity_type, entity_id",
                (since,),
            ).fetchall()
            result["tombstones"] = [
                {
                    "entity_type": row["entity_type"],
                    "entity_id": row["entity_id"],
                    "revision": int(row["revision"]),
                }
                for row in tombstones
            ]
            return result

    # ------------------------------------------------------------------
    # Receipts
    # ------------------------------------------------------------------
    def put_receipt(self, sha256_hex: str, mime_type: str, data: bytes) -> dict[str, Any]:
        if not isinstance(sha256_hex, str) or not HEX64_RE.fullmatch(sha256_hex):
            raise ReceiptError("invalid_hash", "receipt hash must be 64 lowercase hex characters")
        if not isinstance(mime_type, str) or mime_type.lower() not in SUPPORTED_MIME_TYPES:
            raise ReceiptError("invalid_mime", "unsupported receipt MIME type")
        if not isinstance(data, (bytes, bytearray)):
            raise ReceiptError("invalid_request", "receipt body must be bytes")
        if len(data) > MAX_RECEIPT_BYTES:
            raise ReceiptError("too_large", "receipt exceeds 15 MB limit")
        if not _matches_signature(mime_type.lower(), bytes(data)):
            raise ReceiptError("invalid_signature", "receipt bytes do not match MIME signature")
        actual_hash = hashlib.sha256(data).hexdigest()
        if actual_hash != sha256_hex:
            raise ReceiptError("hash_mismatch", "receipt SHA-256 does not match path")
        self.receipts_dir.mkdir(parents=True, exist_ok=True)
        target = self.receipts_dir / sha256_hex
        temp = self.receipts_dir / f".{sha256_hex}.{uuid.uuid4().hex}.tmp"
        with self._lock:
            try:
                with temp.open("wb") as handle:
                    handle.write(data)
                    handle.flush()
                    os.fsync(handle.fileno())
                os.replace(temp, target)
            finally:
                if temp.exists():
                    try:
                        temp.unlink()
                    except OSError:
                        pass
        return {"sha256": sha256_hex, "sizeBytes": len(data)}

    store_receipt = put_receipt

    def receipt_path(self, sha256_hex: str) -> Path:
        if not isinstance(sha256_hex, str) or not HEX64_RE.fullmatch(sha256_hex):
            raise ReceiptError("invalid_hash", "receipt hash must be 64 lowercase hex characters")
        return self.receipts_dir / sha256_hex

    def read_receipt(self, sha256_hex: str) -> bytes | None:
        path = self.receipt_path(sha256_hex)
        if not path.is_file():
            return None
        return path.read_bytes()

    def cleanup_unreferenced_receipts(self) -> list[str]:
        with self._lock:
            referenced = {
                row[0]
                for row in self._conn.execute(
                    "SELECT DISTINCT content_sha256 FROM receipt"
                ).fetchall()
            }
            removed: list[str] = []
            if self.receipts_dir.is_dir():
                for entry in sorted(self.receipts_dir.iterdir(), key=lambda p: p.name):
                    if entry.is_file() and entry.name not in referenced:
                        entry.unlink()
                        removed.append(entry.name)
            return removed
