# Design

## Context

See `proposal.md` for motivation and `specs/salary-payments/spec.md` for requirements. The app is a single-screen, local-only Android application in Java: `CalendarEngine` evaluates business days for 2027 from the bundled `manaus_2027.json`; `InstallmentPlanner` snapshots two installments per month (nominal 15th and 30th, February month-end) with due dates moved backward to the previous business day; SQLite schema v1 stores the profile, installments, reminders and receipts. The UI is built programmatically with the warm paper theme. All money is integer centavos.

## Goals / Non-Goals

**Goals:**

- Compute transport per installment from the Monday-to-Sunday week containing the adjusted due date, using the same selected 2027 calendar.
- Snapshot the payment week, business-day count and daily transport value on the installment; absences subtract from transport only.
- Keep received salary history immutable while unpaid future installments follow profile changes.
- Keep existing data through an additive v1 to v2 database migration.
- Present the calendar as Manaus 2027 everywhere in the app, bundled data and documentation.

**Non-Goals:**

- Independent weekly transport payments or transport-only records; transport always belongs to a salary installment.
- Attendance tracking beyond dated absences inside the installment's payment week.
- Business-day calculation for years without a selected calendar.
- Changing the dataset id `manaus-2027` or the stored calendar semantics.

## Decisions

### Payment week anchor

The payment week starts on the Monday of the ISO week containing the installment's adjusted due date and ends the following Sunday. `InstallmentPlanner` counts business days by evaluating all seven dates: Saturday and Sunday are non-business by definition; a Monday-to-Friday date evaluated as outside calendar coverage raises `CalendarEngine.OutsideCalendarCoverageException` instead of being assumed a business day. Every 2027 payment week is fully covered by the bundled calendar (the December 30 week only crosses into 1-2 January 2028 on weekend days). Alternative half-month windows (1-15, 16-end) and whole-month transport on one installment were rejected during exploration.

### Transport snapshot and formula

The installment stores `transport_week_start`, `transport_week_business_days` and `transport_daily_cents` as a snapshot. Transport is computed as `max(0, transport_week_business_days - absence_count) * transport_daily_cents`. Absence dates live in a separate table so the formula stays derivable and no stale stored total can drift. Because the daily value and week count are snapshotted, received installments keep their amount when the profile changes; unpaid installments are recomputed by the existing "update unpaid future installments" flow.

### Absences

`installment_absence` rows are unique per installment and date and cascade on installment deletion. The UI only offers the payment week's business days as selectable dates. The repository enforces that the installment exists, is `UNPAID`, and that the date falls inside the stored payment week; the UI additionally validates the date with `CalendarEngine` before writing. Editing absences on a received installment requires reopening it first, matching the existing snapshot rule.

### Display and merged received amount

Cards show ledger rows instead of three columns (three currency columns do not fit a 411dp phone at readable sizes): Salário, Transporte with a basis line such as `Semana 24-30/05 - 3 dias úteis - 1 falta`, then a divider and Total. A received installment additionally shows the merged received amount with its date; the received dialog is labelled `Valor recebido (salário + transporte)`. Zero transport is displayed as `R$ 0,00` with its day basis so the absence of transport is explicit.

### Database migration

`SalaryDbHelper` moves to version 2. `onCreate` creates the new schema; `onUpgrade` for versions below 2 runs additive statements only:

- `ALTER TABLE salary_profile ADD COLUMN transport_daily_cents INTEGER NOT NULL DEFAULT 0`
- `ALTER TABLE installment ADD COLUMN transport_week_start TEXT`
- `ALTER TABLE installment ADD COLUMN transport_week_business_days INTEGER NOT NULL DEFAULT 0`
- `ALTER TABLE installment ADD COLUMN transport_daily_cents INTEGER NOT NULL DEFAULT 0`
- create `installment_absence`

Existing installments read as zero transport until an unpaid month is regenerated or the profile is saved and the unpaid future sync recomputes snapshots. No rows are deleted or rewritten.

### Calendar naming

The UI caption becomes `Calendário selecionado: Manaus 2027`. Dataset metadata renames the source id to `manaus-2027-source`, the title to `Calendário Manaus 2027`, and removes the employer name from scope, notes and documentation. The dataset id `manaus-2027` is kept because it is the stable key stored in profile, installment and receipt records and validated by `CalendarEngine`; renaming it would require a data migration for no user-visible benefit. The canonical JSON in `calendar/` and the identical copies in `app/src/main/res/raw/` and `app/src/test/resources/` are updated together and verified by hash.

## Risks / Trade-offs

- **[Only the two payment weeks carry transport]** → The user confirmed this pay structure; counts are pinned in tests (2027: 115 paid transport days). The basis line shows the week range so the rule is visible.
- **[Cross-month payment weeks]** → The December 30 week ends in January; June 30 pays 1-2 July. The week range on the card makes this explicit.
- **[Absences forgotten before marking received]** → Absence editing is blocked on received installments; the user can reopen, adjust and record again.
- **[Legacy rows show zero transport]** → Unpaid months regenerate on demand and on profile save; received history intentionally stays as recorded.
- **[Source id rename could break audits]** → Only metadata changes; tests validate every entry references an existing source id and preserve the transcribed labels.
- **[Database downgrade]** → Not supported; the debug app may fail on a v1 build reading a v2 database, which is acceptable for this local-only release.

## Migration Plan

Ship schema v2 with additive migration in the same build as the new UI. Replace the calendar JSON copies and documentation together. Existing users keep all data; received installments are untouched. Rollback is limited to reinstalling a previous build, which cannot read the newer schema.

## Open Questions

None.

