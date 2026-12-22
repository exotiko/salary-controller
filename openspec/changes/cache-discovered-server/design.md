# Design

## Context

See `proposal.md` for motivation and the two spec deltas for behavior.

Current state after `discover-local-server`:

- `LocalServerDiscovery` probes `GET /discover` over HTTP in 16-host batches on port 8080, after trying legacy saved-address hints. It exposes `findFirst()`, `findAll()`, `validateCached(url, serverId)`, and `findPinned(serverId, cachedUrl)`.
- `SyncSettings` persists `cached_server_url` in `app_sync`, and `SyncManager.resolvePinnedServer()` calls `findPinned(pinnedId, cachedUrl)`. `findPinned` validates the cached URL with `GET /discover` (one request, not a subnet sweep) and sweeps only if it fails or the server ID differs.
- `SalaryViewModel.checkForUpdate()` calls `serverDiscovery.findFirst()` every time; no update URL is remembered outside the in-memory `availableUpdateBaseUrl`.
- `SyncManager.pair()` calls `serverDiscovery.findAll()` and tries the code against discovered servers; it saves the accepting URL and server ID in `SyncSettings`.
- The bundled server already provides `/discover` (service, protocol, serverId), `/latest.json`, `/sync/pair`, and the authenticated `/sync/pairing-code`; no server changes are needed.

Constraints: no new dependencies, app works offline, discovery/sync only on Wi-Fi, all candidates validated with `ServerAddress`, sync data only leaves the phone for the server whose `serverId` matches the pinned ID.

## Goals / Non-Goals

**Goals:**

- One persisted "remembered server" (`baseUrl` + `serverId` when known) shared across update checks, pairing, sync, and pairing-code requests.
- Direct requests against the remembered URL; full subnet discovery only on cache miss, unreachable cached URL, or wrong server identity.
- Preserve paired-server identity validation and avoid rediscovery on auth failures.
- Keep stale-cache fallback latency small and migrate existing saved sync URLs.

**Non-Goals:**

- Server protocol/endpoint changes.
- Cross-network, guest-Wi-Fi, or mobile-data discovery.
- Multiple remembered servers, per-SSID caches, or background LAN monitoring.
- Removing the identity check for paired sync (confirmed: keep it).

## Decisions

### 1. Shared persisted cache: `KnownServerCache`

Add `discovery/KnownServerCache.kt` backed by SharedPreferences (for example `app_server_cache`) storing:

- `base_url`: normalized `http://<local-ip>:8080` of the last valid discovered server
- `server_id`: the `serverId` observed with that URL, when discovery supplied it

Rules:

- Read validates the stored URL through `ServerAddress.normalizeAndValidate`; blank/invalid/non-local values are ignored.
- Write only validated discovered URLs and non-blank server IDs.
- The cache is used only while `isOnWifi()` is true.
- It is global (one last server), not per SSID; on a different network the cached attempt fails and triggers discovery.
- `SyncSettings` stops being the owner of `cached_server_url`. On first read, migrate a legacy `app_sync.cached_server_url` into the shared cache when the shared cache is empty; keep legacy hints as a final fallback.
- `forgetServer()` clears the remembered URL/server ID along with the pairing, preserving local salary data and trusted Wi-Fi.

Where writes happen: any successful cached or discovered resolution in update check, pairing, sync, or pairing-code request saves the current base URL and server ID. A failed cached attempt leaves the old cache until rediscovery produces a replacement; a successful rediscovery overwrites it immediately.

### 2. Cached-first update check

`SalaryViewModel.checkForUpdate()`:

```text
not on Wi-Fi -> report Wi-Fi required (no cache read/request)
cached URL present?
  -> GET /latest.json directly with a bounded short timeout
       success + valid manifest -> use it; keep same URL for download
       failure / invalid metadata -> run findFirst() discovery
  -> no cached URL -> run findFirst() discovery
discovery found server -> save {baseUrl, serverId} -> GET /latest.json there
discovery not found -> report no server found
```

- The manifest request against the cached URL does not call `/discover` first; update traffic has no credentials and the APK still passes checksum, package, version, and signing-key verification.
- Use a short connect/read timeout for the manifest request (about 1.5 s / 2 s) so an unreachable cached address only adds a small delay before discovery; APK download keeps the longer download timeouts.
- `availableUpdateBaseUrl` remains the base URL of the manifest that succeeded, so download continues from the same server.
- Add a short-timeout overload/parameter to `UpdateClient.fetchManifest` (default existing behavior unchanged for tests/callers).

