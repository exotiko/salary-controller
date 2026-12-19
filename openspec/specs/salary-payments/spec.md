# salary-payments Specification

## Purpose

Lets a person manage split monthly salary payments, calculate expected dates using the Manaus business calendar, receive local reminders, and keep private receipt records on one Android device.

## Requirements

### Requirement: Configure one salary profile and two installments
The app SHALL let the user configure one salary profile with a work mode of monthly salary or daily pay, using Brazilian currency precision for all amounts.

#### Scenario: Configure installment amounts
- **WHEN** the user saves expected amounts for the first and second installments in monthly mode
- **THEN** the app stores and displays each amount as Brazilian reais without floating-point rounding errors

#### Scenario: First-release profile limit
- **WHEN** the user opens salary configuration
- **THEN** the app presents one salary profile and does not offer a second-person profile workflow

#### Scenario: Daily mode profile
- **WHEN** the user saves the profile in daily pay mode
- **THEN** the app stores the daily rate and daily transport and shows daily scheduling instead of monthly installment actions

### Requirement: Calculate installment dates using the selected Manaus calendar
The app SHALL calculate 2027 installment due dates in the `America/Manaus` time zone by moving the nominal date backward to the closest weekday not listed in the user's selected Manaus 2027 calendar. Every holiday and bridge day listed in that selected source SHALL be treated as a non-business day for this selected 2027 calendar, irrespective of the source's legal classification label.

#### Scenario: A nominal installment date is not listed and falls on a weekday
- **WHEN** a 2027 nominal installment date is a weekday and is not listed in the selected calendar
- **THEN** that installment is due on its nominal date

#### Scenario: A nominal installment date is listed or falls on a weekend
- **WHEN** a nominal 2027 installment date is listed in the selected calendar or falls on Saturday or Sunday
- **THEN** that installment is due on the closest prior business day

#### Scenario: Calendar-listed moved holiday dates
- **WHEN** the selected calendar lists both an ordinary holiday date and a separate moved/bridge date
- **THEN** both dates are treated as non-business dates for the selected 2027 calendar

#### Scenario: February second installment
- **WHEN** the app calculates the second installment for February
- **THEN** it uses February's last calendar day as the nominal date and moves backward to the closest business day

#### Scenario: Date falls outside selected calendar coverage
- **WHEN** the app needs a due date for a year not covered by the selected calendar
- **THEN** the app identifies the result as needing calendar confirmation and does not silently apply another researched calendar or assume unlisted dates are verified

#### Scenario: Consecutive non-business dates
- **WHEN** the nominal date and one or more preceding dates are all non-business days
- **THEN** the due date is the first earlier weekday not listed in the selected calendar

### Requirement: Make selected calendar coverage visible
The app SHALL use the offline, versioned, user-selected Manaus 2027 calendar, identifying each non-business date by the source's label and citation. The app SHALL disclose when a requested payment date is outside the 2027 source coverage rather than silently applying another calendar.

#### Scenario: Selected calendar date is excluded
- **WHEN** a date is listed in the selected calendar as a holiday or bridge day
- **THEN** the app treats that date as a non-business day for the selected 2027 calendar and retains the source label

#### Scenario: Date is outside selected calendar coverage
- **WHEN** the app calculates a due date for a year other than 2027
- **THEN** it identifies the result as needing another calendar source and does not silently apply another researched calendar or assume coverage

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

### Requirement: Record payment receipt status and amount
The app SHALL let the user record whether each installment is unpaid or received, the actual amount received, and the date it was received.

#### Scenario: Record a received installment
- **WHEN** the user marks an installment received and enters its actual amount and receipt date
- **THEN** the app stores and displays those values alongside the expected amount and due date

#### Scenario: Actual amount differs from expected amount
- **WHEN** the actual amount entered differs from the configured expected amount
- **THEN** the app preserves and displays both amounts without blocking the payment record

#### Scenario: Reopen or correct a payment record
- **WHEN** the user edits or changes an installment's payment status
- **THEN** the app updates that installment's stored payment details and reminder state consistently

### Requirement: Attach a receipt to an installment
The app SHALL let the user attach a photo or PDF receipt from the device to a salary installment and view or remove that attachment later.

#### Scenario: Attach a photo or PDF
- **WHEN** the user selects a supported photo or PDF for an installment
- **THEN** the app associates the selected receipt with that installment and makes it available from the installment details

#### Scenario: Unsupported or unavailable receipt
- **WHEN** the selected file is not a supported photo or PDF or cannot be read
- **THEN** the app reports the problem and does not create a broken receipt attachment

#### Scenario: Remove a receipt
- **WHEN** the user removes an installment's receipt
- **THEN** the app removes the association and deletes its app-managed local copy when it is no longer referenced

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
