# Spec Delta

## ADDED Requirements

### Requirement: Reuse the remembered update server address
The app SHALL store the base URL of a discovered update server and SHALL try that remembered URL before scanning the Wi-Fi subnet for later update checks. The remembered URL SHALL only be used while connected to Wi-Fi and SHALL be replaced after a successful rediscovery.

#### Scenario: Remembered address answers the update check
- **WHEN** the user requests an update check while on Wi-Fi and the remembered server URL returns valid `latest.json` metadata
- **THEN** the app performs the check against that remembered URL without running subnet discovery and uses the same URL for the APK download

#### Scenario: Remembered address is unreachable
- **WHEN** the remembered server URL times out or refuses the connection
- **THEN** the app runs discovery on the current Wi-Fi, stores the discovered URL, and retries the update check there

#### Scenario: Remembered address returns invalid metadata
- **WHEN** the remembered URL responds with invalid metadata or an HTTP error
- **THEN** the app treats the address as stale, runs discovery, stores the replacement URL, and retries; if no server is found it reports the failure without affecting salary data or reminders

#### Scenario: No remembered address yet
- **WHEN** the user requests an update check before any server URL has been remembered
- **THEN** the app runs discovery on the current Wi-Fi, stores the discovered URL, and uses it for the check

#### Scenario: Phone changes Wi-Fi networks
- **WHEN** the phone is on a different network and the remembered URL cannot serve valid metadata
- **THEN** the app runs discovery on the current Wi-Fi instead of continuing to use the stale address

#### Scenario: Not connected to Wi-Fi
- **WHEN** the phone is not connected to Wi-Fi
- **THEN** the app does not contact the remembered URL or run discovery and reports that no local server was found
