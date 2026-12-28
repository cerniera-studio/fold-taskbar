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
home; X=$(px "$L+(24+56.3+22)*$D"); Y=$(px "($T+$BB)/2"); echo "icon $X $Y"
trial() { # name
  adb shell input keyevent KEYCODE_HOME; for k in $(seq 1 12); do [ -n "$(front | grep -i launcher)" ] && break; sleep 0.5; done; adb shell log -t FTDIAG "== launcher in front"; sleep 2
  adb shell log -t FTDIAG "== tap"; adb shell input tap $X $Y; sleep 4
  r=no; [ -n "$(front | grep 'com.android.settings/')" ] && r=yes; echo "TRIAL $1 $r"
  [ $r = no ] || [ "$2" = 1 ] && adb logcat -d -v time -s FTDIAG | tail -60 | cut -c7-18,33-420; }
for mode in off on off on; do
  adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es cortesia $mode >/dev/null; sleep 3
  for n in 1 2 3 4; do adb logcat -c; adb shell am start -W --activity-single-top -n com.cerniera.stage/.Stage --es page tabs --ei y $Y >/dev/null; sleep 5; trial "$mode tabs$n" $n; done
  for n in 1 2 3; do adb logcat -c; adb shell am force-stop com.google.android.settings.intelligence; adb shell am start -W -a android.settings.APP_SEARCH_SETTINGS >/dev/null; sleep 4; adb shell input tap 500 96; sleep 7; trial "$mode keys$n" $n; done
done
exit 0
