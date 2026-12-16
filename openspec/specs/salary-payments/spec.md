# salary-payments Specification

## Purpose

Lets a person manage split monthly salary payments, calculate expected dates using the Manaus business calendar, receive local reminders, and keep private receipt records on one Android device.

## Requirements

### Requirement: Configure one salary profile and two installments
The app SHALL let the user configure one salary profile with an expected amount for each of two monthly installments, using Brazilian currency precision.

#### Scenario: Configure installment amounts
- **WHEN** the user saves expected amounts for the first and second installments
- **THEN** the app stores and displays each amount as Brazilian reais without floating-point rounding errors

#### Scenario: First-release profile limit
- **WHEN** the user opens salary configuration in the first release
- **THEN** the app presents one salary profile and does not offer a second-person profile workflow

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
The app SHALL let the user configure a local reminder time and schedule a reminder for the calendar day before and the adjusted due date of each unpaid installment.

#### Scenario: Schedule two reminders
- **WHEN** an installment has an adjusted due date and notifications are enabled
- **THEN** the app schedules one reminder for the preceding calendar day and one for the due date at the configured local time

#### Scenario: User changes reminder time
- **WHEN** the user saves a different reminder time
- **THEN** the app updates pending reminders to use the new time without creating duplicates

#### Scenario: Payment is marked received
- **WHEN** the user marks an installment as received
- **THEN** the app cancels any future reminders for that installment

#### Scenario: Notification permission is unavailable or denied
- **WHEN** Android notification permission has not been granted or notifications cannot be scheduled
- **THEN** the app explains that reminders may not appear and keeps the due dates visible in the app

#### Scenario: Device restart or time-zone change
- **WHEN** Android restarts or the device's local time-zone configuration changes
- **THEN** the app recalculates pending reminder triggers using the Manaus calendar and configured local reminder time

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
