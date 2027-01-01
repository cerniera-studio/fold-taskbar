#!/usr/bin/env bash
# TEMPORARY (Job 30): hunts for the keyboard the bar goes on believing in, and writes down what Android says of it
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar
st() { adb logcat -c; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es menu state >/dev/null; sleep 0.8; adb logcat -d -s FoldState:I | grep FoldState | cut -c20-1500; }
say() { adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer $1 >/dev/null; }
field() { adb logcat -c; say stand; sleep 0.8; adb logcat -d -s FoldTaskbar:I | grep -o '"field":\[[0-9,]*\]' | tail -1 | grep -oE '[0-9]+' | paste -sd' ' | awk '{print int(($1+$3)/2), int(($2+$4)/2)}'; }
ims() { adb shell dumpsys input_method | tr -d '\r' | grep -oE 'mInputShown=(true|false)|mVisibleBound=(true|false)|mImeWindowVis=[0-9x]+' | sort -u | paste -sd' '; }
adb shell wm density 280; adb shell wm size 1503x1568; sleep 4; home
n=0; ghosts=0; for n in $(seq 1 45); do
  say open; sleep 1.5; adb shell input tap $(field); sleep 3
  [ $n -le 3 ] && { echo "-- $n, search open: $(ims)"; adb logcat -d -s FoldIme:I | tail -3; }
  say close; sleep 0.3; adb shell input keyevent KEYCODE_HOME; sleep 5; adb logcat -c; sleep 2.6
  seen=$(adb logcat -d -s FoldIme:I | grep root=); up=$(ims)
  [ $n -le 3 ] && { echo "-- $n, closed: $up"; echo "$seen"; }
  silent=$(echo "$seen" | grep -c root=false); [ "$silent" -gt 0 ] && echo "silent window listed at $n ($silent looks in 2.6 s)"
  sleep 0.5; adb shell input tap 110 1496; sleep 2.5; adb logcat -c; say stand; sleep 0.8; open=$(adb logcat -d -s FoldTaskbar:I | grep -o '"open":true'); say close; sleep 0.5
  if [ -z "$open" ] && echo "$up" | grep -q 'mInputShown=false'; then ghosts=$((ghosts+1)); echo "## GHOST at $n: $up"; echo "$seen"; adb exec-out screencap -p > shots/17-ghost-$n.png
    adb shell dumpsys window InputMethod | tr -d '\r' | grep -E 'mViewVisibility|mHasSurface|isOnScreen|isVisible|mAttrs|frame=' | head -12
    st; adb shell "run-as $PKG cat shared_prefs/fold_taskbar_log.xml" | tr -d '\r' | sed 's/&#10;/\n/g' | tail -7
    for w in 1 2 3; do sleep 8; st; adb logcat -c; sleep 2.5; echo "   later: $(ims) $(adb logcat -d -s FoldIme:I | grep root= | tail -1)"; done; fi
done; echo "## $ghosts ghosts in $n"
