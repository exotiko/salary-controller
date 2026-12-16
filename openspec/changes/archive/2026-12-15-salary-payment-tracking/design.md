# Design

## Context

See `proposal.md` for the motivation and `specs/salary-payments/spec.md` for user-visible requirements. This is a new, standalone native Android application; there is no existing application stack or data model in this repository. For 2027, the user explicitly selected the Sidia Manaus calendar image transcribed at `calendar/manaus-2027.md` and `calendar/manaus-2027.json`.

## Goals / Non-Goals

**Goals:**

- Keep salary data and receipt files on the device while supporting scheduled Android reminders.
- Calculate dates in the `America/Manaus` time zone against the selected 2027 calendar.
- Keep payment records available offline and identify dates outside the source's year coverage.
- Structure payment records so a second salary profile could be added in a later change.

**Non-Goals:**

- Cloud synchronization, remote accounts, server-side storage, or integration with UbiraHUB.
- A second-person workflow in the first release.
- Payroll processing, employer integrations, tax calculations, or financial advice.
- Treating the Sidia workplace image as legal advice or a universal calendar for every Manaus employer.

## Decisions

### Native Android project

Build a standalone native Android application using Java and Android Views. Use the existing Android Studio JDK 25 and SDK at `D:\AndroidStudioData`, compile against the installed API 37 platform and Build Tools 36.0.0, and test using the configured `Medium_Phone_API_37.0` AVD. Set minSdk to API 26 (Android 8.0) as the initial baseline. Android 13 and later require runtime notification permission; denied permission leaves in-app due dates visible and prevents claiming system reminders are enabled. Pin a Gradle wrapper and Android Gradle Plugin version compatible with JDK 25 and the installed SDK. Do not install a second SDK or accept SDK licenses as part of this change.

### Local persistence boundary

Persist profile settings, installment records, reminder preferences, calendar metadata, and receipt metadata in app-private local storage. Store copied receipt files under the app's private files directory. Do not add analytics, accounts, backend APIs, or upload paths for salary records or receipts. App data may be lost when Android app data is cleared or the app is uninstalled; disclose this limitation.

### Money and installment identity

Represent amounts as integer minor currency units (centavos) and format them for `pt-BR`. Give each installment a stable identity based on profile, year/month, and sequence. Snapshot expected amount and due date per generated installment; later setting changes must not rewrite received history.

### Selected calendar and business-day calculation

Use calendar dates (not UTC instants) in `America/Manaus`. For 2027, use only `calendar/manaus-2027.md` and `calendar/manaus-2027.json`. Treat weekends and every image-listed date, including bridge days, as non-business dates. Exclude both Tiradentes dates (21 and 23 April) and exclude the full 10 February date while retaining the source's “until noon” note for display/audit. This is the user's selected calendar policy, not a legal reclassification.

Resolve each nominal date (15th, 30th, or February's final day) and step backward one calendar day at a time until reaching a weekday absent from the selected 2027 date list. Dates outside 2027 return a needs-calendar state; never project the 2027 list or substitute another researched calendar.

### Notifications

Represent reminder identity deterministically per installment and reminder kind (`day-before`, `due-date`) to make replacing/canceling schedules idempotent. Schedule both at the user-configured wall-clock time in Manaus. Use Android's supported local scheduling mechanism and avoid exact-alarm privileges unless required. Handle denied notification permission, device restart, schedule changes, payment state changes, and time-zone changes. Explain Android battery/permission limitations in the UI.

### Receipt selection and storage

Use Android's system document/photo picker, accept supported images and PDF, validate readability, and copy selected content to app-private storage. Keep metadata linked to its installment. Removing an attachment removes its app-managed copy when safe. Do not upload, OCR, parse, or automatically share receipt contents.

## Risks / Trade-offs

- **[The selected workplace calendar has internal conflicts and a half-day label]** → The user selected this source; apply both listed April dates and all of February 10 for day-only calculations while retaining the source labels in data/display.
- **[The selected calendar covers 2027 only]** → Return a needs-calendar state for other years until a new calendar is selected; do not infer from the unrelated research.
- **[Android may defer or block reminders]** → Request notification permission clearly, restore schedules after reboot/settings changes, show in-app due dates, and explain OS limitations.
- **[Local-only data is lost with app removal or device failure]** → Disclose this risk; do not promise recovery.
- **[Receipt files may consume device storage or contain sensitive information]** → Keep files app-private, provide removal controls, reject unreadable/unsupported files, and avoid sending contents to logs or network services.
- **[Calendar changes can shift unpaid future due dates]** → Record dataset version and update only unpaid future installments; preserve received history.

## Migration Plan

There is no existing app or user data to migrate. Package the first-release app and selected 2027 calendar. Reconcile generated unpaid installments and reminders idempotently. If a date is outside calendar coverage, surface the limitation instead of treating it as confirmed. No remote migration is involved.

## Open Questions

- Which calendar will the user select for years after 2027? Until one is selected, future-year due dates remain outside coverage.
- Should users have a manual export/backup path? The current decision is no cloud sync; manual export remains out of scope until explicitly requested.