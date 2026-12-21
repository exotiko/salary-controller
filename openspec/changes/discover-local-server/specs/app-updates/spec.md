# Spec Delta

## ADDED Requirements

### Requirement: Discover the local update server on the current Wi-Fi
The app SHALL find the local update server automatically by searching the phone's current local IPv4 Wi-Fi network on port 8080 and accepting only a host whose discovery response identifies the salary-controller server. The app SHALL NOT require or store a manually entered server address, and SHALL NOT contact public or non-local addresses.

#### Scenario: Server found on current Wi-Fi
- **WHEN** the user requests an update check while connected to Wi-Fi with the server on the same local network
- **THEN** the app discovers the server and uses its discovered address for the check and the subsequent download

#### Scenario: Server not found
- **WHEN** no server on the current Wi-Fi answers discovery with a valid identity
- **THEN** the app reports that no local server was found without affecting salary data or reminders

#### Scenario: Non-server host ignored
- **WHEN** a host on the Wi-Fi answers but does not return a valid discovery identity
- **THEN** the app ignores it and keeps searching

#### Scenario: Not on Wi-Fi
- **WHEN** the phone is not connected to Wi-Fi, such as on mobile data
- **THEN** the app does not search the network and reports that no local server was found

#### Scenario: Server address changes
- **WHEN** the server receives a new local IP address on the same Wi-Fi
- **THEN** a later update check finds it again without the user changing any setting

#### Scenario: Reject non-local candidate
- **WHEN** a discovered candidate is not a local-network address
- **THEN** the app discards it and never contacts it

## MODIFIED Requirements

### Requirement: Check for updates only on manual request
The app SHALL search for and contact the local update server only when the user explicitly requests an update check, and SHALL NOT check automatically on launch or in the background.

#### Scenario: Manual check finds a newer version
- **WHEN** the user requests an update check and the discovered server reports a higher version code than the installed app
- **THEN** the app shows the available version and release notes with an option to download and install

#### Scenario: Manual check reports current version
- **WHEN** the user requests an update check and the discovered server version code is not higher than the installed app
- **THEN** the app reports that the app is already up to date

#### Scenario: No automatic update checks
- **WHEN** the app starts or runs in the background
- **THEN** it does not search for or contact the update server unless the user requested a check

#### Scenario: Update server unavailable
- **WHEN** no update server is discovered or the discovered server returns invalid metadata
- **THEN** the app reports the failure without affecting salary data or reminders

### Requirement: Keep update traffic on the local network
The app SHALL use network access for updates only to discover and contact the local update server on the current Wi-Fi and SHALL preserve offline use of salary, calendar, absence, reminder, and receipt features.

#### Scenario: Device has no local network or no server
- **WHEN** the device is offline, on mobile data, or the local update server is unreachable
- **THEN** all salary, calendar, reminder, and receipt features continue to work offline

#### Scenario: Discovery stays inside the current network
- **WHEN** the user requests an update check while connected to Wi-Fi
- **THEN** the app contacts only hosts in the phone's current local IPv4 subnet on port 8080 for discovery

### Requirement: Provide a bundled local update server
The repository SHALL include a Python standard-library update server that listens on port 8080 by default, serves `latest.json` and an APK from a local directory, computes the APK SHA-256, and exposes a discovery endpoint returning a service identifier, protocol version, and stable server ID.

#### Scenario: Start the bundled server on Windows
- **WHEN** the user runs the update server script with an APK path, version code, and version name
- **THEN** the server listens on the LAN on port 8080, prints its server identity and pairing code, and serves `latest.json` containing version code, version name, APK file name, and SHA-256 alongside the APK download

#### Scenario: Server serves update metadata contract
- **WHEN** the app requests `<baseUrl>/latest.json` from the running server
- **THEN** the response contains the version code, version name, APK file name, SHA-256, and optional release notes expected by the app

#### Scenario: Server exposes discovery identity
- **WHEN** the app requests `GET /discover` from the running server
- **THEN** the server returns JSON identifying the salary-controller service, the discovery protocol version, and a server ID that stays the same across restarts and copies of the same data directory

## REMOVED Requirements

### Requirement: Configure a local update server address manually
**Reason**: Update checks now find the local update server automatically on the current Wi-Fi; the manual address field, saved address, and hardcoded default are removed.
**Migration**: No user action is required. Previously saved update-server addresses are no longer used; the app locates the bundled server on port 8080 of the current Wi-Fi network.
