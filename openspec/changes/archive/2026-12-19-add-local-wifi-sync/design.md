# Design

## Context

See `proposal.md` for motivation and `specs/device-sync/spec.md` for the behavior contract.

Current constraints that shape this design:

- The Android app is native Kotlin/Compose, minimum API 26, target API 35, with a single local SQLite database (`SalaryDbHelper`, schema version 4) and receipt files under app-private `files/receipts/`. There is no networking code for salary data today.
- Syncable data spans `employee`, `installment`, `receipt`, `reminder`, `installment_absence`, `daily_work_day`, `daily_payment`, and `daily_payment_day`.
- Identity is inconsistent for sync: `employee.id` is an autoincrement integer, installment IDs are deterministic from that integer (`profile-<employeeId>-<year>-<month>-<sequence>`), while daily days, daily payments, and receipts already use UUIDs. Two phones creating an employee offline would both produce `id = 2` and collide.
- Existing `updated_at` values mix SQLite `CURRENT_TIMESTAMP` with `LocalDate.now()` date-only strings, so phone clocks and timestamps cannot arbitrate conflicts.
- Reminder scheduling mixes persisted reminder rows with device-local behavior: `ReminderScheduler` writes `reminder` rows, cancels rows when permission is missing or a trigger is in the past, and uses `AlarmManager`/`PaymentReminderReceiver` locally.
- The Windows LAN server (`update-server/server.py`) is a Python standard-library `ThreadingHTTPServer` serving only update metadata and the APK. The app validates local-only server addresses in `ServerAddress` and stores the address in `UpdateSettings`.
- The app is distributed by sideloaded APK updates; schema migrations must preserve existing local data because there is no cloud backup.

## Goals / Non-Goals

**Goals:**

- Provide an offline-first, server-authoritative sync model for all app data, including binary receipts and reminders.
- Keep the canonical copy on the existing Windows LAN server, reachable only through a local address and a paired device token.
- Make identity, retries, deletes, and conflicts deterministic and testable before enabling sync.
- Gate automatic sync on the saved trusted Wi-Fi identity, while preserving explicit manual sync.
- Preserve the existing offline UX, calendar calculations, reminder behavior, and app-update flow.

**Non-Goals:**

- Internet, cloud, or public-server sync; NAT traversal; remote access outside the home LAN.
- Per-employee access control, read-only roles, or separate user accounts. Every paired phone is an equal editor and sees the whole dataset.
- Merging two populated databases on first setup. The reference phone defines the starting database; other phones replace local data after confirmation.
- Direct SQLite file sharing over SMB or shared storage. All sync goes through the HTTP service.
- Real-time push notifications to phones; sync is phone-initiated on a trusted-Wi-Fi trigger or manual request.
- A persistent foreground service for guaranteed immediate background wake-up.

## Decisions

### 1. Server architecture and storage

Extend the existing Python standard-library LAN server instead of introducing a new service or framework.

- Add a sync module in `update-server/` (for example `sync_server.py` or modules imported by `server.py`) to the same `ThreadingHTTPServer` and base URL. Existing `GET /latest.json` and APK download behavior remains unchanged.
- Add a data directory argument (for example `--data-dir`, default under `update-server/data/`, gitignored) containing:
  - `sync.sqlite3` for the canonical database,
  - `receipts/<sha256>` for content-addressed receipt blobs,
  - `backups/` for pre-migration/periodic SQLite snapshots.
- Use Python's built-in `sqlite3` with WAL or rollback journal, a dedicated write lock/serialized write path, and short transactions with `BEGIN IMMEDIATE` so concurrent phone requests cannot interleave invariant checks and writes.
- Bind only to the configured LAN interface and document Windows firewall Private-profile-only rules, extending `update-server/README.md`. The server does not accept non-local/public exposure; pairing tokens are still required for all sync endpoints.
- `Sync server` state is initialized lazily on first successful reference-phone upload. Until then it is empty and rejects pull/push requests for shared data; pairing is still allowed so the reference phone can upload.

Considered alternative: separate sync daemon/framework (FastAPI, Node, etc.). Rejected because the repo already has a zero-dependency Python server and deployment scripts, and the LAN scale is two phones.

Considered alternative: copying the phone's SQLite file directly to the server. Rejected because the server needs server-only metadata (revisions, field-change tracking, tombstones, tokens) and because raw file replacement makes atomic validation, idempotency, and conflict detection harder.

### 2. Pairing and request authentication

