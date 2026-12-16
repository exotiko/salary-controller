# Design

## Context

See `proposal.md` - Why. The app is a single-activity, programmatic-View Android app (minSdk 26, targetSdk 35) with no third-party networking or file-provider dependencies. Today it has no `INTERNET` permission and `usesCleartextTraffic="false"`. Its local data lives in a SQLite database and app-private receipt files, so an in-place signed update preserves everything. The only server runtime target is a Windows machine on the same LAN as the phone/emulator, and the user chose a manual server address and manual-only checks.

## Goals / Non-Goals

**Goals:**

- Manual LAN-only update flow: save server URL, check `latest.json`, download/verify APK, launch the Android installer.
- Keep the app self-contained with standard Android APIs and a Python standard-library server script.
- Preserve existing salary data, receipts, absences, reminders, and offline behavior.
- Make failures explicit and safe: bad URL, unreachable server, malformed metadata, corrupt/mismatched APK, missing install permission.

**Non-Goals:**

- Google Play, Firebase, workmanager/background update checks, push notifications, or cloud hosting.
- Automatic/silent installation, device-owner/root flows, or delta/patch updates.
- HTTPS certificate management for the local server; plain LAN HTTP is accepted because Android enforces same-key APK signing.
- Multi-server management, update channels, rollback, or update scheduling.
- Changing the existing salary/calendar/transport behavior.

## Decisions

### Settings and UI placement

Store the server address in a dedicated `SharedPreferences` file (for example `app_updates`, key `server_url`) rather than the salary SQLite database, so update configuration cannot affect salary records or schema version. Add an `Atualizar app` action on the main screen that opens a dialog containing:

1. A server address field with the saved value and a `Salvar` action.
2. A `Verificar atualização` action using the saved address.
3. Status text showing checking/up-to-date/error/available version states.
4. A `Baixar e instalar` action when a newer version is available.

All network and file work runs off the main thread; results return to the UI thread. A single in-flight check/download is guarded to avoid duplicate taps. No check runs automatically on launch, in the background, or on boot.

### LAN-only address validation

Normalize a bare `host:port` input by prefixing `http://`; require `http` scheme (the bundled server is HTTP), no userinfo/query/fragment, and a valid port. Accept only:

- IPv4 literals in `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `127.0.0.0/8`, or `169.254.0.0/16`.
- IPv6 loopback `::1`, link-local `fe80::/10`, or unique-local `fc00::/7` (bracketed literal).
- Hostnames `localhost` or ending in `.local`.

Reject public IPs, public DNS names, `0.0.0.0`, multicast, and malformed hosts. This matches the user's LAN-only requirement and prevents accidental internet use; the server itself also binds only to the LAN interface/private network.

### Manifest metadata contract and server

`latest.json` contract:

```json
{
  "versionCode": 2,
  "versionName": "1.1.0",
  "apkFile": "salary-controller.apk",
  "sha256": "<64 lowercase hex chars>",
  "sizeBytes": 2300000,
  "notes": "optional release notes"
}
```

`apkFile` must be a plain filename with no path separators. The app fetches `<baseUrl>/latest.json`, then `<baseUrl>/<apkFile>` on the same saved origin.

The bundled server is `update-server/server.py` using only the Python standard library (`argparse`, `http.server`, `hashlib`, `json`, `pathlib`). It accepts `--apk`, `--version-code`, `--version-name`, optional `--notes`, `--port` (default `8080`), and `--bind` (default `0.0.0.0`). At startup it hashes the APK, prints the manifest/LAN URLs, and serves `GET /latest.json` plus `GET /<apkFile>` from memory/file with no directory listing. Windows is the primary runtime: run with system Python, allow inbound TCP port on the Private firewall profile only, and do not forward the port on the router. WSL is not recommended because WSL2 NAT needs extra portproxy/firewall steps.

### Download and verification

Download into `cacheDir/updates/pending-update.apk` via `HttpURLConnection` with connect/read timeouts. Enforce a sane maximum size (for example 100 MB) and, when `sizeBytes` is present, match it. Compute SHA-256 while streaming and compare case-insensitively with manifest `sha256`. Inspect the archive with `PackageManager.getPackageArchiveInfo` to require package name `br.com.salarycontroller` and `versionCode` strictly greater than the installed app's `versionCode`. Reject and delete the file on any mismatch. The manifest's hash is integrity/anti-corruption protection; authenticity ultimately comes from Android's same-signing-key installer check.

### Installer handoff and permissions

Add a small read-only `UpdateProvider` (same pattern as `ReceiptProvider`, new authority `br.com.salarycontroller.updates`, `exported=false`, `grantUriPermissions=true`) that serves only the verified cached APK by fixed URI. Before launching, check `PackageManager.canRequestPackageInstalls()`; if false, open `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` for the package with an explanatory message and stop the current install attempt. When allowed, fire `Intent.ACTION_VIEW` with the provider URI, MIME type `application/vnd.android.package-archive`, and `FLAG_GRANT_READ_URI_PERMISSION`. Android shows its own confirmation and refuses APKs signed with a different key; no silent install is attempted.

Manifest changes: add `INTERNET`, `ACCESS_NETWORK_STATE`, and `REQUEST_INSTALL_PACKAGES`; set `usesCleartextTraffic="true"` (a network-security-config domain allowlist cannot contain a user-entered dynamic LAN IP); register `UpdateProvider`. Update the privacy documentation/spec so the only network use is the user-triggered update request to the configured local server, sending no salary or receipt data.

### Version publishing and signing

The current installed app is signed with the local debug key. Updates built on the same machine use that same key and must have a higher `versionCode`. This change bumps the app to `versionCode 2` / `versionName 1.1.0` so the new build can be served as an update over the existing emulator installation while preserving its data. Future releases must increment `versionCode` each time. Moving to a release keystore later would require a reinstall unless the key is migrated before distribution.

### Testing approach

- Pure JVM/Robolectric tests for address normalization/validation, manifest JSON parsing/version comparison, checksum verification, settings persistence, and `UpdateProvider` path restrictions.
- Python unittest tests for the bundled server's manifest generation and routes (using a temp APK and ephemeral port/local server).
- Emulator end-to-end check against a server bound on the Windows host: existing install on `versionCode 1`, serve the new `versionCode 2` APK, check from the app using `http://10.0.2.2:<port>`, download, verify, and confirm Android updates in place with salary profile, installments, absences, received row, and receipt intact.

## Risks / Trade-offs

- **Cleartext HTTP on LAN** -> LAN-only host validation, private-network firewall, SHA-256 download check, and Android's same-signing-key enforcement; no sensitive data is sent in update requests.
- **User-entered server IP changes** -> manual address is saved and editable; failures are non-destructive and retryable.
- **Unknown-sources permission adds friction** -> explain why and open the exact system settings page; user retries after granting.
- **Debug signing key dependency** -> documented same-machine build requirement; stable release key recommended before wider distribution.
- **Cache APK stale files** -> overwrite/delete `pending-update.apk` on each attempt and keep only the single latest verified file.
- **Version bump is required for updates** -> release checklist documents incrementing `versionCode` before serving.

## Migration Plan

Install the new build over the existing app using the same signing key; no database schema or data migration is needed because update settings live in `SharedPreferences` and existing SQLite/receipt data is untouched. Rollback is reinstalling a previous same-key APK with an appropriate version; existing data remains.

## Open Questions

None.
