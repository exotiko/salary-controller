# Controle de salário

Standalone native Android app for tracking two monthly salary installments, with optional two-way sync between paired phones on a trusted local Wi-Fi network.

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

## Employees

The app supports multiple employee profiles. The main screen shows the active employee and provides **Funcionários** to switch between employees or add another one, and **Configurar funcionário atual** to edit that employee's name, work mode, values, and reminder time. Adding an employee activates the new profile. Each employee has independent monthly installments/absences/reminders or daily schedule/payments/receipts, and the same date or month can be used for different employees. Existing single-profile data migrates as employee 1. Empty employees can be removed, but the last employee and any employee with payment history cannot be removed.

## Transport

Transport is a fixed value per business day, configured in the salary profile. Each installment pays transport for half of the month: the first installment counts business days from day 1 through day 15, and the second installment counts business days from day 16 through the last day of the month, using the selected Manaus 2027 calendar. Recorded absences reduce transport only, never salary; the day count is clamped at zero and multiplied by the daily value. Installments snapshot the period start, day count and daily value, so changing the value updates only unpaid future installments.

Each installment shows the expected salary, the expected transport with its period and day basis, and the total. Recording a payment stores one merged salary-plus-transport amount, and receipts stay attached to the installment. Absences can be added or removed on unpaid installments from the period's business days; reopen a received installment before changing them.

## Daily pay mode

Each employee profile can be configured as monthly salary or daily pay (`Diário`) in **Configurar funcionário atual**; switching modes freely preserves both monthly and daily data for that employee. Monthly reminders and installment actions are hidden and paused while daily mode is active, and resume when returning to monthly mode.

In daily mode, the profile stores a daily rate plus the transport value. Each planned or worked day snapshots `daily rate + daily transport`; saving new profile values updates planned and unpaid worked days while paid days keep their snapshot. Scheduled days can use any calendar date. Planned days can be rescheduled or marked as cancelled/not worked; cancelled days stay visible and can be rescheduled back to planned. When the employee arrives, mark the planned day as worked, or add a worked day directly. Worked days lock their date. Payments can cover one worked day or be grouped across several unpaid worked days with one total actual amount, received date, and optional image/PDF receipt; reopening a payment releases its days and removes its attached receipts. Daily payments use the same local receipt storage and provider as monthly receipts.

## Local app updates

The app can update itself from a server on the local network without Google Play. Update checks are manual-only: open **Atualizar app**, edit the server address if needed (default `http://192.168.15.3:8080`), and tap **Verificar atualização**. No check runs automatically on launch or in the background.

- Accepted server addresses are local HTTP addresses only: private IPv4 ranges (`10.x.x.x`, `172.16-31.x.x`, `192.168.x.x`), loopback (`127.x.x.x`, `localhost`), link-local (`169.254.x.x`), or `.local` / local IPv6 hosts. Public addresses are rejected.
- The app fetches `latest.json` from the saved address, downloads the APK, verifies its SHA-256, size, package name, and higher version code, then opens Android's package installer for confirmation. Android also enforces that the update is signed with the same key as the installed app, preserving stored data.
- The repository includes a Python standard-library update server in [`update-server/server.py`](update-server/server.py) with Windows setup instructions in [`update-server/README.md`](update-server/README.md). Run it with `--apk`, `--version-code`, `--version-name`, optional `--notes`, and optional `--port`/`--bind`; native Windows Python is recommended (emulator uses `http://10.0.2.2:<port>`, a phone uses the Windows LAN IP).
- Before publishing a new APK, increment `versionCode` (and `versionName`) in `app/build.gradle` and build with the same signing key as the installed app. The bundled server binds on the LAN; allow the port only on the Windows Private firewall profile and do not forward it on the router.

## Local Wi-Fi sync

Two paired phones can co-edit the complete salary dataset (all employees, monthly installments, absences, daily work/payments, reminders, and receipt files). Sync uses the same Windows PC and local Python server as app updates; no internet or cloud service is used.

