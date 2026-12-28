#!/bin/sh
# Sets the nx_foldcover emulator up for the film's screenshots, and puts it back.
#
#   emulator -avd nx_foldcover -port 5590 -no-window -no-audio -no-boot-anim -no-snapshot-save &
#   tools/emulator.sh up [MMDDhhmmYYYY]     phone shape, Kuala Lumpur time, Laras Dev with the invented data (default 27 Dec 2026, 19:20)
#   tools/ui.py tap tide shot tide-a ...    drive the app and take pictures into tools/shots/
#   tools/emulator.sh down                  remove Laras Dev, undo size, clock and time zone, shut the emulator down
#
# APK: the debug build of this repo, app/build/outputs/apk/debug/app-debug.apk (./gradlew :app:assembleDebug).
set -e
E=emulator-5590
P=com.kotaksempit.laras.dev
HERE=$(cd "$(dirname "$0")" && pwd)
APK=${APK:-$HERE/../../../app/build/outputs/apk/debug/app-debug.apk}
case "$1" in
up)
  python3 "$HERE/make.py"
  adb -s $E install -r "$APK" | tail -1
  adb -s $E root >/dev/null; sleep 2
  adb -s $E shell "settings put global auto_time 0; settings put global auto_time_zone 0; cmd time_zone_detector set_auto_detection_enabled false 2>/dev/null; service call alarm 3 s16 Asia/Kuala_Lumpur >/dev/null; setprop persist.sys.timezone Asia/Kuala_Lumpur; settings put system time_12_24 24; date ${2:-122719202026}.00; wm size 1080x2400; settings put system accelerometer_rotation 0; settings put system user_rotation 0"
  adb -s $E shell "rm -rf /data/local/tmp/seed"
  adb -s $E push "$HERE/out" /data/local/tmp/seed >/dev/null
  adb -s $E shell "chmod -R 777 /data/local/tmp/seed; am force-stop $P; run-as $P sh -c 'mkdir -p files/datastore files/runs && cp /data/local/tmp/seed/datastore/* files/datastore/ && cp /data/local/tmp/seed/runs/* files/runs/'"
  for p in BLUETOOTH_CONNECT BLUETOOTH_SCAN POST_NOTIFICATIONS ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do adb -s $E shell pm grant $P android.permission.$p; done
  adb -s $E shell "monkey -p $P -c android.intent.category.LAUNCHER 1" >/dev/null 2>&1
  ;;
down)
  adb -s $E uninstall $P | tail -1
  adb -s $E shell "wm size reset; settings delete system time_12_24 >/dev/null; settings put system accelerometer_rotation 1; settings put global auto_time_zone 1; settings put global auto_time 1; cmd time_zone_detector set_auto_detection_enabled true 2>/dev/null; rm -rf /data/local/tmp/seed /sdcard/ui.xml"
  adb -s $E emu kill
  ;;
*) sed -n 2,9p "$0" ;;
esac
