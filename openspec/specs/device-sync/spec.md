# device-sync Specification

## Purpose

Lets paired Android phones co-edit the complete salary dataset through a user-configured LAN server on a trusted Wi-Fi network while supporting offline edits, explicit conflict choices, and synced reminders and receipts.

## Requirements

### Requirement: Pair phones with a trusted LAN sync server
The app SHALL pair a phone with the configured LAN sync server using a one-time pairing code and SHALL authenticate every sync request with a device token issued by that server. Unpaired or revoked devices SHALL NOT read or write shared data.

#### Scenario: Pair a new phone
- **WHEN** the user enters the valid pairing code shown by the server on an unpaired phone
- **THEN** the server issues a device token, the phone stores it, and the phone is treated as paired

#### Scenario: Reject an invalid pairing code
- **WHEN** the user enters an invalid or expired pairing code
- **THEN** pairing is rejected, no device token is issued, and no shared data is accessed

#### Scenario: Reject an unpaired request
- **WHEN** an unpaired or revoked device requests sync data or receipt files
- **THEN** the server rejects the request without exposing or changing shared data

### Requirement: Bootstrap the shared database from one reference phone
On first setup with an empty server, the app SHALL let one paired reference phone upload its complete local database and receipt files as the canonical shared copy. A joining phone SHALL download that snapshot and SHALL require explicit confirmation before replacing existing local data.

#### Scenario: Reference phone initializes an empty server
- **WHEN** the first paired phone uploads its data to a server with no shared database
- **THEN** the server stores that database and its receipt files as the canonical shared copy and assigns the initial shared version

#### Scenario: Joining phone downloads the snapshot
- **WHEN** a second phone pairs with an initialized server
- **THEN** it downloads the complete shared database and receipt files

#### Scenario: Joining phone has existing local data
- **WHEN** a phone with existing local records pairs with an initialized server
- **THEN** the app requires confirmation that joining will replace its local data with the server snapshot before replacing anything

#### Scenario: Later phone cannot overwrite the canonical database
- **WHEN** a later phone pairs with a server that already contains shared data
- **THEN** the server keeps its canonical copy and does not let that phone replace it with its local snapshot

### Requirement: Keep offline edits local until trusted Wi-Fi sync
The app SHALL store edits locally and queue them for sync when the phone is offline or not connected to the trusted Wi-Fi. Before making an automatic sync request, the phone SHALL verify that the current Wi-Fi matches the saved SSID label and one of its allowed BSSIDs.

#### Scenario: Edit while offline
- **WHEN** the user changes salary data with no network connection
- **THEN** the change is saved locally and remains queued for later sync

#### Scenario: Trusted Wi-Fi becomes available
- **WHEN** the phone connects to a Wi-Fi network whose SSID and BSSID match the trusted Wi-Fi entry
- **THEN** the app pushes pending changes and pulls shared changes

#### Scenario: Connected to another Wi-Fi or mobile data
- **WHEN** the phone is connected to a Wi-Fi network with a different BSSID or is using mobile data
- **THEN** the app makes no automatic sync request

#### Scenario: Same Wi-Fi on another band or mesh node
- **WHEN** the phone connects to a BSSID included in the trusted Wi-Fi allowlist for the saved SSID
- **THEN** the app treats the network as trusted and syncs

#### Scenario: Same SSID on a different access point
- **WHEN** the phone connects to a network with the saved SSID but a BSSID that is not in the allowlist
- **THEN** the app does not treat the network as trusted and makes no automatic sync request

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
- **THEN** the app attempts to contact the configured server without waiting for automatic verification

### Requirement: Enroll trusted Wi-Fi by SSID and BSSID allowlist
The app SHALL identify the trusted Wi-Fi by its SSID label plus an allowlist of one or more BSSIDs, so different bands or mesh nodes of the same Wi-Fi can be accepted and a different access point with the same SSID is rejected. Users SHALL be able to add the currently connected Wi-Fi identity to the allowlist during setup or later.

#### Scenario: Capture trusted Wi-Fi during setup
- **WHEN** the user pairs a phone while connected to the home Wi-Fi
- **THEN** the app saves the current SSID label and BSSID as a trusted Wi-Fi entry

#### Scenario: Add another band or mesh node
- **WHEN** the user is connected to another BSSID of the same home Wi-Fi and chooses to add the current Wi-Fi
- **THEN** the app adds that BSSID to the same trusted SSID allowlist

#### Scenario: Replace the router
- **WHEN** the router is replaced and the phone connects to a new BSSID for the saved SSID
- **THEN** automatic sync remains paused until the user re-enrolls the current Wi-Fi

### Requirement: Sync the complete shared dataset
The app SHALL sync all employee profiles, monthly installments, absences, daily work days, daily payments, reminder records, and receipt metadata and files, so paired phones converge to the same shared state after a successful sync.

#### Scenario: Changes made on either phone converge
- **WHEN** one paired phone changes employee, monthly, or daily data and both phones complete a sync
- **THEN** the other paired phone shows the same resulting data

#### Scenario: Receipt file transfer
- **WHEN** a phone attaches an image or PDF receipt and syncs
- **THEN** the receipt metadata and file become available on the other paired phone after sync

#### Scenario: Deleted receipt propagates
- **WHEN** one phone removes a receipt and syncs
- **THEN** the other phone removes its association and managed copy after sync

### Requirement: Preserve stable identities and reliable retries
The app SHALL assign globally unique identifiers to all new records and SHALL make pending sync operations idempotent, so phones creating records offline do not collide and retrying after a dropped connection does not duplicate payments, receipts, or other records.

