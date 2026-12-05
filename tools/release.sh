#!/usr/bin/env bash
set -euo pipefail

usage() {
    cat <<'HELP'
Usage: tools/release.sh

Set ANDROID_HOME and JAVA_HOME (JDK 21), and export:
  SHUTTERWEAVE_KEYSTORE       Path to the existing release keystore
  SHUTTERWEAVE_KEY_ALIAS      Release key alias
  SHUTTERWEAVE_STORE_PASSWORD
  SHUTTERWEAVE_KEY_PASSWORD

Verified APK, AAB, and SHA-256 checksums go to app/build/outputs/shutterweave-release.
HELP
}
case "${1:-}" in
    -h|--help) usage; exit 0 ;;
    '') ;;
    *) usage >&2; exit 2 ;;
esac
[[ $# -eq 0 ]] || { usage >&2; exit 2; }
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
: "${JAVA_HOME:?Set JAVA_HOME to a JDK 21 installation}"
: "${SHUTTERWEAVE_KEYSTORE:?Set SHUTTERWEAVE_KEYSTORE to the release keystore}"
: "${SHUTTERWEAVE_KEY_ALIAS:?Set SHUTTERWEAVE_KEY_ALIAS}"
: "${SHUTTERWEAVE_STORE_PASSWORD:?Set SHUTTERWEAVE_STORE_PASSWORD}"
: "${SHUTTERWEAVE_KEY_PASSWORD:?Set SHUTTERWEAVE_KEY_PASSWORD}"
[[ -f "$SHUTTERWEAVE_KEYSTORE" && -r "$SHUTTERWEAVE_KEYSTORE" ]]
keystore="$(cd "$(dirname "$SHUTTERWEAVE_KEYSTORE")" && pwd)/$(basename "$SHUTTERWEAVE_KEYSTORE")"
tools="$ANDROID_HOME/build-tools/36.0.0"
[[ -x "$tools/apksigner" && -x "$tools/zipalign" ]] ||
    { printf 'Install Android SDK Build-Tools 36.0.0.\n' >&2; exit 2; }
[[ -x "$JAVA_HOME/bin/jarsigner" ]] || { printf 'jarsigner is missing from JAVA_HOME.\n' >&2; exit 2; }
export PATH="$JAVA_HOME/bin:$PATH"

cd "$(dirname "$0")/.."
# Gradle compiles unsigned artifacts. Keep signing secrets out of the Gradle daemon.
(
    unset SHUTTERWEAVE_STORE_PASSWORD SHUTTERWEAVE_KEY_PASSWORD
    ./gradlew assembleRelease bundleRelease test lintRelease :core:runFixtures
)
outputs="$PWD/app/build/outputs"
release="$outputs/shutterweave-release"
stage="$(mktemp -d "$outputs/.shutterweave-signing.XXXXXXXX")"
trap 'rm -rf -- "$stage"' EXIT
umask 077
"$tools/zipalign" -f -P 16 4 "$outputs/apk/release/app-release-unsigned.apk" "$stage/aligned.apk"
"$tools/apksigner" sign --ks "$keystore" --ks-key-alias "$SHUTTERWEAVE_KEY_ALIAS" \
    --ks-pass env:SHUTTERWEAVE_STORE_PASSWORD --key-pass env:SHUTTERWEAVE_KEY_PASSWORD \
    --out "$stage/shutterweave-release.apk" "$stage/aligned.apk"
"$tools/apksigner" verify --verbose "$stage/shutterweave-release.apk"
"$tools/zipalign" -c -P 16 4 "$stage/shutterweave-release.apk"
"$JAVA_HOME/bin/jarsigner" -keystore "$keystore" -storepass:env SHUTTERWEAVE_STORE_PASSWORD \
    -keypass:env SHUTTERWEAVE_KEY_PASSWORD -signedjar "$stage/shutterweave-release.aab" \
    "$outputs/bundle/release/app-release.aab" "$SHUTTERWEAVE_KEY_ALIAS"
LC_ALL=C "$JAVA_HOME/bin/jarsigner" -verify "$stage/shutterweave-release.aab" > "$stage/jar-verification.txt"
grep -qx 'jar verified\.' "$stage/jar-verification.txt" || {
    cat "$stage/jar-verification.txt" >&2
    exit 1
}
(
    cd "$stage"
    if command -v sha256sum >/dev/null; then
        sha256sum shutterweave-release.apk shutterweave-release.aab
    else
        shasum -a 256 shutterweave-release.apk shutterweave-release.aab
    fi > SHA256SUMS
)
mkdir -p "$release"
mv "$stage/shutterweave-release.apk" "$stage/shutterweave-release.aab" "$stage/SHA256SUMS" "$release/"
printf '\nSigned APK: %s/shutterweave-release.apk\nSigned AAB: %s/shutterweave-release.aab\n' "$release" "$release"
cat "$release/SHA256SUMS"
