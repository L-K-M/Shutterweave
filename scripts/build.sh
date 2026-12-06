#!/usr/bin/env bash
# Build Shutterweave's debug Android APK, run host tests/lint/fixture replay,
# and stage the artifact in dist/.
#
# Usage: scripts/build.sh [--check] [--clean] [--install] [--handset]
# --handset builds a standalone debug APK that installs alongside Shutterweave.
# Set ANDROID_HOME or ANDROID_SDK_ROOT. Set ANDROID_SERIAL to choose a device
# when more than one is connected.
set -euo pipefail

usage() {
    awk 'NR==1 && /^#!/ {next} /^#/ {sub(/^# ?/,""); print; next} {exit}' "$0"
}

clean=false
install=false
check=false
handset=false
for option in "$@"; do
    case "$option" in
        --clean) clean=true ;;
        --install) install=true ;;
        --check) check=true ;;
        --handset) handset=true ;;
        -h|--help) usage; exit 0 ;;
        *) usage >&2; exit 2 ;;
    esac
done

cd "$(dirname "$0")/.."
version=$(sed -nE 's/.*versionName = "([^"]+)".*/\1/p' app/build.gradle.kts | head -n 1)
staged="$PWD/dist/Shutterweave-v${version}-android-universal-debug.apk"
checksum=SHA256SUMS.txt
target="Android universal debug APK"
handset_property="-PshutterweaveHandsetTest=false"
if "$handset"; then
    code=$(sed -nE 's/.*versionCode = ([0-9]+).*/\1/p' app/build.gradle.kts | head -n 1)
    staged="$PWD/dist/Shutterweave-Handset-Test-v${code}.apk"
    checksum="$(basename "$staged").sha256"
    target="Standalone Android handset-test APK"
    handset_property="-PshutterweaveHandsetTest=true"
fi

if "$check"; then
    printf 'Shutterweave build\n'
    printf '  target:  %s\n' "$target"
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
./gradlew "$handset_property" "${tasks[@]}"
apk="$PWD/app/build/outputs/apk/debug/app-debug.apk"
mkdir -p dist
cp "$apk" "$staged"
(
    cd dist
    if command -v sha256sum >/dev/null; then
        sha256sum "$(basename "$staged")" > "$checksum"
    else
        shasum -a 256 "$(basename "$staged")" > "$checksum"
    fi
)
printf '\nDebug APK: %s\nStaged: %s\n' "$apk" "$staged"

if "$install"; then
    "$adb_bin" install -r "$staged"
fi
