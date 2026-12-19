# Design

## Context

See `proposal.md` for motivation and `specs/app-ui/spec.md` for the behavior contract.

Current state that shapes the approach:

- `MainActivity.kt` (~1,450 lines) builds the entire UI imperatively with `ScrollView`, `LinearLayout`, `Button`, `EditText`, and platform `AlertDialog`s; all copy is hard-coded, state lives in Activity fields, and each change calls `render()` which removes and re-adds every view.
- Styling lives in `res/values/colors.xml`, `res/values/themes.xml`, `res/values-v27/themes.xml`, and shape selectors in `res/drawable/` (`bg_button_*`, `bg_card`, `bg_input`, `bg_slip*`, `bg_dot_*`, `bg_dialog`). There are no XML layouts and no dark resources.
- `app/build.gradle` uses AGP 9.5.0 with built-in Kotlin (only `com.android.application` is applied; `kotlin { compilerOptions }` configures JVM 17). The only runtime dependency is `androidx.activity:activity:1.10.1`. `compileSdk 37`, `minSdk 26`, `targetSdk 35`.
- Business logic is already outside the Activity: `data/` (`SalaryRepository`, `SalaryDbHelper`, models), `calendar/` (`CalendarEngine`, `InstallmentPlanner`), `receipts/` (`ReceiptStore`, `ReceiptProvider`), `notifications/` (`ReminderScheduler`, receivers), `updates/` (`UpdateManager`, `UpdateSettings`, `UpdateClient`, `UpdateVerifier`, `UpdateInstaller`, `UpdateProvider`, `ServerAddress`).
- Tests: 13 JUnit/Robolectric test classes cover logic. `MoneyFormattingTest` calls `MainActivity.parseCents`, `formatCentsForLocale`, and `parseDateInput`; `SalaryRepositoryTest` and `DailyWorkTest` launch `MainActivity` with `Robolectric.buildActivity(...).setup()` only to assert it starts in monthly/daily state.
- A running emulator (`emulator-5554`, API 37, 1080x2400, 420 dpi) is available for manual verification.

## Goals / Non-Goals

**Goals:**
- Replace the UI with one Jetpack Compose + Material 3 layer: three-destination adaptive shell, mode-specific Pagamentos screens, sheet-based forms, Material pickers, theming (dynamic + fallback, light/dark, edge-to-edge), motion, state preservation, accessibility, and Portuguese localization.
- Keep all domain, persistence, notification, receipt, and update logic and their outcomes exactly as specified; keep the existing test suite green.
- De-risk the build integration (Compose compiler on AGP 9.5 built-in Kotlin, Robolectric activity tests) before writing screens.

**Non-Goals:**
- No database schema, repository API, calculation, reminder-scheduling, receipt-format, or update-protocol changes.
- No new user-facing features (sync, export, accounts, new work modes, new languages) beyond the UI behavior in `specs/app-ui/spec.md`.
- No complex tablet split-pane layouts; wider windows get a navigation rail plus readable content width.
- No app icon, launcher, notification icon, or release-publishing changes.

## Decisions

### 1. Compose + Material 3 only, single Activity
- `MainActivity` becomes a thin `ComponentActivity`: calls `enableEdgeToEdge()`, builds app dependencies/ViewModel, and sets Compose content. No fragments, no XML layouts, no Compose-in-View interop.
- Alternative considered: incremental View polish with Material Components (`com.google.android.material`). Rejected because the chosen direction is a full Material 3 overhaul; a hybrid would add two UI toolkits for a single-screen app.

### 2. Build setup: Compose BOM and compiler plugin
- Add `buildFeatures { compose true }`, the Jetpack Compose compiler Gradle plugin configured for AGP 9.5's built-in Kotlin, and dependencies from the current stable Compose BOM:
  - `androidx.compose.ui:ui`, `androidx.compose.ui:ui-tooling-preview` (plus `ui-tooling` in debug)
  - `androidx.compose.material3:material3`
  - `androidx.compose.material3:material3-adaptive-navigation-suite` (or the current adaptive artifact that provides `NavigationSuiteScaffold` / window size class; exact artifact resolved in the spike)
  - `androidx.activity:activity-compose` (replaces the bare `activity` dependency)
  - `androidx.lifecycle:lifecycle-viewmodel-compose`, `androidx.lifecycle:lifecycle-runtime-compose`
  - `androidx.navigation:navigation-compose`
  - `androidx.compose.material:material-icons-core`
