# Proposal

## Why

Money fields currently prefill formatted currency strings like `R$ 1.234,56` and repeat units in long labels, so users must edit inside formatted text instead of entering a value. The employee profile form also shows every field for both work modes, mixing monthly installment and reminder fields with daily rate fields regardless of the selected mode.

## What Changes

- Introduce a shared currency input that shows a fixed `R$` prefix and formats digits as Brazilian reais while typing, so the user only enters digits.
- Apply the shared currency input to all money entry forms: employee profile, monthly payment receipt, and daily payment.
- Shorten money field labels to plain nouns without duplicated currency units.
- Show only the fields relevant to the selected work mode in the employee profile form: monthly fields (installments, business-day transport, reminder time) for monthly mode and daily fields (daily rate, worked-day transport) for daily mode.
- Move the work mode selector near the top of the employee form.
- Keep inactive-mode values intact when switching modes or saving, so both monthly and daily datasets are preserved.
- Hide the reminder time from the profile summary when the active mode is daily.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `salary-payments`: profile configuration and monthly payment amount entry use the shared currency input; the monthly profile form shows only monthly fields and requires only those for validation.
- `daily-work-payments`: the profile form shows only daily fields when daily mode is active while preserving stored monthly values, and daily payment amount entry uses the shared currency input.

## Impact

- Shared form components and formatting helpers for currency input.
- Employee profile sheet used from the employees list and settings.
- Monthly payment receipt sheet, daily payment sheet, and settings profile summary.
- Money formatting unit tests and relevant UI tests.
