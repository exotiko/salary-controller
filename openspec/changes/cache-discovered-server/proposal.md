# Proposal

## Why

Update checks and first-time pairing currently run the Wi-Fi discovery sweep again even when the server's base URL was already found and rarely changes while the phone stays on the same Wi-Fi. That adds latency and unnecessary network probes. Remembering the discovered server and only running discovery when that saved address stops answering keeps requests direct while preserving fallback when DHCP changes the server IP or the phone moves networks.

## What Changes

- Persist the last discovered local server base URL (and server ID when known) in app preferences and try it before scanning the Wi-Fi subnet for update checks, pairing, sync, and pairing-code requests.
- Update checks request `/latest.json` directly from the remembered address without a discovery sweep; on an unreachable server or invalid metadata, run discovery, save the new address, and retry.
- Pairing tries the remembered server first, validates the pairing response's server ID, and falls back to discovery when the network request fails, the identity does not match, or no server accepts the code.
- Paired sync keeps the remembered URL with the pinned server ID and performs the existing single `GET /discover` identity check before any device token, salary, or receipt data is sent; it runs the subnet sweep only when that check cannot reach the server or the server ID differs. Authenticated `401` rejections do not trigger rediscovery.
- Replace the saved address whenever discovery resolves a moved server, and keep legacy saved-address hints as a fallback.
- Bump the app version (`versionCode` and `versionName`) as required for every app change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `app-updates`: update checks reuse a remembered discovered server address before running discovery, and rediscover only when that cached address fails or returns invalid metadata.
- `device-sync`: pairing and paired sync reuse a remembered server address with server-ID validation, fall back to discovery only on reachability/identity failure, and never treat an authenticated `401` as a stale address.

## Impact

- App: new remembered-server cache in `discovery/`, `discovery/ServerDiscovery.kt`, `ui/SalaryViewModel.kt`, `sync/SyncManager.kt`, `sync/SyncSettings.kt` (cache migration/unification), `ui/SalaryUiState.kt`, tests in `discovery/`, `sync/`, and feature ViewModel tests.
- No server endpoint changes are required; the bundled server already exposes `/discover`, `/latest.json`, `/sync/pair`, and `/sync/pairing-code`.
- Version: `app/build.gradle` bumped to the next `versionCode`/`versionName`.
