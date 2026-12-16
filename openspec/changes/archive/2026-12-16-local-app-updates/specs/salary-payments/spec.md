# Spec Delta

## MODIFIED Requirements

### Requirement: Keep salary information and receipts local
The app SHALL store salary profile data, payment records, reminder settings, and receipt files on the Android device and SHALL NOT transmit them to a remote service. The optional manual update check SHALL contact only the configured local update server and SHALL send no salary, payment, absence, reminder, or receipt data.

#### Scenario: Use the app without network access
- **WHEN** the device has no network connection
- **THEN** the user can view and update salary information, attach an available local receipt, and use the offline calendar data

#### Scenario: Inspect app data flows
- **WHEN** the app is used in the first release
- **THEN** salary amounts, payment details, and receipt contents are not uploaded to a cloud or application server

#### Scenario: Manual update check stays local
- **WHEN** the user requests an update check
- **THEN** the app contacts only the configured local update server to fetch update metadata and the APK and sends no salary, payment, absence, reminder, or receipt data

#### Scenario: User clears app data or uninstalls
- **WHEN** Android app data is cleared or the app is uninstalled
- **THEN** the app informs the user through its data/export or storage documentation that device-local records and app-managed receipt copies may be lost
