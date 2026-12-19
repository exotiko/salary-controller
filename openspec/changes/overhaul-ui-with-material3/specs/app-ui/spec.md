# Spec Delta

## Purpose

Defines the Material 3 app shell, navigation, theming, mode-specific payment screens, sheet-based forms, feedback, motion, state preservation, accessibility, and localization of the salary controller UI.

## ADDED Requirements

### Requirement: Present three top-level destinations
The app SHALL present three top-level destinations — Pagamentos as the start destination, Funcionários, and Ajustes — and SHALL adapt navigation chrome by window width, using a bottom navigation bar on compact widths and a navigation rail on wider widths.

#### Scenario: Start destination
- **WHEN** the app opens
- **THEN** it displays Pagamentos and exposes Pagamentos, Funcionários, and Ajustes in the navigation chrome

#### Scenario: Switch destinations
- **WHEN** the user selects Funcionários or Ajustes and later returns to Pagamentos
- **THEN** the selected destination's content is shown and Pagamentos returns to the active employee's ledger

#### Scenario: Wide window
- **WHEN** the app window is wide enough for an expanded layout
- **THEN** the shell shows a navigation rail instead of a bottom bar and keeps all three destinations reachable

### Requirement: Show and switch the active employee on Pagamentos
The Pagamentos destination SHALL display the active employee's name, work mode, and selected Manaus 2027 calendar reference, and SHALL let the user switch to another existing employee without leaving Pagamentos.

#### Scenario: Display active employee
- **WHEN** Pagamentos opens
- **THEN** the header shows the active employee name or "Sem nome", the work mode, and the selected calendar reference

#### Scenario: Switch from the header
- **WHEN** the user opens the employee switcher on Pagamentos and picks a different employee
- **THEN** that employee becomes active and Pagamentos shows that employee's mode-specific content

#### Scenario: Persist selection
- **WHEN** the app is reopened after switching employees
- **THEN** the previously selected employee remains active

### Requirement: Present monthly work on Pagamentos
In monthly mode, Pagamentos SHALL show a competence selector for choosing a 2027 month and generating its installments, and SHALL list installments as expandable cards showing sequence, adjusted due date, status, and total in the collapsed summary, and salary, transport basis, received amount when present, and status actions in the expanded area.

#### Scenario: Generate month
- **WHEN** the user picks a 2027 month and confirms installment generation
- **THEN** that month's installments are created or refreshed and shown as cards, with snackbar feedback for success or failure

#### Scenario: Collapsed summary
- **WHEN** an installment card is collapsed
- **THEN** it shows the date badge, sequence label, payment status, and total, and the next unpaid installment is visually emphasized

#### Scenario: Expand card
- **WHEN** the user activates an installment card
- **THEN** it reveals salary, transport value and basis, received amount when paid, and the actions allowed for its status

#### Scenario: Calendar coverage note
- **WHEN** the monthly list reaches its end
- **THEN** the note that dates outside 2027 need another selected calendar remains visible

### Requirement: Present daily work on Pagamentos
In daily mode, Pagamentos SHALL show a pending-payment summary for unpaid worked days, an expandable agenda list of daily work days, and a primary scheduling action offering both scheduling a planned day and adding a worked day.

#### Scenario: Pending summary
- **WHEN** unpaid worked days exist
- **THEN** the summary shows their count and total expected amount and offers to start daily payment selection

#### Scenario: No pending days
- **WHEN** no unpaid worked days exist
- **THEN** the summary shows zero pending and starting payment selection reports that no day awaits payment

#### Scenario: Primary scheduling action
- **WHEN** the user activates the primary scheduling action
- **THEN** it offers "Agendar dia de trabalho" and "Adicionar dia trabalhado" with the existing date defaults and validation

#### Scenario: Daily cards
- **WHEN** a daily card is collapsed or expanded
- **THEN** the collapsed state shows the date badge, status title, and expected total, and the expanded state shows the expected breakdown, paid details when applicable, and the actions allowed for the day's status

#### Scenario: Daily rate footnote
- **WHEN** the daily agenda list ends
- **THEN** the daily rate plus transport per worked day remains visible

### Requirement: Host employee management in Funcionários
The Funcionários destination SHALL list all employees with name, work mode, and active indicator, and SHALL let the user switch the active employee, add an employee, and remove the current employee while preserving the existing last-employee and payment-history protections with explanatory feedback.

#### Scenario: List and switch
- **WHEN** the user selects an employee row in Funcionários
- **THEN** that employee becomes active and the row is marked as current

#### Scenario: Add employee
- **WHEN** the user saves a valid new employee from the add action
- **THEN** the employee is stored, becomes active, and appears in the employee list

#### Scenario: Removal blocked
- **WHEN** removing the current employee is not allowed because it is the last employee or has payment history
- **THEN** the action is blocked with an explanatory message and no employee is deleted

#### Scenario: Removal confirmed
- **WHEN** the user confirms removal of a removable current employee
- **THEN** the employee is deleted and the screen refreshes with a remaining active employee

