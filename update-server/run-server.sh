#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
GRADLE_FILE="$REPO_ROOT/app/build.gradle"
DEFAULT_APK="$REPO_ROOT/app/build/outputs/apk/debug/app-debug.apk"

APK=""
VERSION_CODE=""
VERSION_NAME=""
NOTES=""
PORT="8080"
BIND="0.0.0.0"
DATA_DIR=""
PYTHON=""

usage() {
    cat <<'EOF'
Usage: update-server/run-server.sh [options]

Starts the local update server for the debug APK.

Options:
  --apk <path>           APK path (default: app/build/outputs/apk/debug/app-debug.apk)
  --version-code <int>   Defaults to versionCode in app/build.gradle
  --version-name <text>  Defaults to versionName in app/build.gradle
  --notes <text>         Optional release notes
  --port <int>           TCP port (default: 8080)
  --bind <address>       Bind address (default: 0.0.0.0)
  --data-dir <path>      Sync data dir (default: update-server/data)
  --python <command>     Python executable (default: auto-detect python3 / python / py -3)
  -h, --help             Show this help
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --apk)
            [[ $# -ge 2 ]] || { echo "--apk requires a value" >&2; exit 2; }
            APK="$2"
            shift 2
            ;;
        --apk=*)
            APK="${1#*=}"
            shift
            ;;
        --version-code)
            [[ $# -ge 2 ]] || { echo "--version-code requires a value" >&2; exit 2; }
            VERSION_CODE="$2"
            shift 2
            ;;
        --version-code=*)
            VERSION_CODE="${1#*=}"
            shift
            ;;
        --version-name)
            [[ $# -ge 2 ]] || { echo "--version-name requires a value" >&2; exit 2; }
            VERSION_NAME="$2"
            shift 2
            ;;
        --version-name=*)
            VERSION_NAME="${1#*=}"
            shift
            ;;
        --notes)
            [[ $# -ge 2 ]] || { echo "--notes requires a value" >&2; exit 2; }
            NOTES="$2"
            shift 2
            ;;
        --notes=*)
            NOTES="${1#*=}"
            shift
            ;;
        --port)
            [[ $# -ge 2 ]] || { echo "--port requires a value" >&2; exit 2; }
            PORT="$2"
            shift 2
            ;;
        --port=*)
            PORT="${1#*=}"
            shift
            ;;
        --bind)
            [[ $# -ge 2 ]] || { echo "--bind requires a value" >&2; exit 2; }
            BIND="$2"
            shift 2
            ;;
        --bind=*)
            BIND="${1#*=}"
            shift
            ;;
        --data-dir)
            [[ $# -ge 2 ]] || { echo "--data-dir requires a value" >&2; exit 2; }
            DATA_DIR="$2"
            shift 2
            ;;
        --data-dir=*)
            DATA_DIR="${1#*=}"
            shift
            ;;
        --python)
            [[ $# -ge 2 ]] || { echo "--python requires a value" >&2; exit 2; }
            PYTHON="$2"
            shift 2
            ;;
        --python=*)
            PYTHON="${1#*=}"
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo "Unknown option: $1" >&2
            usage >&2
            exit 2
            ;;
    esac
done

if [[ ! -f "$SCRIPT_DIR/server.py" ]]; then
    echo "Update server script not found: $SCRIPT_DIR/server.py" >&2
    exit 1
fi

if [[ ! -f "$GRADLE_FILE" ]]; then
    echo "Gradle file not found: $GRADLE_FILE" >&2
    exit 1
fi

if [[ -z "$VERSION_CODE" ]]; then
    VERSION_CODE="$(sed -nE 's/.*versionCode[[:space:]]+([0-9]+).*/\1/p' "$GRADLE_FILE" | head -n 1)"
    if [[ -z "$VERSION_CODE" ]]; then
        echo "Could not read versionCode from $GRADLE_FILE. Pass --version-code." >&2
        exit 1
    fi
fi

if [[ -z "$VERSION_NAME" ]]; then
    VERSION_NAME="$(sed -nE "s/.*versionName[[:space:]]+['\"]([^'\"]+)['\"].*/\1/p" "$GRADLE_FILE" | head -n 1)"
    if [[ -z "$VERSION_NAME" ]]; then
        echo "Could not read versionName from $GRADLE_FILE. Pass --version-name." >&2
        exit 1
    fi
fi

if [[ -z "$APK" ]]; then
    APK_PATH="$DEFAULT_APK"
else
    case "$APK" in
        /*|[A-Za-z]:[\\/]*)
            APK_PATH="$APK"
            ;;
        *)
            if [[ -f "$PWD/$APK" ]]; then
                APK_PATH="$PWD/$APK"
            else
                APK_PATH="$REPO_ROOT/$APK"
            fi
            ;;
    esac
fi

if [[ ! -f "$APK_PATH" ]]; then
    echo "APK not found: $APK_PATH" >&2
    echo "Build it first with ./gradlew assembleDebug (or pass --apk)." >&2
    exit 1
fi

python_works() {
    "$@" -c 'import sys; raise SystemExit(0 if sys.version_info[0] >= 3 else 1)' >/dev/null 2>&1
}

if [[ -n "$PYTHON" ]]; then
    PYTHON_CMD=("$PYTHON")
elif command -v py >/dev/null 2>&1 && python_works py -3; then
    PYTHON_CMD=("py" "-3")
elif command -v python3 >/dev/null 2>&1 && python_works python3; then
    PYTHON_CMD=("python3")
elif command -v python >/dev/null 2>&1 && python_works python; then
    PYTHON_CMD=("python")
else
    echo "Python 3 was not found. Install Python or pass --python <command>." >&2
    exit 1
fi

echo "Starting local update server for $APK_PATH"
echo "Version: $VERSION_NAME ($VERSION_CODE) | Bind: $BIND | Port: $PORT"

SERVER_ARGS=(
    "$SCRIPT_DIR/server.py"
    --apk "$APK_PATH"
    --version-code "$VERSION_CODE"
    --version-name "$VERSION_NAME"
    --notes "$NOTES"
    --port "$PORT"
    --bind "$BIND"
)
if [[ -n "$DATA_DIR" ]]; then
    SERVER_ARGS+=(--data-dir "$DATA_DIR")
fi

exec "${PYTHON_CMD[@]}" "${SERVER_ARGS[@]}"
