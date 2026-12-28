#!/usr/bin/env bash
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; mkdir -p shots; cp /dev/null shots/x
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 25
adb install -r $(ls app/build/outputs/apk/debug/*.apk | head -1); adb install -r stage.apk
adb shell svc power stayon true; adb shell settings put global hide_error_dialogs 1
adb shell wm density 280; adb shell wm size 1503x1568; sleep 4
adb shell am start -W -n $PKG/.MainActivity --es shape PAIR --es pinned com.android.settings,com.android.chrome,com.google.android.apps.messaging,com.android.camera2,com.google.android.deskclock >/dev/null; sleep 4
adb shell settings put secure enabled_accessibility_services $PKG/.TaskbarService; adb shell settings put secure accessibility_enabled 1; sleep 8
adb shell settings put secure show_ime_with_hard_keyboard 1
home; X=$(px "$L+(24+56.3+22)*$D"); Y=$(px "($T+$BB)/2")
keys() { adb logcat -c; adb shell am force-stop com.android.settings; adb shell am force-stop com.google.android.settings.intelligence; adb shell am start -W -a android.settings.APP_SEARCH_SETTINGS >/dev/null; sleep 4; adb shell input tap 500 96; sleep 7
  adb shell log -t FTDIAG "== HOME"; adb shell input keyevent KEYCODE_HOME; S=$SECONDS; r=never; for t in $(seq 1 14); do sleep 1; adb shell input tap $X $Y; sleep 1.5; [ -n "$(front | grep 'com.android.settings/')" ] && { r=$((SECONDS-S)); break; }; done
  echo "TRIAL $1 $r"; adb logcat -d -v time -s FTDIAG | sed -n '/== HOME/,$p' | head -40 | cut -c7-18,33-260; }
for mode in off on off on; do
  adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es cortesia $mode >/dev/null; sleep 3
  for n in 1 2 3 4 5; do keys "$mode$n"; done; done
exit 0
