# Proposal

## Why

The app currently stores exactly one profile row (`salary_profile id = 1`), so there is no way to register another employee. Users need to manage multiple employees with independent monthly or daily settings, schedules, payments, reminders, and receipts while preserving existing profile data.

## What Changes

- Replace the single profile storage with an `employee` table containing multiple employees.
- Scope installments, reminders (via installments), daily work days, daily payments, absences, and receipts to an employee.
- Add main-screen employee selection plus add/switch/edit and empty-employee removal UI.
- Migrate schema v3 to v4 preserving the existing profile as employee 1 and all existing monthly/daily records and receipts.
- Keep per-employee work modes, snapshots, reminders, and datasets independent when switching active employees.

## Capabilities

### New Capabilities

- `employee-management`: Multiple employee profiles, selection, creation/editing/removal rules, and per-employee data isolation.

### Modified Capabilities

- `salary-payments`: Salary profile configuration applies to the selected employee rather than a fixed single profile.
- `daily-work-payments`: Work-mode switching exists per employee and preserves each employee's datasets independently.

## Impact

- `SalaryDbHelper` schema v4 migration/rebuild with employee foreign keys and per-employee uniqueness.
- `SalaryProfile` gains employee id; repository gains employee CRUD/active selection and employee-scoped queries.
- `InstallmentPlanner` IDs include employee id; repository, reminder scheduler, MainActivity, and tests are updated.
- Existing v1/v2/v3 databases migrate in sequence without losing profile, installment, daily, or receipt records.