- On startup or on request, the server generates a short-lived one-time pairing code and prints it to the console (default TTL 10 minutes, regenerate on expiry or after successful use).
- `POST /sync/pair` accepts the pairing code plus a human-readable device label. On success, the server creates a random device token, stores only its hash, and returns the raw token and server state (initialized or empty) to the phone.
- The phone stores the token, device ID, server URL, and trusted-Wi-Fi settings in app-private preferences (`sync_state` or equivalent), separate from the salary database and excluded from sync.
- Every sync, pull, receipt, and push request sends `Authorization: Bearer <token>`. Public health/update endpoints stay unauthenticated as today.
- A server-side revoke operation (documented console/file procedure) invalidates a token; revoked devices receive 401 and cannot read or write data.
- Pairing does not imply automatic authorization to initialize an initialized server; initialization is a separate one-time state transition guarded by the initialized flag.

Considered alternative: no auth beyond "same Wi-Fi". Rejected because other devices on the LAN could read or modify salary data.

### 3. Canonical schema, identities, and tombstones

Keep the canonical data in normalized SQLite tables mirroring the app's entities, plus server sync metadata. Bump the Android database schema to version 5 with a full data-preserving migration.

Identity changes:

- `employee.id` becomes a UUID string (`TEXT PRIMARY KEY`). Existing local rows are migrated by generating a UUID per old employee and rewriting all employee foreign keys (`installment`, `daily_work_day`, `daily_payment`).
- Installment IDs become deterministic from the new employee UUID, for example `profile-<employeeUuid>-<year>-<month>-<sequence>`. Migration rewrites `installment.id` and updates `receipt.installment_id`, `reminder.installment_id`, and `installment_absence.installment_id` in the same transaction.
- Daily work days, daily payments, and receipts keep their UUID identities.
- Absence rows use the natural key `(installment_id, absence_date)` rather than an autoincrement id.
- Reminder rows keep the deterministic ID `<installmentId>:<DAY_BEFORE|DUE_DATE>` already produced by `ReminderScheduler.reminderId`.

Sync metadata:

- Every syncable table gets a server-assigned `revision` integer (`0` locally until first accepted sync).
- Local-only `pending_op` and local sync metadata tables are excluded from sync and never returned by pull.
- A generic `sync_tombstone(entity_type, entity_id, revision)` table replaces hard-delete as the cross-device deletion record for removable entities (employees, receipts, daily payments, absences, etc.). Local deletion removes the live row and writes a tombstone in the same transaction. Server deletion does the same; pull returns tombstones so stale offline devices cannot recreate deleted records.
- Server-only `sync_change(seq INTEGER PRIMARY KEY AUTOINCREMENT, entity_type, entity_id, field_keys TEXT, op_id, device_id)` records which logical fields changed at each accepted revision. The entity's current `revision` equals the latest seq that changed it; the global seq doubles as the pull cursor.

Considered alternative: a separate `sync_id` column while retaining integer primary keys. Rejected because every cross-reference and deterministic installment ID would need dual mapping, and two devices would still need globally unique IDs for sync anyway.

### 4. Local change capture and outbox

All user-visible mutations go through repository methods that run in a single SQLite transaction and append pending operations to the local outbox.

- Each operation has a UUID `op_id`, device ID, entity type, entity ID, operation kind, affected logical field keys, payload/delta, and the entity revision the edit was based on.
- Operations are recorded for all current mutation paths: employee add/edit/delete, monthly plan generation and unpaid snapshot updates, installment payment/reopen, absence add/remove, receipt attach/remove, daily day add/reschedule/cancel/mark-worked/snapshot updates, daily payment record/reopen, and reminder changes.
- Existing domain follow-ups remain on the client (using the bundled Manaus calendar and money calculations) and produce the resulting row changes in the same transaction/outbox set. The server validates invariants rather than reimplementing calendar calculation.
- Local apply of remote changes and scheduler synchronization suppresses outbox recording; only user-originated/domain mutations enqueue operations.
- Multiple local edits before sync are processed in order per entity. On acceptance the client updates base revisions; an unresolved conflict blocks later operations for the same conflicting content but does not block unrelated entities.
- Startup recomputation (for example future installment snapshot refresh) compares values before writing and only enqueues an operation if data actually changed.

This avoids missed mutation paths and ensures a crash cannot save local data without queueing its sync operation.

### 5. Sync protocol

Use plain JSON over HTTP to the same local base URL (`ServerAddress` validation reused), with `HttpURLConnection`/JSON consistent with the existing update client and Python `json` on the server. Suggested endpoints:

