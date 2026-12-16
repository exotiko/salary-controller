# Proposal

## Why

The salary ledger tracks only the two salary installments, so transport money paid per business day is still worked out by hand, and the bundled calendar still carries the source employer's name in UI text and data. The app should calculate transport from the payment week of each installment, deduct recorded absences from transport only, show salary, transport and their sum, and refer to the calendar simply as Manaus 2027.

## What Changes

- Add a fixed daily transport value to the salary profile (integer centavos per business day; zero means no transport).
- For each installment, compute transport from the Monday-to-Sunday calendar week containing its adjusted due date: count business days in that week using the selected Manaus 2027 calendar, subtract recorded absences, clamp at zero, and multiply by the daily transport value. Snapshot the payment week, business-day count and daily value with the installment.
- Let the user record and remove absence dates per installment, restricted to business days of that installment's payment week. Each absence deducts one daily transport value from transport only; the salary amount and due date never change. Absences are editable only while the installment is unpaid.
- Show expected salary, expected transport (with business-day and absence basis) and the total expected amount on each installment. Recording a received payment captures one merged actual amount for salary plus transport; receipts stay attached to the installment.
- Changing the daily transport value recomputes unpaid future installments only; received installments keep their transport snapshot.
- Rename the selected calendar to **Manaus 2027** everywhere: app UI, bundled calendar JSON and its copies, calendar documentation, source ids, code comments and README. Remove the employer name from living specs, app text and bundled data. The dataset id `manaus-2027` stays.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `salary-payments`: adds daily transport configuration, payment-week transport calculation, absence deductions from transport only, salary/transport/total display with a merged received amount, and neutral Manaus 2027 calendar naming.

## Impact

- Android app: profile dialog and repository (`SalaryProfile`, `SalaryRepository`, `SalaryDbHelper`), installment planning (`InstallmentPlanner`), installment model and UI cards/actions (`MainActivity`), database migration v1 to v2 (additive), unit tests.
- Bundled calendar data and documentation: `calendar/manaus-2027.json`, its `res/raw` and test copies, `calendar/manaus-2027.md`, `calendar/sources.md`, `calendar/business_days.py`, `README.md`.
- No network, account or cloud behavior changes; salary, transport and receipt data stay local to the device.
