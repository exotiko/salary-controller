# Spec Delta

## MODIFIED Requirements

### Requirement: Configure one salary profile and two installments
The app SHALL let the user configure one salary profile with a work mode of monthly salary or daily pay, using Brazilian currency precision for all amounts. Profile configuration SHALL show only the fields relevant to the selected work mode, and money fields SHALL accept only the value while displaying a fixed `R$` prefix with live Brazilian formatting.

#### Scenario: Configure installment amounts
- **WHEN** the user saves expected amounts for the first and second installments in monthly mode
- **THEN** the app stores and displays each amount as Brazilian reais without floating-point rounding errors

#### Scenario: First-release profile limit
- **WHEN** the user opens salary configuration
- **THEN** the app presents one salary profile and does not offer a second-person profile workflow

#### Scenario: Daily mode profile
- **WHEN** the user saves the profile in daily pay mode
- **THEN** the app stores the daily rate and daily transport and shows daily scheduling instead of monthly installment actions

#### Scenario: Monthly profile shows only monthly fields
- **WHEN** the user selects monthly mode in profile configuration
- **THEN** the form shows the first installment, second installment, business-day transport, and reminder time fields, and hides the daily rate and worked-day transport fields

#### Scenario: Money fields accept only the value
- **WHEN** the user types digits into a profile money field
- **THEN** the field displays the value in Brazilian currency format with a fixed `R$` prefix and is stored with exact cent precision

### Requirement: Record payment receipt status and amount
The app SHALL let the user record whether each installment is unpaid or received, the actual amount received, and the date it was received. The received amount field SHALL accept only the value while displaying a fixed `R$` prefix with live Brazilian formatting.

#### Scenario: Record a received installment
- **WHEN** the user marks an installment received and enters its actual amount and receipt date
- **THEN** the app stores and displays those values alongside the expected amount and due date

#### Scenario: Actual amount differs from expected amount
- **WHEN** the actual amount entered differs from the configured expected amount
- **THEN** the app preserves and displays both amounts without blocking the payment record

#### Scenario: Reopen or correct a payment record
- **WHEN** the user edits or changes an installment's payment status
- **THEN** the app updates that installment's stored payment details and reminder state consistently

#### Scenario: Received amount uses formatted currency input
- **WHEN** the user enters the received amount in the monthly payment sheet
- **THEN** the field displays the digits as Brazilian reais with a fixed `R$` prefix and stores the exact cent amount