- **Pairing and first setup:** the server console shows a short-lived one-time pairing code. The first phone pairs and becomes the reference: it uploads its complete database and receipt files to the empty server. Later phones pair and download the shared snapshot. If a joining phone already has local data, it must confirm that joining will replace its local records before anything is changed. A later phone cannot overwrite an initialized server.
- **Offline editing and sync triggers:** changes are saved locally immediately and queued while offline or away from the trusted Wi-Fi. When connected to the trusted Wi-Fi, pending changes are pushed and remote changes pulled automatically in the foreground and through Android WorkManager background work; Android may defer background sync, and a manual **Sincronizar agora** action is always available. Each receipt file is content-addressed and verified by SHA-256 when transferred.
- **Trusted Wi-Fi only:** sync is bound to the saved home Wi-Fi by SSID label plus an allowlist of BSSIDs (one per band/node). The app requests Android nearby-Wi-Fi/location permission and requires system Location only to read the current SSID/BSSID; it does not use GPS or store location. If the identity cannot be read (permission denied, Location off, or redacted values), automatic sync pauses with an explanation and no sync request is made; explicit manual sync remains available. Use **Adicionar Wi-Fi atual** on each band/node; replacing the router requires re-enrolling the new BSSID.
- **Conflicts:** safe non-overlapping changes (different records, different absence dates, different profile fields, distinct receipts) merge automatically. True overlapping changes (such as both phones recording different payment amounts/dates, or payment vs reopen) are never silently overwritten: the app keeps both versions and asks which version to keep (**Manter este celular** or **Usar o outro celular**). Server-side business rules (for example, no double payment of a daily worked day) are enforced transactionally, and unresolved conflicts block only the affected content while other changes continue syncing.
- **Reminders:** reminder time, reminder records, enabled state, and cancellations sync between paired phones. Each phone rebuilds its own Android alarms from the synced state; notification permission and actual notification delivery remain local to each phone.
- **Deletions and retries:** records use globally unique IDs (including UUID employees), server revisions, and deletion tombstones so offline creations do not collide, deletions do not resurrect, and retrying after a dropped Wi-Fi connection does not duplicate payments or receipts.
- **Server storage:** the server keeps its canonical database, receipt blobs, and backups under the configured data directory (see [`update-server/README.md`](update-server/README.md)). Back up that directory; the paired phones still keep local copies, but unsynced local changes may exist only on a phone.

## Device data and privacy

- Salary settings, installments, reminder records, and receipt metadata are stored in the app-private SQLite database; selected receipt files are copied to app-private storage. Supported types are images and PDF, up to 15 MB each.
- When sync is paired, salary, payment, absence, reminder, and receipt data are transmitted **only** to the user-configured paired LAN sync server while connected to the trusted Wi-Fi. Data is never sent to the internet, a public server, or a cloud service. Without pairing or away from the trusted Wi-Fi, all features work offline and no salary data leaves the phone.
- Network access (`INTERNET`, `ACCESS_NETWORK_STATE`) is used for paired LAN sync and for the optional manual update check to the locally configured server, which downloads update metadata and an APK without sending salary data; `REQUEST_INSTALL_PACKAGES` is used only to hand a verified update APK to Android's installer. `ACCESS_WIFI_STATE`, `NEARBY_WIFI_DEVICES`, and `ACCESS_FINE_LOCATION` are used only to identify the saved trusted Wi-Fi network and verify its BSSID.
- Clearing app storage or uninstalling the app can remove all phone-local records, pending unsynced changes, and receipt copies; the paired LAN server retains the last synced shared copy and can provide it after re-pairing. There is no cloud backup or internet account sync.

## Reminders

Reminders are scheduled locally for the day before and the due date at the selected `America/Manaus` time. The app restores stored reminder times on boot and timezone/time changes and recalculates those triggers in Manaus. Android 13 and later require notification permission. If permission is denied, the app keeps due dates visible but does not schedule notifications. Android may defer non-exact alarms due to system battery policy. Minimum supported Android is API 26.

The UI is built with Jetpack Compose and Material 3. It has three top-level destinations: **Pagamentos** (employee switcher, monthly competence/installment cards or daily agenda/payment summary), **Funcionários** (switch/add/remove employees), and **Ajustes** (profile editing with monthly/daily modes and reminder time, reminder permissions/status, calendar coverage note, local Wi-Fi sync controls, and the manual local update flow). Forms and selections use modal bottom sheets with Material date/time pickers; the theme follows system light/dark, uses dynamic color on Android 12+ with an ember-derived fallback (`#B4531F`), and draws edge-to-edge. The app supports multiple employees with switching/adding/editing, profile setup with monthly/daily work modes (including transport and daily rate values), monthly installment generation with half-month transport, daily work scheduling/rescheduling/cancellation, worked-day entry, individual/grouped daily payments, monthly and daily receipt attach/open/remove, paired trusted-Wi-Fi sync with explicit conflict choices, manual local app updates, and calendar coverage messaging.