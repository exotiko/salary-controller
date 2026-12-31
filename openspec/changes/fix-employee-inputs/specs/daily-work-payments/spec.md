# Spec Delta

## MODIFIED Requirements

### Requirement: Choose and switch work mode on the single profile
The profile SHALL store a work mode of `MONTHLY` or `DAILY`; changing mode SHALL preserve both monthly and daily datasets and SHALL show only the active mode's workflow and profile fields.

#### Scenario: Save daily mode
- **WHEN** the user selects daily mode in profile configuration
- **THEN** the profile stores daily mode and the main screen shows daily scheduling instead of monthly installments

#### Scenario: Switch back and forth
- **WHEN** the user changes from monthly to daily and back to monthly
- **THEN** existing installments, daily schedule entries, payments, and receipts remain stored and reappear in their mode

#### Scenario: Daily profile shows only daily fields
- **WHEN** the user selects daily mode in profile configuration
- **THEN** the form shows the daily rate and worked-day transport fields, hides the installment fields, business-day transport, and reminder time fields, and shows no reminder time in the profile summary

#### Scenario: Switching mode preserves hidden values
- **WHEN** the user switches from monthly to daily mode, enters daily values, and saves without re-entering monthly values
- **THEN** the previously stored monthly values remain stored and reappear when monthly mode is selected again

### Requirement: Record individual or grouped daily payments
The app SHALL record a payment covering one or more unpaid worked days with one actual total amount, received date, and optional receipt; each worked day SHALL be covered by at most one payment and reopening a payment SHALL release all its days back to unpaid. The total amount field SHALL accept only the value while displaying a fixed `R$` prefix with live Brazilian formatting.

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

#### Scenario: Daily payment amount uses formatted currency input
- **WHEN** the user enters the total received amount in the daily payment sheet
- **THEN** the field displays the digits as Brazilian reais with a fixed `R$` prefix and stores the exact cent amount
