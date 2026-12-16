# Spec Delta

## MODIFIED Requirements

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

### Requirement: Record payment receipt status and amount
The app SHALL let the user record whether each installment is unpaid or received, the merged actual amount received for salary plus transport, and the date it was received, displaying those values alongside the expected salary, expected transport and total expected amount.

#### Scenario: Record a received installment
- **WHEN** the user marks an installment received and enters its merged actual amount and receipt date
- **THEN** the app stores and displays those values alongside the expected salary, expected transport, total expected amount and due date

#### Scenario: Actual amount differs from expected amount
- **WHEN** the actual amount entered differs from the total expected amount
- **THEN** the app preserves and displays both amounts without blocking the payment record

#### Scenario: Reopen or correct a payment record
- **WHEN** the user edits or changes an installment's payment status
- **THEN** the app updates that installment's stored payment details and reminder state consistently

### Requirement: Keep salary information and receipts local
The app SHALL store salary profile data (including the daily transport value), payment records (including transport amounts and absences), reminder settings, and receipt files on the Android device and SHALL NOT transmit them to a remote service. The optional manual update check SHALL contact only the configured local update server and SHALL send no salary, payment, absence, reminder, or receipt data.

#### Scenario: Use the app without network access
- **WHEN** the device has no network connection
- **THEN** the user can view and update salary and transport information, record absences, attach an available local receipt, and use the offline calendar data

#### Scenario: Inspect app data flows
- **WHEN** the app is used in the first release
- **THEN** salary amounts, transport amounts, payment details, and receipt contents are not uploaded to a cloud or application server

#### Scenario: Manual update check stays local
- **WHEN** the user requests an update check
- **THEN** the app contacts only the configured local update server to fetch update metadata and the APK and sends no salary, payment, absence, reminder, or receipt data

#### Scenario: User clears app data or uninstalls
- **WHEN** Android app data is cleared or the app is uninstalled
- **THEN** the app informs the user through its data/export or storage documentation that device-local records and app-managed receipt copies may be lost

## ADDED Requirements

### Requirement: Configure a daily transport payment
The app SHALL let the user configure a fixed transport value per business day, stored in integer centavos with the salary profile. A value of zero SHALL mean no transport is expected for generated installments.

#### Scenario: Configure daily transport value
- **WHEN** the user saves a transport value per business day in the salary profile
- **THEN** the app stores it with Brazilian currency precision and uses it for newly generated installments and for updated unpaid future installments

#### Scenario: Zero transport value
- **WHEN** the configured transport value per business day is zero
- **THEN** generated installments show zero expected transport

### Requirement: Calculate transport from the installment half-month period
The app SHALL calculate the first installment's transport from day 1 through day 15 of the month and the second installment's transport from day 16 through the last day of the month, counting the business days of that half-month period under the selected Manaus 2027 calendar.

#### Scenario: First installment counts from day 1
- **WHEN** the January 2027 first installment is generated
- **THEN** its transport period is 1 January through 15 January 2027 and its 10 business days count

#### Scenario: Second installment counts from day 16 to month end
- **WHEN** the January 2027 second installment is generated
- **THEN** its transport period is 16 January through 31 January 2027 and its 10 business days count

#### Scenario: Listed non-business days inside the period reduce transport
- **WHEN** the May 2027 second installment is generated
- **THEN** its transport period is 16 May through 31 May 2027 and 17, 18, 19, 20, 21, 24, 25, 26 and 31 May count as business days because 27 and 28 May are excluded by the selected calendar

#### Scenario: February period ends on the last calendar day
- **WHEN** the February 2027 second installment is generated
- **THEN** its transport period is 16 February through 28 February 2027

#### Scenario: Period with a weekday outside calendar coverage
- **WHEN** a weekday in the half-month period is not covered by the selected calendar
- **THEN** the app flags the transport as needing calendar confirmation instead of assuming the day is a business day

### Requirement: Snapshot transport values with the installment
The app SHALL snapshot the period start, business-day count and daily transport value with each installment. Transport SHALL equal the snapshot business-day count minus recorded absences, clamped to zero, multiplied by the snapshot daily value.

#### Scenario: Changing the daily transport value
- **WHEN** the user saves a different daily transport value
- **THEN** unpaid future installments use the new value without duplicates and received installments keep their recorded transport snapshot

#### Scenario: Transport never negative
- **WHEN** recorded absences reach the snapshot business-day count
- **THEN** the computed transport is zero

### Requirement: Deduct absences from transport only
The app SHALL let the user record absence dates per installment, restricted to business days of that installment's half-month period. Each absence SHALL deduct one daily transport value from the installment's transport amount only and SHALL NOT change the salary amount or the due date. Transport SHALL NOT drop below zero. Absence changes SHALL be allowed only while the installment is unpaid; received installments keep their transport snapshot until reopened.

#### Scenario: Record an absence
- **WHEN** the user marks a business day of the installment's half-month period as an absence
- **THEN** that installment's transport decreases by one daily transport value and its salary amount stays unchanged

#### Scenario: Absence outside the period or on a non-business day
- **WHEN** the user attempts to record an absence on a weekend, a listed calendar date, or a date outside the installment's half-month period
- **THEN** the app rejects it and leaves the transport amount unchanged

#### Scenario: Absences exceed available business days
- **WHEN** the number of recorded absences reaches or exceeds the period's business-day count
- **THEN** the installment's transport amount is zero and never negative

#### Scenario: Absence changes on a received installment
- **WHEN** the installment is marked received
- **THEN** its transport snapshot and absences cannot change until the installment is reopened as unpaid

### Requirement: Show salary, transport and total expected amounts
Each installment SHALL display the expected salary amount, the expected transport amount with its business-day and absence basis, and the total expected amount equal to their sum. Recording a received payment SHALL capture one merged actual amount covering salary plus transport.

#### Scenario: Display breakdown
- **WHEN** an installment is displayed
- **THEN** the app shows expected salary, expected transport, and their total in Brazilian reais

#### Scenario: Transport basis shown
- **WHEN** an installment has a half-month period snapshot
- **THEN** the app shows the period's business-day count and the number of recorded absences that produced the transport amount

#### Scenario: Received amount is merged
- **WHEN** the user records a received payment
- **THEN** the app stores and displays the actual amount as a single merged salary-plus-transport value alongside the expected breakdown

### Requirement: Keep bundled calendar naming neutral
The app and its bundled calendar data, source labels, UI text, and documentation SHALL refer to the selected calendar as Manaus 2027 and SHALL NOT include the source employer name.

#### Scenario: Main screen caption
- **WHEN** the main screen displays the selected calendar
- **THEN** it reads "Calendário selecionado: Manaus 2027" with no employer name

#### Scenario: Bundled data and documentation
- **WHEN** the bundled calendar JSON, transcription, source notes, or app documentation is inspected
- **THEN** no employer name appears in dataset ids, source ids, titles, notes, or UI strings
