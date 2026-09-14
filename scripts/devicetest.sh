#!/usr/bin/env bash
# Build and run instrumented tests on a connected watch.
#
# Gradle's own :app:connectedDebugAndroidTest cannot be used here: it insists on the adb
# binary bundled in the Android SDK, which is dynamically linked and will not run on
# NixOS ("Could not create ADB Bridge"). The system adb from nixpkgs works fine, so we
# build the APKs with Gradle and drive `am instrument` ourselves.
#
# Usage:
#   scripts/devicetest.sh [test-class-or-package]
#
# Env:
#   JELLYFIN_TEST_SERVER  server passed to tests that need one (they skip if unset)
#   JELLYFIN_TEST_KEY     an API key (Dashboard > API Keys); used as the access token
#   JELLYFIN_TEST_USER    the user's id — a GUID, not the username. The tests seed the
#                         app's real session with it and the server rejects anything else.
#   JELLYFIN_TEST_TALKS_ARTIST  optional MusicArtist id whose audio lives in a library
#                         Jellyfin does not classify as music (collection type "books").
#                         Enables the regression test for artists with no MusicAlbum.
#   ANDROID_SERIAL        target device (defaults to the only connected one)
#   JAVA_HOME             JDK 21. Falls back to `java.home` in local.properties, then to
#                         whichever `java` is on PATH.
#   ANDROID_AAPT2         patched aapt2, needed only on NixOS (see the README). Falls
#                         back to `aapt2.path` in local.properties.
set -euo pipefail

cd "$(dirname "$0")/.."

if [[ -z "${JAVA_HOME:-}" ]]; then
  # local.properties is gitignored, so it is where a machine-specific JDK path belongs.
  JAVA_HOME="$(sed -n 's/^java\.home=//p' local.properties 2>/dev/null | tail -1)"
fi
if [[ -z "$JAVA_HOME" ]] && command -v java >/dev/null; then
  JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")"
fi
if [[ ! -x "${JAVA_HOME}/bin/java" ]]; then
  echo "No JDK found. Set JAVA_HOME, or add java.home=<jdk> to local.properties." >&2
  exit 1
fi
export JAVA_HOME

# Only needed where the Maven aapt2 will not run; harmless to omit everywhere else.
AAPT2="${ANDROID_AAPT2:-$(sed -n 's/^aapt2\.path=//p' local.properties 2>/dev/null | tail -1)}"
gradle_args=()
[[ -n "$AAPT2" ]] && gradle_args+=("-Pandroid.aapt2FromMavenOverride=$AAPT2")

if [[ -n "${JELLYFIN_TEST_USER:-}" ]] \
   && ! [[ "$JELLYFIN_TEST_USER" =~ ^[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}$ ]]; then
  echo "JELLYFIN_TEST_USER must be the user's id (a GUID), not the username: '$JELLYFIN_TEST_USER'" >&2
  echo "Find it in the Jellyfin dashboard under Users — it is the userId in the page URL." >&2
  exit 1
fi

DEVICE="${ANDROID_SERIAL:-$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')}"
if [[ -z "$DEVICE" ]]; then
  echo "No adb device connected." >&2
  exit 1
fi
echo "Device: $DEVICE"

./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -q "${gradle_args[@]}"

adb -s "$DEVICE" install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null
adb -s "$DEVICE" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null

args=(-w -r)
[[ -n "${JELLYFIN_TEST_SERVER:-}" ]] && args+=(-e server "$JELLYFIN_TEST_SERVER")
[[ -n "${JELLYFIN_TEST_KEY:-}" ]] && args+=(-e apiKey "$JELLYFIN_TEST_KEY")
[[ -n "${JELLYFIN_TEST_USER:-}" ]] && args+=(-e userId "$JELLYFIN_TEST_USER")
[[ -n "${JELLYFIN_TEST_TALKS_ARTIST:-}" ]] && args+=(-e talksArtistId "$JELLYFIN_TEST_TALKS_ARTIST")
[[ $# -gt 0 ]] && args+=(-e class "$1")

adb -s "$DEVICE" shell am instrument "${args[@]}" \
  dev.jellyfinwear.test/androidx.test.runner.AndroidJUnitRunner \
  | grep -vE '^INSTRUMENTATION_STATUS: (numtests|stream|current|id|test|class)=' \
  | sed '/^INSTRUMENTATION_STATUS_CODE/d'
