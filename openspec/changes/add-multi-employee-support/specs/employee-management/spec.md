# Spec Delta

## Purpose

Lets the user manage multiple employee profiles in the app, each with independent work mode, salary/daily settings, schedules, payments, reminders, and receipts while preserving legacy records.

## ADDED Requirements

### Requirement: Manage multiple employee profiles
The app SHALL store multiple employees and let the user view, add, edit, switch, and remove employees while keeping one active employee selected locally.

#### Scenario: Add another employee
- **WHEN** the user chooses to add an employee and saves a name, work mode, and relevant values
- **THEN** the new employee is stored and becomes the active profile on the main screen

#### Scenario: Switch active employee
- **WHEN** the user selects another employee from the employee list
- **THEN** the main screen shows only that employee's mode, installments or daily schedule, payments, and receipts

#### Scenario: Existing profile remains employee one
- **WHEN** the app opens an existing single-profile database after migration
- **THEN** the old profile and all its records become employee 1 and remain visible

### Requirement: Keep employee datasets isolated
Installments, absences, reminders, daily work days, daily payments, and receipts SHALL belong to one employee; different employees SHALL be able to use the same dates and periods without collisions.

#### Scenario: Two employees use the same month or date
- **WHEN** two employees each have a scheduled work day on the same date or monthly installments for the same month
- **THEN** both records are stored independently and appear only under their owning employee

#### Scenario: Employee work mode and reminders
- **WHEN** two employees have different work modes or reminder settings
- **THEN** each employee's mode, values, snapshots, and monthly reminders follow only that employee's settings

### Requirement: Remove only employees without history
The app SHALL allow removing an employee only when it is not the last employee and has no installments, daily work days, payments, or receipts, and SHALL block removal when history exists.

#### Scenario: Remove an empty employee
- **WHEN** the user removes an employee that has no history and other employees exist
- **THEN** the employee is deleted and selection falls back to another employee if needed

#### Scenario: Block removal with history
- **WHEN** the user attempts to remove an employee that has installments or daily work records
- **THEN** the app rejects removal and explains that the employee has payment history and the data is preserved

#### Scenario: Block removing the last employee
- **WHEN** only one employee exists and the user attempts to remove it
- **THEN** the app rejects removal and keeps the employee
