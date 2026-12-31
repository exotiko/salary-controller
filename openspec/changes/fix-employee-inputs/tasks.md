# Tasks

## 1. Currency Input Foundation

- [x] 1.1 Add `moneyDigitsFromCents`, `formatMoneyDigits`, and `parseMoneyDigits` helpers to `Formatting.kt`, covering leading zeros, cent scaling, thousands grouping, and the 13-digit cap; verify with unit tests in `MoneyFormattingTest`.
- [x] 1.2 Add a shared `MoneyField` composable with a fixed `R$` prefix, digits-only filtering, numeric keyboard, and live Brazilian formatting; verify with a compose test that typing digits displays the formatted value with the prefix and ignores non-digit input.

## 2. Mode-Specific Employee Profile

- [x] 2.1 Rework `ProfileSheet` to place the work mode selector below the name, show only monthly fields (installments, business-day transport, reminder time) or only daily fields (daily rate, worked-day transport), and parse only active-mode fields while passing stored inactive-mode values on save; verify with tests that both modes render only their fields and saving in one mode preserves stored values of the other mode.
- [x] 2.2 Use `MoneyField` and short labels without currency units in the profile form, and hide the reminder summary line in `AjustesScreen` when the active mode is daily; verify with tests and string resource checks.

## 3. Payment Sheets and Verification

- [x] 3.1 Replace the amount `SheetTextField` with `MoneyField` in `PaymentReceivedSheet` and `DailyPaymentFormSheet`, updating payment amount labels to short text without `(R$)`; verify the project compiles and payment tests pass.
- [x] 3.2 Run the full unit test suite with `./gradlew testDebugUnitTest` and verify all tests pass.

## Workflow follow-up

- Archive the change after review and verification.
