#!/usr/bin/env bash
# TEMPORARY (Job 30): only the menus, or only the search, straight after the bar is switched on
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; SVC="$PKG/.TaskbarService"; mkdir -p shots
for i in $(seq 1 30); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 30
adb install -r $(ls app/build/outputs/apk/debug/*.apk | head -1); adb shell svc power stayon true; adb shell settings put system screen_off_timeout 1800000
adb shell wm density 280; adb shell wm size 1503x1568; sleep 3
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 4
adb shell settings put secure enabled_accessibility_services "$SVC"; adb shell settings put secure accessibility_enabled 1; sleep 6
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es shape PAIR --es pinned "com.android.settings,com.android.chrome,com.google.android.apps.messaging,com.android.camera2,com.google.android.deskclock" >/dev/null; sleep 3
if [ "$GO" = undo ]; then bash .github/reach.sh; bash .github/undo.sh; r=$?; adb logcat -d -b crash | tail -30; exit $r; fi
bash .github/reach.sh; for k in 1 2; do bash .github/search.sh; done; exit 0
