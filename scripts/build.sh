#!/usr/bin/env bash
set -euo pipefail

usage() {
    printf 'Usage: scripts/build.sh [--clean] [--install]\n'
    printf 'Set ANDROID_SERIAL to choose the device when more than one is connected.\n'
}

clean=false
install=false
for option in "$@"; do
    case "$option" in
        --clean) clean=true ;;
        --install) install=true ;;
        -h|--help) usage; exit 0 ;;
        *) usage >&2; exit 2 ;;
    esac
done

if "$install"; then
    sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    adb_bin=adb
    if [[ -n "$sdk" && -x "$sdk/platform-tools/adb" ]]; then
        adb_bin="$sdk/platform-tools/adb"
    fi
    if ! command -v "$adb_bin" >/dev/null; then
        printf 'Install Android SDK Platform-Tools or set ANDROID_HOME to your Android SDK.\n' >&2
        exit 2
    fi
fi

cd "$(dirname "$0")/.."
tasks=(assembleDebug test lint :core:runFixtures)
if "$clean"; then tasks=(clean "${tasks[@]}"); fi
./gradlew "${tasks[@]}"
apk="$PWD/app/build/outputs/apk/debug/app-debug.apk"
printf '\nDebug APK: %s\n' "$apk"

if "$install"; then
    "$adb_bin" install -r "$apk"
fi
