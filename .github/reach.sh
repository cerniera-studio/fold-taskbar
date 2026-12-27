#!/usr/bin/env bash
# Job 7 (27 Dec 2026): the clear glass on the bar answers for the control beside it. Real touches, each where
# nothing answered before: between two icons, in the bar's end beside the grid button, and beside the grip.
# Runs after showcase.sh, which leaves the hinge pair with sample pinned apps, Settings first.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; D=1.75; fails=0
adb shell wm density 280; adb shell wm size 1503x1568; sleep 5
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
# The bar lays itself out again after a change of screen, slowly here: wait until both halves hold still, then
# read where they are. Before every touch, never from an earlier reading (the first run touched where it had been)
settle() { local was="" now same=0 t; for t in $(seq 1 25); do
    now=$(bars); [ "$(echo "$now" | grep -c .)" = 2 ] && [ "$now" = "$was" ] && same=$((same+1)) || same=0
    [ $same -ge 3 ] && break; was=$now; sleep 1.5; done
  read L T R BB <<< "$(echo "$now" | head -1)"; read L2 T2 R2 B2 <<< "$(echo "$now" | tail -1)"
  echo "bar: $L $T $R $BB | $L2 $T2 $R2 $B2"; [ $same -ge 3 ] && [ "$L" != "$L2" ]; }
home() { adb shell input keyevent KEYCODE_HOME; sleep 4; settle; }
# Lume moves to the side of the hand that touched last, and the icons with it: off here, as it is by default
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es lume off >/dev/null; sleep 3
if ! home; then echo "::error::Reach: the two halves of the bar never held still"; adb shell dumpsys window windows | grep -A12 foldtaskbar | head -60; exit 1; fi
# Up to three tries each, as the walk's own taps have: a busy emulator can drop one
# opens <what> <app> <dp from the window's edge>: 10 to the glass, 14 its end, then the grid button and the icons,
# 44 each and 12.3 between. A different app each time: the bar has nothing to do for the one it holds to be in front
opens() { local t x got=""; for t in 1 2 3; do home; x=$(px "$L+$3*$D"); adb shell input tap $x $(px "($T+$BB)/2"); sleep 5
    echo "tapped $x: $(front)"; [ -n "$(front | grep "$2")" ] && { got=yes; break; }; done; ok "$1" "$got"; }
opens "a tap on the first icon opens it (the control)" com.android.settings "(24+56.3+22)"
opens "a tap in the gap before the fifth icon opens it" deskclock "(24+5*56.3-4)"
# Whether the grid is up, from the screen itself: its window is always there, so counting windows says nothing
grid() { python3 - "$1" "$2" <<'PY'
import sys; from PIL import Image, ImageChops
a,b=(Image.open(f).convert('L').crop((60,950,760,1380)) for f in sys.argv[1:3])
h=ImageChops.difference(a,b).histogram(); share=sum(h[25:])/sum(h); print("changed: %.2f"%share, file=sys.stderr); print("yes" if share>.5 else "")
PY
}
got=""; for t in 1 2 3; do home; adb exec-out screencap -p > shots/13-reach-before.png; adb shell input tap $(px "$L+(10+5)*$D") $(px "($T+$BB)/2"); sleep 4
  adb exec-out screencap -p > shots/13a-reach-grid.png; got=$(grid shots/13-reach-before.png shots/13a-reach-grid.png); [ -n "$got" ] && break; done
ok "a tap at the end of the bar opens the grid" "$got"
adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 2
# Beside the grip: hold in the end of the second half, then slide it up the screen. It has to come along, the first half stay
got=""; for t in 1 2 3; do home; l=$L; y=$T; y2=$T2; X=$(px "$R2-(10+4)*$D"); Y2=$(px "($T2+$B2)/2")
  adb shell "input motionevent DOWN $X $Y2; sleep 1; for i in 1 2 3 4 5 6; do input motionevent MOVE $X \$(($Y2-i*70)); done; input motionevent UP $X $(($Y2-420))"; sleep 3; settle
  m=$(bars | awk -v y=$y2 '$2<y-250' | grep -c .); [ "$m" = 1 ] && { got=yes; break; }; done
adb exec-out screencap -p > shots/13b-reach-grip.png; ok "a hold beside the grip lifts that half alone" "$got"
adb shell wm size reset; adb shell wm density reset
[ $fails -gt 0 ] && { echo "::error::$fails touch check(s) failed"; exit 1; }
exit 0
