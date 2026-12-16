# Proposal

## Why

The app and its tests are written in Java, while Kotlin is the preferred language for this Android codebase. Android Gradle Plugin 9.5 already ships built-in Kotlin support (enabled by default), so all 12 production classes and 4 test classes can move to Kotlin without changing behavior, architecture, dependencies or user-facing features.

## What Changes

- Use AGP 9.5 built-in Kotlin support and align the Kotlin JVM target with the existing Java 17 configuration; no separate Kotlin Gradle plugin is applied.
- Convert all production sources to Kotlin under `app/src/main/kotlin`, preserving packages, class names, database schema v2, resources, manifest entries, intent actions, reminder/receipt identifiers and UI behavior.
- Convert all unit tests to Kotlin under `app/src/test/kotlin`, keeping JUnit 4 and Robolectric with the same 40 test cases and assertions.
- Keep test-facing helpers callable as before (`MainActivity.parseCents`, `formatCentsForLocale`, `parseDateInput`, `InstallmentPlanner.paymentWeekStart`, `transportCents`) through companion objects.
- Remove the Java source files and directories after conversion; no functional, visual, schema or packaging behavior changes.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. This is a pure language refactor with no externally observable behavior change, so the change opts out of specs with `skip_specs: true`.

## Impact

- Build: `app/build.gradle` gains Kotlin compiler configuration; sources move to `src/main/kotlin` and `src/test/kotlin`.
- Code: 12 production classes and 4 test classes converted 1:1.
- Unchanged: Android resources and theme, manifest, SQLite schema and migration, calendar dataset, OpenSpec specs, README-described behavior, and app permissions. The APK still bundles the Kotlin standard library supplied by AGP's built-in Kotlin support.
