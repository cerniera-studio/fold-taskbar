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
dump() { echo "#### $1"; bars
  adb shell dumpsys window windows | tr -d '\r' | python3 -c '
import re,sys
for w in re.split(r"\n  Window #", sys.stdin.read()):
    if "foldtaskbar" in w.split("\n")[0]: print("W",w.split("\n")[0]); [print("   ",l.strip()[:220]) for l in w.split("\n") if re.search(r"frame=|ouchable|Visib|isVisible|mAttrs|HasSurface",l)]'
  echo "-- input"; adb shell dumpsys input | tr -d '\r' | grep -iE "foldtaskbar|InputMethod|Stage|settings.intell|nexuslauncher" | grep -i touchableRegion | cut -c1-520 | head -14
  adb shell "run-as $PKG cat shared_prefs/fold_taskbar_log.xml" | tr -d '\r' | sed 's/&#10;/\n/g' | tail -14; }
stand() { adb logcat -c; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer stand >/dev/null; sleep 1; adb logcat -d -s FoldTaskbar:I | tr -d '\r' | grep -o 'grid {.*' | tail -1 | cut -c6-140; }
try_() { home; dump "$1: home"; for n in 1 2 3; do adb shell input tap $(px "$L+(10+14+22)*$D") $(px "($T+$BB)/2"); sleep 3; S=$(stand); echo "tap $n: $S"; echo "$S" | grep -q '"open":true' && break; done
  adb exec-out screencap -p > shots/diag-$1.png; dump "$1: after"; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 2; }
try_ 0-start
adb shell am start -W --activity-single-top -n com.cerniera.stage/.Stage --es page tabs --ei y 1496 >/dev/null; sleep 6; dump "line"; try_ 1-line
adb shell wm size reset; adb shell wm density reset; sleep 3; adb shell wm density 280; adb shell wm size 1503x1568; sleep 5; try_ 2-resized
for r in 1 2; do
adb shell am force-stop com.google.android.settings.intelligence; adb shell am start -W -a android.settings.APP_SEARCH_SETTINGS >/dev/null; sleep 4; dump "search page $r"
for k in 1 2 3 4 5 6; do adb shell input tap 500 96; for q in 1 2 3; do adb shell input swipe 520 1191 520 1191 90; sleep 0.4; done; sleep 4; done
adb exec-out screencap -p > shots/diag-kb$r.png; dump "keyboard $r"; try_ 3-kb$r; done
adb logcat -d | grep -A20 "FATAL EXCEPTION" | head -30
exit 0
