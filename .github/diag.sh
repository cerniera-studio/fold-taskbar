#!/usr/bin/env bash
# Temporary (Job 18): why the bar goes deaf after a keyboard over an app
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; mkdir -p shots
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 25
adb install -r $(ls app/build/outputs/apk/debug/*.apk | head -1); adb install -r stage.apk
adb shell svc power stayon true; adb shell settings put global hide_error_dialogs 1
adb shell wm density 280; adb shell wm size 1503x1568; sleep 4
adb shell am start -W -n $PKG/.MainActivity --es shape PAIR --es pinned com.android.settings,com.android.chrome,com.google.android.apps.messaging,com.android.camera2,com.google.android.deskclock >/dev/null; sleep 4
adb shell settings put secure enabled_accessibility_services $PKG/.TaskbarService; adb shell settings put secure accessibility_enabled 1; sleep 8
adb shell settings put secure show_ime_with_hard_keyboard 1
cp /dev/null shots/x
bash .github/cortesia.sh; bash .github/search.sh; exit 0
