#!/usr/bin/env bash
# Cuts a Shutterweave release: bumps versionName/versionCode and the README
# marker, commits, tags "v<version>", and with --push pushes branch + tag. The
# tag triggers .github/workflows/release.yml. Signed artifact publication also
# needs the SHUTTERWEAVE_* repository secrets described in the README.
#
# Usage: scripts/release.sh [X.Y.Z] [--push]
# Shared engine: https://github.com/L-K-M/release-tool (this stub only sets config).
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."

export RELEASE_APP_NAME="Shutterweave"
export RELEASE_KIND="gradle-android"
export RELEASE_GRADLE_FILE="app/build.gradle.kts"
export RELEASE_CI_NOTE="CI will now test the app and publish signed Android artifacts when the signing secrets are configured."
export RELEASE_INVOKED_AS="scripts/release.sh"

BIN="${LKM_RELEASE_BIN:-lkm-release}"
command -v "$BIN" >/dev/null 2>&1 || {
  echo "error: lkm-release not found — clone https://github.com/L-K-M/release-tool and run ./install.sh" >&2
  exit 1
}
exec "$BIN" "$@"