- `POST /sync/pair` - exchange pairing code for device token and report initialized state.
- `POST /sync/bootstrap` - reference-phone initial snapshot upload (full records + receipt blobs or metadata finalized after blobs).
- `POST /sync/push` - batch pending operations; returns per-operation accepted revision, conflict details, or validation error.
- `GET /sync/pull?since=<seq>` - returns changed live rows, tombstones, and new cursor `seq`; optionally includes server state metadata.
- `PUT /sync/receipts/<sha256>` and `GET /sync/receipts/<sha256>` - authenticated receipt blob transfer with size/SHA-256 checks.

Behavior:

- Push requests are processed in order and each operation is applied transactionally, advancing the global seq and writing `sync_change` for affected field keys.
- `applied_op(op_id PRIMARY KEY, device_id, result)` makes retries idempotent: a repeated `op_id` returns the original accepted revision/result and never applies twice.
- Client sync cycle: push pending ops, apply accepted revisions/tombstones locally, then pull changes since last cursor, apply them locally, upload any missing receipt blobs, download missing blobs, update cursor only after successful transaction/validation, then rebuild local reminder alarms.
- Pull pages include complete current entity rows so a client can converge regardless of how many intermediate edits occurred.
- If Wi-Fi drops mid-request, pending ops stay queued; retry uses the same `op_id` and is safe. Receipt upload/download uses the same hash idempotency and retries missing files.

Considered alternative: shared SQLite file or sync trigger replication. Rejected for lock corruption, platform incompatibility, and inability to enforce invariants/field conflict rules.

### 6. Bootstrap flow

1. Server starts with no canonical database and prints a pairing code.
2. Reference phone pairs with the code, confirms it will upload its complete local database and receipts, and sends the snapshot.
3. Server validates the snapshot and stores it transactionally, assigning initial revisions; receipt blobs must be stored or referenced consistently before the server is marked initialized. A partial failed upload leaves the server uninitialized so the reference phone can retry.
4. A second phone pairs. If server is initialized, it downloads the snapshot. If the second phone has any local employees/records, the app shows a clear warning that joining replaces local data and requires confirmation; it does not silently merge or discard.
5. After download, phone replaces local DB/receipts atomically, resets pending outbox, sets its pull cursor, and rebuilds local alarms.
6. If a phone tries to upload/initialize an already initialized server, the server rejects the overwrite; it must join/download instead.

Considered alternative: automatic merge of two existing phone databases. Rejected for this change because employee identity and ambiguous payment duplicates would require an interactive data-reconciliation product; the user explicitly chose reference-phone bootstrap.

### 7. Conflict model and resolution

Conflicts are evaluated by logical change groups, not by whole-record timestamps.

Field groups include:

- Employee profile: one key per editable profile field (`person_name`, `first_expected_cents`, `second_expected_cents`, `transport_daily_cents`, `reminder_hour`, `reminder_minute`, `work_mode`, `daily_rate_cents`, calendar metadata).
- Installment: `payment` bundle (`status`, `actual_cents`, `received_date`), `plan`/snapshot fields, and absence keyed per date (`absence:<date>`).
- Daily work day: schedule/status/date group and snapshot fields as separately defined keys; payment linkage is handled by daily-payment operations.
- Daily payment: payment entity/link group; creating a payment is transactionally validated against worked/unpaid days.
- Receipts: each receipt is its own entity (adding distinct receipts never conflicts; removing the same receipt tombstone conflicts only if the receipt identity is already tombstoned/stale).
- Reminders: reminder inputs/records associated with the triggering domain change; overlapping reminder time edits conflict on the employee reminder fields.

Push handling:

- For a stale `base_revision`, server compares the incoming operation's field keys against `sync_change` rows for that entity/group with `seq > base_revision`.
- If the intersection is empty, server auto-merges the non-overlapping fields/groups and records a new revision.
- If the intersection is non-empty, server returns the current server values for the conflicting groups/entity, marks the op conflicted, and applies nothing for that group.
- Business-rule violations (day already paid, absences changed on received installment, receipt attached to deleted parent, duplicate daily date, stale payment reopen, etc.) are rejected transactionally even if fields differ, and returned as a conflict/validation result instead of silently dropping the change. Existing local validation remains, but server enforcement is authoritative.

Resolution UI and retry:

