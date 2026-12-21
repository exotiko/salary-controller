# Spec Delta

## ADDED Requirements

### Requirement: Discover the local sync server on the current Wi-Fi
The app SHALL locate the paired sync server automatically by searching the phone's current local IPv4 Wi-Fi network on port 8080 and accepting only a host whose discovery response identifies the salary-controller server. The app SHALL NOT require or store a manually entered server address.

#### Scenario: Server found on the current Wi-Fi
- **WHEN** the phone is on Wi-Fi with the sync server on the same local network and needs to pair or sync
- **THEN** the app discovers the server address and continues using it for that operation

#### Scenario: No server found
- **WHEN** no host on the current Wi-Fi returns a valid discovery identity
- **THEN** the app reports that the server was not found and keeps pending changes local

#### Scenario: Not on Wi-Fi
- **WHEN** the phone is on mobile data or has no Wi-Fi connection
- **THEN** the app performs no discovery sweep and sends no sync data

#### Scenario: Sync server address changes
- **WHEN** the sync server receives a new local IP address on the same Wi-Fi
- **THEN** the app discovers the new address on the next pairing or sync attempt

#### Scenario: Non-server host ignored
- **WHEN** a host on the Wi-Fi answers without a valid discovery identity
- **THEN** the app ignores it and keeps searching

### Requirement: Bind a paired phone to the discovered server identity
The app SHALL store the stable server ID reported by discovery when pairing and SHALL sync only with a discovered server that reports the same ID. A phone SHALL ignore other servers on the network and SHALL provide an explicit action to forget the paired server and its token so another server can be paired.

#### Scenario: Pairing pins the server identity
- **WHEN** the user pairs with a discovered server using a valid pairing code
- **THEN** the phone stores the issued device token and that server's ID

#### Scenario: Different server ignored
- **WHEN** a pinned phone discovers a server whose ID differs from its stored server ID
- **THEN** the app sends no device token, salary data, or receipt files and reports that the paired server was not found

#### Scenario: Forget paired server
- **WHEN** the user chooses to forget the paired server
- **THEN** the app clears the stored device token, pinned server ID, and cached server address without deleting local salary data, and returns to pairing

#### Scenario: Pair a new server
- **WHEN** the user forgets the old server, is on the new server's Wi-Fi, discovers it, and enters its valid pairing code
- **THEN** the app stores and pins the new server's ID

#### Scenario: Server moved or restored
- **WHEN** the same server data directory is moved or restored to another machine or network and the phone is on that Wi-Fi
- **THEN** discovery reports the same server ID and the paired phone accepts it

#### Scenario: Existing pairing binds on first successful sync
- **WHEN** a phone paired by an earlier version without a stored server ID completes its first authenticated sync with the discovered server
- **THEN** the app stores that server's ID

### Requirement: Show a pairing code from a paired phone to add another phone
The app SHALL let an already paired phone request a fresh one-time pairing code from its paired server and display it for entering on another phone. The server SHALL issue the code only to an authenticated paired device, replace any previous active code, and keep the code single-use and expiring.

#### Scenario: Paired phone shows a code for another device
- **WHEN** the user on a paired phone chooses to add another phone and the server accepts the authenticated request
- **THEN** the server returns a fresh 6-digit code with its validity, the app displays it, and any previously shown code no longer pairs

#### Scenario: Add another phone with the shown code
- **WHEN** another phone on the same Wi-Fi discovers the server and enters the displayed code before it expires
- **THEN** the server issues a device token and the new phone is treated as paired

#### Scenario: Unpaired or revoked phone cannot show a code
- **WHEN** a request for a new pairing code has no valid device token
- **THEN** the server rejects the request and generates no code

#### Scenario: Shown code is single-use
- **WHEN** the displayed code has been used or has expired
- **THEN** it cannot be used to pair another phone

## MODIFIED Requirements

### Requirement: Pair phones with a trusted LAN sync server
The app SHALL pair a phone with the discovered LAN sync server using a one-time pairing code and SHALL authenticate every sync request with a device token issued by that server. Unpaired or revoked devices SHALL NOT read or write shared data.

#### Scenario: Pair a new phone
- **WHEN** the user on the same Wi-Fi discovers the server and enters the valid pairing code shown by the server on an unpaired phone
- **THEN** the server issues a device token, the phone stores the token and server ID, and the phone is treated as paired

#### Scenario: Reject an invalid pairing code
- **WHEN** the user enters an invalid or expired pairing code
- **THEN** pairing is rejected, no device token is issued, and no shared data is accessed

#### Scenario: Reject an unpaired request
- **WHEN** an unpaired or revoked device requests sync data or receipt files
- **THEN** the server rejects the request without exposing or changing shared data

### Requirement: Require Wi-Fi identity permission for automatic sync
The app SHALL request the Android nearby-Wi-Fi/location permission and require system Location to read the current SSID and BSSID. When the trusted Wi-Fi identity cannot be read, automatic sync SHALL pause with an explanation while the manual sync action remains available.

#### Scenario: Permission and Location are available
- **WHEN** the user grants the required permission and keeps system Location enabled
- **THEN** the app can read the current SSID and BSSID and verify whether the network is trusted

#### Scenario: Permission is denied or Location is off
- **WHEN** the required permission is denied or system Location is disabled
- **THEN** automatic sync pauses with an explanation and makes no automatic sync request

#### Scenario: Manual sync fallback
- **WHEN** the user explicitly requests a manual sync even though the Wi-Fi identity cannot be verified
- **THEN** the app searches for the paired local server on the current Wi-Fi and attempts to sync using the paired server identity without waiting for automatic verification

### Requirement: Protect the paired LAN data boundary
The app SHALL transmit salary, payment, absence, reminder, and receipt data only to the paired LAN sync server whose server ID matches the stored ID while connected to the current Wi-Fi, and SHALL NOT send that data to the internet, a public server, another discovered server, or a cloud service.

#### Scenario: No trusted Wi-Fi or unreachable server
- **WHEN** the phone has no trusted Wi-Fi connection or the paired local server is unreachable
- **THEN** all salary, calendar, reminder, and receipt features continue to work offline and no salary data leaves the phone

#### Scenario: Reject a public sync server address
- **WHEN** a discovery candidate is not a private or local network address
- **THEN** the app rejects it and does not use or store it as the sync server

#### Scenario: Ignore non-server host
- **WHEN** a local host answers discovery without a valid salary-controller identity
- **THEN** the app sends no sync data to it

#### Scenario: Different server ID rejected
- **WHEN** discovery reports a salary-controller server whose ID differs from the stored server ID
- **THEN** the app sends no device token or sync data and reports that the paired server was not found

#### Scenario: Another Wi-Fi or mobile data
- **WHEN** the phone is on a network where the paired server is not discovered
- **THEN** no salary, payment, absence, reminder, or receipt data leaves the phone

#### Scenario: Update checks remain data-free
- **WHEN** the user checks the local update server for an app update
- **THEN** the request sends no salary, payment, absence, reminder, or receipt data and only fetches update metadata or the APK
