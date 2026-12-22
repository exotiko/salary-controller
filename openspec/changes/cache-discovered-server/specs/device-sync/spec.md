# Spec Delta

## ADDED Requirements

### Requirement: Reuse the remembered sync server address with identity validation
The app SHALL store the base URL of the discovered sync server with its pinned server ID and SHALL try that remembered address before scanning the Wi-Fi subnet for sync and pairing-code requests. Before sending a device token, salary data, or receipt files, the app SHALL verify through the server's discovery identity that the remembered address still reports the pinned server ID.

#### Scenario: Remembered address reports the pinned identity
- **WHEN** a paired phone syncs or requests a pairing code while on Wi-Fi and the remembered URL answers discovery with the pinned server ID
- **THEN** the app continues against that remembered URL without running a subnet sweep

#### Scenario: Remembered address is unreachable or reports a different identity
- **WHEN** the remembered URL cannot be reached or reports a different server ID
- **THEN** the app sends no token or salary data to it, runs discovery on the current Wi-Fi, stores the matching server's new URL, and continues; if no matching server answers it reports that the paired server was not found

#### Scenario: Authenticated rejection does not trigger discovery
- **WHEN** the remembered address reports the pinned server ID and the sync request is rejected with HTTP 401
- **THEN** the app reports the authentication or pairing failure and does not run a subnet sweep

#### Scenario: Server address changes on the same Wi-Fi
- **WHEN** the paired sync server receives a new local IP address
- **THEN** the remembered address check fails, discovery finds the same server ID at the new address, the stored URL is replaced, and sync continues

#### Scenario: Not connected to Wi-Fi
- **WHEN** the phone is not connected to Wi-Fi
- **THEN** the app does not contact the remembered address or run discovery and sends no sync data

### Requirement: Try the remembered address when pairing a new phone
When an unpaired phone has a remembered local server URL, the app SHALL try pairing at that address before scanning the Wi-Fi subnet.

#### Scenario: Remembered server accepts the pairing code
- **WHEN** an unpaired phone on Wi-Fi submits a valid pairing code and the remembered server accepts it with a valid server ID
- **THEN** the phone stores the token, pins that server ID, and updates the remembered URL without running subnet discovery

#### Scenario: Remembered server is unreachable
- **WHEN** the remembered server cannot be reached
- **THEN** the app runs discovery on the current Wi-Fi, tries the pairing code against discovered servers, and stores and pins the server that accepts it

#### Scenario: Remembered server rejects the code
- **WHEN** the remembered server returns a pairing rejection
- **THEN** the app tries discovered servers before reporting an invalid pairing code, and stores no token unless a server accepts

#### Scenario: No remembered address yet
- **WHEN** an unpaired phone has no remembered server URL
- **THEN** the app discovers the local server on the current Wi-Fi before pairing