- The app keeps the conflicting local operation in `CONFLICT` state with the server snapshot stored locally, shows the affected employee/record, and displays local vs other-phone values side by side with currency/date formatting.
- The user must choose "keep this phone" or "use other phone"; no timeout or automatic winner.
- Keep other: discard the local conflicting changes/group, apply the server version locally, and refresh.
- Keep this phone: rebase the local change as a new operation against the conflict's server revision and push it. If it still violates a business rule (for example the other phone paid a day that this phone wants to pay), show the rule conflict and keep the item pending rather than forcing an invalid state.
- Non-conflicting pending changes on other entities continue syncing while a conflict is unresolved. The status UI shows pending conflicts and allows reopening the comparison.

### 8. Reminder sync and device-local alarms

Separate shared reminder state from device-local alarm registration:

- Synced state includes employee reminder time (`reminder_hour`/`reminder_minute`), work mode, and `reminder` rows (kind, trigger time, logical enabled state) produced by payment/reopen, monthly/daily mode changes, and reminder-time edits.
- Each phone rebuilds its Android `AlarmManager` alarms after any sync transaction that changes installments/employees/reminders, and cancels obsolete PendingIntents.
- Notification permission, whether a trigger is already in the past on this phone, and whether the OS actually delivers an alarm are device-local scheduling concerns and must not mutate the synced logical reminder state. `ReminderScheduler` is adjusted so local permission/expiry checks skip/cancel local alarms without enqueueing synced disable operations; remote-apply scheduling calls run with outbox capture disabled.
- `PaymentReminderReceiver` still validates the logical reminder row before notifying; both phones can independently notify when notifications are enabled.
- Manaus time (`America/Manaus`) remains the source for display/trigger computation; do not use phone wall-clock time to order sync conflicts.

### 9. Trusted Wi-Fi gating and sync triggers

Store trusted Wi-Fi entries locally in sync preferences (`ssidLabel`, set of normalized BSSIDs). Capture the current SSID/BSSID during pairing (or via "add current Wi-Fi") on the home network.

- Add Android permissions needed to read Wi-Fi identity: `ACCESS_WIFI_STATE`, `NEARBY_WIFI_DEVICES` on API 33+ (with `neverForLocation`), and `ACCESS_FINE_LOCATION` for older versions; request the runtime permission and explain that it is used only to identify the saved Wi-Fi. On Android versions/OEMs that still redact `WifiInfo` without fine location/location services, detect `UNKNOWN_SSID`/placeholder BSSID, explain that Location/permission is required, and pause automatic sync instead of trying blindly.
- Normalize SSID quotes and lowercase BSSIDs before comparison. Multiple BSSIDs under one SSID label support 2.4/5 GHz bands and mesh nodes; a different BSSID with the same SSID is rejected.
- Foreground: register `ConnectivityManager.NetworkCallback` while the app process is alive and debounce triggers when a trusted Wi-Fi network becomes available/validated.
- Background: enqueue WorkManager work with a network constraint when pending changes exist or periodically to pull remote updates; the worker re-checks trusted Wi-Fi identity before any request. Android may delay background execution; this is acceptable and shown as "waiting to sync." Do not add a persistent foreground service in this change.
- Manual sync always allows an explicit attempt against the saved local server, even when identity verification is unavailable; automatic triggers never bypass the Wi-Fi check.
- Sync status derives from local state: last successful sync, pending operation count, waiting-for-trusted-Wi-Fi, syncing/busy, last error, and unresolved conflict count.

### 10. Receipt transfer

- Extend receipt metadata with a content hash (SHA-256) and keep `displayName`, `mimeType`, `sizeBytes`, parent foreign key, and local relative path. `ReceiptStore` computes the SHA-256 while copying the stream and continues enforcing MIME signature and 15 MB max.
- Server stores immutable blobs under `receipts/<sha256>`; upload/download verifies length and SHA-256 before linking or exposing the file.
- Attaching a receipt queues its metadata operation and blob upload. Pulling receipt metadata creates the local record/file link only when the blob is present; while a blob is still downloading, UI reports the receipt as syncing rather than opening a broken file.
- Removing a receipt writes a tombstone and queues deletion; after server ack, local file is removed. Server retains/deletes blobs based on active metadata references and tombstones, and rejects attaching to a deleted parent. Distinct receipt IDs on the same payment all survive auto-merge.
- Handle storage failure (server disk/full, local copy failure) as a retryable sync/error state without deleting the only existing local copy.

### 11. UI integration

