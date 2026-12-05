#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
case "${1:-}" in
    --clean) tasks=(clean) ;;
    '') tasks=() ;;
    -h|--help) printf 'Usage: tools/build.sh [--clean]\n'; exit 0 ;;
    *) printf 'Usage: tools/build.sh [--clean]\n' >&2; exit 2 ;;
esac
[[ $# -le 1 ]] || { printf 'Usage: tools/build.sh [--clean]\n' >&2; exit 2; }
./gradlew "${tasks[@]}" assembleDebug test lint :core:runFixtures
printf '\nDebug APK: %s/app/build/outputs/apk/debug/app-debug.apk\n' "$PWD"
