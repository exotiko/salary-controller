# Tasks

## 1. Data model and migration

- [x] 1.1 Add schema v3 profile mode/daily rate columns, daily work/payment tables, and receipt ownership migration preserving v2 rows; verify migration tests.
- [x] 1.2 Add data models and repository APIs for profile mode, daily days, rescheduling/cancelling/working, snapshot refresh, payments, reopening, and receipt ownership; verify repository tests.

## 2. Daily receipts and UI

- [x] 2.1 Extend ReceiptStore for daily payment receipts and removal semantics; verify receipt tests.
- [x] 2.2 Add daily profile mode selection and conditionally show monthly/daily profile fields; verify activity tests and manual UI.
- [x] 2.3 Implement daily schedule/worked cards and actions (schedule, add worked, reschedule, cancel, mark worked, reschedule cancelled).
- [x] 2.4 Implement individual/group daily payment flow, reopen, and receipt attach/open/remove on daily payments; verify end-to-end repository/activity behavior.

## 3. Mode switching, reminders and documentation

- [x] 3.1 Wire mode switching to preserve datasets, pause/cancel monthly reminders in daily mode, restore them in monthly mode, and hide monthly controls in daily mode; verify reminder tests.
- [x] 3.2 Update README and OpenSpec specs/design for daily mode; verify `openspec validate add-daily-pay-mode --strict`.
- [x] 3.3 Run full JVM/Robolectric, Python server tests, and assembleDebug; verify all pass.
- [x] 3.4 Build a new app version with default server address, check whether update server is running, restart it with latest APK if needed, and verify emulator daily-mode end-to-end while preserving existing data.

## Workflow follow-up

- Archive `add-daily-pay-mode` after implementation/review.
