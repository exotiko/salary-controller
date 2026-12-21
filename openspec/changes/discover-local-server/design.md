# Design

## Context

See `proposal.md` for motivation and the two spec deltas for required behavior.

Current constraints in the codebase:

- `UpdateSettings` stores `server_url` in `app_updates` prefs and defaults to the hardcoded `http://192.168.15.3:8080`. `SyncSettings` stores its own `server_url` in `app_sync` prefs and falls back to the update value. Both `UpdateSheet` and `SyncSheet` expose a text field plus "Salvar endereço".
- The update and sync features use the same Python standard-library server process (`update-server/server.py` + `sync_server.py`): `GET /latest.json`, `GET /<apk>`, and authenticated `/sync/*` endpoints on one port (default 8080). `SyncService` opens a SQLite database with a `server_state` key/value table.
- `ServerAddress` already validates private/local network addresses. It is kept as defense-in-depth validation of discovered URLs.
- Automatic sync is gated on the trusted Wi-Fi check (`TrustedWifiManager`) from `SyncTriggerManager` and the periodic `SyncWorker`; manual sync bypasses trust verification but still has to reach a local server. Updates are manual-only.
- The bundled server must keep using only the Python standard library. `minSdk 26`, `targetSdk 35`; emulator reaches the host server at `10.0.2.2:8080` inside its `10.0.2.0/24` subnet.

## Goals / Non-Goals

**Goals:**

- Zero-configuration local server discovery on the phone's current Wi-Fi IPv4 network, fixed port 8080, no manually entered address.
- Stable server identity, pinned after pairing for sync, with an explicit forget/re-pair path.
- Keep all sync data on the local trusted Wi-Fi and preserve update/APK verification behavior.
- Keep the server standard-library-only with one firewall port and no new app dependencies.

**Non-Goals:**

- Remote/internet access, VPN, or cross-network sync.
- UDP broadcast, mDNS/NSD, IPv6 discovery, or custom discovery ports.
- Cryptographic transport security (TLS) or a new pairing protocol beyond adding the server identity.
- Automatic update checks.

## Decisions

### 1. Discovery by HTTP sweep of the current /24 on port 8080

The app checks that the active network has Wi-Fi transport, reads the phone's IPv4 address and prefix length from `LinkProperties`, and probes `GET http://<candidate>:8080/discover` directly over HTTP in small batches (16 hosts at a time). Candidate hosts are always the phone's local `/24`, regardless of the reported prefix length: some devices report `/30`-`/32` masks even though the LAN server is reachable through the same local `/24`, which would otherwise leave no useful candidates. Link-local APIPA addresses are not used for discovery.

- No bulk TCP port pre-scan: opening hundreds of connections at once was hiding reachable servers on real phones. Each batch uses bounded concurrent HTTP probes (about 16), connect/read timeouts (1500 ms / 2000 ms), no redirects, and no retries.
- Before sweeping the `/24`, discovery probes any server URL saved by the old manual-address UI (`app_updates`/`app_sync` `server_url`) as a local-network hint, validated with `ServerAddress`, so upgraded phones find their existing server immediately even when scan quirks occur.
- Update checks stop after the first valid server; pinned sync stops after a responder with the pinned `serverId` answers; pairing still collects valid responders across batches.
- Responses must be valid JSON with an exact service marker (`service = "salary-controller"`), a supported integer protocol version, and a non-empty `serverId`. The resulting `http://<ip>:8080` is passed through `ServerAddress.normalizeAndValidate`.
- All valid responders are collected and deduplicated by `serverId`; hosts that do not return a valid identity are ignored.
- No sweep happens on mobile data or without Wi-Fi transport. Update checks run discovery only on manual request. Sync resolves/discover only after the existing trusted Wi-Fi gate for automatic sync, or on explicit manual sync while on Wi-Fi.
- New app component, e.g. `discovery/LocalServerDiscovery.kt`: pure subnet/response logic separated from Android connectivity access so it can be unit-tested; responses carry `DiscoveredServer(baseUrl, serverId, protocol)`.

Alternatives considered:

- **UDP broadcast probe:** faster when it works, but routers/APs often filter broadcast, it needs `MulticastLock`, a second firewall rule/port, and does not reach the emulator host. Rejected.
- **mDNS via `NsdManager`:** platform-native, but Python stdlib has no mDNS advertiser; it would add a non-stdlib dependency or custom responder and is unreliable on the emulator. Rejected.
- **Keep manual entry as fallback:** contradicts the goal and keeps the DHCP/typo failure modes. Rejected.

### 2. Server identity and `/discover` contract

Add an unauthenticated `GET /discover` endpoint next to `latest.json`:

```json
{ "service": "salary-controller", "protocol": 1, "serverId": "<uuid>" }
```

It exposes no salary data and no filesystem paths. `serverId` is generated once with `uuid4()` and stored in `server_state` under `server_id` during schema init (`INSERT OR IGNORE`), so it survives restarts and copies/restores of `update-server/data/`. `/sync/pair` also returns `serverId`; the client requires it to match the discovered identity before storing a pairing.

The server keeps its `--port` option for tests and advanced use, but defaults to and is documented at 8080; only 8080 is discoverable by the app.

### 3. Server resolution and pinning

`SyncSettings` drops `server_url` and gains `paired_server_id` plus a cached discovered URL. `SyncManager` no longer reads a URL from settings; it receives a resolver backed by `LocalServerDiscovery`.

