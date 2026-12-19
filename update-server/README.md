# Local update and sync server

Small Python standard-library server for the app's local-network updater and optional
paired-phone sync. It serves:

- `GET /latest.json` — update metadata (`versionCode`, `versionName`, `apkFile`, `sha256`, `sizeBytes`, `notes`)
- `GET /<apkFile>` — the APK bytes
- `POST /sync/pair` — exchange the one-time console pairing code for a device token
- `POST /sync/bootstrap` — reference-phone initial snapshot upload (authenticated)
- `POST /sync/push` — batched optimistic operations (authenticated)
- `GET /sync/pull?since=<revision>` — changed rows and tombstones (authenticated)
- `PUT /sync/receipts/<sha256>` / `GET /sync/receipts/<sha256>` — receipt blobs (authenticated)

It does not list directories or serve any other files, and sends no data anywhere else.
Update endpoints stay public; all sync data and receipt endpoints require a paired device token.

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

Both scripts accept overrides such as `--apk`, `--version-code`, `--version-name`, `--notes`, `--port`, `--bind`, `--data-dir`, and `--python` (PowerShell uses `-Apk`, `-VersionCode`, `-DataDir`, etc.). You can also run the Python script directly:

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

On startup the server prints the sync data directory and a one-time 6-digit pairing
code, for example:

```text
Sync data dir: F:\Projects\salary-controller\update-server\data
Sync pairing code: 482913 (valid 10 minutes)
```

## Paired-phone sync

- The default sync data directory is `update-server/data/` (gitignored). Pass
  `--data-dir` / `-DataDir` / `--data-dir` to put it elsewhere.
- The data directory contains:
  - `sync.sqlite3` — canonical SQLite database with all phone data and sync metadata
  - `receipts/<sha256>` — content-addressed receipt files (PDF, JPEG, PNG, GIF, WebP)
  - `backups/` — SQLite backup copies made before opening an existing database
- On the reference phone, open `Sincronização` in `Ajustes`, enter the server address
  and the 6-digit pairing code from the server console, and choose to upload this phone
  as the reference. The code is single-use and expires after 10 minutes; restart the
  server if you need a fresh code.
- Pair later phones with a fresh code. They download the existing snapshot and replace
  local data only after confirmation. A later phone cannot overwrite an initialized
  server.
- Sync requests are only made by the app while it verifies the saved trusted Wi-Fi
  (SSID plus BSSID allowlist). All shared data stays on this LAN server; nothing is
  sent to the internet or a cloud service.
- Pairing tokens are stored hashed in `sync.sqlite3`. To revoke a device, stop the
  server and mark it revoked in SQLite (`UPDATE devices SET revoked = 1 WHERE id = '…'`)
  or use `SyncService.revoke_device(device_id)` from Python; revoked tokens receive 401.

## Backup and restore

The server automatically copies an existing `sync.sqlite3` into
`update-server/data/backups/sync-<timestamp>.sqlite3` before opening/migrating it on
each start. Keep these backups on the LAN PC; phones also retain their local copies.

To create an explicit backup while the server is stopped, copy `sync.sqlite3` and the
`receipts/` directory somewhere safe. From Python you can also call
`SyncService(data_dir).create_backup()` to create a consistent snapshot in `backups/`.

To restore:

1. Stop the server with `Ctrl+C`.
2. Copy the chosen backup file from `backups/` over `data/sync.sqlite3`.
3. Remove stale `data/sync.sqlite3-wal` and `data/sync.sqlite3-shm` files if present.
4. Keep the `data/receipts/` directory containing the referenced receipt blobs.
5. Start the server again and verify `/latest.json` and the sync data load correctly.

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

## Address to enter in the app

Open `Atualizar app` (or sync settings) and enter the server address:

- **Android emulator on the same machine:** `http://10.0.2.2:8080`
- **Physical phone on the same Wi-Fi/LAN:** `http://<Windows-LAN-IPv4>:8080` (for example `http://192.168.0.10:8080`)

The app accepts only private/local addresses (RFC1918 IPv4, loopback, `.local`, or local IPv6). Test from a device browser first if needed:

```text
http://<server-address>:8080/latest.json
```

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
