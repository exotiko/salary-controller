# Spec Delta

## MODIFIED Requirements

### Requirement: Choose and switch work mode on the single profile
Each employee profile SHALL store a work mode of `MONTHLY` or `DAILY`; changing one employee's mode SHALL preserve both monthly and daily datasets for that employee and SHALL show only the active employee's active mode workflow.

#### Scenario: Save daily mode
- **WHEN** the user selects daily mode in an employee profile configuration
- **THEN** that employee stores daily mode and the main screen shows daily scheduling when that employee is active

#### Scenario: Switch back and forth
- **WHEN** the user changes an employee from monthly to daily and back to monthly
- **THEN** that employee's existing installments, daily schedule entries, payments, and receipts remain stored and reappear in their mode

#### Scenario: Independent employee modes
- **WHEN** one employee uses monthly mode and another uses daily mode
- **THEN** switching the active employee shows each employee's own mode and data without changing the other employee
