#!/usr/bin/env bash
# Job 7 (27 Dec 2026): the clear glass on the bar answers for the control beside it. Real touches, each where
# nothing answered before: between two icons, in the bar's end beside the grid button, and beside the grip.
# Runs after showcase.sh, which leaves the hinge pair with sample pinned apps, Settings first.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; D=1.75; fails=0
adb shell wm density 280; adb shell wm size 1503x1568; sleep 5
adb shell input keyevent KEYCODE_HOME; sleep 6
# The bar's two windows, left then right: "left top right bottom" of each (its glass is 10 dp inside)
bars() { adb shell dumpsys window windows | tr -d '\r' | python3 -c '
import re,sys
out=[]
for w in re.split(r"\n  Window #", sys.stdin.read()):
    if "foldtaskbar" not in w or "MainActivity" in w: continue
    m=re.search(r" frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", w) or re.search(r"mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", w)
    if m:
        a,b,c,d=map(int,m.groups())
        if 130<=d-b<=175 and c-a>=60: out.append((a,b,c,d))
for f in sorted(set(out)): print(*f)'; }
px() { python3 -c "print(round($1))"; }
front() { adb shell dumpsys activity activities | tr -d '\r' | grep -m1 -i 'topResumedActivity' ; }
ok() { if [ -n "$2" ]; then echo "::notice::Reach: $1"; else echo "::error::Reach: $1: no"; fails=$((fails+1)); fi; }
B=$(bars); echo "bars:"; echo "$B"
read L T R BB <<< "$(echo "$B" | head -1)"; read L2 T2 R2 B2 <<< "$(echo "$B" | tail -1)"
if [ -z "$L" ] || [ "$L" = "$L2" ]; then echo "::error::Reach: the two halves of the bar weren't found"; adb shell dumpsys window windows | grep -A12 foldtaskbar | head -60; exit 1; fi
Y=$(px "($T+$BB)/2")
# 10 the window's edge, 14 the end, 44 the grid button, 12.3 a gap, 44 the first icon: 4 dp into the next gap
adb shell input tap $(px "$L+(10+14+44+12.3+44+4)*$D") $Y; sleep 5
front; ok "a tap in the gap beside the first icon opens it" "$(front | grep com.android.settings)"
adb shell input keyevent KEYCODE_HOME; sleep 5
# The very end of the glass, beside the grid button. The grid is a window of its own, as tall as a third of the screen
n() { adb shell dumpsys window windows | grep -cE 'Window #[0-9]+.*foldtaskbar'; }
b=$(n); adb shell input tap $(px "$L+(10+5)*$D") $Y; sleep 3; a=$(n); echo "windows $b then $a"
adb exec-out screencap -p > shots/13a-reach-grid.png
ok "a tap at the end of the bar opens the grid" "$([ "$a" -gt "$b" ] && echo yes)"
adb shell input keyevent KEYCODE_HOME; sleep 5
# Beside the grip: hold in the end of the second half, then slide. It has to lift and move
X=$(px "$R2-(10+4)*$D"); Y2=$(px "($T2+$B2)/2")
adb shell input motionevent DOWN $X $Y2; sleep 1
for i in 1 2 3 4 5 6; do adb shell input motionevent MOVE $((X-i*15)) $((Y2-i*60)); done
adb shell input motionevent UP $((X-90)) $((Y2-360)); sleep 3
echo "after:"; bars; adb exec-out screencap -p > shots/13b-reach-grip.png
ok "a hold beside the grip lifts that half" "$([ -z "$(bars | grep "^$L2 $T2 ")" ] && [ -n "$(bars)" ] && echo yes)"
adb shell wm size reset; adb shell wm density reset
[ $fails -gt 0 ] && { echo "::error::$fails touch check(s) failed"; exit 1; }
exit 0
