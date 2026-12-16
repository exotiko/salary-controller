# Tasks

## 1. Manifest, provider and app version

- [x] 1.1 Add `INTERNET`, `ACCESS_NETWORK_STATE`, and `REQUEST_INSTALL_PACKAGES` permissions, enable cleartext LAN traffic, and register a read-only update provider in `app/src/main/AndroidManifest.xml`; verify the manifest merges and the app builds.
- [x] 1.2 Implement `UpdateProvider` serving only the verified cached update APK at a fixed content URI with read-only access and grant-URI permissions; verify tests reject unknown paths and accept the cached APK URI.
- [x] 1.3 Bump `versionCode` to 2 and `versionName` to `1.1.0` in `app/build.gradle`; verify `assembleDebug` succeeds and the produced APK reports versionCode 2.

## 2. Saved local server address and validation

- [x] 2.1 Implement update settings persisted in a dedicated `SharedPreferences` file and verify a Robolectric test saves and reloads the address without touching the salary database.
- [x] 2.2 Implement server-address normalization and LAN-only validation (private IPv4/IPv6, loopback, `localhost`, `.local`, valid port; reject public hosts, malformed URLs, userinfo/query/fragment); verify unit tests cover accepted and rejected addresses.

## 3. Update metadata, download and verification

- [x] 3.1 Implement strict `latest.json` parsing (version code/name, safe APK filename, 64-char SHA-256, optional size/notes) and version comparison; verify unit tests cover valid metadata, malformed JSON, path traversal filenames, and same/older version handling.
- [x] 3.2 Implement background `HttpURLConnection` manifest fetch and APK download to app cache with timeouts, size cap/optional size check, streaming SHA-256 verification, package-name check, and strictly-higher versionCode check; verify tests cover valid download and rejected corrupt/mismatched downloads.
- [x] 3.3 Verify verified APKs are handed to Android via `UpdateProvider` and the package-installer intent, with `canRequestPackageInstalls()` handling that opens the unknown-sources setting when permission is missing; verify Robolectric tests/observable behavior cover both branches.

## 4. Manual update UI

- [x] 4.1 Add an `Atualizar app` action and dialog to `MainActivity` with saved server address field, save/check actions, progress state, available-version/notes display, up-to-date/error messages, and a `Baixar e instalar` action; verify no network request occurs on launch or without pressing the manual action.
- [x] 4.2 Wire update checks/downloads to a background executor with UI-thread callbacks and duplicate-action guard, cleanup on destroy, and safe error reporting; verify the app remains responsive and existing salary features work when the server is unreachable.

## 5. Bundled local update server

- [x] 5.1 Implement `update-server/server.py` with Python standard library only: CLI flags `--apk`, `--version-code`, `--version-name`, `--notes`, `--port`, `--bind`; compute SHA-256; serve `GET /latest.json` and `GET /<apkFile>` with no directory listing; verify with `update-server/test_server.py` unit tests over a temp APK.
- [x] 5.2 Document running the server on Windows (firewall Private profile only, LAN IP, emulator `10.0.2.2`, no router port forwarding, WSL caveat) in `update-server/README.md`; verify the documented command starts and serves the expected manifest locally.

## 6. Privacy and user documentation

- [x] 6.1 Update `README.md` with the manual local update workflow, server address format, verification/install behavior, same-key/versionCode publishing requirements, LAN-only/privacy wording, and Windows server setup; verify the documented behavior matches the app.
- [x] 6.2 Confirm the OpenSpec specs and docs clearly state that update checks contact only the configured local server and send no salary or receipt data; verify `openspec validate local-app-updates --strict` passes.

## 7. Integration verification

- [x] 7.1 Run the full Java/Kotlin unit test suite, Python server tests, and `assembleDebug`; verify all pass with zero failures.
- [x] 7.2 On the emulator with existing versionCode 1 data, start the Windows host server serving the new versionCode 2 APK, save `http://10.0.2.2:<port>` in the app, run a manual check, download/verify, and install the update through Android's installer; verify the app reports 1.1.0 and the existing profile, installments, absence, received amount, and receipt are preserved.

## Workflow follow-up

- Archive `local-app-updates` after implementation and verification are complete.
