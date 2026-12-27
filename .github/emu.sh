# Shared by the emulator's scripts (24 Dec 2026). With the emulator gone, "adb logcat" waits for it for
# ever: the run sat for 17 minutes, was cancelled, and never said why. So no call may wait without end,
# and the first picture that finds no emulator ends the run and says so.
adb() { timeout -k 5 150 "$(type -P adb)" "$@"; }
alive() { # WHERE
  for try in 1 2 3; do [ "$(timeout -k 5 20 "$(type -P adb)" shell echo up 2>/dev/null | tr -d '\r')" = up ] && return 0; sleep 3; done
  echo "::error::The emulator stopped answering at \"$1\": nothing from there on was tested"; exit 1
}

# ---- The bar on the main screen (reach.sh, search.sh), at 1503x1568 and 280 dpi: D pixels to a dp
D=1.75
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
# The bar lays itself out again after a change of screen, slowly here: wait until both halves hold still, then
# read where they are. Before every touch, never from an earlier reading (the first run touched where it had been)
settle() { local was="" now same=0 t; for t in $(seq 1 25); do
    now=$(bars); [ "$(echo "$now" | grep -c .)" = 2 ] && [ "$now" = "$was" ] && same=$((same+1)) || same=0
    [ $same -ge 3 ] && break; was=$now; sleep 1.5; done
  read L T R BB <<< "$(echo "$now" | head -1)"; read L2 T2 R2 B2 <<< "$(echo "$now" | tail -1)"
  echo "bar: $L $T $R $BB | $L2 $T2 $R2 $B2"; [ $same -ge 3 ] && [ "$L" != "$L2" ]; }
home() { adb shell input keyevent KEYCODE_HOME; sleep 4; settle; }
