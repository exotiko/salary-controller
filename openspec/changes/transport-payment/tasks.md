# Tasks

## 1. Neutral calendar naming

- [x] 1.1 Rename bundled calendar metadata and docs to Manaus 2027: source id `manaus-2027-source`, title, scope and notes in `calendar/manaus-2027.json` and both app copies, plus `manaus-2027.md`, `sources.md`, `business_days.py` and `README.md`; verify a repo grep outside `openspec/changes/archive` finds no employer name and the three JSON copies stay byte-identical (hash compare).
- [x] 1.2 Update app text and comments (`MainActivity` caption `Calendário selecionado: Manaus 2027`, `CalendarEngine` comment); verify the caption on the emulator and no employer name in app or living spec sources.

## 2. Persistence and migration

- [x] 2.1 Add `transport_daily_cents` to `salary_profile`, transport snapshot columns to `installment` and the `installment_absence` table in `SalaryDbHelper` schema v2 with additive v1 to v2 `onUpgrade`; verify a Robolectric migration test upgrades a v1 database file with existing rows and zeroed transport defaults.
- [x] 2.2 Extend `SalaryProfile`, `Installment` and `SalaryRepository` for transport fields and absences (list/add/remove with unpaid-only guard, payment-week range check and uniqueness); verify repository tests cover persistence, unpaid-only rejection, duplicate absence rejection and cascade cleanup.

## 3. Payment-week calculation

- [x] 3.1 Implement payment-week derivation in `InstallmentPlanner` (Monday start via `previousOrSame(MONDAY)`, seven-day business-day count through `CalendarEngine`, outside-coverage exception, transport cents with zero clamp); verify unit tests for 15/06/2027 (5 days), 26/05/2027 (3 days), 15/10/2027 (3 days), 30/12/2027 (4 days across the year boundary), February 2027 and a zero daily value.
- [x] 3.2 Thread the daily transport value through profile save and month generation/unpaid-future resync, updating existing planner and repository tests for the new signatures; verify tests show unpaid snapshots follow the new value while received snapshots stay fixed.

## 4. User interface

- [x] 4.1 Add the `Transporte por dia útil (R$)` field to the profile dialog with centavos parsing and non-negative validation; verify the value persists and unpaid future cards refresh.
- [x] 4.2 Show Salário, Transporte (with week/day/absence basis) and Total rows on each card, plus the merged received amount and date for received installments; verify unpaid, received, zero-transport and cross-month-week states on the emulator.
- [x] 4.3 Add the absence action for unpaid installments with a multi-choice dialog limited to the payment week's business days; verify add/remove changes transport only, clamps at zero, and received installments block edits until reopened.

## 5. Documentation and integration

- [x] 5.1 Update `README.md` for transport configuration, payment-week basis, absence deductions, the merged received amount and neutral calendar naming; verify the documented behavior matches the app.
- [x] 5.2 Run the full Java unit suite and Python calendar dataset tests, build the debug APK, install it on the API 37 emulator and verify one end-to-end month: saved daily value, payment-week transport, an absence reducing transport only, merged received amount, receipt retrieval, offline use and no employer name in the build.

## Workflow follow-up

- Archive the change after review so `openspec/specs/salary-payments/spec.md` absorbs the updated requirements.
