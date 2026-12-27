#!/usr/bin/env bash
# Job 9 (27 Dec 2026): search in the all-apps grid, by real touches and keys. Runs after reach.sh.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; fails=0
ok() { if [ -n "$2" ]; then echo "::notice::Search: $1"; else echo "::error::Search: $1: no. $(stand)"; fails=$((fails+1)); keys; fi; }
# Who showed the keyboard and who put it away, as Android remembers it
keys() { adb shell dumpsys input_method | tr -d '\r' | grep -E 'mInputShown|mShowRequested|mCurFocusedWindow=|SoftInputShowHide|reason=|editorName=|SHOW|HIDE' | tail -40 | cut -c1-260; }
shot() { alive "$1"; adb exec-out screencap -p > "shots/$1.png"; }
# How the grid says it stands, and one question of it: is <python on s> true? Asked again for a while, the emulator being slow
stand() { adb logcat -c; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer stand >/dev/null; sleep 1; adb logcat -d -s FoldTaskbar:I | tr -d '\r' | grep -o 'grid {.*' | tail -1 | cut -c6-; }
is() { local t s; for t in 1 2 3 4 5 6; do s=$(stand); echo "  $s" >&2
    [ "$(echo "$s" | python3 -c "import sys,json; s=json.loads(sys.stdin.read()); p,f,k=s['panel'],s['field'],s['keyboard']; h=p[3]-p[1]; print('yes' if ($1) else '')" 2>/dev/null)" = yes ] && { echo yes; return; }; sleep 1.5; done; }
mid() { stand | python3 -c "import sys,json; b=json.loads(sys.stdin.read())['$1']; print((b[0]+b[2])//2,(b[1]+b[3])//2)"; }
open_grid() { local t; for t in 1 2 3; do home; adb shell input tap $(px "$L+(10+14+22)*$D") $(px "($T+$BB)/2"); [ -n "$(is "s['open']")" ] && return; done; }
adb shell settings put secure show_ime_with_hard_keyboard 1; adb shell settings get secure default_input_method
adb shell wm density 280; adb shell wm size 1503x1568; sleep 5
# The control: the same key, tapped the same way, in Android's own Settings search. It also gives the emulator's
# keyboard its slow first start before anything is asked of the grid
tapkey() { local y=$(( $1 + (1568-$1)*42/100 )) n; for n in 1 2 3; do adb shell input swipe 520 $y 520 $y 90; sleep 0.4; done; }
adb shell am start -W -a android.settings.APP_SEARCH_SETTINGS >/dev/null; for t in $(seq 1 20); do adb shell dumpsys input_method | grep -q mInputShown=true && break; sleep 2; done; sleep 8
tapkey 918; sleep 2; adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
CONTROL=$(adb shell cat /sdcard/ui.xml | python3 -c "import sys,re; m=re.findall(r'text=\"([^\"]*)\"[^>]*class=\"android.widget.EditText\"',sys.stdin.read()); print(m[0] if m else '')"); echo "control: Settings search holds '$CONTROL'"; shot 14-search-control
adb shell input keyevent KEYCODE_HOME; sleep 3
open_grid; H=$(stand | python3 -c "import sys,json; p=json.loads(sys.stdin.read())['panel']; print(p[3]-p[1])"); shot 14a-search-field
ok "the grid opens with its field, and no keyboard" "$(is "s['open'] and not s['searching'] and k is None and f[1]>p[1] and f[3]<=p[3] and f[3]-f[1]>=83")"
adb shell input tap $(mid field)
ok "a touch on it brings the keyboard, the grid clear above it" "$(is "s['searching'] and k and p[3]<=k and p[1]>=0 and f[3]<=k and h>300")"; shot 14b-search-keyboard
adb shell input text cal; sleep 1
ok "the apps that answer draw together, best first" "$(is "s['query']=='cal' and s['shown'][0]=='Calendar' and len(s['shown'])<5 and h<$H-150 and p[3]<=k")"; shot 14c-search-answers
# The keys have to be reachable: the grid's own window covers the screen. A key in the keyboard's second row
is "k" >/dev/null; K=$(stand | python3 -c "import sys,json; print(json.loads(sys.stdin.read())['keyboard'])")
adb logcat -c; tapkey $K; sleep 1; adb logcat -d | grep -iE 'inputmethod|FATAL|ANR in|dropp|obscur|InputDispatcher' | tail -12 | cut -c1-220
if [ -z "$(echo "$CONTROL" | grep -iE '^[a-z]{1,3}$')" ]; then echo "::warning::Search: a tapped key isn't felt in Android's own search either, so the keyboard here can't be tested by touch"
else
ok "a key of the keyboard itself is felt" "$(is "len(s['query'])!=3 or s['query']!='cal'")"; fi; shot 14d-search-key
for i in 1 2 3 4 5 6; do adb shell input keyevent KEYCODE_DEL; done; adb shell input text zzqx; sleep 1
ok "no answer says so" "$(is "s['query']=='zzqx' and s['shown']==[]")"; shot 14e-search-none
for i in 1 2 3 4 5 6; do adb shell input keyevent KEYCODE_DEL; done; sleep 1
adb shell input text clokc; ok "one slip is forgiven" "$(is "s['shown']==['Clock']")"
adb shell wm size 1568x1503; sleep 4
ok "the words outlast a turn" "$(is "s['open'] and s['query']=='clokc' and s['shown']==['Clock'] and (k is None or p[3]<=k) and f[3]<=p[3]")"; shot 14f-search-turned
adb shell input keyevent KEYCODE_ENTER; sleep 5; front
ok "Enter opens the first" "$(front | grep deskclock)"
ok "and the grid is put away" "$(is "not s['open'] and not s['searching'] and s['query']==''")"
adb shell wm size 1503x1568; sleep 5; open_grid; adb shell input tap $(mid field); is "k" >/dev/null; adb shell input text ma; sleep 1
adb shell input keyevent KEYCODE_BACK; ok "back puts the keyboard away and keeps the answers" "$(is "s['open'] and s['query']=='ma' and k is None")"
adb shell input keyevent KEYCODE_BACK; ok "back again shows the whole grid" "$(is "s['open'] and s['query']=='' and not s['searching'] and h==$H")"
adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 2
# The bar at the top of the screen: the grid hangs under it, the field first
home; X=$(px "$L+(10+14+22)*$D"); Y=$(px "($T+$BB)/2")
adb shell "input motionevent DOWN $X $Y; sleep 1; for i in 1 2 3 4 5 6 7 8; do input motionevent MOVE \$(($X+i*40)) \$(($Y-i*160)); done; input motionevent UP $((X+320)) $(($Y-1280))"; sleep 3
open_grid; adb shell input tap $(mid field)
ok "under a bar at the top, the field is first and all of it clear of the keyboard" "$(is "s['searching'] and k and f[1]-p[1]<60 and p[3]<=k and p[1]<400")"; shot 14g-search-top
adb shell input text cal; sleep 1; is "s['query']=='cal'" >/dev/null; shot 14h-search-top-answers
adb shell input keyevent KEYCODE_HOME; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 2
adb shell settings put secure show_ime_with_hard_keyboard 0; adb shell wm size reset; adb shell wm density reset
if adb logcat -d | grep -A2 "FATAL EXCEPTION" | grep -q "Process: $PKG"; then echo "::error::Fold Taskbar crashed while searching"; adb logcat -d | grep -A25 "FATAL EXCEPTION" | head -40; exit 1; fi
[ $fails -gt 0 ] && { echo "::error::$fails search check(s) failed"; exit 1; }
exit 0
