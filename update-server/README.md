# Local update and sync server

Small Python standard-library server for the app's local-network updater and paired-phone
sync. It serves:

- `GET /discover` — service identity (`service`, `protocol`, `serverId`) used by the app to find the server on the current Wi-Fi
- `GET /latest.json` — update metadata (`versionCode`, `versionName`, `apkFile`, `sha256`, `sizeBytes`, `notes`)
- `GET /<apkFile>` — the APK bytes
- `POST /sync/pair` — exchange the one-time console pairing code for a device token
- `POST /sync/pairing-code` — authenticated request from a paired phone that rotates and returns a fresh pairing code for adding another phone
- `POST /sync/bootstrap` — reference-phone initial snapshot upload (authenticated)
- `POST /sync/push` — batched optimistic operations (authenticated)
- `GET /sync/pull?since=<revision>` — changed rows and tombstones (authenticated)
- `PUT /sync/receipts/<sha256>` / `GET /sync/receipts/<sha256>` — receipt blobs (authenticated)

It does not list directories or serve any other files, and sends no data anywhere else.
Update and discovery endpoints stay public; all sync data, receipt endpoints, and pairing-code
requests require a paired device token.

## Requirements

Python 3 on Windows (python.org install or `py -3`). No pip packages are needed.

## Run on Windows (recommended)

From the repository root, build the APK first, then start the server with the helper script (it reads `versionCode` and `versionName` from `app/build.gradle`):

```powershell
cd F:\Projects\salary-controller
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = 'D:\AndroidStudioData'
$env:ANDROID_SDK_ROOT = 'D:\AndroidStudioData'
.\gradlew.bat assembleDebug

.\update-server\run-server.ps1
```

Or from Git Bash / macOS / Linux:

```bash
./update-server/run-server.sh
```

Both scripts accept overrides such as `--apk`, `--version-code`, `--version-name`, `--notes`, `--port`, `--bind`, `--data-dir`, and `--python` (PowerShell uses `-Apk`, `-VersionCode`, `-DataDir`, etc.). The app's automatic discovery always probes port `8080`, so keep the default port when using the app. You can also run the Python script directly:

```powershell
python update-server\server.py `
  --apk app\build\outputs\apk\debug\app-debug.apk `
  --version-code 6 `
  --version-name 1.5.0 `
  --notes "Atualização local" `
  --port 8080 `
  --data-dir update-server\data
```

If you use `python` instead of the Windows `py` launcher, replace `py -3` with `python`.

On startup the server prints its stable identity, sync data directory, and a one-time
6-digit pairing code, for example:

```text
Serving app-debug.apk (12345678 bytes, sha256=...)
Manifest URL: http://<LAN-IP>:8080/latest.json
Server ID: 0f5d3c1e-8a8e-4e0e-9d0a-2b7c1a6f9e10
Sync data dir: F:\Projects\salary-controller\update-server\data
Sync pairing code: 482913 (valid 10 minutes)
```

The `Server ID` comes from the `server_id` row in `sync.sqlite3` (`server_state`). It stays the
same across restarts and copies of the same data directory, and is printed so you can compare
it with the short identity shown in the app's sync sheet.

## Paired-phone sync

- The default sync data directory is `update-server/data/` (gitignored). Pass
  `--data-dir` / `-DataDir` / `--data-dir` to put it elsewhere.
- The data directory contains:
  - `sync.sqlite3` — canonical SQLite database with all phone data, the server ID, device tokens, and sync metadata
  - `receipts/<sha256>` — content-addressed receipt files (PDF, JPEG, PNG, GIF, WebP)
  - `backups/` — SQLite backup copies made before opening an existing database
- **Remembered server and discovery:** after finding a server, the app remembers its base
  URL (and server ID) in app-private preferences. On Wi-Fi, update checks, syncing,
  pairing-code requests, and pairing try that remembered address first and run subnet
  discovery only when the remembered address is unreachable, returns invalid update
  metadata, rejects pairing, or reports a different server ID. Update checks call
  `/latest.json` directly on the remembered URL with short timeouts; paired sync still
  verifies `/discover` against the stored server ID before sending any token or salary data
  and does not run discovery after an authenticated `401`. There is no server address field
  to fill in. The phone and server must be on the same Wi-Fi/LAN (not mobile data, not guest
  Wi-Fi with client isolation).
- **Reference phone:** connect the phone to the same Wi-Fi as the server, open
  `Sincronização` in `Ajustes`, enter a 6-digit pairing code (from the server console), and
  choose to upload this phone as the reference. The server refuses the phone if the code is
  invalid, already used, or older than 10 minutes. The code is single-use; restart the server
  if you need a fresh startup code.
- **Adding another phone:** on an already paired phone, open `Ajustes` > `Sincronização` and
  tap **`Mostrar código para adicionar outro celular`**. The phone calls the authenticated
  `POST /sync/pairing-code` endpoint on its paired server; the server replaces any previous
  active code, prints the new code to its console, and returns it to the phone, which displays
  the 6-digit code and its validity. Enter that code on the new phone while it is on the same
  Wi-Fi. The new code is also single-use and expires after 10 minutes; requesting another code
  invalidates the previous one. The app clears the shown code when the sheet is closed, the
  server is forgotten, or the code expires.
