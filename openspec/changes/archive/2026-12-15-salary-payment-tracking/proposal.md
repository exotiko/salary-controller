# Proposal

## Why

People paid in split installments need a simple way to know when each payment is expected, account for Manaus-specific non-business days, and keep a private record of what was actually received. A standalone Android app can provide these reminders and records locally without tying salary information to another product or requiring a cloud account.

## What Changes

- Create a standalone native Android application for tracking one person's salary in the first release, with a data model that can accommodate a second person in a later change.
- Configure expected amounts for two monthly installments, nominally due on the 15th and 30th; use the last calendar day of February for its second installment.
- Calculate 2027 due dates by moving backward to the nearest weekday not listed in the user-selected Sidia Manaus 2027 calendar, including its holidays and bridge days. The source is specific to that workplace calendar and year; dates outside verified calendar coverage must be surfaced for confirmation rather than inferred from unrelated calendars.
- Notify the user on the calendar day before and on each adjusted due date, at a configurable local reminder time.
- Let the user record that an installment was received, including the actual amount received, and attach a photo or PDF receipt.
- Store salary records and receipt files locally on the Android device; no account, cloud sync, or remote storage in the first release.

## Capabilities

### New Capabilities
- `salary-payments`: Configure a salary profile, calculate monthly installment dates using a Manaus non-business-day calendar, schedule reminders, record received payments and receipts, and keep the data local to the device.

### Modified Capabilities

None. This is a new, standalone project with no existing capability specifications.

## Impact

- New native Android application and project/build configuration in this repository.
- Local persistence for salary settings, monthly installment/payment records, calendar metadata, and receipt files.
- Android notification permission and scheduling behavior, including rescheduling after device restart or relevant settings changes.
- Bundle the user-selected **Sidia Manaus 2027** calendar as the offline date source for 2027, preserving its labels and workplace bridge days. It applies only to the selected 2027 calendar; future years require another selected calendar rather than silently projecting or substituting other findings.
- No UbiraHUB integration, server API, user account, or cloud service.