Resolution rules:

- **Paired phone with pinned ID:** first validate the cached URL by requesting `/discover`; if it responds with the pinned `serverId`, use it (fast path, no sweep). Otherwise sweep the subnet and accept only a valid responder whose `serverId` matches. If none matches, fail with "paired server not found" and send no token or data.
- **Unpaired pairing:** sweep the subnet and try the entered pairing code against discovered valid servers until one issues a token. Store the token, device ID, and the accepting server's `serverId`; never mix identity from one responder with a token from another.
- **Legacy paired install (token exists, no pinned ID):** sweep and try an authenticated request against discovered valid servers; the server that accepts the token is the paired server, and its `serverId` is bound. The token is only persisted as pinned after an authenticated response succeeds.
- **Updates:** each manual check runs discovery, picks a valid discovered server (deterministic order if several), fetches the manifest, and keeps that same base URL in the ViewModel for the APK download. No address is persisted for updates.

### 4. Forget server flow and UI

- `SyncManager.forgetServer()` / `SyncSettings.clearPairing()` clears token, device ID, pinned server ID, and cached URL, keeps local salary data and trusted Wi-Fi entries, and returns the UI to the pairing state. The server-side hashed device entry remains until revoked on the server (existing manual revocation stays documented).
- `SyncSheet`: remove the server URL field/save button; show the server ID (short form) when paired, add a "Desparear" action with confirmation, keep pairing code input for unpaired state, show discovery/not-found states in status text.
- `UpdateSheet`: remove the server URL field/save button; "Verificar atualização" performs discovery and check; status reports searching, not found, or result.
- Update and sync error/status strings are in Portuguese to match the existing `strings.xml`; remove obsolete address strings.

### 5. Show a pairing code from a paired phone

Add an authenticated `POST /sync/pairing-code` endpoint (device token required). It rotates the active code via the existing `SyncService.new_pairing_code()`, returns `{"code": "123456", "expiresInSeconds": 600}`, and also prints the new code to the server console. Requesting a code replaces any previous active code; unpaired/revoked requests get 401. The existing single-use and 10-minute expiry rules are unchanged.

On the app side, `SyncClient.requestPairingCode(token)` calls the endpoint through the same resolved pinned server as sync; `SyncManager.requestPairingCode()` returns the code and validity. `SyncUiState` holds the displayed code and validity while the sheet is open; `SyncSheet` shows a "Mostrar código para adicionar outro celular" action when paired and renders the 6-digit code prominently with its validity period. The displayed code is cleared when the sheet closes, the server is forgotten, or the code expires locally; errors (including revoked token) show a failure message and no code. Alternatives considered: restarting the server for a new console code (current, breaks "add another phone" convenience) and an unauthenticated code endpoint (rejected: any LAN device could pair itself).

### 6. Settings and migration

- Remove `UpdateSettings` server URL methods/default (and the hardcoded `192.168.15.3`), remove `SyncSettings` `server_url` prefs and fallback to `UpdateSettings`. Old pref keys can be ignored/cleared once on upgrade.
- Adding `server_id` to an existing `sync.sqlite3` generates a fresh ID once on first server start; backups/copies made after that keep it. A phone that had already pinned a different ID must forget and re-pair; legacy paired phones without a pinned ID bind on first successful authenticated sync.
- Update `update-server/README.md`: `/discover`, startup server ID, port 8080 requirement for discovery, moving/restoring the data directory to keep identity, and the unpair/re-pair path for a new server or new network. Keep the note that the phone and server must be on the same Wi-Fi.

## Risks / Trade-offs

- **Sweep latency and failed discovery** → cap at 253 probes, bounded concurrency, short timeouts; cache/validate the last URL for sync fast path; never sweep continuously.
- **Networks wider than /24** → only the phone's /24 is scanned; a server outside that /24 on a large flat network will not be found. Error message and README state same-Wi-Fi/same-subnet requirement.
- **AP/client isolation or guest Wi-Fi blocks phone-to-PC traffic** → discovery reports not found; README documents disabling isolation or using home Wi-Fi.
- **Multiple servers answering** → pairing tries the code across valid responders and stores the accepting one's identity; sync filters strictly by pinned ID; updates choose deterministically.
- **Spoofed identity on the LAN** → `serverId` is an identity pin, not a secret; it prevents silently switching to a different legitimate server, while the pair-code token and trusted-Wi-Fi boundary remain the protection. TLS is out of scope.
- **Server without `/discover` (older server)** → not discoverable; new app requires updated server, while the server update remains backwards compatible with the old app.
- **Unpair does not revoke server token** → local forget clears the phone only; existing manual revocation on the server remains available.
- **Android local-network permission policy changes** → Android connectivity/probing is isolated in the discovery component so a permission gate can be added without touching feature flows.

## Migration Plan

1. Update the server first: add `server_id` and `/discover` (backwards compatible; existing endpoints unchanged).
2. Ship the app update: manual address UI/prefs removed; legacy paired phones keep their token and bind `serverId` on the first successful sync; update checks start using discovery.
3. Rollback: old app/server remain compatible with the data directory (the extra `server_state` row is ignored by old code); returning to the old app requires re-entering the server address manually as before.
4. Restoring to a new machine: copy the whole `update-server/data/` directory to preserve the server ID, device tokens, and receipts; run on port 8080 on the same Wi-Fi.
