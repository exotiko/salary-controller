# Controle de salário

Standalone, local-only native Android app for tracking two monthly salary installments.

## Build

This project uses Android Studio's existing SDK at `D:\AndroidStudioData`, Android API 37, Build Tools 36.0.0, JDK 25, Gradle 9.6.0 (project wrapper), and Android Gradle Plugin 9.5.0.

```powershell
cd F:\Projects\salary-controller
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = 'D:\AndroidStudioData'
$env:ANDROID_SDK_ROOT = 'D:\AndroidStudioData'
.\gradlew.bat testDebugUnitTest assembleDebug
```

The debug APK is written to `app\build\outputs\apk\debug\app-debug.apk`.

## Selected calendar

For 2027, the app uses only the user-selected **Calendário Manaus 2027** image transcription in [`calendar/manaus-2027.md`](calendar/manaus-2027.md) and its canonical data file [`calendar/manaus-2027.json`](calendar/manaus-2027.json). The Android resource is a byte-for-byte copy of that JSON. Weekends and every listed date, including bridge days, are non-business days. Both 21 and 23 April are excluded; the whole 10 February is excluded while the source's “until noon” note is retained. The app does not project these dates into years other than 2027; a future year needs a newly selected calendar.

## Transport

Transport is a fixed value per business day, configured in the salary profile. Each installment pays the transport for the Monday-to-Sunday week containing its adjusted due date: the app counts that week's business days in the selected Manaus 2027 calendar, subtracts recorded absences (absences reduce transport only, never salary), clamps at zero and multiplies by the daily value. Installments snapshot the payment week, day count and daily value, so changing the value updates only unpaid future installments.

Each installment shows the expected salary, the expected transport with its week and day basis, and the total. Recording a payment stores one merged salary-plus-transport amount, and receipts stay attached to the installment. Absences can be added or removed on unpaid installments from the payment week's business days; reopen a received installment before changing them.

## Device data and privacy

- Salary settings, installments, reminder records, and receipt metadata are stored in the app-private SQLite database.
- Selected receipt files are copied to app-private storage. Supported types are images and PDF, up to 15 MB each.
- Receipts and salary data are not uploaded. The manifest does not request the Android `INTERNET` permission.
- Clearing app storage or uninstalling the app can remove all local records and receipt copies. There is no cloud backup or account sync.

## Reminders

Reminders are scheduled locally for the day before and the due date at the selected `America/Manaus` time. The app restores stored reminder times on boot and timezone/time changes and recalculates those triggers in Manaus. Android 13 and later require notification permission. If permission is denied, the app keeps due dates visible but does not schedule notifications. Android may defer non-exact alarms due to system battery policy. Minimum supported Android is API 26.

The current native UI supports profile setup (including the daily transport value), installment generation with payment-week transport, absence management, payment amount/date entry, receipt attach/open/remove, and calendar coverage messaging.