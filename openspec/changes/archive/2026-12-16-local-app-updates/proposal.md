# Proposal

## Why

The app is distributed outside Google Play, so users currently have no built-in way to discover and install a newer APK. A manually triggered updater that talks only to a user-configured server on the local network keeps distribution self-contained without cloud accounts or public internet exposure.

## What Changes

- Add a manual update workflow in the app: save a local update-server address, check for a newer version, download the APK, verify its integrity and identity, and hand it to Android's package installer.
- Accept only private/local network server addresses and add the permissions and read-only file provider needed for LAN HTTP downloads and APK installation.
- Include a small Python standard-library update server in the repository that serves `latest.json` and the APK from a folder and computes the APK SHA-256.
- Clarify the privacy rules so update checks contact only the configured local server and never send salary or receipt data.

## Capabilities

### New Capabilities

- `app-updates`: Manual, local-network-only app update checks, APK download/verification, installer handoff, saved server address, and the bundled update server contract.

### Modified Capabilities

- `salary-payments`: Clarify that device-local salary and receipt data is never sent by the update check, which only contacts the configured local update server.

## Impact

- Android manifest: add `INTERNET`, `ACCESS_NETWORK_STATE` and `REQUEST_INSTALL_PACKAGES`, allow LAN cleartext traffic, and register a read-only update provider.
- Android code: add update settings storage, LAN address validation, HTTP manifest/APK download, SHA-256 and package/version verification, installer launch flow, and update UI on the main screen.
- Versioning: each published update must increment `versionCode` and be signed with the same key as the installed app; installing an update preserves existing app data.
- Tooling/docs: add `update-server/` with a Windows-friendly Python server script and document the local update workflow and Windows Firewall/LAN setup.
- No new third-party dependencies are required.