#### Scenario: Both phones create employees offline
- **WHEN** each phone creates a new employee while offline and both later sync
- **THEN** both employees are stored under distinct identities and neither replaces the other

#### Scenario: Retry after a dropped connection
- **WHEN** a phone retries a payment sync after the connection drops following server acceptance
- **THEN** the server does not create a second payment or receipt record

#### Scenario: Deletion does not resurrect
- **WHEN** a phone deletes a removable record, syncs, and another phone with a stale copy later syncs
- **THEN** the deleted record stays deleted and the stale copy does not restore it

### Requirement: Auto-merge non-overlapping changes
The server SHALL merge changes that do not modify the same content, such as records with different identities, different absence dates, distinct receipts attached to the same payment, or different fields of an employee profile, without asking the user.

#### Scenario: Absences on different dates
- **WHEN** one phone adds an absence on one date and the other phone adds an absence on a different date for the same installment
- **THEN** both absences are kept after sync

#### Scenario: Distinct receipts on the same payment
- **WHEN** both phones attach different receipts to the same payment
- **THEN** both receipts are kept after sync

#### Scenario: Different fields of one employee profile
- **WHEN** one phone changes an employee's name and the other changes a different profile field
- **THEN** both changes are kept after sync

### Requirement: Ask the user to resolve true overlapping conflicts
When both phones change the same content from the same earlier state, the server SHALL keep both versions and reject the stale change with conflict details instead of overwriting either version. The phone SHALL show the local version and the other version and SHALL require the user to choose which version to keep before retrying that pending change.

#### Scenario: Both phones record different payments
- **WHEN** both phones mark the same installment received with different amounts or dates from the same earlier state
- **THEN** the conflict is shown with both versions, neither version overwrites the other on either phone, and no choice is applied until the user chooses

#### Scenario: Payment and reopen conflict
- **WHEN** one phone records a payment while the other reopens the same installment from the same earlier state
- **THEN** the conflict is shown with both versions and the user chooses which state to keep

#### Scenario: Unresolved conflict does not block unrelated sync
- **WHEN** one change has an unresolved conflict
- **THEN** that record stays pending while other non-conflicting pending changes still sync

#### Scenario: Chosen version becomes shared state
- **WHEN** the user chooses either the local or the other version for a conflict
- **THEN** the chosen version becomes the new shared state, the pending conflict is retried, and the other phone receives the chosen version on sync

### Requirement: Enforce business rules on the server
The server SHALL enforce existing business rules, including no double payment of a worked day, no absence edits on a received installment, and no receipt attached to a deleted payment, so concurrent offline operations cannot violate them.

#### Scenario: Same worked day paid twice
- **WHEN** both phones pay the same worked day in different payments while offline
- **THEN** the first accepted payment links the day and the other payment is rejected without marking the day paid twice

#### Scenario: Absence edit after payment
- **WHEN** one phone edits absences while the other records the installment payment from the same earlier state
- **THEN** the stale absence change is rejected and the user is shown the conflict instead of silently discarding it

#### Scenario: Receipt attached to a deleted payment
- **WHEN** one phone attaches a receipt to a payment that the other phone deleted
- **THEN** the attachment is rejected and no orphan receipt is kept

### Requirement: Sync reminders while keeping alarms device-local
The app SHALL sync reminder times, reminder records, enabled state, and cancellations, and SHALL rebuild each phone's local Android alarms from the synced reminder state after sync. Notification permission and notification delivery SHALL remain local to each phone.

#### Scenario: Reminder time changes on one phone
- **WHEN** one phone changes an employee's reminder time and syncs
- **THEN** the other phone updates the synced reminder state and reschedules its local alarms to the new time

#### Scenario: Installment payment cancels reminders
- **WHEN** one phone marks an installment received and syncs
- **THEN** the other phone receives the cancellation and cancels its local reminders for that installment

#### Scenario: Notification permission differs by phone
- **WHEN** notifications are disabled on one phone but enabled on the other
- **THEN** reminder data still syncs, the enabled phone shows notifications, and the disabled phone keeps reminders visible without showing notifications

#### Scenario: Overlapping reminder edits
- **WHEN** both phones change the same reminder setting from the same earlier state to different values
- **THEN** the app applies the conflict choice rule and asks which version to keep

### Requirement: Protect the paired LAN data boundary
The app SHALL transmit salary, payment, absence, reminder, and receipt data only to the user-configured paired LAN sync server while connected to the trusted Wi-Fi, and SHALL NOT send that data to the internet, a public server, or a cloud service.

#### Scenario: No trusted Wi-Fi or unreachable server
- **WHEN** the phone has no trusted Wi-Fi connection or the local server is unreachable
- **THEN** all salary, calendar, reminder, and receipt features continue to work offline and no salary data leaves the phone

#### Scenario: Reject a public sync server address
- **WHEN** the user enters a sync server address that is not a private or local network address
- **THEN** the app rejects it and does not save it as a sync server

#### Scenario: Update checks remain data-free
- **WHEN** the user checks the local update server for an app update
- **THEN** the request sends no salary, payment, absence, reminder, or receipt data and only fetches update metadata or the APK

### Requirement: Show sync status and pending state
The app SHALL show whether data is synced, syncing, waiting for trusted Wi-Fi, or has pending conflicts or failures, and SHALL provide a manual sync action.

#### Scenario: Local changes waiting to sync
- **WHEN** the user makes changes while away from the trusted Wi-Fi
- **THEN** the app shows that changes are pending and waiting for the trusted Wi-Fi

#### Scenario: Conflict needs attention
- **WHEN** a sync returns a conflict that needs the user's choice
- **THEN** the app indicates that conflict and gives the user a way to open the version comparison and resolve it
