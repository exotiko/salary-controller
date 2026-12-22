# Tasks

## 1. Remembered server cache

- [x] 1.1 Create `app/src/main/kotlin/br/com/salarycontroller/discovery/KnownServerCache.kt` backed by SharedPreferences (`app_server_cache`) storing a validated local `base_url` and optional `server_id`, ignoring invalid/blank/non-local entries, seeding from legacy `app_sync.cached_server_url` + pinned ID when empty, and supporting clear; verify Robolectric tests cover save/read/invalid/clear and legacy seeding
- [x] 1.2 Move cached-server ownership out of `SyncSettings` into `KnownServerCache`, wire the cache into `SyncManager`, `SyncWorker`, and `SalaryViewModel` construction, and keep legacy saved-address hints as discovery fallback; verify settings, sync manager, trigger, and ViewModel test setups clear the new preference and existing tests pass

## 2. Cached-first update check

- [x] 2.1 Add bounded-timeout manifest fetching to `UpdateClient`/`UpdateManager`/`UpdateOperations` (short cached-attempt timeout while keeping existing download timeouts); verify `UpdateClientTest` covers default manifest fetch, timeout behavior for a delayed server, and existing download verification still passes
- [x] 2.2 Implement cached-first `SalaryViewModel.checkForUpdate()`: try `latest.json` directly on the remembered URL under Wi-Fi, rediscover and save/retry on network or invalid-metadata failure, keep `availableUpdateBaseUrl` for download, and make no request when off Wi-Fi; verify ViewModel tests cover cache hit without discovery, cache miss discovery + save, invalid cached metadata rediscovery, discovery failure, and off-Wi-Fi no-request behavior
- [x] 2.3 Document remembered update-server behavior in `update-server/README.md` (remembered URL tried first, bounded retry/discovery on failure); verify the documented behavior matches the app strings and tests

## 3. Cached-first sync, pairing code, and pairing

- [x] 3.1 Update `SyncManager.resolvePinnedServer()` to read the shared remembered URL, validate it once with `/discover` against the pinned server ID, sweep without re-validating the failed cache entry on mismatch/unreachable, save replacement URL/server ID, keep the cached URL on HTTP 401 auth failures, and let background sync reuse it; verify tests cover cache hit (no sweep), unreachable/mismatched cache sweep, moved-server cache update, and 401 no-rediscovery
- [x] 3.2 Implement cached-first `SyncManager.pair()` with bounded cached connect timeout, response `serverId` validation against any remembered server ID, fallback to discovered servers on network failure/identity mismatch/rejection, and cache/pin save on success; verify tests cover remembered pair success without sweep, stale unreachable fallback, rejected cached code fallback to discovered server, and no cached URL case
- [x] 3.3 Clear the shared remembered server cache in `SyncManager.forgetServer()` while preserving local salary data and trusted Wi-Fi entries; verify forget test asserts cache cleared
- [x] 3.4 Update `update-server/README.md` sync and pairing sections for remembered URL, identity validation, and rediscovery fallback; verify documented flow matches tests and UI labels

## 4. Version and verification

- [x] 4.1 Bump `app/build.gradle` to version `1.7.6` / `versionCode 14` (per the app-updates version-bump requirement) and verify the built debug APK reports the bumped version
- [x] 4.2 Run `.\gradlew.bat testDebugUnitTest` and `python -m unittest discover -s update-server -p "test_*.py"`; verify both suites pass, then run `.\gradlew.bat assembleDebug` successfully
- [x] 4.3 Verify cached-first behavior in an automated integration-style check that repeated update requests use the remembered URL without invoking discovery and fallback rediscovers after that URL stops serving; confirm no production callers bypass the shared cache

## Workflow follow-up

- Review and archive the `cache-discovered-server` change after branch review.
- Merge the `cache-discovered-server` branch after verification.
