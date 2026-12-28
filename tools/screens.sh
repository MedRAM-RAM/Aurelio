#!/usr/bin/env bash
set -euo pipefail
mkdir -p screens
pkg=com.medram.ytstor
adb install -r app/build/outputs/apk/debug/*.apk
adb shell wm size 1080x2280
adb shell wm density 420
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
capture() {
  sleep 2
  adb exec-out screencap -p > "screens/$1.png"
  adb shell dumpsys activity activities | grep -m1 'ResumedActivity' || true
  adb shell pidof "$pkg" || { adb logcat -b crash -d; exit 1; }
}
launch() {
  adb shell am start -W -n "$pkg/com.aurel.home.MainActivity"
}
launch
sleep 14
capture home
adb shell input tap 530 790
sleep 4
capture details
adb shell input keyevent 4
launch
for i in 1 2 3 4; do
  adb shell input tap "$((108+i*216))" 2075
  capture tab-$i
done
adb shell am force-stop "$pkg"
adb shell "run-as $pkg sh -c 'mkdir -p shared_prefs; echo \"<map><string name=\\\"language\\\">ar</string></map>\" > shared_prefs/config.xml'"
adb shell wm size 900x1950
adb shell wm density 400
launch
sleep 8
capture arabic
adb shell input tap 625 1770
capture discover-ar
if adb logcat -b crash -d | grep -q "Process: $pkg"; then adb logcat -b crash -d; exit 1; fi
