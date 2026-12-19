# Design

## Context

See `proposal.md`. The app currently uses schema v3 with a singleton `salary_profile` (`id = 1`), plus installment, reminder, absence, daily_work_day, daily_payment, daily_payment_day, and generalized receipt tables. Schema v4 must turn the singleton into multiple employees while keeping existing IDs, installment keys, receipt files, and data intact.

## Goals / Non-Goals

**Goals:**
- Multiple employees with independent profile fields and work mode.
- Employee-scoped monthly/daily records and receipts; same dates/months allowed across employees.
- Active employee persisted locally; add/edit/switch/remove-empty UI.
- Lossless v1→v2→v3→v4 migration.

**Non-Goals:**
- Employee login, cloud sync, payroll sharing, or role permissions.
- Deleting employees with history.
- Changing monthly/daily payment calculations or local update behavior.

## Decisions

### Schema v4
- Add `employee` (`id INTEGER PRIMARY KEY AUTOINCREMENT`, profile columns, timestamps); insert existing `salary_profile` row as id 1 during upgrade; new DB creates employee 1 with defaults.
- Add `employee_id INTEGER NOT NULL REFERENCES employee(id) ON DELETE CASCADE` to `installment`, `daily_work_day`, and `daily_payment`.
- Change unique constraints to `UNIQUE(employee_id, year, month, sequence)` on installments and `UNIQUE(employee_id, work_date)` on daily days.
- Installment IDs keep legacy `profile-1-...` for employee 1 and use `profile-<employeeId>-...` for others via `InstallmentPlanner.planMonth(..., employeeId)`; existing IDs stay stable so receipts/reminders remain attached.
- Rebuild installment/daily parent tables with foreign keys temporarily disabled during `onUpgrade`, then enable FK enforcement in `onOpen` after the upgrade transaction. Existing child tables reference the same final table names. Keep remaing tables' FKs/cascade behavior intact; delete empty employees only so cascading history deletion is not exposed.
- Active employee stored in `app_state` SharedPreferences (`selected_employee_id`), validated against existing employees with fallback to the first employee.

### Repository API compatibility
- `SalaryProfile` carries `id`; `getProfile()` returns active employee; `getEmployee(id)`, `listEmployees()`, `addEmployee(...)`, `saveEmployeeProfile(id,...)`, `setActiveEmployee(id)`, `deleteEmployee(id)`.
- Existing methods (`saveProfile`, `listInstallments`, `listUnpaidInstallments`, `listDailyWorkDays`, `addDailyWorkDay`, `recordDailyPayment`, `updateOpenDailyWorkSnapshots`) default to the active employee while explicit employee-id overloads handle tests/background tasks.
- Monthly IDs are unique per employee; daily dates/payments are scoped by employee id. Receipt ownership continues through installment or daily payment ids.
- Reminder scheduling resolves the installment's employee work mode and reminder time; restore-enabled-reminders uses each installment's employee settings.

### UI
- Main screen starts with an employee selector button (`Funcionário: <name>`), config action, and prominent/text action `Adicionar funcionário`.
- Employee dialog lists employees with mode labels, switches active employee on tap, offers `Adicionar`, and blocks removal of employees with history or last employee with explanatory messages.
- Employee form reuses the existing profile dialog fields for add/edit; adding activates the new employee. Monthly/daily and reminder behavior applies to the active employee only.

## Risks / Trade-offs

- **[SQLite table rebuild on v4]** -> Disable foreign keys before upgrade transaction, rebuild tables transactionally, re-enable in onOpen; cover with v2/v3 migration tests and emulator upgrade.
- **[Legacy global unique constraints]** -> Remove through rebuilt tables; test two employees same month/date.
- **[Reminder cross-employee leakage]** -> Scheduler uses installment.employeeId settings; switching mode cancels/reschedules only that employee.
- **[Accidental history deletion]** -> Remove only employees without history; block last employee; keep UI explanatory.

## Migration Plan

Upgrade existing v3 DB transactionally to v4: copy profile to employee 1, copy installments/daily days/payments with employee_id 1, keep all child IDs/receipts. New DB creates employee 1 default. Rollback not supported once v4 schema is written; existing data remains usable.
