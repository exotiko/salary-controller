# Proposal

## Why

The app is currently usable by only one device: the two co-editors of the salary control cannot see or change each other's records. They need two-way sync between their phones over the same trusted local Wi-Fi, including edits made offline, without silently losing payment or reminder changes and without sending salary data to the internet.

## What Changes

- Add two-way multi-device sync between paired phones over a trusted local Wi-Fi network, using an extended version of the existing Python LAN server running on the same Windows PC.
- Keep a canonical SQLite database and receipt files on the LAN server while preserving each phone's local database for offline use and an outbox of pending changes.
- Bootstrap the server from a reference phone during first setup; joining phones download the server snapshot and require confirmation before replacing any existing local data.
- Add stable globally unique record IDs (including employee UUIDs), per-record server revisions, deletion tombstones, and idempotent pending operations so retries cannot duplicate payments.
- Bind each phone's sync configuration to a trusted Wi-Fi network identified by SSID label and an allowlist of BSSIDs; require Android nearby-Wi-Fi/location permission and system Location to verify the network, pause automatic sync with an explanation when it cannot be verified, and retain a manual sync action.
- Sync all salary data, including every employee profile, monthly and daily records, payments, absences, reminders, and receipt images/PDFs.
- Apply automatic merges only to non-overlapping changes; for true overlapping conflicts, keep both versions and ask the user which version to keep, without overwriting either phone's pending change before the choice.
- Sync reminder records, reminder times, enabled state, and cancellations; each phone rebuilds its own Android alarms locally, and notification permission remains per-device.
- Add one-time pairing with a code shown by the server and per-device tokens so unpaired devices on the network cannot sync.
- Update the privacy requirements so salary and receipt data may be transmitted only to the user-configured paired LAN server on the trusted Wi-Fi, never to the internet, a cloud service, or a public server.

## Capabilities

### New Capabilities
- `device-sync`: paired-device local-Wi-Fi sync, reference-phone bootstrap, trusted Wi-Fi gating, offline change queue, conflict detection and user choice, reminder sync, receipt transfer, and server-side canonical state.

### Modified Capabilities
- `salary-payments`: keep-local privacy requirement now permits transmission only to the configured paired LAN sync server on the trusted Wi-Fi, and installment reminders participate in sync while alarms remain device-local.
- `daily-work-payments`: keep-local requirement now permits daily schedule, payment, and receipt data to sync with the paired LAN server while preserving legacy data migration.

## Impact

- Android data layer and schema: UUID employee/installment identities, sync revisions, tombstones, pending-operation outbox, sync metadata, and migrations preserving existing local data.
- Android UI, ViewModel, receipt storage, and reminder scheduling: pair/join flows, sync status and manual sync, trusted Wi-Fi enrollment, conflict comparison dialog, receipt upload/download, and local alarm rebuild after sync.
- Android manifest and permissions: nearby-Wi-Fi and location permissions needed only to identify the trusted Wi-Fi network.
- Python LAN server: new sync, pairing, receipt-transfer, and backup behavior alongside existing update endpoints, using SQLite and local receipt storage.
- Documentation and privacy disclosures: README and spec wording updated to describe paired LAN sync instead of a strictly single-device policy.
