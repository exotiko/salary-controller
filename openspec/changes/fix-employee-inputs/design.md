# Design

## Context

See `proposal.md` for motivation and the delta specs for required behavior.

Current implementation details that shape the approach:

- `ProfileSheet` keeps amount fields as formatted strings produced by `formatCents(...)` (for example `R$ 1.234,56`) and parses them with `parseCents(...)` on save. It renders every field for both work modes and parses every field on save.
- `PaymentReceivedSheet` and `DailyPaymentFormSheet` use the same `formatCents`/`parseCents` string pattern with `SheetTextField`.
- `SalaryProfile` stores `firstExpectedCents`, `secondExpectedCents`, `transportDailyCents`, `reminderHour`, `reminderMinute`, `dailyRateCents`, and `workMode`. The transport column is shared; only its label differs by mode. Both modes' profile data already persist in the same row.
- Repository validation accepts nonnegative amounts and a valid work mode; inactive-mode fields still exist in storage and must stay valid.

## Goals / Non-Goals

**Goals:**

- A single reusable currency input used by every money entry sheet.
- Digit-only editing where the displayed value is derived from raw digits, never parsed from formatted text.
- Profile form that renders only the fields of the active mode and only parses/updates those fields.
- Preserve stored values of the inactive mode when saving.

**Non-Goals:**

- No database or sync schema changes.
- No change to payment calculations, daily snapshots, or reminder scheduling.
- No locale switch beyond the existing `pt-BR` formatting.

## Decisions

**Raw digit string as field state**

`MoneyField` will own a string containing only digits (capped at 13 digits to fit `Long` cents) and display a value derived by a pure formatter. `onValueChange` filters non-digits from the incoming text so paste, backspace, caret edits, and selection replacement all reduce to the digit sequence. The field always has at least `"0"` so it displays `0,00` and the fixed `R$` prefix is always visible.

- Alternative: keep free-form text and normalize on save. Rejected because it still allows malformed intermediate input and does not give the live formatted value the user asked for.

**Formatting helpers in `Formatting.kt`**

Add pure, unit-tested helpers alongside `formatCents`/`parseCents`:

- `formatMoneyDigits(digits: String): String` — normalize digits, insert the decimal comma before the last two digits, and group thousands with `.` (for example `"123456"` renders `1.234,56`; `"1"` renders `0,01`; `"0"` renders `0,00`).
- `parseMoneyDigits(digits: String): Long` — convert normalized digits directly to cents (or `0` for empty/zero).
- `moneyDigitsFromCents(cents: Long): String` — produce the initial digit state from a stored amount.

Existing `formatCents`/`parseCents` remain for display text, tests, and non-editing uses.

**`MoneyField` composable**

Add `MoneyField` beside `SheetTextField` in the shared form components. It uses `OutlinedTextField` with `prefix = { Text("R$") }`, `keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ...)`, and a short label passed by the caller. The label carries no `(R$)` or mode suffix; the mode-specific wording lives in the field label only when needed (`Transporte por dia útil` versus `Transporte por dia trabalhado`).

**Mode-specific profile sheet**

Reorder `ProfileSheet` to place the name first, the `Mensal | Diário` segmented control next, then conditionally render:

- `MONTHLY`: first installment, second installment, transport (business-day label), reminder time.
- `DAILY`: daily rate, transport (worked-day label).

On save, parse only the fields of the active mode. Pass the existing stored values for fields of the inactive mode (and for reminder values when daily) into `addEmployee`/`saveProfile` so hidden data is never overwritten or required. New blank profiles use the existing defaults (zeros, 09:00, monthly mode). Switching the segmented control only changes which fields are shown; it does not save by itself.

**Settings summary**

Render the reminder-time summary line in `AjustesScreen` only when the active profile is in monthly mode.

**Payment sheets**

Replace `SheetTextField` with `MoneyField` in `PaymentReceivedSheet` and `DailyPaymentFormSheet`, initializing digits from the stored or expected amount and parsing with `parseMoneyDigits` on save.

## Risks / Trade-offs

- [Digit-only mask makes replacing a prefilled value require clearing or selecting all first] -> Keep standard text selection behavior; typing after clearing repeatedly reduces to the new digits, and the displayed `0,00` baseline stays stable.
- [13-digit cap could reject very large amounts] -> 13 digits in cents represents up to R$ 99,999,999,999.99, far beyond salary values; cap prevents overflow in `Long`.
- [Hiding fields could accidentally zero them on save] -> Profile save explicitly passes stored inactive-mode values, covered by a test scenario and task.
- [Existing tests assert old prefilled formatted strings] -> Update affected tests to assert digit-mask behavior and short labels.

## Migration Plan

No data migration. Existing stored cents initialize the new fields via `moneyDigitsFromCents`. Strings in `strings.xml` can be updated in place; no sync payload or database version changes.

## Open Questions

None.