- Use core Material icons plus a few local vector drawables; avoid `material-icons-extended` to limit APK growth.
- The first implementation task is a build spike: enable Compose, add a minimal preview composable, run `testDebugUnitTest assembleDebug`, and verify the Robolectric `MainActivity` launch tests still work. Any test configuration needed (for example Robolectric graphics mode) is resolved there before screens are written.
- Versions are not pinned in this design; resolve latest stable versions compatible with the toolchain during the spike and record them in the Gradle file.
- **Build spike outcome (pinned):** Kotlin Compose compiler plugin `2.2.10` (matches AGP 9.5.0's built-in Kotlin `2.2.10`), Compose BOM `2026.09.00` (`ui` 1.12.1, `material3` 1.4.0, `material3-adaptive-navigation-suite` 1.4.0, `material-icons-core` 1.7.8), `activity-compose` `1.13.0`, lifecycle `2.11.1`, `navigation-compose` `2.10.2`. BOM `2026.12.00` (Compose 1.13.1) was rejected because it requires compileSdk 37.1 while the installed SDK platform is android-37.0. The adaptive shell uses `NavigationSuiteScaffold` (`androidx.compose.material3.adaptive.navigationsuite`), verified on the emulator to render a bottom `NavigationBar` at compact width and a `NavigationRail` at wide width.

### 3. UI state: one `SalaryViewModel` with immutable state and one-off events
- Move UI orchestration from `MainActivity` into `ui/SalaryViewModel.kt` (AndroidViewModel or a ViewModel with a factory) that owns the existing `SalaryRepository`, `InstallmentPlanner`, `ReceiptStore`, and `UpdateManager`, and closes the update manager and repository in `onCleared()`.
- Expose `StateFlow<SalaryUiState>` containing the active employee/profile, installments, daily work days, selected month, expanded card IDs, current destination-independent sheet state, and update/sheet progress. Emit transient messages through a `Channel`/`SharedFlow` of UI events.
- Port each Activity handler into a ViewModel action and preserve its follow-up side effects one-for-one: startup `updateUnpaidFutureInstallments`, monthly generation reminder scheduling, `reschedulePending` after profile/reopen changes, `updateOpenDailyWorkSnapshots` for daily changes, receipt deletion + payment deletion on daily reopen, and the manual-only update callbacks. Repository/planner calls stay the existing synchronous APIs and each action returns `Result<Unit>` while republishing the immutable `StateFlow` immediately; only `UpdateManager`'s existing executor posts progress and results back to the main handler. Composition never calls the repository directly.
- Selected month and expanded card IDs live in `SavedStateHandle` (month as ISO string, IDs as string lists) so they survive rotation and process recreation. Selected destination and per-tab `LazyListState` scroll positions use Navigation Compose saved state with the save/restore state tab pattern.
- Alternative considered: keeping state in the Activity/remember blocks. Rejected because it repeats the current state-loss problem and makes the orchestration untestable.
- Android-result contracts (notification permission and rationale check, receipt `OpenDocument` picker, installer intent) stay at the UI/Activity boundary via `rememberLauncherForActivityResult` and context intents; the ViewModel receives results (URI, permission outcome). Preserve the current notification prompt behavior: no prompt on fresh launch unless rationale applies, explicit prompt from the Ajustes reminder action.

### 4. App shell and navigation
- Use Material 3 adaptive navigation (`NavigationSuiteScaffold` from the adaptive navigation suite, or an explicit compact/medium-expanded width-class switch rendering `NavigationBar`/`NavigationRail` if the suite proves too rigid) with three top-level routes: `pagamentos` (start), `funcionarios`, `ajustes`.
- Use core Material icons plus local vectors (`Receipt`-style ledger/payments icon, people icon, settings icon), with Portuguese labels from string resources.
- Top-level tabs use `popUpTo(startDestination) { saveState = true }`, `launchSingleTop = true`, `restoreState = true` so each destination keeps its scroll/expanded state.
- Each destination has its own `Scaffold` with `TopAppBar`; Pagamentos owns the mode-specific FAB. Insets are handled by Scaffold/TopAppBar/NavigationBar defaults with `contentWindowInsets` applied to list padding; `enableEdgeToEdge()` plus `SystemBarStyle.auto` keeps system bar icon contrast in sync with light/dark mode.

### 5. Destination and screen mapping

**Pagamentos**
- Employee header (`AssistChip`/clickable card or header row) shows active employee name or "Sem nome", work mode, and "Calendário selecionado: Manaus 2027"; tapping opens an employee-switcher `ModalBottomSheet` listing employees (mode + current marker) and a link to Funcionários.
- Monthly content:
  - Competence card showing the selected month with previous/next controls within 2027 and a month picker sheet (months list); primary button "Gerar parcelas de <mês/ano>" generates for the selected month (replacing the old immediate-generate month list; default month stays `initialCalendarMonth()`). Snackbar feedback on success/failure.
  - `LazyColumn` of installment cards keyed by installment ID: date badge (`Surface` with `MaterialTheme.shapes.medium`, `primaryContainer` for the next unpaid installment, `surfaceVariant` otherwise), title "1ª/2ª parcela", adjusted-date note, status row with dot and text, total, and an expand/collapse icon button.
  - Expanded area: salary row, transport row (value + period/basis text + absences), total, received amount when paid, and status actions (payment/reopen, absences, receipts) using `FilledTonalButton`/`OutlinedButton`/`TextButton`.
  - Coverage footnote at the end.
- Daily content:
  - Pending summary card: count of unpaid worked days and expected total, with "Registrar pagamento" action (shows the no-pending-days snackbar when zero).
  - `LazyColumn` of daily cards keyed by day ID using the same date badge/status/amount pattern; expanded area shows expected breakdown ("Diária + transporte"), paid info ("Pago em ... · valor · grupo de N dias" or "Aguardando pagamento"), and status actions (mark worked, reschedule, cancel, pay, reopen, receipts).
  - Mode-specific `ExtendedFloatingActionButton` ("Agendar dia") opens a "Novo dia" bottom sheet with a segmented choice "Agendar dia de trabalho" / "Adicionar dia trabalhado" and a date picker defaulted to today in Manaus, preserving existing validation.
  - Daily rate/transport footnote at the end.
- Mode switch: `AnimatedContent` on `WorkMode` so changing mode in the profile form transitions Pagamentos smoothly.

**Funcionários**
- `LazyColumn` of employee rows/cards: name or "Sem nome", mode chip, active indicator ("Atual" badge/check); tapping a row activates that employee.
- Top bar action or extended FAB "Adicionar funcionário" opens the shared profile form sheet in new-employee mode (existing defaults, activates the new employee on save).
- Top bar overflow "Remover funcionário atual" opens an M3 confirmation dialog; existing repository guards surface their messages (last employee / payment history) via snackbar.

**Ajustes**
- Scrollable list of settings sections/cards:
  - Active employee summary with "Editar perfil" opening the profile form sheet (name, `SingleChoiceSegmentedButtonRow` Mensal/Diário, expected values, transport per business day, daily rate, transport per worked day, reminder time row opening the M3 time picker; transport label updates with mode selection as today).
  - Lembretes section: permission/status explanation and "Ativar lembretes do sistema" action (hidden in daily mode; explains dates stay visible if permission denied).
  - Calendário section: Manaus 2027 coverage and the outside-2027 note.
  - Atualizar app row opening the update sheet (local server address field, "Salvar endereço", "Verificar atualização", conditional "Baixar e instalar", status text/progress; disables buttons during checks/downloads exactly like today, manual-only, no auto checks).

### 6. Sheets, pickers, and shared components

- `ModalBottomSheet` with `skipPartiallyExpanded = true`, `imePadding()`, and vertically scrollable content for profile/employee, monthly payment, daily scheduling/reschedule, daily payment, update, employee switcher, absences, daily payment selection, and receipts. Forms that are simple choices use compact sheets. Confirmation dialogs stay `AlertDialog` (M3).
- Shared composables: `DateBadge`, `AmountRow`, `ExpandableCard` (header + `AnimatedVisibility` expanded content with animated chevron), `FormSheet` (title, weighted scrollable body, bottom action row that stays above the keyboard, inline error area, optional sheet-local `SnackbarHost`), `ConfirmDialog`.
- Material pickers:
  - Dates use `DatePickerDialog` + `rememberDatePickerState`. Convert `LocalDate` to/from UTC start-of-day millis explicitly for `selectedDateMillis` to avoid Manaus offset off-by-one errors; verify at month/year boundaries.
  - Reminder time uses Material 3 `TimePicker` in 24-hour mode wrapped in a dialog with confirm/cancel.
  - Receipt date, schedule/reschedule dates keep `dd/MM/yyyy` display via existing formatters; picker defaults match today (today in Manaus, saved date, etc.).
- Absences sheet: list of period business days (`EEE dd/MM` labels as today) with checkboxes, previously saved dates pre-checked; save applies add/remove differences. If the installment is not unpaid or transport period is missing, keep the existing blocking message.
- Daily payment selection sheet: list of unpaid worked days with checkboxes, date + expected amount per row, running expected total, and "Continuar"; with none selected, report the existing "Selecione ao menos um dia" message. Continue opens the payment form sheet prefilled with expected total and today's Manaus date; save records the payment.
- Receipts sheet: receipt list rows (display name, open on tap/action) with remove action; attach continues through the system `OpenDocument` picker; receipts remain in app-private storage via `ReceiptStore`.
- Messages: screen-level results/errors go to the Scaffold `SnackbarHostState`; errors inside an open sheet render inline (and/or in the sheet's own host) so they are never hidden behind the sheet scrim. Reopen/cancel/remove confirmations keep the existing wording and consequences.

### 7. Theming, typography, shapes, icons, locale

- `SalaryControllerTheme` wraps `MaterialTheme`:
  - `darkTheme = isSystemInDarkTheme()`.
  - If `Build.VERSION.SDK_INT >= S` and dynamic color is available: `dynamicLightColorScheme(context)` / `dynamicDarkColorScheme(context)`.
  - Otherwise: hand-authored `lightColorScheme`/`darkColorScheme` seeded from the ember accent `#B4531F` with all Material 3 roles (primary/onPrimary/primaryContainer/onPrimaryContainer, secondary/tertiary families, error family, surface/surfaceVariant/surfaceContainer roles, outline/outlineVariant, inverse roles). Contrast is checked for text and controls in both modes.
  - Theme composable takes a `dynamicColor` flag defaulting to SDK check so previews and tests can exercise the fallback path.
- Typography: Material 3 default `Typography` (system sans-serif); Shapes: Material 3 default shapes. No custom fonts.
- Keep `res/values/themes.xml` minimal for the platform window: a light/dark window background and status bar treatment (`values-night` variant) so cold start matches the Compose theme before first draw; delete the old `bg_*` drawables and `AppDialogTheme` once screens no longer use them. Keep launcher mipmaps and `ic_launcher_foreground`.
- Locale: all copy moves to `res/values/strings.xml` in Brazilian Portuguese (existing wording preserved; shorter labels only where layout requires and meaning stays equivalent). Keep explicit `Locale("pt", "BR")` for currency/date formatters. Configure the app/Activity resources to `pt-BR` so Material picker internals (buttons, month/weekday names) render in Portuguese even on a non-Portuguese device; verify on the emulator with an English system locale.
- Formatting helpers: move `parseCents`, `formatCentsForLocale`, `parseDateInput` out of `MainActivity` into a shared Kotlin utility (for example `ui/Formatting.kt`), keep their exact behavior and messages, and update `MoneyFormattingTest` imports.

### 8. Motion, state, and accessibility details

- `LazyColumn` items use stable keys and `Modifier.animateItem()`; card expansion uses `animateContentSize()` plus an animated chevron; work-mode and month changes use `AnimatedContent`; FAB/snackbar/sheet motion comes from Material 3. Use standard Compose animation APIs so the system animator duration scale of zero removes animations automatically.
- Interactive surfaces use Material 3 components/`clickable` with ripple indication (no custom background drawables suppressing it). Text actions use `TextButton` or clickable rows with at least 48dp touch targets; icon buttons use `IconButton`; all icons/status indicators get localized content descriptions and state text is always present alongside color.
- Avoid fixed heights on text-bearing rows; date badges use minimum width and wrap height so increased font scales remain readable.
- Strings: use `stringResource` everywhere, including content descriptions, snackbars, and dialog buttons.

### 9. Verification

- Build and unit suite after each phase: `.\gradlew.bat testDebugUnitTest assembleDebug` with the README's `JAVA_HOME`/`ANDROID_HOME` settings.
- Keep all existing tests green; update `MoneyFormattingTest` only for moved helper imports. Existing Robolectric `MainActivity` launch tests must continue to pass; extend Robolectric coverage where practical for ViewModel/state logic (selected month, expansion state, mode switch).
- Manual emulator walkthrough (API 37, 1080x2400, 420 dpi) covering: monthly generate/pay/edit/reopen/absences/receipts; daily schedule/reschedule/cancel/mark worked/add worked/grouped payment/reopen/receipts; employee add/switch/edit/remove guards; reminder permission flow; update sheet validation and manual check; rotation, process recreation, dark theme (`adb shell cmd uimode night yes|no`), dynamic color vs forced fallback, large font scale, narrow/wide window (resizable emulator or `wm size`/`wm density`), and keyboard-open sheets.

## Risks / Trade-offs

- **Compose compiler plugin compatibility with AGP 9.5 built-in Kotlin** → Resolve in the first build spike with a minimal composable and `testDebugUnitTest assembleDebug` before writing screens; pin the verified plugin/BOM versions.
- **Robolectric activity-launch tests with Compose content** → Validate in the spike; add the needed Robolectric/Compose test configuration without weakening assertions.
- **Behavior regressions while moving Activity handlers into the ViewModel** → Port each handler one-for-one (including reminder rescheduling, snapshot refresh, receipt removal on reopen, and manual-only update behavior), keep the existing test suite as the safety net, and follow the emulator checklist per flow.
- **Date picker timezone off-by-one (Manaus UTC-4 vs picker UTC millis)** → Convert `LocalDate` ↔ UTC start-of-day millis explicitly and test month/year boundaries such as 2027-01-01 and 2027-12-31.
- **Material picker strings showing device language instead of Portuguese** → Configure `pt-BR` app locale at the Activity/resource boundary and verify pickers on an English-locale emulator.
- **APK size/build time growth from Compose and Material 3** → Avoid `material-icons-extended`, keep Compose dependencies to the listed set, and accept a moderate increase as the cost of the chosen overhaul.
- **UI state or scroll loss during refactors** → Keep selected month/expanded IDs in `SavedStateHandle`, use save/restore state for tabs, stable list keys, and saveable `LazyListState`s.
- **Dynamic color replaces the ember brand palette on Android 12+** → Accepted Material 3 behavior; the fallback scheme preserves the ember-derived identity on older devices, and previews cover both schemes.
- **Sheet content hidden by keyboard or nav bars** → Use `imePadding()`, scrollable sheet bodies, and Scaffold insets; verify on a short-height window with the keyboard open.
- **Legacy XML theme/drawable leftovers** → Remove old UI drawables and dialog theme in the cleanup task after all screens migrate; keep only window theme and launcher resources.

## Migration Plan

1. **Phase 0 — build spike:** add Compose compiler/plugin and minimal Compose content in `MainActivity`; run tests and `assembleDebug`; confirm emulator install/launch.
2. **Phase 1 — foundation:** add theme (dynamic + ember fallback, light/dark), string resources, formatting utility move, ViewModel/state/event skeleton, adaptive shell with placeholders, and Navigation Compose routes.
3. **Phase 2 — monthly and daily Pagamentos:** employee header/switcher, competence/month picker, expandable installment cards, daily summary/agenda/FAB, all monthly and daily sheets/pickers/receipts.
4. **Phase 3 — Funcionários and Ajustes:** employee list/add/switch/remove flows, profile form sheet with segmented mode and time picker, reminder controls, calendar note, update sheet.
5. **Phase 4 — polish and cleanup:** motion, accessibility targets/descriptions, snackbar/error behavior, saveable state, remove legacy View code and obsolete drawables/themes, update README UI description if needed.
6. **Phase 5 — verification:** full unit/Robolectric suite, emulator walkthrough checklist, dark/dynamic/fallback/font-scale/rotation/wide-window checks.

- No data migration is needed: the SQLite schema, files, application ID, and signing stay unchanged, so installing the updated APK over an existing build preserves all local data and receipts via the existing update flow.
- Rollback: revert the UI-layer code/build changes; stored data remains compatible because no schema or repository contract changes.

## Verification Notes

- Build spike pinned Compose compiler `2.2.10` with AGP 9.5 built-in Kotlin and Compose BOM `2026.09.00` (ui 1.12.1, material3 1.4.0, adaptive navigation suite 1.4.0) against installed compileSdk 37.0; `testDebugUnitTest assembleDebug` passes with the existing suite plus new `SalaryViewModelTest`, `ThemeContrastTest`, and `DateConversionsTest`.
- Emulator checks (API 37, 1080x2400, `en-US` system locale) covered monthly/daily generation, payments, absences, receipts, employee switching/adding/removing and guards, reminder permission flows, profile saves and mode switching, Portuguese Material pickers, rotation/state restoration, large font scale (1.5x), 48dp touch targets, reduced motion, wide-window navigation rail, gesture and three-button insets, dark mode, and a forced fallback theme build (reverted before the final dynamic-color build).
- The update flow was verified against the bundled local server (invalid address, up-to-date, version available, download progress with disabled controls, and verification failure for a mismatched APK) plus the existing update unit tests.
- Deviation from the original plan: ViewModel actions are synchronous `Result`-returning calls rather than `viewModelScope` jobs (see Decision 3), because the existing SQLite work is small and this keeps repository behavior deterministic in tests. `FormSheet` gives its scrollable body a `weight(1f, fill = false)` so action buttons remain visible above the keyboard on tall forms.
