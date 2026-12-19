param(
    [string]$Apk = "",
    [int]$VersionCode = 0,
    [string]$VersionName = "",
    [string]$Notes = "",
    [int]$Port = 8080,
    [string]$Bind = "0.0.0.0",
    [string]$DataDir = "",
    [string]$Python = "",
    [switch]$Help
)

$ErrorActionPreference = "Stop"

function Show-Usage {
    @"
Usage: .\update-server\run-server.ps1 [options]

Starts the local update server for the debug APK.

Options:
  -Apk <path>           APK path (default: app\build\outputs\apk\debug\app-debug.apk)
  -VersionCode <int>    Defaults to versionCode in app\build.gradle
  -VersionName <text>   Defaults to versionName in app\build.gradle
  -Notes <text>         Optional release notes
  -Port <int>           TCP port (default: 8080)
  -Bind <address>       Bind address (default: 0.0.0.0)
  -DataDir <path>       Sync data dir (default: update-server\data)
  -Python <command>     Python executable (default: auto-detect py -3 / python)
  -Help                 Show this help
"@
}

if ($Help) {
    Show-Usage
    exit 0
}

$ServerDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = Split-Path -Parent $ServerDir
$GradleFile = Join-Path $RepoRoot "app\build.gradle"
$ServerScript = Join-Path $ServerDir "server.py"

if (-not (Test-Path -LiteralPath $ServerScript -PathType Leaf)) {
    throw "Update server script not found: $ServerScript"
}

$gradleText = Get-Content -LiteralPath $GradleFile -Raw
if ($VersionCode -le 0) {
    $match = [regex]::Match($gradleText, "versionCode\s+(\d+)")
    if (-not $match.Success) {
        throw "Could not read versionCode from $GradleFile. Pass -VersionCode."
    }
    $VersionCode = [int]$match.Groups[1].Value
}
if ([string]::IsNullOrWhiteSpace($VersionName)) {
    $match = [regex]::Match($gradleText, "versionName\s+['""]([^'""]+)['""]")
    if (-not $match.Success) {
        throw "Could not read versionName from $GradleFile. Pass -VersionName."
    }
    $VersionName = $match.Groups[1].Value
}

if ([string]::IsNullOrWhiteSpace($Apk)) {
    $ApkPath = Join-Path $RepoRoot "app\build\outputs\apk\debug\app-debug.apk"
} elseif ([System.IO.Path]::IsPathRooted($Apk)) {
    $ApkPath = $Apk
} else {
    $fromCurrent = Join-Path (Get-Location).Path $Apk
    if (Test-Path -LiteralPath $fromCurrent -PathType Leaf) {
        $ApkPath = $fromCurrent
    } else {
        $ApkPath = Join-Path $RepoRoot $Apk
    }
}

if (-not (Test-Path -LiteralPath $ApkPath -PathType Leaf)) {
    throw "APK not found: $ApkPath. Build it first with .\gradlew.bat assembleDebug (or pass -Apk)."
}

$pythonCommand = $null
$pythonPrefix = @()
if (-not [string]::IsNullOrWhiteSpace($Python)) {
    $pythonCommand = $Python
} elseif (Get-Command "py" -ErrorAction SilentlyContinue) {
    $pythonCommand = "py"
    $pythonPrefix = @("-3")
} elseif (Get-Command "python" -ErrorAction SilentlyContinue) {
    $pythonCommand = "python"
} elseif (Get-Command "python3" -ErrorAction SilentlyContinue) {
    $pythonCommand = "python3"
} else {
    throw "Python 3 was not found. Install Python or pass -Python <command>."
}

Write-Host "Starting local update server for $ApkPath"
Write-Host "Version: $VersionName ($VersionCode) | Bind: $Bind | Port: $Port"

$serverArgs = @(
    $ServerScript,
    "--apk", $ApkPath,
    "--version-code", "$VersionCode",
    "--version-name", $VersionName,
    "--port", "$Port",
    "--bind", $Bind
)
if (-not [string]::IsNullOrEmpty($Notes)) {
    $serverArgs += @("--notes", $Notes)
}
if (-not [string]::IsNullOrWhiteSpace($DataDir)) {
    $serverArgs += @("--data-dir", $DataDir)
}
& $pythonCommand @pythonPrefix @serverArgs
exit $LASTEXITCODE
