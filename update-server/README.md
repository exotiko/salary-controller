# Local update server

Small Python standard-library server for the app's manual local-network updater. It serves:

- `GET /latest.json` — update metadata (`versionCode`, `versionName`, `apkFile`, `sha256`, `sizeBytes`, `notes`)
- `GET /<apkFile>` — the APK bytes

It does not list directories or serve any other files, and sends no data anywhere else.

## Requirements

Python 3 on Windows (python.org install or `py -3`). No pip packages are needed.

## Run on Windows (recommended)

From the repository root, build the APK first, then start the server with the APK path and version:

```powershell
cd F:\Projects\salary-controller
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = 'D:\AndroidStudioData'
$env:ANDROID_SDK_ROOT = 'D:\AndroidStudioData'
.\gradlew.bat assembleDebug

py -3 update-server\server.py `
  --apk app\build\outputs\apk\debug\app-debug.apk `
  --version-code 2 `
  --version-name 1.1.0 `
  --notes "Atualização local" `
  --port 8080
```

If you use `python` instead of the Windows `py` launcher, replace `py -3` with `python`.

When Windows Firewall prompts, allow inbound TCP port `8080` on **Private** networks only. Do not create a router port-forward. Find the Windows LAN IPv4 address with:

```powershell
ipconfig
```

## Address to enter in the app

Open `Atualizar app` in the app and enter the server address:

- **Android emulator on the same machine:** `http://10.0.2.2:8080`
- **Physical phone on the same Wi-Fi/LAN:** `http://<Windows-LAN-IPv4>:8080` (for example `http://192.168.0.10:8080`)

The app accepts only private/local addresses (RFC1918 IPv4, loopback, `.local`, or local IPv6). Test from a device browser first if needed:

```text
http://<server-address>:8080/latest.json
```

Stop the server with `Ctrl+C`.

## Notes

- The APK must be signed with the same signing key as the installed app and have a higher `versionCode` than the installed version.
- The app hashes the APK against `sha256` and lets Android verify the package name, version code, and signing key during installation.
- Prefer native Windows Python over WSL: WSL2 sits behind NAT, so a phone on the LAN cannot reach it without extra `netsh interface portproxy` and firewall configuration.
- Run the server tests with:

```powershell
py -3 -m unittest discover -s update-server -p "test_*.py"
```
