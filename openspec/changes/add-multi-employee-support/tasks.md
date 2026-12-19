# Tasks

## 1. Schema v4 and data migration

- [x] 1.1 Implement schema v4 with `employee` table, employee_id columns/FKs, per-employee uniqueness, v1/v2/v3 migration copy/rebuild, and FK enable in onOpen; verify migration tests preserve existing profile/installments/daily data/receipts.
- [x] 1.2 Update `SalaryProfile`, `Installment`, `DailyWorkDay`, `DailyPayment`, and `InstallmentPlanner` IDs with employee scope; verify planner/repository tests.

## 2. Employee-scoped repository and reminders

- [x] 2.1 Implement employee CRUD, active selection persistence, validation, remove-empty/last-employee guards, and employee-scoped repository methods with active-employee compatibility; verify repository tests for isolation and removal rules.
- [x] 2.2 Update reminder scheduler to resolve each installment's employee mode/reminder settings and restore per employee; verify reminder tests.

## 3. Multi-employee UI

- [x] 3.1 Add employee selector/dialog listing employees, switching active employee, adding employee via profile form, editing active employee, and removing empty employee with errors explained; verify activity tests/manual UI.
- [x] 3.2 Scope MainActivity monthly/daily render, generation, profile save, snapshots, reminders, and receipts to the active employee; verify existing monthly/daily flows still work.

## 4. Documentation and verification

- [x] 4.1 Update README and OpenSpec docs for multiple employees, switching, removal rules, and migration; verify `openspec validate add-multi-employee-support --strict`.
- [x] 4.2 Run full JVM/Robolectric tests, Python server tests, and assembleDebug; verify zero failures.
- [x] 4.3 Build new app version, install on emulator over existing data, add/switch employees in UI, verify old data preserved, and restart any running local update server with latest APK.

## Workflow follow-up

- Archive `add-multi-employee-support` after review/verification.
