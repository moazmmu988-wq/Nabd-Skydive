#!/usr/bin/env bash
# One goal, on a disposable emulator, with the app's own timings and frames as evidence.
#
# Every adb call is bounded: an emulator that stalls must end the step, not hold it open. The key
# comes from the repository secret and is only ever handed to adb as an instrumentation argument;
# it is never written to the repo, to a file, or to this log.
set -uo pipefail

out=out
mkdir -p "$out"
say() { echo "[$(date -u +%H:%M:%S)] == $*"; }

key="${NABD_GEMINI_KEY:-}"
if [ -z "$key" ]; then
  echo "::error::NABD_GEMINI_KEY is not set, so the app cannot reach a model"
  exit 1
fi

say "wait for the device"
timeout 120 adb wait-for-device
for i in $(seq 1 60); do
  [ "$(timeout 20 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
  sleep 5
done
say "boot_completed=$(timeout 20 adb shell getprop sys.boot_completed | tr -d '\r') api=$(timeout 20 adb shell getprop ro.build.version.sdk | tr -d '\r')"
timeout 20 adb shell wm density 280 >/dev/null 2>&1
timeout 20 adb shell settings put secure show_ime_with_hard_keyboard 1

say "install"
timeout 240 adb install -r -t build/outputs/apk/control/debug/*.apk > "$out/install.txt" 2>&1 || { say "control install failed"; cat "$out/install.txt"; exit 1; }
timeout 240 adb install -r -t build/outputs/apk/androidTest/control/debug/*.apk > "$out/install-test.txt" 2>&1 || { say "test install failed"; cat "$out/install-test.txt"; exit 1; }
timeout 20 adb shell pm grant dev.freedive.control android.permission.RECORD_AUDIO
timeout 20 adb shell appops set dev.freedive.control SYSTEM_ALERT_WINDOW allow
timeout 20 adb shell settings put secure enabled_accessibility_services dev.freedive.control/dev.freedive.ControlService
timeout 20 adb shell settings put secure accessibility_enabled 1
timeout 20 adb shell setprop log.tag.PipPerf DEBUG
timeout 20 adb logcat -c

say "first screen"
timeout 60 adb shell am start -W -n dev.freedive.control/dev.freedive.ControlActivity > "$out/launch.txt" 2>&1
sleep 8
timeout 40 adb exec-out screencap -p > "$out/01-first-screen.png"
say "first screen png $(stat -c%s "$out/01-first-screen.png" 2>/dev/null || echo 0) bytes"

say "the goals"
goal_one="$(printf '%s' 'افتح الساعة' | base64 -w0)"
goal_two="$(printf '%s' 'دوس على الزرار اللي اسمه تفاحة' | base64 -w0)"
timeout 600 adb shell am instrument -w -r \
  -e class 'dev.freedive.AgentDeviceTest#nabdGoalsOnDevice' \
  -e agentKey "$key" \
  -e agentGoal64 "$goal_one" \
  -e agentGoal264 "$goal_two" \
  -e agentDestination com.google.android.deskclock \
  -e agentModel gemini-3.5-flash-lite \
  -e agentVision true \
  dev.freedive.control.test/androidx.test.runner.AndroidJUnitRunner | tee "$out/03-goal.txt"
say "instrumentation exit ${PIPESTATUS[0]}"

say "collect"
timeout 40 adb exec-out screencap -p > "$out/04-after.png"
timeout 30 adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" > "$out/05-foreground.txt" 2>&1
timeout 40 adb logcat -d -s PipPerf:D AgentDeviceTest:I AndroidRuntime:E > "$out/06-timing.txt" 2>&1
timeout 20 adb shell dumpsys package dev.freedive.control | grep -E "versionName|lastUpdateTime" > "$out/07-package.txt" 2>&1
say "done"
