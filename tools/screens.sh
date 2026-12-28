#!/usr/bin/env bash
set -euo pipefail
mkdir -p screens
pkg=com.medram.ytstor
adb install -r app/build/outputs/apk/debug/*.apk
lang=$1
if [[ "$lang" == ar ]]; then
    adb shell wm size 720x1560
    adb shell run-as "$pkg" mkdir -p shared_prefs
    echo '<map><string name="language">ar</string></map>' | adb shell "run-as $pkg sh -c 'cat > shared_prefs/config.xml'"
else
    adb shell wm size 800x1680
fi
if [[ "$lang" == playback ]]; then
    adb shell settings put secure immersive_mode_confirmations confirmed
    adb shell svc wifi disable
    adb shell svc data disable
    # A synthetic 45-second silent SMPTE clip. Seed only the clean debug emulator.
    adb shell run-as "$pkg" mkdir -p shared_prefs files
    adb push tools/fixtures/bars.mp4 /data/local/tmp/bars.mp4
    adb shell "run-as $pkg sh -c 'cat > files/bars.mp4' < /data/local/tmp/bars.mp4"
    url="file:///data/user/0/$pkg/files/bars.mp4"
    echo "<map><string name='$url'>{\"name\":\"Playback test\",\"url\":\"$url\",\"position\":9100,\"duration\":45000}</string></map>" | adb shell "run-as $pkg sh -c 'cat > shared_prefs/watch.xml'"
fi
adb shell wm density 320
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb logcat -b crash -v brief &
logger=$!
trap 'kill "$logger" 2>/dev/null || true' EXIT
capture() {
  sleep 2
  adb shell screencap -p /data/local/tmp/shot.png
  adb pull /data/local/tmp/shot.png "screens/$1.png"
  test -s "screens/$1.png"
  adb shell dumpsys activity activities | grep -m1 'ResumedActivity' || true
  adb shell pidof "$pkg" || { adb logcat -b crash -d; exit 1; }
}
launch() {
  adb shell am start -W -n "$pkg/com.aurel.home.MainActivity"
}
launch
if [[ "$lang" != playback ]]; then sleep 11; capture home; fi
if [[ "$lang" == playback ]]; then
  sleep 4
  adb shell input tap 215 1400
  sleep 3
  adb shell input keyevent KEYCODE_MEDIA_PAUSE
  capture player
  adb shell dumpsys activity activities | grep 'ResumedActivity' | grep CinemaActivity
  adb shell input keyevent KEYCODE_BACK
  capture resume
  adb shell run-as "$pkg" cat shared_prefs/watch.xml > screens/watch.xml
  python3 - <<'PYTHON'
import json
import xml.etree.ElementTree as ET
row = json.loads(ET.parse('screens/watch.xml').getroot().find('string').text)
print('Saved position (ms)', row['position'])
assert row['name']=='Playback test' and 9100 < row['position'] < 45000
PYTHON
elif [[ "$lang" == ar ]]; then
  adb shell input tap 500 1410
  sleep 3
  capture discover
  adb shell input tap 360 1410
  capture library
  adb shell input tap 215 1410
  capture downloads
  adb shell input tap 75 1410
  capture settings
else
  adb shell input tap 396 558
  sleep 3
  capture details
  adb shell input keyevent 4
  sleep 2
  for i in 1 2 3 4; do
    adb shell input tap "$((80+i*160))" 1530
    capture tab-$i
  done
fi
if adb logcat -b crash -d | grep -q "Process: $pkg"; then adb logcat -b crash -d; exit 1; fi
