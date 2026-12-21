# Tasks

## 1. Server identity and discovery endpoint

- [x] 1.1 Persist a stable `server_id` in the `server_state` table during `SyncService` schema init (UUID generated once with `INSERT OR IGNORE`) and expose it for discovery; verify with `update-server/test_sync_server.py` that reopening the same data directory keeps the ID and a new data directory gets a different one
- [x] 1.2 Add `GET /discover` to `update-server/server.py` returning `{"service":"salary-controller","protocol":1,"serverId":"<uuid>"}` without authentication or salary data, and include `serverId` in the `POST /sync/pair` response; verify with `update-server/test_server.py` and `test_sync_server.py` covering response content, absence of salary fields, and pairing identity
- [x] 1.3 Print the server ID at startup and update `update-server/README.md` for port 8080 discovery, `/discover`, preserving identity by copying/restoring the data directory, moving to another network, and forget/re-pair with a new server; verify the documented commands and expected output match the server console output

## 2. App discovery component

- [x] 2.1 Create the discovery component in `app/src/main/kotlin/br/com/salarycontroller/discovery/` with `DiscoveredServer(baseUrl, serverId, protocol)`, strict `/discover` JSON validation, and IPv4 candidate generation that always scans the phone's local `/24` regardless of the reported prefix length (including `/30`-`/32` masks); verify unit tests cover valid/invalid JSON, unsupported protocol, `/24`, `/25`, `/16`, `/30`, and deterministic ordering
- [x] 2.2 Implement direct HTTP probing of candidate hosts on fixed port 8080 in small batches with bounded concurrency, short timeouts, no redirects, early exit on the first valid match for update checks and pinned sync, `ServerAddress.normalizeAndValidate` filtering, deduplication by `serverId`, and Wi-Fi-transport-only access via `ConnectivityManager`/`LinkProperties`; verify unit tests with injected probe/network info prove bounded batch probing, early exit, local-address filtering, and no probing on non-Wi-Fi
- [x] 2.3 Add discovery resolver helpers for finding all servers, validating a cached URL's identity, and filtering by pinned `serverId`; verify discovery tests cover cached identity match, cache pointing to a different server triggering a sweep, pinned match, and pinned mismatch returning no server

## 3. Update flow without manual address

- [x] 3.1 Remove manual update-server address storage and the hardcoded `DEFAULT_SERVER_URL` from `UpdateSettings`, and remove the address field/save action from `UpdateSheet` with obsolete strings; verify no `update_server_label`, `update_save_address`, or `192.168.15.3` references remain and the app compiles
- [x] 3.2 Wire discovery into `SalaryViewModel.checkForUpdate()` and keep the discovered base URL for `installUpdate()`, adding strings/status states for searching and server-not-found; verify ViewModel tests cover discovered newer version, up-to-date version, no server found, non-Wi-Fi, and APK download using the discovered URL
- [x] 3.3 Update update-sheet Compose and ViewModel tests for the discovery flow; verify targeted Gradle unit tests pass

## 4. Sync discovery, pinning, and forget server

- [x] 4.1 Replace `SyncSettings` manual URL storage with `paired_server_id` and a cached discovered URL, remove the fallback to `UpdateSettings`, and make old manual URL preferences unused; verify settings tests cover saving/loading/clearing the identity and cached URL and ignoring the old manual URL
- [x] 4.2 Parse `serverId` from `/sync/pair` in `SyncClient` and implement server resolution in `SyncManager`: pairing tries the code against discovered servers and pins only the accepting server's ID, pinned syncs use the cached URL only after a `/discover` identity match (otherwise sweep and filter by pinned ID), legacy unpinned installs bind after the first authenticated sync, and mismatches send no token or data; verify `SyncManager`/`SyncClient` tests cover all these paths
- [x] 4.3 Add `forgetServer()` through `SyncManager`/`SyncSettings` clearing the token, device ID, pinned server ID, and cached URL while keeping local salary data and trusted Wi-Fi entries, and expose it from the ViewModel; verify tests cover the cleared pairing state and preserved local data and Wi-Fi entries
- [x] 4.4 Wire the resolver into `SyncTriggerManager`, the periodic `SyncWorker`, pairing, and manual sync so automatic sync still runs only after the trusted Wi-Fi gate, manual fallback uses the paired identity, and no sweep happens on mobile data; verify trigger, worker, and ViewModel tests pass with injected fake discovery
- [x] 4.5 Update `SyncSheet` with no address field or save button, a short server ID display when paired, a confirmed "Desparear" action, pairing-code input for the unpaired state, and discovery/not-found status texts and strings; verify Compose and ViewModel tests cover paired/unpaired UI, forgetting the server, and the pinned-mismatch message

## 5. Pairing code for another phone

- [x] 5.1 Add authenticated `POST /sync/pairing-code` to `update-server/server.py` that rotates the active code and returns `{"code":"<6 digits>","expiresInSeconds":<ttl>}`, logs the code to the server console, and rejects requests without a valid device token; verify `update-server/test_server.py` and `test_sync_server.py` cover auth rejection, single active code replacement, expiry/TTL, and pairing with the returned code
- [x] 5.2 Add `requestPairingCode` to `SyncClient`/`SyncManager` over the resolved pinned server and expose it through the ViewModel; verify tests cover a paired server returning a code, revoked/unpaired rejection, and server-not-found failure
- [x] 5.3 Update `SyncUiState`/`SyncSheet`/strings so a paired phone has a "Mostrar código para adicionar outro celular" action that displays the 6-digit code and validity, and clears it on dismiss/unpair/expiry; verify Compose and ViewModel tests cover showing the code, error display, and state clearing
- [x] 5.4 Document showing the pairing code from a paired phone and the `/sync/pairing-code` endpoint in `update-server/README.md`; verify the documented flow matches the app labels and endpoint behavior

## 6. Integration verification

- [x] 6.1 Run `.\gradlew.bat testDebugUnitTest` and `python -m unittest discover -s update-server -p "test_*.py"`; verify both suites pass
- [x] 6.2 Build the debug APK, run the server on port 8080, and verify on the emulator or a physical phone on the same Wi-Fi that update checks discover the server, pairing pins `serverId`, a server with a different ID is ignored, showing a pairing code adds another phone, and forget/re-pair works; record the observed behavior
- [x] 6.3 Search app sources, resources, and README for leftover manual address fields and defaults (`update_server_label`, `sync_server_label`, `Salvar endereço`, `192.168.15.3`); verify only intentional references remain
