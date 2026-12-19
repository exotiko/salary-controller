# Tasks

## 1. Build spike

- [x] 1.1 Add the Compose compiler Gradle plugin compatible with AGP 9.5 built-in Kotlin, enable `buildFeatures.compose`, and add pinned Compose BOM, Material 3, adaptive navigation, `activity-compose`, lifecycle/ViewModel Compose, Navigation Compose, and core Material icons dependencies; verify `.\gradlew.bat testDebugUnitTest assembleDebug` passes with the README environment variables.
- [x] 1.2 Replace `MainActivity` content with a minimal Compose host using `enableEdgeToEdge()` and a placeholder, and verify the Robolectric `activityStartsWhenNotificationPermissionIsDenied` and `activityStartsInDailyModeWithSavedScheduleAndPayments` tests still pass, adding Robolectric/Compose test configuration if needed.
- [x] 1.3 Prototype the adaptive shell selector (`NavigationSuiteScaffold` or width-class `NavigationBar`/`NavigationRail` switch) and icon usage in a preview, and verify it compiles and renders on the emulator; record the chosen API and dependency versions in `build.gradle`/`design.md` notes.

## 2. Foundation

- [x] 2.1 Implement `SalaryControllerTheme` with dynamic light/dark color schemes on Android 12+, hand-authored ember-seeded (`#B4531F`) light/dark fallback schemes covering all Material 3 roles, default M3 typography/shapes, and a `dynamicColor` flag for previews/tests; verify both schemes and the dynamic branch compile and render legibly in previews (contrast checked for text, containers, outlines, and errors) and `assembleDebug` succeeds.
- [x] 2.2 Extract the existing hard-coded UI copy from `MainActivity` into `res/values/strings.xml` in Brazilian Portuguese and configure the app/Activity locale as `pt-BR`; verify the build succeeds and a grep of the new UI source shows no hard-coded user-facing strings.
- [x] 2.3 Move `parseCents`, `formatCentsForLocale`, and `parseDateInput` into a shared Kotlin formatting utility, update `MoneyFormattingTest` imports, and verify `testDebugUnitTest` passes with identical parsing, formatting, and error messages.
- [x] 2.4 Implement the `SalaryViewModel` skeleton with `StateFlow<SalaryUiState>` (profile, installments, daily days, selected month, expanded IDs, one-off message events), `SavedStateHandle` persistence for selected month and expanded IDs, startup `updateUnpaidFutureInstallments`, and cleanup of repository/`UpdateManager`; verify with Robolectric tests for initial state and restored month/expansion state.
- [x] 2.5 Port monthly orchestration into ViewModel actions (month generation and reminder scheduling, record/edit/reopen payment with reminder cancellation/rescheduling, absence add/remove, receipt attach/remove) and verify with Robolectric tests covering generation side effects, payment/reopen reminder behavior, and receipt ownership.
- [x] 2.6 Port daily orchestration into ViewModel actions (add planned/worked day, reschedule, cancel, mark worked, record individual/grouped payment, reopen payment with receipt deletion, daily snapshot refresh, daily receipts) and verify with Robolectric tests covering pricing snapshots, grouped payment reopen cleanup, and status transitions.
- [x] 2.7 Port employee, profile, and update orchestration into ViewModel actions (add/switch/save/delete employee, profile snapshot/reminder follow-ups, manual-only update save/check/download callbacks) and verify with Robolectric tests for profile saves and employee switching/removal guards; confirm existing update tests still pass.

## 3. App shell and shared UI

- [x] 3.1 Implement `SalaryApp` with Navigation Compose routes `pagamentos` (start), `funcionarios`, and `ajustes`, adaptive bottom-bar/rail chrome, per-tab save/restore state, and placeholder destination content; verify on the emulator that Pagamentos is the start destination, all destinations are reachable, the rail replaces the bottom bar at wide widths, and `testDebugUnitTest` stays green.
- [x] 3.2 Build shared components (`DateBadge`, `AmountRow`, `ExpandableCard` with chevron and `animateContentSize`, `FormSheet` with scrollable body, `imePadding`, action row, inline errors and optional sheet snackbar host, `ConfirmDialog`) and wire ViewModel message events to Scaffold snackbars; verify compilation, previews, and a smoke launch on the emulator show ripple feedback, snackbar messages, and confirmation dialogs.
- [x] 3.3 Implement Material date/time picker helpers (`DatePickerDialog` with explicit UTC `LocalDate` conversion, 24-hour `TimePicker` dialog) and verify unit tests cover month/year boundary conversions (2027-01-01, 2027-12-31) and picker labels appear in Brazilian Portuguese on an English-locale emulator.
- [x] 3.4 Implement the Pagamentos header showing active employee name or "Sem nome", work mode, and "Manaus 2027" calendar reference, with an employee-switcher sheet listing employees (mode and current marker) and a link to Funcionários; verify on the emulator that switching changes the active employee and persists across app restart.

## 4. Pagamentos - monthly

