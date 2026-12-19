# Spec Delta

## MODIFIED Requirements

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

### Requirement: Configure and receive installment reminders
The app SHALL let the user configure a local reminder time and schedule a reminder for the calendar day before and the adjusted due date of each unpaid installment while monthly mode is active.

#### Scenario: Schedule two reminders
- **WHEN** an installment has an adjusted due date, monthly mode is active, and notifications are enabled
- **THEN** the app schedules one reminder for the preceding calendar day and one for the due date at the configured local time

#### Scenario: User changes reminder time
- **WHEN** the user saves a different reminder time
- **THEN** the app updates pending monthly reminders to use the new time without creating duplicates

#### Scenario: Payment is marked received
- **WHEN** the user marks an installment as received
- **THEN** the app cancels any future reminders for that installment

#### Scenario: Notification permission is unavailable or denied
- **WHEN** Android notification permission has not been granted or notifications cannot be scheduled
- **THEN** the app explains that reminders may not appear and keeps the due dates visible in the app

#### Scenario: Device restart or time-zone change
- **WHEN** Android restarts or the device's local time-zone configuration changes
- **THEN** the app recalculates pending reminder triggers using the Manaus calendar and configured local reminder time

#### Scenario: Daily mode pauses monthly reminders
- **WHEN** the profile is switched to daily pay mode
- **THEN** pending monthly installment reminder alarms are cancelled and daily scheduled dates do not create reminders

#### Scenario: Monthly mode restores reminders
- **WHEN** the profile is switched back to monthly mode
- **THEN** pending reminders for unpaid installments are scheduled again using the configured reminder time