### Requirement: Host settings and updates in Ajustes
The Ajustes destination SHALL host the active employee's profile configuration, reminder permission and status controls, the Manaus 2027 calendar coverage note, and the manual local update flow, keeping each flow's existing fields, validation, and outcomes.

#### Scenario: Save profile
- **WHEN** the user saves valid profile values in Ajustes
- **THEN** the profile updates and the existing follow-up effects for snapshot refresh, reminder rescheduling, and feedback occur

#### Scenario: Reminder controls
- **WHEN** the active employee is in monthly mode and notification permission is missing or denied
- **THEN** Ajustes offers to activate system reminders and explains that due dates remain visible without notifications

#### Scenario: Daily mode hides monthly reminder actions
- **WHEN** the active employee is in daily mode
- **THEN** monthly reminder activation actions are hidden in Ajustes

#### Scenario: Manual update flow
- **WHEN** the user saves a local server address, checks for an update, or downloads and installs
- **THEN** Ajustes shows the existing status and progress messages and only contacts the server on explicit request

#### Scenario: Calendar coverage note
- **WHEN** Ajustes is shown
- **THEN** it identifies the selected Manaus 2027 calendar and that dates outside 2027 need another selected calendar

### Requirement: Collect form input in modal sheets
The app SHALL collect multi-field form input for profile, employee, payment, rescheduling, daily scheduling, and update settings in modal sheets or dialogs that remain scrollable while the keyboard is open, keep the form open with localized validation feedback when input is rejected, and change no data when dismissed without saving.

#### Scenario: Keyboard and scrolling
- **WHEN** a form sheet is opened on a compact or short-height screen and a field is focused
- **THEN** all fields and the save action remain reachable by scrolling without being covered by the keyboard

#### Scenario: Validation rejection
- **WHEN** the user submits invalid input such as an invalid amount or date
- **THEN** the sheet remains open and presents the localized validation message

#### Scenario: Dismiss without saving
- **WHEN** the user dismisses a sheet or dialog without saving
- **THEN** no data changes

#### Scenario: Save valid input
- **WHEN** the user submits valid input
- **THEN** the sheet closes, the data is saved, and confirmation feedback is shown

### Requirement: Use Material date and time pickers
The app SHALL replace typed date fields and the embedded time widget with Material date and time pickers opened with the current or saved value, rendered in Brazilian Portuguese, and preserving existing date defaults and reminder-time behavior.

#### Scenario: Date selection
- **WHEN** the user edits a payment received date, schedules or reschedules a daily work day, or edits a worked day date
- **THEN** a date picker opens initialized to the existing or default date, and the confirmed date is used and displayed in Brazilian format

#### Scenario: Time selection
- **WHEN** the user edits the reminder time in the profile form
- **THEN** a 24-hour time picker opens initialized to the saved hour and minute, and the confirmed time is saved with reminders rescheduled

#### Scenario: Cancel picker
- **WHEN** the user dismisses a picker without confirming
- **THEN** the previous value remains unchanged

### Requirement: Select multiple days with checkbox lists
The app SHALL present monthly absence dates and unpaid worked days for grouped daily payment as checkbox selection lists in modal sheets with enough context to choose confidently, keeping the existing pre-selection, totals, and validation rules.

#### Scenario: Absences
- **WHEN** the user opens absence selection for an unpaid installment
- **THEN** the period's business days appear with previously recorded absences pre-checked, and saving adds and removes the differences

#### Scenario: Daily payment days
- **WHEN** the user opens grouped daily payment selection
- **THEN** unpaid worked days appear with checkboxes and a running expected total, and continuing with none selected reports that at least one day is required

#### Scenario: Payment prefill
- **WHEN** the user continues from selected days to the daily payment form
- **THEN** the form is prefilled with the selected days' expected total and the current Manaus date as defaults