- Add a `Sincronização` area in Ajustes containing: server address (reusing local address validation and defaulting from the update server address), pairing/join action with code entry, device status, trusted Wi-Fi list with "Adicionar Wi-Fi atual", permission/Location guidance, last sync/status, pending count, conflict list, and "Sincronizar agora".
- Pairing/join dialogs clearly distinguish "Upload this phone as reference" from "Join and replace local data".
- Conflict comparison is reachable from the sync status area and shows record context, local version, other version, and the two explicit choices. Keep unresolved conflict visible across app restarts (stored in the outbox DB).
- Keep existing screens and Material 3 patterns; show sync state unobtrusively on adjustments/main UI without blocking offline use.

## Risks / Trade-offs

- **Android SSID/BSSID permission behavior varies by OS/OEM** → Detect redacted values at runtime, request the needed permission/Location, display clear guidance, pause automatic sync safely, keep manual fallback, and give a "add current Wi-Fi" recovery flow for router/band changes.
- **Background sync is not immediate when the app is closed** → Use WorkManager constraints plus foreground network callbacks, show "waiting to sync" status, and keep manual sync; document that a persistent foreground service is intentionally not used.
- **Conflicts can still involve domain rules across entities** → Server enforces invariants transactionally and returns explicit conflict/validation results; field-group rules and tests cover payment/reopen, absences, daily double-pay, deleted parents, and reminder edits. Unresolved conflicts block only affected content.
- **Receipts are large and may fail mid-transfer** → Content-addressed blobs, size/SHA-256 verification, idempotent retries, syncing placeholder state, and progress/error status; server disk-space/storage errors do not delete local originals.
- **LAN HTTP can be observed by other devices on the same Wi-Fi** → Require paired device tokens, recommend WPA2/WPA3 trusted home Wi-Fi, bind/firewall only to the LAN/Private profile, and keep TLS/pinned-certificate transport as a future hardening option. Do not expose the server or forward router ports.
- **Server disk failure loses the canonical copy** → Keep pre-migration/periodic backups in the server data directory and document restoring `sync.sqlite3` + receipts; phones retain their local copies.
- **Joining phone loses local data by design** → Clear confirmation dialog explaining replacement, atomic download/install only after confirmation, and preserve a pre-join local backup or abort before replacing if download fails. (If a backup is added, it remains local-only and is not synced.)
- **Schema migration touches primary keys and foreign keys** → Implement migration in one transaction with v4→v5 tests covering existing employees, installments, reminders, absences, daily data, receipt metadata, and receipt file access; build/update the server with backups before rollout.
- **Phone clock/time-zone or notification-permission differences could otherwise cause false sync changes** → Server revisions order writes, not timestamps; local alarm scheduling and permission state are excluded from synced logical reminder state.

## Migration Plan

1. **Server first (backward-compatible)**: add sync module, data directory, pairing/token storage, canonical schema, push/pull/bootstrap endpoints, receipt blobs, backups, and server tests; keep existing update endpoints and command-line options working. Document Windows setup and firewall guidance.
2. **Android schema/identity migration**: bump DB version to 5, migrate employees/installment IDs/references to UUIDs, add revisions/tombstones/pending-op tables and receipt content hashes, update repository/ViewModel/tests for string employee IDs. Verify existing local data and receipt opening remain intact before enabling sync UI.
3. **Android sync core**: implement local outbox capture for all mutations, sync preferences/pairing, bootstrap upload/download, HTTP sync client, receipt upload/download, conflict persistence, and sync result application. Add unit/integration tests for idempotency, tombstones, conflicts, auto-merge, and migration.
4. **Android Wi-Fi and UI layer**: add permissions, SSID/BSSID enrollment/verification, foreground network trigger, WorkManager background worker, reminder alarm rebuild, sync status UI, pair/join dialogs, and conflict comparison UI. Update reminder scheduler to separate logical state from local permission/alarm expiry.
5. **Documentation and verification**: update `README.md`, `update-server/README.md`, privacy wording, and server run scripts; run server tests and Android unit/instrumented tests, then perform end-to-end verification with two phones/emulators: reference upload, join replacement, offline edits on both sides, trusted/untrusted Wi-Fi behavior, conflict choice, reminder sync, receipt transfer, retry after interruption, and router/band BSSID re-enrollment.

Rollback: keep a copy of the previous server data directory/APK; server sync tables can be stopped by reverting to the previous server script without touching existing update endpoints. Android schema v5 is a one-way migration; before rollout verify backups because downgrading to an older APK that expects schema v4 is not supported with existing local data.
