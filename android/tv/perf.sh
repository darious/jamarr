#!/usr/bin/env bash
# Frame timing and cold start of Jamarr for Google TV on a real TV. By default "Jamarr Dev" (com.jamarr.tv.debug)
# as the benchmarkRelease build (release code, R8, the shipped profile), which it builds and installs. The app must
# be signed in on that TV. It only browses and scrolls: nothing plays.
#   TV_ADB=<serial> tv/perf.sh [options]
#     --build benchmark|debug|none   build + install (default benchmark; debug builds are 2-3x slower)
#     --compile none|keep|dm|idle|profile|speed
#                                    none (default) = as installed by adb (Android 12: `verify`, the first day
#                                    without a .dm); keep = leave it; dm = install with its .dm as the updater does
#                                    (`install-dm`); idle = the TV's own idle dexopt (after a night); profile = force
#                                    speed-profile from the shipped profile; speed = everything AOT
#     --package com.jamarr.tv        measure an installed app as it is (implies --build none --compile keep)
#     --only start,home,artists,album,history   scenarios (default all)
#     --label NAME                   output directory name (default a timestamp)
# Output: a table, and raw dumps in ~/.cache/jamarr/perf/<label>/.
# Scenarios (each from a fresh start on Home, first card focused):
#   start:   3x `am start -W` cold start (force-stop first) + Fully drawn
#   home:    15x Right at 0.3 s, then 4x Down at 0.5 s
#   artists: strip → Artists, 10x Down at 0.35 s
#   album:   OK on the first card, Right into the tracks, 20x Down at 0.35 s
#   history: strip → History, 15x Down at 0.35 s
set -euo pipefail
[[ -n "${TV_ADB:-}" ]] || { echo "Set TV_ADB=<serial>: perf.sh installs on it. Never guessed." >&2; exit 2; }
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}"
adb="$ANDROID_HOME/platform-tools/adb"
build=benchmark compile=none only=start,home,artists,album,history label=$(date +%Y%m%d-%H%M%S) pkg=com.jamarr.tv.debug
while [[ $# -gt 0 ]]; do
  case "$1" in
    --build) build="$2"; shift 2 ;;
    --compile) compile="$2"; shift 2 ;;
    --only) only="$2"; shift 2 ;;
    --label) label="$2"; shift 2 ;;
    --package) pkg="$2"; shift 2 ;;
    *) echo "unknown option $1" >&2; exit 2 ;;
  esac
done
if [[ $pkg != com.jamarr.tv.debug ]]; then
  build=none
  case "$compile" in none|keep) compile=keep ;; *) echo "--package measures the app as installed: no --compile" >&2; exit 2 ;; esac
fi
act=$pkg/com.jamarr.tv.MainActivity
out=~/.cache/jamarr/perf/$label; mkdir -p "$out"
a() { "$adb" -s "$TV_ADB" "$@"; }
ash() { a shell "$@" | tr -d '\r'; }

apk= dm=
case "$build" in
  benchmark) ./gradlew --no-daemon -q :tv:assembleBenchmarkRelease >"$out/build.log" 2>&1 || { tail -30 "$out/build.log"; exit 1; }
             apk=tv/build/outputs/apk/benchmarkRelease/tv-benchmarkRelease.apk
             # AGP's dex metadata for current Android (API 31+, profile format 015), from the build's metadata.
             dm=$(python3 -I -c 'import json,sys,os; d=sys.argv[1]; m=json.load(open(d+"/output-metadata.json"))
p=[b for b in m.get("baselineProfiles",[]) if b["maxApi"]==2147483647]
print(os.path.join(d,p[0]["baselineProfiles"][0]) if p else "")' tv/build/outputs/apk/benchmarkRelease) ;;
  debug) ./gradlew --no-daemon -q :tv:assembleDebug >"$out/build.log" 2>&1 || { tail -30 "$out/build.log"; exit 1; }
         apk=tv/build/outputs/apk/debug/tv-debug.apk ;;
  none) ;;
  *) echo "--build benchmark|debug|none" >&2; exit 2 ;;
esac
if [[ -n "$apk" ]]; then
  if [[ $compile == dm && -n "$dm" ]]; then
    echo "installing $apk + $(basename "$dm")"
    # The session pairs a .dm with the APK of the same base name.
    cp "$apk" "$out/app.apk"; cp "$dm" "$out/app.dm"; a install-multiple -r "$out/app.apk" "$out/app.dm" >/dev/null
  else
    echo "installing $apk"; a install -r "$apk" >/dev/null
  fi
fi

case "$compile" in
  none) [[ -n "$apk" ]] || ash cmd package compile -f -m verify "$pkg" >/dev/null ;;
  keep|dm) ;;
  profile)
    ash am force-stop "$pkg"
    ash am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE "$pkg/androidx.profileinstaller.ProfileInstallReceiver" | tail -1
    ash cmd package compile -f -m speed-profile "$pkg" >/dev/null ;;
  idle)
    ash am start -W -n "$act" >/dev/null; sleep 12
    ash am force-stop "$pkg"
    ash cmd package bg-dexopt-job "$pkg" ;;
  speed) ash cmd package compile -f -m speed "$pkg" >/dev/null ;;
  *) echo "--compile none|keep|dm|idle|profile|speed" >&2; exit 2 ;;
esac
status=$(ash dumpsys package dexopt | grep -A3 "^  \[$pkg\]" | grep -oE 'status=[a-z-]+\] \[reason=[a-z-]+' | head -1 | tr -d '[]')
version=$(ash dumpsys package "$pkg" | grep -oE 'versionName=[^ ]+' | head -1)
echo "$pkg $version $status build=$build compile=$compile" | tee "$out/info.txt"