- Later phones joining an initialized server download the existing snapshot and replace
  local data only after confirmation. A later phone cannot overwrite an initialized server.
- **Server identity pinning:** pairing stores the server's `serverId` on the phone.
  Every sync and pairing-code request checks the remembered/discovered server identity
  with `GET /discover` and uses only a server with that same ID; a different server on the
  same Wi-Fi is ignored and no token or salary data is sent to it. If only another server
  is found, the app reports that the paired server was not found.
- **Moving to another network or machine:** keep the phone and server on the same Wi-Fi.
  The remembered URL fails its quick check and the app runs discovery on the current Wi-Fi,
  finds the same server ID at its new DHCP address, replaces the remembered URL, and
  continues; add the new Wi-Fi to the trusted Wi-Fi allowlist for automatic sync (manual
  sync still uses the paired server identity). To replace the server PC, copy or restore
  the whole `update-server/data/` directory (`sync.sqlite3` and `receipts/`); that preserves
  the server ID and paired device tokens so existing phones keep working. A fresh data
  directory creates a new server ID: on each phone open `Sincronização` and tap
  **`Desparear servidor`**, then pair it with the new server's code. Forgetting a server
  clears the phone's token, pinned ID, remembered URL, and cached address, keeps local
  salary data and trusted Wi-Fi entries, and does not revoke the old token on the server
  (revoke/remove that device on the server side if needed).
- Sync requests are only made by the app while it verifies the saved trusted Wi-Fi (SSID plus
  BSSID allowlist); discovery and sync only run while connected to Wi-Fi. All shared data
  stays on this LAN server; nothing is sent to the internet or a cloud service.
- Pairing tokens are stored hashed in `sync.sqlite3`. To revoke a device, stop the server and
  mark it revoked in SQLite (`UPDATE devices SET revoked = 1 WHERE id = '…'`) or use
  `SyncService.revoke_device(device_id)` from Python; revoked tokens receive 401.

## Backup and restore

The server automatically copies an existing `sync.sqlite3` into
`update-server/data/backups/sync-<timestamp>.sqlite3` before opening/migrating it on
each start. Keep these backups on the LAN PC; phones also retain their local copies. The
server ID lives in `server_state`, so backups and copies of `sync.sqlite3` preserve it.

To create an explicit backup while the server is stopped, copy `sync.sqlite3` and the
`receipts/` directory somewhere safe. From Python you can also call
`SyncService(data_dir).create_backup()` to create a consistent snapshot in `backups/`.

To restore:

1. Stop the server with `Ctrl+C`.
2. Copy the chosen backup file from `backups/` over `data/sync.sqlite3`.
3. Remove stale `data/sync.sqlite3-wal` and `data/sync.sqlite3-shm` files if present.
4. Keep the `data/receipts/` directory containing the referenced receipt blobs.
5. Start the server again and verify `/latest.json`, `/discover`, and the sync data load correctly.

Do not share the raw SQLite file over SMB or shared storage; all phone sync goes through
the HTTP service. Reverting the server script does not affect the existing update
endpoints.

## Firewall and network guidance

When Windows Firewall prompts, allow inbound TCP port `8080` on **Private** networks
only. Do not allow the **Public** profile and do not create a router port-forward or
expose this server to the internet. For a manual Private-only rule:

```powershell
New-NetFirewallRule -DisplayName "Salary Controller local server" `
  -Direction Inbound -Protocol TCP -LocalPort 8080 -Profile Private -Action Allow
```

Find the Windows LAN IPv4 address with:

```powershell
ipconfig
```

Use a trusted home Wi-Fi network (prefer WPA2/WPA3); avoid public/shared Wi-Fi.

## Discovery and network check

The app tries the remembered server URL first. When no remembered URL exists or it fails,
the app scans the phone's current local IPv4 `/24` on port `8080` using direct
`GET /discover` probes in small batches and accepts only a valid response. It does not use
manual addresses.

- **Android emulator on the same machine:** the emulator's `10.0.2.0/24` network includes the host alias `10.0.2.2`, so discovery reaches the server on `10.0.2.2:8080`.
- **Physical phone on the same Wi-Fi/LAN:** discovery finds the server at the Windows LAN IPv4 address on port `8080` (for example `http://192.168.0.10:8080`).
- Test discovery from a device browser or with curl:
  `http://<server-address>:8080/discover` should return `{"service":"salary-controller","protocol":1,"serverId":"..."}`.

Stop the server with `Ctrl+C`.

## Notes

- The APK must be signed with the same signing key as the installed app and have a higher `versionCode` than the installed version.
- The app hashes the APK against `sha256` and lets Android verify the package name, version code, and signing key during installation.
- Prefer native Windows Python over WSL: WSL2 sits behind NAT, so a phone on the LAN cannot reach it without extra `netsh interface portproxy` and firewall configuration.
- Receipt uploads are limited to 15 MB and validated by extension/MIME header, file signature, SHA-256, and size before being linked. Sync JSON requests are limited to 4 MB.
- Run the server tests with:

```powershell
python -m unittest discover -s update-server -p "test_*.py"
```

(Use `py -3` instead of `python` if `python` is not on your PATH.)
