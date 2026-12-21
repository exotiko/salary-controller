# app-updates Specification

## Purpose

Lets the user update the app from a discovered server on the local network without Google Play, while verifying the downloaded APK and preserving local app data.

## Requirements

### Requirement: Configure a local update server address manually
The app SHALL let the user enter and save a local update-server address, and SHALL accept only private/local network hosts (RFC1918 IPv4, loopback, or `.local` hostnames) while rejecting public hosts.

#### Scenario: Save a valid local server address
- **WHEN** the user saves a server address on the local network
- **THEN** the app stores the address locally for later update checks

#### Scenario: Reject a public server address
- **WHEN** the user saves an address that is not a local-network address
- **THEN** the app rejects it with an explanation and does not save it

### Requirement: Check for updates only on manual request
The app SHALL contact the configured update server only when the user explicitly requests an update check, and SHALL NOT check automatically on launch or in the background.

#### Scenario: Manual check finds a newer version
- **WHEN** the user requests an update check and the server reports a higher version code than the installed app
- **THEN** the app shows the available version and release notes with an option to download and install

#### Scenario: Manual check reports current version
- **WHEN** the user requests an update check and the server version code is not higher than the installed app
- **THEN** the app reports that the app is already up to date

#### Scenario: No automatic update checks
- **WHEN** the app starts or runs in the background
- **THEN** it does not contact the update server unless the user requested a check

#### Scenario: Update server unavailable
- **WHEN** the configured server cannot be reached or returns invalid metadata
- **THEN** the app reports the failure without affecting salary data or reminders

### Requirement: Download and verify the update APK
The app SHALL download the update APK to app-private storage and verify its SHA-256 checksum, package name, and higher version code before offering installation; invalid downloads SHALL be rejected.

#### Scenario: Valid update APK downloaded
- **WHEN** the user chooses to download a newer version and the APK matches the server checksum, package name, and version code
- **THEN** the app prepares the verified APK for Android's installer

#### Scenario: Corrupted or mismatched APK
- **WHEN** the downloaded APK checksum, package name, or version code does not match the expected update
- **THEN** the app discards the download, reports the problem, and does not launch installation

### Requirement: Install updates through the Android package installer
The app SHALL hand a verified update APK to the Android package installer for user confirmation, SHALL request the unknown-sources install permission when needed, and SHALL rely on Android's same-signing-key check to preserve existing app data.

#### Scenario: User installs a verified update
- **WHEN** the verified APK is handed to the Android installer and the user confirms installation
- **THEN** Android updates the app while keeping its stored salary data and receipts

#### Scenario: Install permission is missing
- **WHEN** the app is not yet allowed to install unknown apps
- **THEN** the app directs the user to the system setting before starting installation

#### Scenario: APK signed with a different key
- **WHEN** the downloaded APK is not signed with the installed app's signing key
- **THEN** Android rejects the update and the existing app remains installed

### Requirement: Keep update traffic on the local network
The app SHALL use network access only for the configured local update server and SHALL preserve offline use of salary, calendar, absence, reminder, and receipt features.

#### Scenario: Device has no local network or no server
- **WHEN** the device is offline or the local update server is unreachable
- **THEN** all salary, calendar, reminder, and receipt features continue to work offline

### Requirement: Provide a bundled local update server
The repository SHALL include a Python standard-library update server that serves `latest.json` and an APK from a local directory on a chosen port, computes the APK SHA-256, and exposes the server only on the local network.

#### Scenario: Start the bundled server on Windows
- **WHEN** the user runs the update server script with an APK path, version code, version name, and port
- **THEN** the server listens on the LAN and serves `latest.json` containing version code, version name, APK file name, and SHA-256 alongside the APK download

#### Scenario: Server serves update metadata contract
- **WHEN** the app requests `<baseUrl>/latest.json` from the running server
- **THEN** the response contains the version code, version name, APK file name, SHA-256, and optional release notes expected by the app

### Requirement: Bump the app version for every app change
Every change to the app's code or behavior SHALL increment `versionCode` above the previously delivered value and update `versionName` in `app/build.gradle`, so the changed build is treated as a newer update and never reuses a version code.

#### Scenario: App change increments the version
- **WHEN** any app code, behavior, or UI change is made
- **THEN** `app/build.gradle` specifies a `versionCode` higher than the previously delivered version and a matching new `versionName`

#### Scenario: Built APK reports the bumped version
- **WHEN** the debug or release APK is built after an app change
- **THEN** the APK package version code and name match the bumped values in `app/build.gradle`

#### Scenario: Update server advertises the bumped build
- **WHEN** the bundled update server serves the APK built after an app change
- **THEN** `latest.json` reports the same `versionCode` and `versionName` as the built APK