### 3. Paired sync keeps the `/discover` identity check, not the sweep

`SyncManager.resolvePinnedServer()`:

```text
remembered URL + pinned server ID?
  -> validateCached(url, pinnedId)  // one GET /discover
       matches -> use URL (save cache) -> send sync/pairing-code request directly
       fails / different serverId -> discovery sweep for pinnedId WITHOUT
                                    re-validating the failed cache entry
  -> matching server found -> save new URL + serverId -> continue
  -> none -> "paired server not found"
```

- The `/discover` validation is retained to preserve the device-sync boundary: a DHCP-reassigned IP belonging to another server must not receive the device token or salary data.
- Avoid probing the cached URL twice: after `validateCached` fails, call discovery in sweep mode with no cached URL (for example `findPinned(pinnedId, null)` or a dedicated `findPinnedExcludingCache`), so stale-cache penalty is bounded by one 1.5 s/2 s probe plus sweep.
- HTTP 401 from the subsequent sync/pairing-code request is an authentication/pairing failure; `SyncManager` must not retry discovery or change the cached URL for it.
- Background `SyncWorker` constructs `SyncManager` with the same shared cache, so it gets cached-first behavior across process/worker runs.

### 4. Cached-first pairing for a new phone

`SyncManager.pair()`:

- If the phone is on Wi-Fi and has a remembered URL, try `POST /sync/pair` at that URL first, with a bounded connect timeout so a stale address does not stall for the long default timeout.
- Accept only a response with a non-blank `serverId`; if the cache already has a server ID, require the response to match it. On success: save pairing token/device ID, pin `serverId`, and save the remembered URL.
- On network failure, identity mismatch, or a pairing rejection (including invalid code), run `findAll()` discovery and try the code against discovered servers; do not store a token unless one accepts. If none accepts, report the last pairing error.
- If no cached URL exists, discover first as today.
- Pairing sends no salary data before auth; trying the code against cached/discovered LAN servers matches the existing pairing behavior.

### 5. Timeouts and failure handling

- Cached update manifest request: short connect/read timeout (about 1.5 s / 2 s).
- Cached sync identity validation: existing `HttpDiscoveryProbe` 1.5 s connect / 2 s read.
- Cached pairing request: short connect timeout for cached attempt; fallback discovery uses existing discovery timeouts.
- Treat only network/HTTP failures, invalid metadata, missing/incorrect server identity, and pairing rejection as cache misses requiring discovery. Do not rediscover on authenticated sync 401 or pairing-code 401 from a server whose identity already matched.

### 6. Version and migration

- Bump `versionCode`/`versionName` in `app/build.gradle` per the app-updates rule (for example 14 / 1.7.6).
- On upgrade, seed `KnownServerCache` from the old `app_sync.cached_server_url` (with the stored pinned server ID) so already paired phones do not lose their remembered URL. Legacy manual URL hints remain a fallback.
- Server remains unchanged; rolling back the app is safe (old app ignores `app_server_cache`, and if the migrated old key was removed it can rediscover).

## Risks / Trade-offs

- **Stale cached IP after DHCP change** -> one failed short request/identity check, then discovery replaces the URL; latency bounded by short cached-attempt timeouts.
- **Cached IP reassigned to a different server** ->
  - paired sync rejects it via `/discover` serverId mismatch before sending token/data;
  - pairing sends only the code and stores no token unless a server accepts;
  - updates receive only metadata (no credentials) and still enforce APK checksum/package/version/signature; invalid metadata triggers discovery.
- **Phone moves to another Wi-Fi** -> cached URL fails or reports wrong identity, discovery runs on current Wi-Fi; no per-network cache needed.
- **Cache writes not flushed before background worker** -> use SharedPreferences in-memory/apply semantics consistent with the rest of the app; writes happen in the same process before follow-up worker scheduling.
- **401 incorrectly triggering sweep** -> explicit rule and tests ensure authenticated rejection returns the error and preserves the cache URL.
- **Multiple servers on LAN** -> pinned sync/hash filtering and cached identity checks still select only the paired/matching server; pairing can still fall back to discovered servers.
