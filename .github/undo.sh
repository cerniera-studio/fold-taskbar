#!/usr/bin/env bash
# Job 30 (1 Jan 2027): what a hold menu takes off the bar stands apart in the menu, and Undo puts it back where it
# was. Real holds and touches on the main screen, the lists read from the bar itself. Runs after reach.sh.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; fails=0
SET=com.android.settings; CHR=com.android.chrome; MSG=com.google.android.apps.messaging; CLK=com.google.android.deskclock
ok() { if [ -n "$2" ]; then echo "::notice::Undo: $1"; else echo "::error::Undo: $1: no. $(stand)"; fails=$((fails+1)); adb exec-out screencap -p > "shots/16x-undo-failed-$fails.png"; fi; }
shot() { alive "$1"; adb exec-out screencap -p > "shots/$1.png"; }
stand() { adb logcat -c; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es menu stand >/dev/null; sleep 0.6; adb logcat -d -s FoldTaskbar:I | grep -o 'menu {.*' | tail -1 | cut -c6-; }
# is EXPRESSION of s, looked at up to TRIES times
is() { local t o; for t in $(seq 1 ${2:-5}); do o=$(stand); [ "$(echo "$o" | python3 -c "
import sys,json
try: s=json.loads(sys.stdin.read())
except Exception: sys.exit()
R=s['rows']; names=[r[0] for r in R]; u=s['undo']
print('yes' if ($1) else '')" 2>/dev/null)" = yes ] && { echo yes; return; }; sleep 0.5; done; }
at() { stand | python3 -c "
import sys,json
s=json.loads(sys.stdin.read()); b=$1
print((b[0]+b[2])//2,(b[1]+b[3])//2)" 2>/dev/null; }
hold() { local p; p=$(at "s['icons']['$1']"); [ -n "$p" ] && adb shell input swipe $p $p 900; sleep 1.2; }
row() { local p; p=$(at "[r[1] for r in s['rows'] if r[0]=='$1'][0]"); [ -n "$p" ] && adb shell input tap $p; }
undo() { local p; p=$(at "[s['undo'][1][2]-70,s['undo'][1][1],s['undo'][1][2]-20,s['undo'][1][3]]"); [ -n "$p" ] && adb shell input tap $p; }
adb shell wm density 280; adb shell wm size 1503x1568; sleep 5
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es lume off --es shape PAIR --es presence ALWAYS --es pinned "$SET,$CHR,$MSG,$CLK" --es pairs "'$SET|$CHR,$MSG|$CLK'" >/dev/null; sleep 3
home || echo "the bar never held still"; stand
PINS="['$SET','$CHR','$MSG','$CLK']"

hold $CHR; shot 16a-undo-menu
ok "the menu is no wider than its words need" "$(is "max(r[1][2] for r in R)-min(r[1][0] for r in R)<620")"
ok "Unpin is the menu's last line, below a rule" "$(is "names[-2:]==['-','Unpin from taskbar'] and names.count('-')==1")"
row "Unpin from taskbar"
ok "it goes, and the plaque offers Undo" "$(is "'$CHR' not in s['pinned'] and u and u[0].endswith('unpinned. Undo')" 3)"
ok "beside the half it was held in" "$(is "abs((u[1][0]+u[1][2])//2-($L+$R)//2)<160 and 0<$T-u[1][3]<60" 2)"; shot 16b-undo-offer
undo; sleep 0.4; shot 16c-undo-back
ok "Undo puts it back in its old place" "$(is "s['pinned']==$PINS")"
ok "and the plaque leaves" "$(is "u is None" 8)"

hold $SET; row "Unpin from taskbar"; sleep 9
ok "left alone, the plaque goes by itself and the app stays off" "$(is "u is None and '$SET' not in s['pinned']")"
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es pinned "$SET,$CHR,$MSG,$CLK" >/dev/null; sleep 2; home

hold "pair:$SET|$CHR"
ok "Remove pair stands apart too" "$(is "names[-2:]==['-','Remove pair']")"; shot 16d-undo-pair-menu
row "Remove pair"; ok "the pair goes, with Undo" "$(is "s['pairs']==['$MSG|$CLK'] and u and u[0]=='Pair removed. Undo'" 3)"; shot 16e-undo-pair
undo; ok "the pair is back, first as it was" "$(is "s['pairs']==['$SET|$CHR','$MSG|$CLK']")"

# A turn while the offer stands: the plaque comes back beside the bar in the new shape, whole and on the screen
# (with more time asked of Android, as someone who needs it would: this emulator turns slowly, and Undo has to heed it)
adb shell settings put secure accessibility_interactive_ui_timeout_ms 40000; sleep 2; home; hold $MSG; row "Unpin from taskbar"; sleep 1.5; adb shell wm size 1568x1503
GOT=$(is "u and u[1][0]>=0 and u[1][2]<=1568 and u[1][1]>=0 and u[1][3]<=1503 and '$MSG' not in s['pinned']" 6); shot 16f-undo-turned; ok "the offer outlasts a turn" "$GOT"; undo; ok "and still works" "$(is "s['pinned']==$PINS")"
adb shell settings put secure accessibility_interactive_ui_timeout_ms 0
adb shell wm size 1503x1568; sleep 6
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es pinned "$SET,$CHR,$MSG,$CLK" >/dev/null; sleep 2; home

# A recent app, if the bar has one
adb shell am start -W -a android.intent.action.VIEW -d content://com.android.contacts/contacts >/dev/null 2>&1; sleep 4; adb shell am start -W -a android.media.action.STILL_IMAGE_CAMERA >/dev/null 2>&1; sleep 4; home; stand
R=$(stand | python3 -c "import sys,json; s=json.loads(sys.stdin.read()); print(next((k for k in s['tray'] if k in s['icons'] and k not in s['pinned']),''))"); TR=$(stand | python3 -c "import sys,json; print(json.loads(sys.stdin.read())['tray'])")
if [ -n "$R" ]; then hold $R; row "Remove from recents"; ok "a recent app goes, with Undo" "$(is "'$R' not in s['tray'] and u" 3)"; undo; ok "and comes back to its seat" "$(is "s['tray']==$TR")"
else echo "::warning::Undo: no recent app on the bar to try"; fi

# From the open grid: the plaque stands clear of the grid
sleep 2; home; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer open >/dev/null; sleep 3
G=$(adb logcat -c; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer stand >/dev/null; sleep 1; adb logcat -d -s FoldTaskbar:I | grep -o '"panel":\[[0-9,]*\]' | tail -1 | cut -d: -f2); echo "grid $G"
# Held once to pin it if it isn't, then again: an app in the grid's second column
p=$(python3 -c "b=$G; print(round(b[0]+(b[2]-b[0])*0.375), b[1]+110)"); adb shell input swipe $p $p 1000; sleep 1.2
if [ -n "$(is "'Pin to taskbar' in names" 2)" ]; then row "Pin to taskbar"; sleep 2; adb shell input swipe $p $p 1000; sleep 1.2; fi; stand; shot 16g-undo-grid-menu
if [ -n "$(is "'Unpin from taskbar' in names" 2)" ]; then row "Unpin from taskbar"; ok "from the grid too, the plaque clear of it" "$(is "u and u[1][3]<=$G[1]" 3)"; shot 16h-undo-grid; undo; else echo "::warning::Undo: the app held in the grid wasn't a pinned one"; fi
adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 1
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es pinned "$SET,$CHR,$MSG,com.android.camera2,$CLK" --es pairs "','" >/dev/null; sleep 1; adb shell input keyevent KEYCODE_HOME
adb shell wm size reset; adb shell wm density reset
[ $fails -gt 0 ] && { echo "::error::$fails undo check(s) failed"; exit 1; }
exit 0