- [x] 4.1 Implement the monthly competence card with 2027 previous/next controls, month picker sheet, and "Gerar parcelas de <mês/ano>" action wired to the ViewModel; verify on the emulator that generating two different months refreshes installments, shows snackbar feedback, and preserves outside-coverage error behavior.
- [x] 4.2 Implement expandable installment cards keyed by installment ID with date badge, sequence, adjusted-date note, status row, total, next-unpaid `primaryContainer` emphasis, expanded salary/transport/received rows, coverage footnote, and `LazyColumn` item animations; verify on the emulator that expansion survives rotation and displayed values match existing currency/date formats.
- [x] 4.3 Implement monthly action sheets and dialogs: payment received form with date picker, absence checkbox sheet, reopen confirmation, receipts sheet with attach (`OpenDocument`) and open/remove actions; verify on the emulator recording a payment, editing it, reopening, adding/removing absences, and attaching/viewing/removing a receipt.

## 5. Pagamentos - daily

- [x] 5.1 Implement the daily pending-payment summary card and the "Agendar dia" extended FAB opening a "Novo dia" sheet with segmented "Agendar dia de trabalho" / "Adicionar dia trabalhado" options and a Manaus-today date picker default; verify on the emulator adding planned and worked days, zero-pending payment feedback, and summary count/total updates.
- [x] 5.2 Implement expandable daily agenda cards keyed by day ID showing date badge, status title, expected total, expanded breakdown and paid info, status-specific actions (mark worked, reschedule, cancel with confirmation, pay this day, reopen with confirmation, receipts), and the daily rate footnote; verify each status action on the emulator including card state across rotation.
- [x] 5.3 Implement the grouped daily payment selection sheet with checkboxes, per-day expected amounts, running total, none-selected message, and continuation into a prefilled payment form sheet; verify on the emulator paying one day and multiple days, total/date defaults, and reopening a grouped payment releasing all days and removing receipts.

## 6. Funcionários and Ajustes

- [x] 6.1 Implement the Funcionários destination with employee rows (name or "Sem nome", mode chip, current marker), tap-to-switch, "Adicionar funcionário" opening the profile form in new-employee mode, and "Remover funcionário atual" with confirmation and guard messaging; verify on the emulator switching, adding, removing an empty employee, and blocked removal for the last employee and one with history.
- [x] 6.2 Implement the profile form sheet with all existing fields, Mensal/Diário segmented selector updating the transport label, material time picker for reminder time, inline validation, and save follow-ups; verify on the emulator that saving monthly/daily values updates snapshots and reminders as before and switching modes preserves both datasets.
- [x] 6.3 Implement the Ajustes destination with active employee summary + "Editar perfil", reminder status + "Ativar lembretes do sistema" behavior (rationale-based launch prompt, explicit action, hidden in daily mode, denied-permission explanation), and Manaus 2027 coverage note; verify on the emulator that reminder actions match mode rules and permission states.
- [x] 6.4 Implement the update sheet with server address field, "Salvar endereço", "Verificar atualização", conditional "Baixar e instalar", status/progress text, and disabled controls during checks/downloads; verify on the emulator that invalid addresses are rejected, checks are manual-only, and statuses match the bundled update server or an unreachable address, with existing update tests passing.

## 7. Polish, accessibility, and cleanup

- [x] 7.1 Tune Compose motion (list item animations, `AnimatedContent` for month/work-mode changes, card expansion, ripple on all interactive surfaces) and verify on the emulator that expansions and content changes animate and that setting animator duration scale to zero removes non-essential animations.
- [x] 7.2 Audit accessibility: enforce 48dp minimum touch targets, add localized content/state descriptions for icons and status indicators, remove fixed heights that clip text, and verify on the emulator with increased font scale that labels, amounts, and actions remain readable and operable.
- [x] 7.3 Remove the legacy View UI code and obsolete resources (`bg_*` drawables, `AppDialogTheme`, unused colors/theme entries), keep a minimal light/dark window theme and launcher resources, and update the README UI description; verify with a grep for removed resource references, re-run README build commands, and confirm `testDebugUnitTest assembleDebug` passes.

## 8. Integration verification

- [x] 8.1 Install the debug APK on the emulator over the existing app state and verify data (employees, installments, daily days, payments, receipts) remains intact, then walk the full monthly, daily, employee, reminder, receipt, and update checklists from `design.md` with no behavior regressions.
- [x] 8.2 Run the cross-cutting emulator checks: light/dark theme switch, dynamic color on API 37 plus forced fallback preview, gesture and three-button navigation insets, wide window rail layout, rotation and activity recreation restoring destination/month/expanded cards/scroll, and keyboard-open sheet scrolling with save actions reachable.
- [x] 8.3 Update the change's documentation/notes with any deviations found during verification and confirm `openspec validate overhaul-ui-with-material3 --strict` passes for the change.

## Workflow follow-up

- Archive `overhaul-ui-with-material3` after implementation and emulator verification are complete.
- Verify the archived specs and README reflect the final Material 3 UI behavior.
