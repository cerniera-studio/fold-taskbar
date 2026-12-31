#!/usr/bin/env bash
# Job 29 (31 Dec 2026): Open above the bar. Through the real hold menu, with a stand-in app: where its window
# lands, whose touches the strip beneath the bar are, and that the bar stays in full beside it (In apps: Trim).
# Runs after windows.sh, which has turned on pop-up windows and restarted the phone.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; ST=com.cerniera.stage; SVC=$PKG/.TaskbarService; fails=0
log() { adb shell "run-as $PKG cat shared_prefs/fold_taskbar_log.xml" 2>/dev/null | tr -d '\r' | sed 's/&#10;/\n/g'; }
ok() { if [ -n "$2" ]; then echo "::notice::Above the bar: $1"; else echo "::error::Above the bar: $1: no"; fails=$((fails+1)); log | tail -14; bars; stage; fi; }
shot() { alive "$1"; adb exec-out screencap -p > "shots/$1.png"; }
stage() { adb shell dumpsys activity activities | tr -d '\r' | python3 -c "
import sys,re
t=sys.stdin.read()
for b in re.split(r'\n\s+\* Task\{', t)[1:]:
    if '$ST' in b.split('\n')[0]:
        m=re.search(r'mode=(\S+)', b.split('\n')[0]); r=re.search(r'mBounds=Rect\((-?\d+), (-?\d+) - (-?\d+), (-?\d+)\)', b)
        print(m.group(1) if m else 'none', *(r.groups() if r else ('0','0','0','0'))); break"; }
# After the restart the home key can go unheard, and the launcher take a minute to come: asked for by name, and seen
home() { local t; for t in $(seq 1 10); do
    adb shell input keyevent KEYCODE_HOME; sleep 2; front | grep -qi launcher && break
    adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null 2>&1; sleep 4
    front | grep -qi launcher && break; echo "home, try $t: $(front)"; done; sleep 3; settle; }
opt() { adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es presence $1 >/dev/null; sleep 2; }
[ -f stage.apk ] && adb install -r stage.apk >/dev/null
adb shell settings put secure enabled_accessibility_services "$SVC"; adb shell settings put secure accessibility_enabled 1
adb shell wm density 280; adb shell wm size 1503x1568; sleep 5
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es lume off --es shape PAIR --es presence TRIM --es pinned "$ST,com.android.settings,com.android.chrome,com.google.android.deskclock" >/dev/null; sleep 4
home || { ok "the bar holds still on the home screen" ""; exit 1; }
TOP=$(python3 -c "print(min($T,$T2)+17)")

menu() { adb shell dumpsys window windows | tr -d '\r' | python3 -c '
import re,sys
best=None
for w in re.split(r"\n  Window #", sys.stdin.read()):
    if "foldtaskbar" not in w or "MainActivity" in w: continue
    m=re.search(r" frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", w)
    if m:
        a,b,c,d=map(int,m.groups())
        if 400<=d-b<=900 and 250<=c-a<=900 and (best is None or d-b>best[3]-best[1]): best=(a,b,c,d)
print(*best) if best else print()'; }
# Hold the app in the bar (after the grid button), then the third row of its menu
open_above() {
  local X Y f n; X=$(px "$L+(10+14+44+12.3+22)*$D"); Y=$(px "($T+$BB)/2")
  # At rest as a line, the first touch only wakes it
  for n in 1 2 3; do adb shell input swipe $X $Y $X $Y 1200; sleep 1.5; f=$(menu); [ -n "$f" ] && break; done; shot "$1"
  echo "menu: $f"; [ -z "$f" ] && return 1; set -- $f
  adb shell input tap $((($1+$3)/2)) $(px "$2+(10+6+30+48*2.5)*$D"); sleep 6; }

landed() { local m l t r b t0; for t0 in 1 2 3 4 5; do read m l t r b <<< "$(stage)"; echo "  window: $m $l $t $r $b, glass from $TOP" >&2
  [ "$m" = freeform ] && [ "$b" -le "$TOP" ] && [ "$b" -ge $((TOP-40)) ] && [ $((r-l)) -ge 1480 ] && { echo yes; return; }; sleep 2; done; }

# A phone that opens no windows at all can't be asked this: said so, never passed off as tested
adb shell am start -W --windowingMode 5 -n $ST/.Stage >/dev/null; sleep 4
read m l t r b <<< "$(stage)"; adb shell am force-stop $ST
[ "$m" = freeform ] || { echo "::warning::Above the bar: this emulator opens no pop-up windows (${m:-none}); not tested"; exit 0; }
home
adb shell am force-stop $ST
open_above 16a-above-menu || ok "the hold menu opens" ""
ok "a fresh app lands just above the bar" "$(landed)"; shot 16b-above-open
log | grep -i "above the bar" | tail -2; front
ok "the log says it is clear of the bar" "$(log | grep 'Above the bar' | tail -1 | grep -o 'clear of the bar')"
# In apps is Trim: over an app the bar would be a line by now. Left alone, its glass is still whole
sleep 7; settle; shot 16c-above-in-full
# Buttons at the very foot of the app are the app's; none lies under the bar
adb logcat -c; adb shell am start -W --activity-single-top -n $ST/.Stage --es page tabs --ei y $((TOP-90)) >/dev/null 2>&1; sleep 3
read m l t r b <<< "$(stage)"; ok "it stays above the bar when it opens another page" "$(landed)"
adb shell input tap 750 $((TOP-90)); sleep 2; ok "a button at its foot takes its touch" "$(adb logcat -d -s Stage:I | grep -o 'tapped tab' | head -1)"; shot 16d-above-foot

# The app already open, filling the screen: held in the bar, it comes back above it
# (Always, for this one: over an app a bar at rest as a line takes the first touch to wake)
adb shell am force-stop $ST; opt ALWAYS; adb shell am start -W --windowingMode 1 -n $ST/.Stage >/dev/null; sleep 7; settle
open_above 16e-above-menu-over-app || ok "the hold menu opens over the app" ""
got=$(landed)
# Android 16's code can lay an app already open out afresh; before it, Android picks the window's size itself. The
# Android 16 emulator opens no windows at all (tried 31 Dec 2026), so only the Fold can show it
if [ -z "$got" ] && [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -lt 36 ]; then echo "::notice::Above the bar: an app already open keeps Android's own window size here, as Android 13 does"
else ok "an app already filling the screen comes back above the bar" "$got"; fi; shot 16f-above-reopened

# The main screen turned
adb shell am force-stop $ST; adb shell wm size 1568x1503; sleep 6; home; TOP=$(python3 -c "print(min($T,$T2)+17)")
open_above 16g-above-menu-turned; ok "turned, it lands just above the bar" "$(landed)"; shot 16h-above-turned
log | grep -i "above the bar" | tail -6
adb shell am force-stop $ST; adb shell wm size reset; adb shell wm density reset
if adb logcat -d | grep -A 2 "FATAL EXCEPTION" | grep -q "Process: $PKG"; then echo "::error::Above the bar: the bar crashed"; adb logcat -d | grep -A30 "FATAL EXCEPTION" | head -40; exit 1; fi
[ $fails -gt 0 ] && { echo "::error::$fails Above the bar check(s) failed"; exit 1; }
exit 0
