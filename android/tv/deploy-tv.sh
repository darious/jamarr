#!/usr/bin/env bash
# Builds Jamarr for Google TV and installs it on ONE named device, then starts it.
#   TV_ADB=<serial> ./deploy-tv.sh [--release] [--no-start]
#     TV_ADB     required: the adb serial (emulator-5554, or ip:5555 for a TV on network adb).
#                Never guessed: a TV or phone on the network is someone's device (AGENTS.md).
#     --release  install a downloaded/built release APK instead of the debug build
#                ("Jamarr Dev", .debug id, never updates itself). Set APK=<path> to choose the file;
#                default tv/build/outputs/apk/release/tv-release.apk. Its dex metadata (<apk>.dm, or DM=<path>)
#                goes in the same install on Android 12+, so ART compiles the Baseline Profile at install,
#                as the in-app updater does.
#     --no-start install only.
set -euo pipefail
cd "$(dirname "$0")/.."

[[ -n "${TV_ADB:-}" ]] || { echo "Set TV_ADB=<adb serial> (see adb devices). Refusing to pick a device." >&2; exit 2; }
release=0 start=1
for a in "$@"; do
  case "$a" in
    --release) release=1 ;;
    --no-start) start=0 ;;
    *) echo "unknown argument $a" >&2; exit 2 ;;
  esac
done

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}"
adb="$ANDROID_HOME/platform-tools/adb"
"$adb" -s "$TV_ADB" get-state >/dev/null || { echo "$TV_ADB is not attached (adb devices)." >&2; exit 1; }

if [[ $release == 1 ]]; then
  apk="${APK:-tv/build/outputs/apk/release/tv-release.apk}"
  pkg=com.jamarr.tv
  [[ -f "$apk" ]] || { echo "No $apk: build it or set APK=" >&2; exit 1; }
else
  ./gradlew --no-daemon -q :tv:assembleDebug
  apk=tv/build/outputs/apk/debug/tv-debug.apk
  pkg=com.jamarr.tv.debug
fi

echo "Installing $apk on $TV_ADB"
dm="${DM:-${apk%.apk}.dm}"
sdk=$("$adb" -s "$TV_ADB" shell getprop ro.build.version.sdk | tr -d '\r')
if [[ $release == 1 && -f "$dm" && "$sdk" -ge 31 ]]; then
  # The session pairs the .dm with the APK of the same base name.
  tmp=$(mktemp -d); cp "$apk" "$tmp/jamarr-tv.apk"; cp "$dm" "$tmp/jamarr-tv.dm"
  "$adb" -s "$TV_ADB" install-multiple -r "$tmp/jamarr-tv.apk" "$tmp/jamarr-tv.dm"
  rm -rf "$tmp"
else
  "$adb" -s "$TV_ADB" install -r "$apk"
fi
if [[ $start == 1 ]]; then
  "$adb" -s "$TV_ADB" shell am start -n "$pkg/com.jamarr.tv.MainActivity"
fi
