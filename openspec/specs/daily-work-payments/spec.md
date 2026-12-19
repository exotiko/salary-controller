# daily-work-payments Specification

## Purpose

Lets a single employee profile operate in daily-pay mode with forecast work dates, attendance, daily rate plus transport snapshots, and individual or grouped daily payment receipts.

## Requirements

### Requirement: Choose and switch work mode on the single profile
The profile SHALL store a work mode of `MONTHLY` or `DAILY`; changing mode SHALL preserve both monthly and daily datasets and SHALL show only the active mode's workflow.

#### Scenario: Save daily mode
- **WHEN** the user selects daily mode in profile configuration
- **THEN** the profile stores daily mode and the main screen shows daily scheduling instead of monthly installments

#### Scenario: Switch back and forth
- **WHEN** the user changes from monthly to daily and back to monthly
- **THEN** existing installments, daily schedule entries, payments, and receipts remain stored and reappear in their mode

### Requirement: Configure daily rate and daily transport
The profile SHALL store a nonnegative daily rate plus the daily transport value; a worked day's expected total SHALL equal both values added together.

#### Scenario: Configure daily values
- **WHEN** the user saves a daily rate and daily transport value in daily mode
- **THEN** new planned and worked days snapshot the sum as their expected daily total

### Requirement: Schedule forecast work dates and manage their lifecycle
The app SHALL let the user add planned work dates on any calendar date, reschedule or cancel planned days, and mark a planned day as worked when the employee arrives.

#### Scenario: Add and reschedule a planned day
- **WHEN** the user adds a planned work date and later changes that date while it is planned
- **THEN** the same day entry moves to the new date with the planned status preserved and duplicate dates rejected

#### Scenario: Cancel a planned day
- **WHEN** the user cancels a planned day
- **THEN** the day remains in history as cancelled/not worked and can be rescheduled later

#### Scenario: Mark planned day as worked
- **WHEN** the employee arrives on a planned date and the user marks it worked
- **THEN** the day becomes worked, locks its actual date, and becomes available for payment

#### Scenario: Add an unscheduled worked day
- **WHEN** the employee works on a day without a forecast
- **THEN** the user can add that date directly as a worked day with the same snapshot values

### Requirement: Snapshot daily amounts across profile changes
Each planned or worked day SHALL snapshot the profile daily rate and daily transport; changing the profile values SHALL update planned days and unpaid worked days while paid worked days keep their snapshot.

#### Scenario: Profile rate changes
- **WHEN** the user saves new daily rate or transport values
- **THEN** planned and unpaid worked days use the new snapshot totals while paid days keep their recorded snapshots

### Requirement: Record individual or grouped daily payments
The app SHALL record a payment covering one or more unpaid worked days with one actual total amount, received date, and optional receipt; each worked day SHALL be covered by at most one payment and reopening a payment SHALL release all its days back to unpaid.

#### Scenario: Pay one day
- **WHEN** the user records a payment for one worked day with an actual amount and date
- **THEN** that day is shown as paid and its expected snapshot is preserved

#### Scenario: Pay multiple days together
- **WHEN** the user selects several unpaid worked days and enters one total actual amount and date
- **THEN** one payment record covers all selected days and all become paid even if the total differs from the expected sum

#### Scenario: Receipt on a daily payment
- **WHEN** the user attaches a supported image or PDF to a daily payment
- **THEN** the receipt is stored privately and can be viewed or removed from the paid day's payment actions

#### Scenario: Reopen a payment
- **WHEN** the user reopens/removes a payment
- **THEN** its worked days return to unpaid, the payment is deleted, and its attached receipts are removed

#### Scenario: A day cannot be paid twice
- **WHEN** the user attempts to include an already paid day in another payment
- **THEN** the app rejects the payment without changing existing records

### Requirement: Keep daily mode reminders monthly-only
Daily mode SHALL NOT create reminders for scheduled work dates; monthly reminders SHALL be paused while daily mode is active and restored when switching back to monthly mode.

#### Scenario: Daily mode active
- **WHEN** the profile is in daily mode
- **THEN** monthly reminder actions are hidden and pending monthly reminder alarms are cancelled

#### Scenario: Return to monthly mode
- **WHEN** the user switches the profile back to monthly mode
- **THEN** unpaid monthly installments are rescheduled with the saved reminder time

### Requirement: Keep daily data local and preserve legacy records
Daily schedule, payment, and receipt data SHALL be stored locally and may sync only with the user-configured paired LAN server on the trusted Wi-Fi. Upgrading an existing database SHALL preserve monthly profiles, installments, reminders, and receipts.

#### Scenario: Upgrade existing database
- **WHEN** an existing monthly database with data opens after the schema migration
- **THEN** all existing monthly data and receipts remain intact and daily tables are available

#### Scenario: Daily changes while away from trusted Wi-Fi
- **WHEN** the user adds, reschedules, pays, or attaches receipts to daily work while offline or not connected to the trusted Wi-Fi
- **THEN** the changes remain stored locally and queued for sync without contacting any server

#### Scenario: Daily data syncs only with the paired local server
- **WHEN** the phone syncs daily schedule, payment, or receipt data on the trusted Wi-Fi with a paired LAN server
- **THEN** the data is exchanged only with that configured local server and is not sent to the internet, a public server, or a cloud service

#### Scenario: Daily data converges with a paired phone
- **WHEN** one paired phone changes daily days, payments, absences, or receipts and both phones complete a sync
- **THEN** the other phone shows the same resulting daily records under the shared conflict rules