### Requirement: Apply Material 3 theming with dynamic color and brand fallback
The app SHALL apply a Material 3 color scheme that uses system dynamic color on Android 12 and later when available and otherwise uses a fallback scheme derived from the ember accent (#B4531F), following the system light or dark setting across destinations, sheets, dialogs, pickers, and system bars with legible contrast.

#### Scenario: Dynamic color
- **WHEN** the app runs on Android 12 or later
- **THEN** the active palette derives from the system dynamic color resources in the current light or dark mode

#### Scenario: Fallback palette
- **WHEN** the app runs on Android 8.0 through 11
- **THEN** the light and dark palettes derive from the ember brand accent

#### Scenario: Dark mode follows the system
- **WHEN** the device switches between light and dark theme settings
- **THEN** all destinations, sheets, dialogs, pickers, and system bars update to the matching scheme without restarting the app

#### Scenario: Consistent color roles
- **WHEN** components render across destinations and sheets
- **THEN** they use the shared Material color roles, including container roles for emphasized surfaces and error roles for failures

### Requirement: Draw edge-to-edge with safe insets
The app SHALL draw its background edge-to-edge behind the status and navigation bars and SHALL apply system bar and cutout insets so top chrome, navigation chrome, sheets, and scrollable content never leave interactive controls covered by system bars or display cutouts.

#### Scenario: Vertical insets
- **WHEN** the app is shown on a device with gesture or three-button navigation and a status bar or display cutout
- **THEN** the top app bar, navigation chrome, and sheet controls avoid those areas while the background fills the window

#### Scenario: List end reachable
- **WHEN** the user scrolls a destination's list to its last item
- **THEN** the last item can be fully displayed above the navigation bar or navigation rail insets

### Requirement: Provide snackbar feedback and confirmation dialogs
The app SHALL show transient success, validation, and error messages in a Material snackbar anchored clear of navigation chrome or the active sheet, and SHALL confirm reopening a monthly installment, reopening a daily payment, canceling a planned day, and removing the current employee with an explicit dialog before applying the change.

#### Scenario: Snackbar feedback
- **WHEN** an operation succeeds or fails, or a blocked action is rejected
- **THEN** the result is shown in a snackbar that can be dismissed or replaced by the next message and no data changes on failure

#### Scenario: Confirm before destructive change
- **WHEN** the user requests reopening an installment or daily payment, canceling a planned day, or removing the current employee
- **THEN** a dialog explains the effect with cancel and confirm actions, and nothing changes until the user confirms

### Requirement: Provide tactile and animated interactions
The app SHALL provide Material ripple feedback on interactive controls and SHALL animate card expansion, list item additions and removals, and content switches when the selected month or work mode changes, and SHALL skip non-essential animations when the system removes animations.

#### Scenario: Ripple feedback
- **WHEN** the user presses a button, navigation item, card action, or list row
- **THEN** ripple feedback appears at the press location

#### Scenario: Card expansion
- **WHEN** the user expands or collapses a card
- **THEN** its details reveal or hide with an animated size or visibility transition

#### Scenario: Content changes
- **WHEN** installments or daily days are added, updated, or removed, or the selected month or work mode changes
- **THEN** the affected content transitions or list items animate into their new positions

#### Scenario: Reduced motion
- **WHEN** the system animator duration scale is zero
- **THEN** state changes complete without animated transitions

### Requirement: Preserve UI state across configuration changes
The app SHALL preserve the selected destination, selected month, expanded card states, and list scroll positions across configuration changes such as rotation, dark-theme switching, window resizing, and activity recreation from saved state.

#### Scenario: Rotation
- **WHEN** the device rotates while a destination and expanded cards are open
- **THEN** the same destination, month, card expansion, and list scroll positions are restored

#### Scenario: Theme change
- **WHEN** the system light or dark setting changes
- **THEN** the same destination and UI state remain on screen with the new palette

#### Scenario: Activity recreation
- **WHEN** Android recreates the activity from saved state
- **THEN** the selected destination, selected month, and expanded card states are restored

### Requirement: Meet accessibility touch and labeling requirements
The app SHALL give every interactive control a touch target of at least 48dp, SHALL expose localized labels or content descriptions for non-text controls, and SHALL keep text and actions usable at increased system font scales.

#### Scenario: Touch targets
- **WHEN** the user interacts with text actions, icon buttons, chips, checkboxes, navigation items, or list rows
- **THEN** each target measures at least 48dp in both dimensions

#### Scenario: Non-text controls
- **WHEN** a control shows only an icon or a status indicator conveys meaningful state
- **THEN** accessibility services receive a localized label or state description

#### Scenario: Large font
- **WHEN** the system font scale is increased
- **THEN** labels, amounts, and actions remain readable and operable without overlapping or clipping essential controls

### Requirement: Localize chrome and pickers in Brazilian Portuguese
The app SHALL display all navigation labels, sheet titles, field labels, empty states, snackbars, confirmation messages, and Material date, time, and selection affordances in Brazilian Portuguese consistent with the existing app wording.

#### Scenario: New navigation and labels
- **WHEN** the user browses Pagamentos, Funcionários, and Ajustes
- **THEN** all titles, actions, labels, and empty states appear in Brazilian Portuguese

#### Scenario: System pickers
- **WHEN** a Material date picker, time picker, or selection sheet opens
- **THEN** its buttons, weekday and month names, and toggle states are presented in Brazilian Portuguese

### Requirement: Keep existing workflows available
The app SHALL keep every existing monthly installment, daily work, employee, receipt, reminder, and manual update action reachable from Pagamentos, Funcionários, Ajustes, or their sheets, and SHALL preserve the validation, persistence, reminder, receipt, and update outcomes defined by the existing capabilities.

#### Scenario: Monthly actions
- **WHEN** the user works with an installment
- **THEN** they can generate months, register or edit a receipt, reopen, manage absences, attach, view, or remove receipts, and see the existing calculations and warnings

#### Scenario: Daily actions
- **WHEN** the user works with daily days
- **THEN** they can schedule, reschedule, cancel, mark worked, add worked days, record individual or grouped payments, reopen payments, and manage receipts as before

#### Scenario: Settings and updates
- **WHEN** the user configures the profile or uses the local update flow
- **THEN** existing validation, reminder rescheduling, local-only data behavior, and manual update steps remain in effect
