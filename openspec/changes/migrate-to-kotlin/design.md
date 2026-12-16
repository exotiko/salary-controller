# Design

## Context

See `proposal.md` for motivation. The app is a single-module Android project compiled with AGP 9.5.0, Gradle 9.6.0 and JDK 25 (Android Studio JBR) targeting Java 17 source/target with compileSdk 37 and minSdk 26. It contains 12 production classes and 4 test classes with 40 unit tests. Verified in the AGP 9.5.0 artifact: the `android.builtInKotlin` boolean option defaults to `true` (SoftlyEnforced), and the Kotlin 2.2.10 compiler artifacts are already resolved in the Gradle cache. No external Kotlin Gradle plugin or new dependency is required.

## Goals / Non-Goals

**Goals:**

- Convert every production and test source file to Kotlin 1:1 with identical behavior.
- Keep the same packages, class names, database schema, resources, manifest, identifiers and test suite (40 tests).
- Use AGP built-in Kotlin without adding a Kotlin Gradle plugin.

**Non-Goals:**

- Architectural redesign, coroutines/Flow, Compose, DI, or dependency upgrades.
- Behavior, UI, copy, schema or calendar changes.
- Spec changes; the change declares `skip_specs: true`.

## Decisions

### Built-in Kotlin instead of the Kotlin Android plugin

Use AGP 9.5 built-in Kotlin support (already enabled by default through `android.builtInKotlin`) and configure the Kotlin JVM target to 17 in `app/build.gradle` to match the existing `compileOptions`. Applying `org.jetbrains.kotlin.android` was rejected: AGP already brings the Kotlin 2.2.10 compiler artifacts and manages built-in Kotlin availability; adding the external plugin duplicates configuration and can conflict with built-in Kotlin checks. If the built-in DSL or source set misbehaves, the documented fallback is applying `org.jetbrains.kotlin.android` version 2.2.10 (cached) with the same layout.

### Source layout

Kotlin files live under `app/src/main/kotlin/br/com/salarycontroller/...` and `app/src/test/kotlin/...` mirroring the existing package tree. Each Java file is deleted as its Kotlin counterpart lands so there are never duplicate classes. The final state removes `app/src/main/java` and `app/src/test/java`.

### 1:1 port rules

- Same packages and class names; Activity, BroadcastReceivers and ContentProvider keep no-arg constructors.
- Static helpers used by tests become companion functions with `@JvmStatic`: `MainActivity.parseCents`, `formatCentsForLocale`, `parseDateInput`; `InstallmentPlanner.CALENDAR_VERSION`, `paymentWeekStart`, `transportCents`.
- `CalendarEngine.fromJson`/`load` keep `@Throws(Exception::class)` so dataset errors behave as before.
- `SalaryProfile` and `Installment` keep identical property names and nullability (`actualCents: Long?`, `receivedDate: String?`, `transportWeekStart: String?`).
- `SalaryRepository` keeps SQL text, table/column names, transaction boundaries, `AutoCloseable`, and the unpaid-only/payment-week/unique absence guards.
- Notifications and receipts keep reminder IDs, intent actions/extras, the `br.com.salarycontroller.receipts` authority, file handling and validation.
- `MainActivity` keeps programmatic View construction, theme/color/spacing tokens, Portuguese strings, dialogs and lifecycle null checks; only language syntax changes.

### Test conversion

Tests remain JUnit 4 with Robolectric 4.18.1 and `@Config` annotations, converted to Kotlin under `app/src/test/kotlin`. Test method names and assertions stay identical so the suite count remains 15 `CalendarEngineTest`, 17 `SalaryRepositoryTest`, 4 `MoneyFormattingTest` and 4 `ReceiptStoreTest`. `MoneyFormattingTest` stays plain JUnit exercising the companion helpers. `testOptions.unitTests.includeAndroidResources = true` is unchanged.

### Conversion order

Verify the toolchain with a minimal Kotlin smoke file and `assembleDebug` first. Then convert leaf domain classes, calendar classes, persistence, notification/receipt components and `MainActivity`, compiling after each group. Convert tests last, then run the full suite and reinstall on the API 37 emulator for an end-to-end check.

## Risks / Trade-offs

- **[Built-in Kotlin source-dir or DSL mismatch]** → Smoke-compile before porting; fallback to `org.jetbrains.kotlin.android` 2.2.10 with the same layout and JVM target.
- **[Java 17 vs Kotlin default JVM target mismatch]** → Set Kotlin JVM target 17 explicitly and verify compilation succeeds.
- **[Behavior drift during rewrite]** → Follow the 1:1 port rules; unchanged tests and on-device end-to-end check catch regressions.
- **[Nullability handling around Android APIs]** → Preserve the original fallbacks for nullable cursor values and lifecycle fields instead of introducing new assumptions.
- **[Robolectric with Kotlin classes]** → Keep the same runner/config annotations; test classes may stay final under JUnit 4.
- **[APK size changes]** → The Kotlin standard library is bundled by the toolchain; permissions, manifest and behavior are unchanged.

## Migration Plan

Single one-shot conversion with a green compile after each group and a full test run at the end. No data migration is needed: database schema, resources, files and intent contracts are untouched. Rollback is restoring the Java sources; user data is unaffected because storage and behavior do not change.

## Open Questions

None.

