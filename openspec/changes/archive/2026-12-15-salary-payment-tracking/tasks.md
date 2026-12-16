# Tasks

## 1. Selected calendar and Android project foundation

- [x] 1.1 Transcribe the user-selected Sidia Manaus 2027 image into the documented JSON calendar with source provenance and all displayed holiday/bridge dates, retaining the April 21/23 and Ash Wednesday source labels; verify the extracted dates against manaus-2027.md and confirm every listed date is excluded only for this selected 2027 calendar.
- [x] 1.2 Define and document the versioned offline calendar format, selected source, source labels, coverage year, and explicit handling for dates outside coverage; verify the dataset can be audited and evaluated without network access and is not silently projected to other years.
- [x] 1.3 Use the Android SDK and API 37 emulator already configured by Android Studio at D:\AndroidStudioData; record the supported target and notification permission behavior, then verify a clean debug build can be installed and run on the emulator.

## 2. Calendar and installment date rules

- [x] 2.1 Implement Manaus calendar-date calculation for the 15th, 30th, and February month-end with backward adjustment against weekends and the selected 2027 Sidia dates; verify unit tests cover every listed holiday/bridge day, both Tiradentes dates, the whole Ash Wednesday date, consecutive non-business dates, leap/non-leap February, and the 2027 coverage boundary.
- [x] 2.2 Load and validate the user-selected 2027 offline calendar dataset with source and coverage metadata; verify tests reject invalid entries, incorrect source years, and out-of-coverage dates without substituting a different calendar.
- [x] 2.3 Document that future-year salary calculations require the user to select/provide a new calendar; verify the app does not project the 2027 Sidia list into other years.

## 3. Local salary and payment records

- [x] 3.1 Define and implement local persistence for the single first-release salary profile, expected installment amounts in integer centavos, monthly installment snapshots, received state, actual amount, and receipt date; verify persistence tests cover Brazilian currency precision and app restart.
- [x] 3.2 Implement monthly installment generation and update behavior with stable installment identities; verify repeated generation creates no duplicates, changed settings update unpaid future installments, and received history remains unchanged.
- [x] 3.3 Add tests and user-facing documentation for device-local data retention and the possibility of loss when app data is cleared or the app is uninstalled; verify no cloud/account behavior is presented as available.

## 4. Local notifications

- [x] 4.1 Implement configurable local reminder time and deterministic day-before/due-date reminder identities for unpaid installments; verify scheduling tests create exactly two reminders per unpaid installment at the configured Manaus wall-clock time.
- [x] 4.2 Implement reminder replacement and cancellation when time/settings/payment state changes; verify tests prove no duplicate reminders remain and marking a payment received cancels future reminders.
- [x] 4.3 Restore or recalculate pending reminders after device restart and time-zone changes, and handle denied notification permission; verify behavior on the minimum supported Android version and document the permission/OS delivery limitations in the UI.

## 5. Receipt attachments

- [x] 5.1 Implement user-initiated photo/PDF selection and copying to app-private storage with per-installment metadata; verify tests cover supported formats, unreadable/unsupported input, and persistence after app restart.
- [x] 5.2 Implement receipt viewing and removal, deleting an app-managed file only when it is no longer referenced; verify the attachment association and storage cleanup behavior with tests.
- [x] 5.3 Verify receipt contents and salary records are not logged or transmitted, and document supported file types and any size limits; confirm through code/dependency and network-permission review.

## 6. User interface and integration verification

- [x] 6.1 Implement the first-release salary overview, installment details, expected/actual amount entry, payment status, receipt actions, reminder-time setting, and calendar coverage/freshness warnings; verify UI tests cover the principal unpaid, received, permission-denied, and unverified-calendar states.
- [x] 6.2 Run the full test suite and build/install the application on the supported Android target; verify an end-to-end month flow from configured salary through adjusted due dates, both reminders, payment recording, and receipt retrieval, including offline use.
- [x] 6.3 Review the packaged application for accidental UbiraHUB dependencies, account/cloud features, or network paths carrying salary/receipt data; verify the first-release build remains standalone and local-only.
