# Proposal

## Why

Users must currently type and save the local server's IP address in both the update and sync settings, and the hardcoded default points at one developer machine. When the router assigns a new DHCP address the app silently loses the server. The app should find the server on the current Wi-Fi network by itself and the manual address option should be removed.

## What Changes

- Remove the manual server address text fields and "Salvar endereço" actions from the update and sync sheets, together with the stored manual URLs and the hardcoded `192.168.15.3` default.
- Discover the local server on the current Wi-Fi by probing the phone's local IPv4 subnet on fixed port `8080` and validating a `/discover` response from the server.
- Add a `GET /discover` endpoint and a stable `serverId` to the bundled Python server, and print a short server identity at startup.
- Pin a paired phone to the discovered `serverId`; a pinned phone accepts only that server for sync. Add an explicit "Desparear" / "Trocar servidor" action so a new server can be paired and a different network's server can be adopted.
- Let an already paired phone request and display a fresh one-time pairing code from its paired server so another phone can be added from the app without restarting the server.
- Keep sync data LAN-only: discovery and sync run only while the phone is on Wi-Fi, and a server identity survives moving or restoring `update-server/data` to another machine or network.
- Update the bundled server documentation and the affected specs.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `app-updates`: manual update-server address configuration is replaced by automatic discovery on the current Wi-Fi; update checks and downloads use the discovered local server; the bundled server exposes discovery metadata and identity.
- `device-sync`: pairing and sync resolve the local sync server through discovery on the current Wi-Fi; a paired phone pins to the discovered server identity and can forget/re-pair it; the paired LAN data boundary applies to discovered servers.

## Impact

- App: `updates/UpdateSettings.kt`, `updates/UpdateManager.kt`, `updates/UpdateClient.kt`, `updates/ServerAddress.kt`, `sync/SyncSettings.kt`, `sync/SyncManager.kt`, `sync/SyncClient.kt`, `sync/SyncTriggers.kt` (background worker), `ui/SalaryViewModel.kt`, `ui/SalaryUiState.kt`, `ui/screens/UpdateSheet.kt`, `ui/screens/SyncSheet.kt`, `res/values/strings.xml`.
- New discovery component in the app, using ConnectivityManager/LinkProperties and HTTP probes on port 8080.
- Server: `update-server/server.py`, `update-server/sync_server.py` (`server_state` `server_id`, `/discover`, pairing response identity).
- Tests: update/sync UI and ViewModel tests, new discovery tests, server tests in `update-server/test_server.py` and `update-server/test_sync_server.py`.
- Docs: `update-server/README.md` address instructions replaced by discovery/network guidance.
