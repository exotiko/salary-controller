# Tasks

## 1. Kotlin toolchain foundation

- [x] 1.1 Configure the Kotlin JVM target 17 in `app/build.gradle` using AGP 9.5 built-in Kotlin support with no external Kotlin plugin, and create the `app/src/main/kotlin` and `app/src/test/kotlin` source directories; verify a minimal Kotlin smoke file compiles with `assembleDebug` using only AGP-provided Kotlin artifacts.
- [x] 1.2 Remove the smoke file and create the Kotlin package directories mirroring the Java packages (`br.com.salarycontroller`, `.calendar`, `.data`, `.notifications`, `.receipts`) under main and test; verify the directories exist and the existing Java sources still compile unchanged.

## 2. Domain and calendar conversion

- [x] 2.1 Convert `SalaryProfile` and `Installment` to Kotlin holders with identical property names and nullability, delete their Java files and verify `compileDebugKotlin` succeeds.
- [x] 2.2 Convert `CalendarEngine` and `InstallmentPlanner` to Kotlin preserving `@Throws` on dataset loading and companion `@JvmStatic` access for `CALENDAR_VERSION`, `paymentWeekStart` and `transportCents`, delete their Java files and verify `compileDebugKotlin` succeeds.

## 3. Persistence conversion

- [x] 3.1 Convert `SalaryDbHelper` and `SalaryRepository` to Kotlin preserving schema version 2, the additive v1 to v2 migration, SQL text, transaction boundaries, absence guards and `AutoCloseable`; delete their Java files and verify `compileDebugKotlin` succeeds.

## 4. Platform components and UI conversion

- [x] 4.1 Convert the notification classes (`ReminderScheduler`, `PaymentReminderReceiver`, `RestoreRemindersReceiver`) and receipt classes (`ReceiptStore`, `ReceiptProvider`) to Kotlin preserving intent actions and extras, reminder identifiers, the read-only provider authority, MIME/signature validation and file handling; delete their Java files and verify `compileDebugKotlin` succeeds.
- [x] 4.2 Convert `MainActivity` to Kotlin preserving all programmatic UI construction, styling tokens, strings, dialogs, absence management and test-facing helpers; delete `MainActivity.java` and verify `assembleDebug` succeeds with zero Java production sources under `app/src/main`.

## 5. Test conversion and parity

- [x] 5.1 Convert `MoneyFormattingTest`, `CalendarEngineTest`, `SalaryRepositoryTest` and `ReceiptStoreTest` to Kotlin under `app/src/test/kotlin` with identical test names and assertions, remove the Java tests and empty `src/test/java` directory, and verify `testDebugUnitTest` reports 40 tests (15 CalendarEngineTest, 17 SalaryRepositoryTest, 4 MoneyFormattingTest, 4 ReceiptStoreTest) with zero failures.
- [x] 5.2 Verify zero `.java` files remain under `app/src` and that the manifest, resources, database schema version and calendar dataset are unchanged from before the migration.

## 6. Integration verification

- [x] 6.1 Run the full unit suite and Python calendar dataset tests, build the debug APK, install it on the API 37 emulator and verify profile editing (daily transport value), installment cards (salary, transport, total), absence add/remove, merged received amount, receipt attach/open and offline launch behave as before with no crashes.

## Workflow follow-up

- Archive the change after review.
