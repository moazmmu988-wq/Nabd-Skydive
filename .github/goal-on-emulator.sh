#!/usr/bin/env bash
# One goal, on a disposable emulator, with the app's own timings and frames as evidence.
#
# The key comes from the repository secret and is only ever handed to adb as an argument to the
# instrumentation run; it is never written to the repo, to a file, or to this log.
set -uo pipefail

out=out
mkdir -p "$out"
note() { echo "== $*"; }

key="${NABD_GEMINI_KEY:-}"
if [ -z "$key" ]; then
  echo "::error::NABD_GEMINI_KEY is not set, so the app cannot reach a model"
  exit 1
fi

note "prepare the emulator"
adb shell wm density 280 >/dev/null 2>&1 || true
timeout 150 bash .github/prepare-emulator.sh || note "the first boot needed no restart"
adb shell settings put secure show_ime_with_hard_keyboard 1

note "install"
adb install -r -t build/outputs/apk/control/debug/*.apk || exit 1
adb install -r -t build/outputs/apk/androidTest/control/debug/*.apk || exit 1
adb shell pm grant dev.freedive.control android.permission.RECORD_AUDIO || true
adb shell appops set dev.freedive.control SYSTEM_ALERT_WINDOW allow || true
adb shell settings put secure enabled_accessibility_services dev.freedive.control/dev.freedive.ControlService
adb shell settings put secure accessibility_enabled 1
adb shell setprop log.tag.PipPerf DEBUG
adb logcat -c

# 1. A first launch asks for the key, and only once.
note "first launch"
adb shell am start -W -n dev.freedive.control/dev.freedive.ControlActivity > "$out/launch.txt" 2>&1
sleep 8
python3 .github/tap.py intro_skip > "$out/skip.txt" 2>&1 || note "no intro to skip"
sleep 6
adb exec-out screencap -p > "$out/01-first-launch.png"
adb shell uiautomator dump /sdcard/first.xml >/dev/null 2>&1 &&
  adb pull /sdcard/first.xml "$out/01-first-launch.xml" >/dev/null 2>&1 || true
adb shell input keyevent KEYCODE_BACK
sleep 2
adb shell am start -W -n dev.freedive.control/dev.freedive.ControlActivity >/dev/null 2>&1
sleep 4
adb exec-out screencap -p > "$out/02-second-launch.png"

# 2. The goals, through the same controls a person uses.
note "the goals"
goal_one="$(printf '%s' 'افتح الساعة' | base64 -w0)"
goal_two="$(printf '%s' 'دوس على الزرار اللي اسمه تفاحة' | base64 -w0)"
adb shell am instrument -w -r \
  -e class 'dev.freedive.AgentDeviceTest#nabdGoalsOnDevice' \
  -e agentKey "$key" \
  -e agentGoal64 "$goal_one" \
  -e agentGoal264 "$goal_two" \
  -e agentDestination com.google.android.deskclock \
  -e agentModel gemini-3.5-flash-lite \
  -e agentVision true \
  dev.freedive.control.test/androidx.test.runner.AndroidJUnitRunner | tee "$out/03-goal.txt"
status=${PIPESTATUS[0]}

note "collect"
adb exec-out screencap -p > "$out/04-after.png"
adb shell uiautomator dump /sdcard/after.xml >/dev/null 2>&1 &&
  adb pull /sdcard/after.xml "$out/04-after.xml" >/dev/null 2>&1 || true
adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" > "$out/05-foreground.txt" 2>&1
adb logcat -d -s PipPerf:D AgentDeviceTest:I AndroidRuntime:E > "$out/06-timing.txt" 2>&1
adb shell dumpsys package dev.freedive.control | grep -E "versionName|lastUpdateTime" > "$out/07-package.txt" 2>&1

echo "== instrumentation exit $status"
exit "$status"
