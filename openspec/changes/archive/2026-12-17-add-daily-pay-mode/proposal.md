# Proposal

## Why

The app currently supports only one monthly-paid profile with two installments. Some work is paid per day, where the user schedules forecast work dates, records attendance, and pays one or several worked days together. Adding a daily-pay work mode to the same single profile lets both payment models coexist without a separate app.

## What Changes

- Add `work_mode` (`MONTHLY` or `DAILY`) and a daily rate to the single profile; switching modes is free and preserves both datasets.
- Add daily mode UI: schedule forecast work dates on any date, reschedule or cancel planned days, mark arrived days as worked, and add unscheduled worked days directly.
- Snapshot daily rate plus daily transport on each planned/worked day and refresh planned and unpaid worked days when the profile values change.
- Record daily payments for one worked day or a group of worked days, with actual total amount, received date, optional receipt, and reopening that releases the days.
- Pause monthly reminders and hide monthly-only features while daily mode is active; restore them when returning to monthly mode.

## Capabilities

### New Capabilities

- `daily-work-payments`: Daily work scheduling, rescheduling/cancellation, worked days, snapshot amounts, individual/group daily payments, daily receipts, and mode-specific behavior.

### Modified Capabilities

- `salary-payments`: The single profile gains a freely switchable work mode, and reminders remain monthly-only while daily mode is active.

## Impact

- Database schema v3 migration adds profile daily fields, daily work day/payment tables, and generalizes receipt ownership to monthly installments or daily payments.
- Repository, receipt store, reminders scheduling, and MainActivity add daily-mode models and UI.
- Units tests cover schema migration/v2 data preservation, daily scheduling/status transitions, payments, receipts, snapshots, and mode switching. README and specs are updated.
