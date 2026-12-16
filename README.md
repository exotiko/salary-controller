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

The debug APK is written to `app\build\outputs\apk\debug\app-debug.apk`. The bundled update server tests run with:

```powershell
python -m unittest discover -s update-server -p "test_*.py"
```

## Selected calendar

For 2027, the app uses only the user-selected **Calendário Manaus 2027** image transcription in [`calendar/manaus-2027.md`](calendar/manaus-2027.md) and its canonical data file [`calendar/manaus-2027.json`](calendar/manaus-2027.json). The Android resource is a byte-for-byte copy of that JSON. Weekends and every listed date, including bridge days, are non-business days. Both 21 and 23 April are excluded; the whole 10 February is excluded while the source's “until noon” note is retained. The app does not project these dates into years other than 2027; a future year needs a newly selected calendar.

## Transport

Transport is a fixed value per business day, configured in the salary profile. Each installment pays transport for half of the month: the first installment counts business days from day 1 through day 15, and the second installment counts business days from day 16 through the last day of the month, using the selected Manaus 2027 calendar. Recorded absences reduce transport only, never salary; the day count is clamped at zero and multiplied by the daily value. Installments snapshot the period start, day count and daily value, so changing the value updates only unpaid future installments.

Each installment shows the expected salary, the expected transport with its period and day basis, and the total. Recording a payment stores one merged salary-plus-transport amount, and receipts stay attached to the installment. Absences can be added or removed on unpaid installments from the period's business days; reopen a received installment before changing them.

## Local app updates

The app can update itself from a server on the local network without Google Play. Update checks are manual-only: open **Atualizar app**, save a local server address, and tap **Verificar atualização**. No check runs automatically on launch or in the background.

- Accepted server addresses are local HTTP addresses only: private IPv4 ranges (`10.x.x.x`, `172.16-31.x.x`, `192.168.x.x`), loopback (`127.x.x.x`, `localhost`), link-local (`169.254.x.x`), or `.local` / local IPv6 hosts. Public addresses are rejected.
- The app fetches `latest.json` from the saved address, downloads the APK, verifies its SHA-256, size, package name, and higher version code, then opens Android's package installer for confirmation. Android also enforces that the update is signed with the same key as the installed app, preserving stored data.
- The repository includes a Python standard-library update server in [`update-server/server.py`](update-server/server.py) with Windows setup instructions in [`update-server/README.md`](update-server/README.md). Run it with `--apk`, `--version-code`, `--version-name`, optional `--notes`, and optional `--port`/`--bind`; native Windows Python is recommended (emulator uses `http://10.0.2.2:<port>`, a phone uses the Windows LAN IP).
- Before publishing a new APK, increment `versionCode` (and `versionName`) in `app/build.gradle` and build with the same signing key as the installed app. The bundled server binds on the LAN; allow the port only on the Windows Private firewall profile and do not forward it on the router.

## Device data and privacy

- Salary settings, installments, reminder records, and receipt metadata are stored in the app-private SQLite database.
- Selected receipt files are copied to app-private storage. Supported types are images and PDF, up to 15 MB each.
- Salary, payment, absence, reminder, and receipt data are never uploaded or sent to any server. Network access (`INTERNET`, `ACCESS_NETWORK_STATE`) is used only for the optional manual update check to the locally configured server, which downloads update metadata and an APK without sending app data; `REQUEST_INSTALL_PACKAGES` is used only to hand a verified update APK to Android's installer.
- Clearing app storage or uninstalling the app can remove all local records and receipt copies. There is no cloud backup or account sync.

## Reminders

Reminders are scheduled locally for the day before and the due date at the selected `America/Manaus` time. The app restores stored reminder times on boot and timezone/time changes and recalculates those triggers in Manaus. Android 13 and later require notification permission. If permission is denied, the app keeps due dates visible but does not schedule notifications. Android may defer non-exact alarms due to system battery policy. Minimum supported Android is API 26.

The current native UI supports profile setup (including the daily transport value), installment generation with half-month transport, absence management, payment amount/date entry, receipt attach/open/remove, manual local app updates, and calendar coverage messaging.