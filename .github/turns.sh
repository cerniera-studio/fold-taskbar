#!/usr/bin/env bash
# TEMPORARY: does the bar stay drawn where it was when the main screen turns? 12 turns, counted
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; mkdir -p shots
adb install -r app.apk >/dev/null; adb shell settings put global hide_error_dialogs 1; adb shell settings put system screen_off_timeout 1800000
adb shell wm density 280; adb shell wm size 1503x1568; sleep 5
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.TaskbarService; adb shell settings put secure accessibility_enabled 1; sleep 4
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es lume off --es shape PAIR --es presence ALWAYS --es pinned "com.android.settings,com.android.chrome,com.google.android.deskclock" >/dev/null; sleep 4; home
bad=0; n=0; miss=0
for i in $(seq 1 12); do
  [ $((i%2)) = 1 ] && S=1568x1503 || S=1503x1568
  adb shell wm size $S; sleep 6; home >/dev/null || { echo "turn $i: never settled"; miss=$((miss+1)); continue; }
  adb exec-out screencap -p > shots/t.png
  r=$(python3 - $L $T $R $BB <<'P'
import sys
from PIL import Image
l,t,r,b=map(int,sys.argv[1:]); i=Image.open('shots/t.png').convert('RGB'); x=l+62
c=[i.getpixel((x,y)) for y in range(i.height)]
def e(y): return sum(abs(a-d) for a,d in zip(c[y],c[y+1]))
top=next((y for y in range(t-60,i.height-2) if e(y)>45),-1)
print(top-(t+17))
P
)
  n=$((n+1)); [ "${r#-}" -gt 12 ] && { bad=$((bad+1)); cp shots/t.png shots/bad-$i.png; }; echo "turn $i $S: frame top $T, drawn off by $r"
done
echo "::notice::TURNS on $1, Android $(adb shell getprop ro.build.version.release | tr -d '\r'): $bad of $n turns drew the bar in the wrong place ($miss never settled)"
exit 0
