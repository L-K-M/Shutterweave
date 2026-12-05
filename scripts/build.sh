#!/usr/bin/env bash
# Build Shutterweave's debug Android APK, run host tests/lint/fixture replay,
# and stage the artifact in dist/. One target exists: Android universal APK.
#
# Usage: scripts/build.sh [--check] [--clean] [--install]
# Set ANDROID_HOME or ANDROID_SDK_ROOT. Set ANDROID_SERIAL to choose a device
# when more than one is connected.
set -euo pipefail

usage() {
    awk 'NR==1 && /^#!/ {next} /^#/ {sub(/^# ?/,""); print; next} {exit}' "$0"
}

clean=false
install=false
check=false
for option in "$@"; do
    case "$option" in
        --clean) clean=true ;;
        --install) install=true ;;
        --check) check=true ;;
        -h|--help) usage; exit 0 ;;
        *) usage >&2; exit 2 ;;
    esac
done

cd "$(dirname "$0")/.."
version=$(sed -nE 's/.*versionName = "([^"]+)".*/\1/p' app/build.gradle.kts | head -n 1)
staged="$PWD/dist/Shutterweave-v${version}-android-universal-debug.apk"

if "$check"; then
    printf 'Shutterweave build\n'
    printf '  target:  Android universal debug APK\n'
    printf '  tasks:   assembleDebug test lint :core:runFixtures\n'
    printf '  output:  %s\n' "$staged"
    printf '  install: %s\n' "$install"
    exit 0
fi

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

tasks=(assembleDebug test lint :core:runFixtures)
if "$clean"; then tasks=(clean "${tasks[@]}"); fi
./gradlew "${tasks[@]}"
apk="$PWD/app/build/outputs/apk/debug/app-debug.apk"
mkdir -p dist
cp "$apk" "$staged"
(
    cd dist
    if command -v sha256sum >/dev/null; then
        sha256sum "$(basename "$staged")" > SHA256SUMS.txt
    else
        shasum -a 256 "$(basename "$staged")" > SHA256SUMS.txt
    fi
)
printf '\nDebug APK: %s\nStaged: %s\n' "$apk" "$staged"

if "$install"; then
    "$adb_bin" install -r "$staged"
fi
