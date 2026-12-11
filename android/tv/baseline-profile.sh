#!/usr/bin/env bash
# Generates the TV app's Baseline Profile (tv-baselineprofile/) on an EMULATOR and writes it to
# tv/src/main/generated/baselineProfiles/ (commit it; release builds ship it, plus <apk>.dm).
#   PROFILE_ADB=emulator-5554 tv/baseline-profile.sh
# Needs Android 13+ and "Jamarr Dev" signed in to a server there (real rows): the generator installs the
# nonMinifiedRelease build over it (same .debug id and key) and keeps it installed. It plays music, so it refuses
# anything but an emulator: never a TV.
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}"
adb="$ANDROID_HOME/platform-tools/adb"
serial="${PROFILE_ADB:-emulator-5554}"
[[ "$serial" == emulator-* ]] || { echo "$serial is not an emulator: the generator plays music. Refusing." >&2; exit 2; }
sdk=$("$adb" -s "$serial" shell getprop ro.build.version.sdk | tr -d '\r')
[[ "$sdk" -ge 33 ]] || { echo "$serial is API $sdk: needs 33+" >&2; exit 1; }
# Connected-device tests run on every attached device unless ANDROID_SERIAL names one, and uninstall the app under
# test afterwards (which would sign the Dev app out): keep it installed.
ANDROID_SERIAL="$serial" ./gradlew --no-daemon :tv:generateBaselineProfile \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true "$@"
ls -l tv/src/main/generated/baselineProfiles/
