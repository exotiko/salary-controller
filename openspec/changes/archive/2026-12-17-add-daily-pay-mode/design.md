# Design

## Context

See `proposal.md`. The app is a single-profile programmatic Android app using SQLite schema v2, monthly installments, local receipts, and the selected Manaus 2027 calendar. Daily mode adds a separate date/payment workflow while preserving all monthly data and existing receipt files.

## Goals / Non-Goals

**Goals:**
- Single profile with freely switchable `MONTHLY`/`DAILY` mode and preserved datasets.
- Daily schedule (`PLANNED`/`WORKED`/`CANCELLED`) on any date, with daily rate + transport snapshots and individual/grouped payments.
- Additive schema v3 migration that keeps monthly rows and receipt files intact.
- Daily payments can own receipts through the existing private receipt storage/provider.

**Non-Goals:**
- Multiple employees or profiles.
- Daily reminders/alarms.
- Separate transport/absence workflows in daily mode.
- Reworking monthly installment calculations or calendar behavior.

## Decisions

### Schema v3 and receipt ownership
- `salary_profile` gains `work_mode TEXT NOT NULL DEFAULT 'MONTHLY'` and `daily_rate_cents INTEGER NOT NULL DEFAULT 0`.
- `daily_work_day` stores `id`, unique `work_date` ISO, `status` (`PLANNED`, `WORKED`, `CANCELLED`), snapshot `daily_rate_cents`, `transport_daily_cents`, timestamps.
- `daily_payment` stores `id`, `actual_cents`, `received_date` ISO, timestamps.
- `daily_payment_day` links `payment_id` to `work_day_id` with `UNIQUE(work_day_id)` so every worked day is covered at most once.
- Receipts move to nullable `installment_id` / `daily_payment_id` with a check that exactly one owner is set. v2→v3 migration renames/copies the existing receipt rows, recreates the table with both foreign keys, and preserves all file paths/IDs. v1 upgrades also run v2 additions first.

### Daily lifecycle and snapshots
- Add planned or direct worked dates with profile `daily_rate_cents + transport_daily_cents` snapshot. Dates accept any valid ISO date; selected calendar remains visible.
- Planned/cancelled entries may be rescheduled (reschedule sets status back to `PLANNED`); duplicate dates are rejected. Worked dates cannot be rescheduled and lock their date.
- Planned entries may be marked worked or cancelled. Direct worked entries start `WORKED`.
- Saving a daily profile refreshes snapshots for all `PLANNED` days and `WORKED` days not covered by a payment; paid days keep their snapshots.

### Payments and receipts
- Payment selection requires one or more `WORKED` days with no payment link. One transaction inserts `daily_payment` and `daily_payment_day` rows with the actual total/date; expected sum is derived from day snapshots and actual amount may differ.
- Per-day payment is a single-item selection; group payment uses a multi-choice list of unpaid worked days.
- Reopening removes the payment (cascading links and receipt metadata) after deleting attached receipt files through the receipt store; linked days become unpaid again.
- ReceiptStore gains daily-payment import/list methods while sharing file validation/storage; the existing read-only ReceiptProvider URI works by receipt id for both owners.

### Mode switching and UI
- Profile dialog adds work-mode radio buttons and conditionally shows monthly amount/reminder fields or daily rate fields; daily transport stays visible for both modes since monthly transport and daily per-worked-day transport use the same profile `transport_daily_cents`.
- Monthly render path is unchanged when mode is monthly; daily render path provides schedule/worked-day buttons, daily cards, individual pay action, grouped pay action, reschedule/cancel/worked actions, reopen payment, and receipt actions.
- Switching to daily cancels monthly reminder alarms; switching to monthly reschedules unpaid reminders. Daily mode hides monthly reminder controls and does not create alarms.
- SharedPreferences update server settings and existing receipts remain untouched.

## Risks / Trade-offs

- **[Receipt table migration on SQLite]** -> Copy rows into recreated table transactionally in onUpgrade; add migration test preserving v2 receipts and file metadata.
- **[Duplicate scheduled dates]** -> Unique date check with friendly validation before insert/reschedule.
- **[Time zone/date parsing]** -> ISO storage, `dd/MM/yyyy` input with existing strict parser and Manaus default date.
- **[Large schedule list]** -> Daily cards are sorted by date and simple enough for local monthly use.
- **[Mode switch hides reminders]** -> Cancel/reschedule logic is explicit and tests cover both transitions.

## Migration Plan

Ship schema v3 with additive profile columns, new daily tables, and transactional receipt-table copy from v2. Existing monthly profile/data/receipt rows remain usable; rollback to a v2 build is unsupported as usual.
