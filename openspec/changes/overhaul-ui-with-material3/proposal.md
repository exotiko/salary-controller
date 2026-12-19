# Proposal

## Why

The current single-screen programmatic View UI stacks every action as a full-width button, buries the salary and daily-work content below the fold, tears down and rebuilds the whole view tree on each state change, and offers no ripples, transitions, dark theme, or adaptive layout. The business logic is already isolated and well tested, so now is the right moment to replace only the UI layer with a content-first, fluid Material 3 experience.

## What Changes

- Replace the programmatic Android View UI in `MainActivity` with Jetpack Compose and Material 3; keep the existing repository, database, calendar/planner, receipt, reminder, and update code unchanged.
- Introduce a three-destination app shell — **Pagamentos** (start), **Funcionários**, and **Ajustes** — with a bottom navigation bar on compact widths and a navigation rail on wider screens.
- Restructure the Pagamentos destination around the active employee and work mode: a competence card and expandable installment cards in monthly mode, a pending-payment summary and expandable agenda cards in daily mode, an employee switcher, and a mode-specific primary action.
- Move employee switching/editing/adding/removing into the Funcionários destination and profile configuration, reminder status, calendar coverage, and the manual local update flow into Ajustes.
- Adopt Material 3 theming: dynamic color on Android 12+, an ember-seeded fallback light/dark scheme on older versions, automatic dark theme, Material 3 typography and shapes, and edge-to-edge layout.
- Replace form dialogs with modal bottom sheets, typed date fields with Material 3 date pickers, the embedded time widget with a Material 3 time picker, and toasts with snackbars; add checkbox sheets for absence and daily-payment selection.
- Add Compose motion and feedback: list item animations, animated content switches for month/mode changes, expandable card animations, ripples, predictive back, and state preservation across configuration changes.
- Replace all hard-coded UI copy with Portuguese string resources and retire XML drawables/themes that only styled the old View UI.
- **BREAKING**: `MainActivity`'s programmatic View UI and its XML drawable/theme styling are removed (code structure only); existing data, behavior, and manual update protocol remain compatible.

## Capabilities

### New Capabilities

- `app-ui`: Material 3 app shell and navigation destinations, dynamic/fallback theming with dark mode and edge-to-edge layout, mode-specific Pagamentos screens, sheet-based forms and Material date/time pickers, feedback/motion/state preservation, and accessible touch targets.

### Modified Capabilities

None — user-visible salary, daily-work, employee-management, reminder, and update behavior requirements remain unchanged.

## Impact

- `app/src/main/kotlin/br/com/salarycontroller/MainActivity.kt` becomes a thin Compose host; new UI, state, and theme files live under `app/src/main/kotlin/br/com/salarycontroller/ui/`.
- `app/build.gradle` adds Compose, Material 3, lifecycle/ViewModel, and navigation dependencies plus Compose compiler configuration compatible with the existing AGP setup.
- `app/src/main/res/` gains Portuguese string resources and keeps only the XML theme/drawables still needed by the platform window and launcher; old UI shape/button drawables are removed.
- Existing unit and Robolectric tests must stay green; tests that launch `MainActivity` may need Compose-compatible setup, and emulator verification covers every monthly, daily, employee, receipt, reminder, and update flow in light/dark themes and both dynamic and fallback color.
- No changes to SQLite schema, repository APIs, calculation rules, notification behavior, receipt storage, or the bundled update server.
