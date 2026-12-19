# Spec Delta

## MODIFIED Requirements

### Requirement: Configure and receive installment reminders
The app SHALL let the user configure a reminder time and schedule local reminders for the calendar day before and the adjusted due date of each unpaid installment while monthly mode is active. Reminder times, records, enabled state, and cancellations SHALL sync between paired phones, while each phone rebuilds its own Android alarms and notification permission stays device-local.

#### Scenario: Schedule two reminders
- **WHEN** an installment has an adjusted due date, monthly mode is active, and notifications are enabled
- **THEN** the app schedules one local reminder for the preceding calendar day and one for the due date at the configured local time

#### Scenario: User changes reminder time
- **WHEN** the user saves a different reminder time
- **THEN** the app updates pending monthly reminders to use the new time without creating duplicates

#### Scenario: Synced reminder change arrives from another phone
- **WHEN** a paired phone syncs a changed reminder time, enabled state, or cancellation
- **THEN** the app updates its stored reminder state and reschedules or cancels its local alarms to match

#### Scenario: Payment is marked received
- **WHEN** the user marks an installment as received, on this phone or after syncing from another paired phone
- **THEN** the app cancels any future local reminders for that installment

#### Scenario: Notification permission is unavailable or denied
- **WHEN** Android notification permission has not been granted or notifications cannot be scheduled on this phone
- **THEN** the app explains that reminders may not appear on this phone, keeps the due dates visible, and continues syncing reminder data with paired phones

#### Scenario: Device restart or time-zone change
- **WHEN** Android restarts or the device's local time-zone configuration changes
- **THEN** the app recalculates pending reminder triggers using the Manaus calendar and configured local reminder time

#### Scenario: Daily mode pauses monthly reminders
- **WHEN** the profile is switched to daily pay mode
- **THEN** pending monthly installment reminder alarms are cancelled and daily scheduled dates do not create reminders

#### Scenario: Monthly mode restores reminders
- **WHEN** the profile is switched back to monthly mode
- **THEN** pending reminders for unpaid installments are scheduled again using the configured reminder time

### Requirement: Keep salary information and receipts local
The app SHALL store salary profile data, payment records, reminder settings, and receipt files on the Android device and SHALL transmit them only to the user-configured paired LAN sync server on the trusted Wi-Fi, never to the internet, a public server, or a cloud service. The optional manual update check SHALL contact only the configured local update server and SHALL send no salary, payment, absence, reminder, or receipt data.

#### Scenario: Use the app without network access
- **WHEN** the device has no network connection or is not connected to the trusted Wi-Fi
- **THEN** the user can view and update salary information, attach an available local receipt, and use the offline calendar data

#### Scenario: Inspect app data flows
- **WHEN** the app syncs while connected to the trusted Wi-Fi with a paired LAN server
- **THEN** salary amounts, payment details, absences, reminders, and receipt contents are transmitted only to that configured local server and are not uploaded to any internet, public, or cloud service

#### Scenario: Manual update check stays local
- **WHEN** the user requests an update check
- **THEN** the app contacts only the configured local update server to fetch update metadata and the APK and sends no salary, payment, absence, reminder, or receipt data

#### Scenario: User clears app data or uninstalls
- **WHEN** Android app data is cleared or the app is uninstalled
- **THEN** the app informs the user through its data/export or storage documentation that phone-local records, pending unsynced changes, and app-managed receipt copies may be lost while the paired LAN server keeps the last synced shared copy
