# Spec Delta

## MODIFIED Requirements

### Requirement: Configure one salary profile and two installments
The app SHALL let the user configure multiple employee profiles, each with a work mode of monthly salary or daily pay and Brazilian currency precision for all amounts.

#### Scenario: Configure installment amounts
- **WHEN** the user saves expected amounts for the first and second installments in monthly mode
- **THEN** the app stores and displays each amount as Brazilian reais without floating-point rounding errors

#### Scenario: First-release profile limit
- **WHEN** the user opens salary configuration
- **THEN** the app edits the selected employee profile and does not offer a second-person workflow within that profile

#### Scenario: Daily mode profile
- **WHEN** the user saves the profile in daily pay mode
- **THEN** the app stores the daily rate and daily transport and shows daily scheduling instead of monthly installment actions