# The screensaver (a dream) hides the app after a few idle minutes: end it. A TV that is off (Asleep) stays off.
wake() {
  case "$(ash dumpsys power | grep -oE 'mWakefulness=[A-Za-z]+')" in
    mWakefulness=Awake) ;;
    mWakefulness=Dreaming) ash input keyevent KEYCODE_WAKEUP; sleep 2 ;;
    *) echo "the TV is off: turn it on first" >&2; exit 1 ;;
  esac
}

# Waits (up to $2 s) for the element with test tag $1 (the app exposes tags as resource ids). uiautomator can't
# read the screen on a TV with an accessibility service enabled (e.g. a launcher's home-redirect service:
# "null root node"); then it just waits a fixed few seconds.
ui_ok=1
wait_for() {
  if [[ $ui_ok == 0 ]]; then sleep 5; return 0; fi
  local end=$((SECONDS + ${2:-20})) dump
  while (( SECONDS < end )); do
    dump=$(ash 'uiautomator dump /sdcard/jamarr-ui.xml 2>&1 && cat /sdcard/jamarr-ui.xml' || true)
    if grep -q "null root node" <<<"$dump"; then
      echo "  (uiautomator can't read this TV's screen: fixed waits instead)" >&2; ui_ok=0; sleep 5; return 0
    fi
    grep -q "resource-id=\"$1\"" <<<"$dump" && return 0
    sleep 1
  done
  echo "  (never saw \"$1\")" >&2; return 1
}

# Fresh start on Home with its rows: the app reports "Fully drawn" once Home shows them.
fresh_home() {
  wake
  ash am force-stop "$pkg"
  ash logcat -c
  ash am start -W -n "$act" >/dev/null
  local end=$((SECONDS + 30))
  while (( SECONDS < end )); do
    ash logcat -d -v brief 'ActivityTaskManager:I' '*:S' | grep -q "Fully drawn $pkg" && break
    sleep 1
  done
  sleep 3
}

# gfxinfo summary → "frames median p90 p99 janky% slowUI" (ms).
frame_stats() {
  awk '
    /Total frames rendered:/ && f == "" {f=$4}
    /Janky frames:/ && j == "" {j=$4}
    /50th percentile:/ && m == "" {m=$3}
    /90th percentile:/ && p90 == "" {p90=$3}
    /99th percentile:/ && p99 == "" {p99=$3}
    /Number Slow UI thread:/ && u == "" {u=$5}
    END {gsub(/ms/,"",m); gsub(/ms/,"",p90); gsub(/ms/,"",p99); gsub(/[()%]/,"",j); printf "%s %s %s %s %s %s", f, m, p90, p99, j, u}' "$1"
}

rows=()
run_keys() { # run_keys NAME "device-side key script"
  ash dumpsys gfxinfo "$pkg" reset >/dev/null
  ash "$2"
  sleep 1
  ash dumpsys gfxinfo "$pkg" >"$out/gfxinfo-$1.txt"
  rows+=("$1 $(frame_stats "$out/gfxinfo-$1.txt")")
}
keys() { echo "for i in \$(seq $2); do input keyevent $1; sleep $3; done;"; } # CODE TIMES GAP

starts=()
if [[ ",$only," == *,start,* ]]; then
  for i in 1 2 3; do
    wake
    ash am force-stop "$pkg"; sleep 1
    ash logcat -c
    t=$(ash am start -W -n "$act" | awk '/TotalTime/ {print $2}')
    end=$((SECONDS + 30))
    while (( SECONDS < end )); do
      ash logcat -d -v brief 'ActivityTaskManager:I' '*:S' | grep -q "Fully drawn $pkg" && break
      sleep 1
    done
    fd=$(ash logcat -d -v brief 'ActivityTaskManager:I' '*:S' | grep -E "Fully drawn $pkg/(com\.jamarr\.tv)?\.MainActivity" | tail -1 | grep -oE '\+[0-9s]+ms' || true)
    starts+=("$t ${fd:-?}")
  done
fi
if [[ ",$only," == *,home,* ]]; then
  fresh_home
  run_keys home "$(keys 22 15 0.3) $(keys 20 4 0.5)"
fi
if [[ ",$only," == *,artists,* ]]; then
  fresh_home
  ash "input keyevent 21; sleep 0.5; input keyevent 20; sleep 0.5; input keyevent 23"
  wait_for artists-grid 20; sleep 2
  run_keys artists "$(keys 20 10 0.35)"
fi
if [[ ",$only," == *,album,* ]]; then
  fresh_home
  ash "input keyevent 23"
  wait_for album-tracks 20; sleep 2
  ash "$(keys 22 5 0.2)"; sleep 1
  run_keys album "$(keys 20 20 0.35)"
fi
if [[ ",$only," == *,history,* ]]; then
  fresh_home
  ash "input keyevent 21; sleep 0.5; $(keys 20 4 0.3) input keyevent 23"
  wait_for history 20; sleep 3
  run_keys history "$(keys 20 15 0.35)"
fi
ash am force-stop "$pkg"

{
  echo "== $label: $(cat "$out/info.txt")"
  printf '%-8s %7s %8s %6s %6s %7s %7s\n' scenario frames median p90 p99 janky% slowUI
  for r in "${rows[@]}"; do printf '%-8s %7s %8s %6s %6s %7s %7s\n' $r; done
  if [[ ${#starts[@]} -gt 0 ]]; then
    echo "cold start (am start -W TotalTime ms / fully drawn):"
    for s in "${starts[@]}"; do echo "  $s"; done
  fi
} | tee "$out/summary.txt"
