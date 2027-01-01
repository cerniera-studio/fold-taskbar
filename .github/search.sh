#!/usr/bin/env bash
# Job 9 (27 Dec 2026): search in the all-apps grid, by real touches and keys. Runs after reach.sh.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; fails=0
ok() { if [ -n "$2" ]; then echo "::notice::Search: $1"; else echo "::error::Search: $1: no. $(stand)"; fails=$((fails+1)); mute; deaf; keys; life; adb shell dumpsys input_method | tr -d '\r' | grep -E 'mBoundToMethod|mHaveConnection|mVisibleBound|mSystemReady|mInteractive|mCurToken=|mImeWindowVis' | head; fi; }
# The keyboard asked for and bound, and yet with nothing on the screen to touch: that is the emulator's keyboard hanging,
# not the grid (1 Jan 2027: asked seven times, its window 0 wide). Only this, seen at the failure itself, earns another go
mute() { adb shell dumpsys input_method | grep -q 'mVisibleBound=true' && adb shell dumpsys input | tr -d '\r' | grep "InputMethod'" | grep -q 'touchableRegion=<empty>' &&
  { SHAKY=" (asked for, and it drew nothing)"; echo "the keyboard is bound and draws nothing"; }; }
# What the bar was doing, and which touches Android gives it (Job 18): its log, its windows, and the screen
deaf() { adb exec-out screencap -p > "shots/14x-search-failed-$AGAIN$fails.png"; adb shell dumpsys input | tr -d '\r' | grep -E "name='[0-9a-f]+ (com.fergusonconsultancy|InputMethod|com.google.android.apps.nexus)" | grep touchableRegion= | sed -E "s/displayId.*frame=/frame=/;s/globalScale.*touchableRegion/touchableRegion/;s/ownerPid.*//" | head -12
  adb shell "run-as $PKG cat shared_prefs/fold_taskbar_log.xml" 2>/dev/null | tr -d '\r' | sed 's/&#10;/\n/g' | tail -9; }
# Who showed the keyboard and who put it away, as Android remembers it
keys() { adb shell dumpsys input_method | tr -d '\r' | grep -E 'mInputShown|mShowRequested|mCurFocusedWindow=|SoftInputShowHide|reason=|editorName=|SHOW|HIDE' | tail -40 | cut -c1-260; }
shot() { alive "$1"; adb exec-out screencap -p > "shots/$1.png"; }
# How the grid says it stands, and one question of it: is <python on s> true? Asked again for a while, the emulator being slow
stand() { adb logcat -c; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer stand >/dev/null; sleep 1; adb logcat -d -s FoldTaskbar:I | tr -d '\r' | grep -o 'grid {.*' | tail -1 | cut -c6-; }
is() { local t s; for t in 1 2 3 4 5 6; do s=$(stand); echo "  $s" >&2
    [ "$(echo "$s" | python3 -c "import sys,json; s=json.loads(sys.stdin.read()); p,f,k,up=s['panel'],s['field'],s['keyboard'],s['up']; h=p[3]-p[1]; print('yes' if ($1) else '')" 2>/dev/null)" = yes ] && { echo yes; return; }; sleep 1.5; done; }
mid() { stand | python3 -c "import sys,json; b=json.loads(sys.stdin.read())['$1']; print((b[0]+b[2])//2,(b[1]+b[3])//2)"; }
open_grid() { local t; for t in 1 2 3; do home; adb shell input tap $(px "$L+(10+14+22)*$D") $(px "($T+$BB)/2"); [ -n "$(is "s['open']")" ] && return; done; }
adb shell settings put secure show_ime_with_hard_keyboard 1; adb shell settings get secure default_input_method
adb shell wm density 280; adb shell wm size 1503x1568; sleep 5
# The control: the same key, tapped the same way, in Android's own Settings search. It also gives the emulator's
# keyboard its slow first start before anything is asked of the grid
tapkey() { local y=$(( $1 + (1568-$1)*42/100 )) n; for n in 1 2 3; do adb shell input swipe 520 $y 520 $y 90; sleep 0.4; done; }
up() { adb shell dumpsys input_method | grep -q mInputShown=true; }
# The keyboard's own process: its number now, and every start and death Android has noted of it
life() { echo "keyboard process: $(adb shell pidof com.google.android.inputmethod.latin | tr -d '\r')"; adb logcat -b events -d | tr -d '\r' | grep -E 'am_(proc_start|proc_died|kill|crash|anr|low_memory)' | grep -E 'inputmethod|low_memory' | tail -2 | cut -c1-200; }
GB=com.google.android.inputmethod.latin
# The emulator's keyboard often hangs as it first starts, for some minutes, until Android kills it ("bg anr"); the next
# one works at once (27 Dec). So it is waited for until Android's own search has taken a letter from it, by where the
# cursor of that search then stands: that is the control, and only then the grid
cursor() { adb shell dumpsys input_method | tr -d '\r' | grep -oE 'mCursorSelStart=[0-9]+' | cut -d= -f2 | sort -n | tail -1; }
awake() { CONTROL=""; adb shell am force-stop com.google.android.settings.intelligence; adb shell am start -W -a android.settings.APP_SEARCH_SETTINGS >/dev/null; sleep 4; adb shell input tap 500 96; sleep 6
  for n in $(seq 1 60); do up || adb shell input tap 500 96; tapkey 918; sleep 4; C=$(cursor); [ "${C:-0}" -gt 0 ] && { CONTROL=" $C letters"; break; }; done; [ "$n" -gt 3 ] && SHAKY=" (it had taken $n tries)"
  shot 14-search-control
  # Put away before leaving: gone home with it up, this emulator never told it to go, and Android went on counting it
  # as up, touches and all, with nothing drawn. The bar rightly stood aside for it, and every check after failed (1 Jan 2027)
  for t in 1 2 3 4 5; do adb shell dumpsys input_method | grep -qE 'mInputShown=true|mVisibleBound=true' || break; adb shell input keyevent KEYCODE_BACK; sleep 2; done; }
awake
echo "control: Android's own search took${CONTROL:- nothing} after $n tries (cursor: ${C:-unknown})"
KB=$(adb shell pidof $GB | tr -d '\r'); life
adb shell input keyevent KEYCODE_HOME; sleep 3; home
[ "$T" -lt 700 ] && { X=$(px "$L+(10+14+22)*$D"); Y=$(px "($T+$BB)/2"); adb shell "input motionevent DOWN $X $Y; sleep 1; for i in 1 2 3 4 5 6 7 8; do input motionevent MOVE $X \$(($Y+i*160)); done; input motionevent UP $X $(($Y+1280))"; sleep 3; }
open_grid; H=$(stand | python3 -c "import sys,json; p=json.loads(sys.stdin.read())['panel']; print(p[3]-p[1])"); shot 14a-search-field
ok "the grid opens with its field, and no keyboard" "$(is "s['open'] and not s['searching'] and k is None and f[1]>p[1] and f[3]<=p[3] and f[3]-f[1]>=83")"
adb shell input tap $(mid field)
ok "a touch on it brings the keyboard, the grid clear above it" "$(is "s['searching'] and k and p[3]<=k and p[1]>=0 and f[3]<=k and h>300")"; shot 14b-search-keyboard
# The keys have to be reachable: the grid's own window covers the screen. A key in the keyboard's second row, on
# the empty field as a person would, before anything is typed another way
K=$(stand | python3 -c "import sys,json; print(json.loads(sys.stdin.read())['keyboard'])"); [ "$K" = None ] && K=918
tapkey $K; ok "a key of the keyboard itself is felt (control:$CONTROL)" "$(for n in 1 2 3; do [ -n "$(is "s['query']!=''")" ] && { echo yes; break; }; tapkey $K; done)"; shot 14d-search-key
for i in 1 2 3 4 5 6; do adb shell input keyevent KEYCODE_DEL; done; sleep 1
adb shell input text cal; sleep 1
ok "the apps that answer draw together, best first" "$(is "s['query']=='cal' and s['shown'][0]=='Calendar' and len(s['shown'])<5 and h<$H-150 and p[3]<=k")"; shot 14c-search-answers
for i in 1 2 3 4 5 6; do adb shell input keyevent KEYCODE_DEL; done; adb shell input text zzqx; sleep 1
ok "no answer says so" "$(is "s['query']=='zzqx' and s['shown']==[]")"; shot 14e-search-none
for i in 1 2 3 4 5 6; do adb shell input keyevent KEYCODE_DEL; done; sleep 1
adb shell input text clokc; ok "one slip is forgiven" "$(is "s['shown']==['Clock']")"
adb shell wm size 1568x1503; sleep 4
ok "the words outlast a turn" "$(is "s['open'] and s['query']=='clokc' and s['shown']==['Clock'] and (k is None or p[3]<=k) and f[3]<=p[3]")"; shot 14f-search-turned
# Whenever Android says the keyboard is up in this window, the grid has to know its edge and stand clear of it
# (it had hidden behind it). Looked at over a while, for it comes back after the turn in its own time
late=0; for t in 1 2 3 4 5 6; do is1=$(stand); echo "  $is1"; case "$is1" in *'"up":true,"keyboard":null'*) late=$((late+1));; *) late=0;; esac; sleep 1; done
ok "and stand clear of a keyboard that comes back" "$([ $late -lt 2 ] && is "s['query']=='clokc' and (not up or (k and p[3]<=k and f[3]<=k))")"; shot 14f2-search-turned-up
adb shell input keyevent KEYCODE_ENTER; sleep 5; front
ok "Enter opens the first" "$(front | grep deskclock)"
ok "and the grid is put away" "$(is "not s['open'] and not s['searching'] and s['query']==''")"
adb shell wm size 1503x1568; sleep 5; open_grid; settle; P=$(stand | python3 -c "import sys,json; print(json.loads(sys.stdin.read())['panel'][3])")
ok "after a turn and back, the grid and the bar don't overlap ($P, $T)" "$([ "$P" -le $((T+18)) ] && echo yes)"
adb shell input tap $(mid field); GOT="$(is "s['searching'] and k")"; [ -z "$GOT" ] && GOT="$(is "s['searching'] and k")"
# If it doesn't come, is it the grid or the emulator's keyboard? Android's own search is asked there and then
if [ -z "$GOT" ]; then life; keys; shot 14j-search-silent; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 1; awake; shot 14k-search-silent-control
  echo "after the turn, Android's own search took${CONTROL:- nothing} on try $n"
  if [ "$n" -gt 1 ]; then echo "::warning::Search: the emulator's keyboard was silent after the turn in Android's own search as well; asked again now it is awake"
    adb shell input keyevent KEYCODE_HOME; sleep 2; open_grid; adb shell input tap $(mid field); GOT="$(is "s['searching'] and k")"; fi; fi
ok "the keyboard comes the second time too" "$GOT"; for t in $(seq 1 15); do up && break; sleep 2; done; echo "waited $t more"; stand
adb shell input text ma; sleep 1; ok "and it is up before back is pressed" "$(is "s['query']=='ma' and k")"
adb shell input keyevent KEYCODE_BACK; ok "back puts the keyboard away and keeps the answers" "$(is "s['open'] and s['query']=='ma' and k is None")"
adb shell input keyevent KEYCODE_BACK; ok "back again shows the whole grid" "$(is "s['open'] and s['query']=='' and not s['searching'] and h==$H")"
adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 2
# Again and again, for once it didn't come (27 Dec): every time, and how long it took
WAS="$L $T"; came=0; for n in 1 2 3 4 5; do open_grid 2>/dev/null; F=$(mid field); adb logcat -b events -c; adb shell input tap $F; T0=$(date +%s%N); got=""
  for t in $(seq 1 14); do [ -n "$(stand | grep -v '"keyboard":null' | grep '"searching":true')" ] && { got=yes; break; }; done
  echo "opening $n: ${got:-never}, $(( ($(date +%s%N)-T0)/1000000 )) ms"; if [ -n "$got" ]; then came=$((came+1)); else stand; life; keys; fi
  adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 1; done
ok "the keyboard comes every time ($came of 5)" "$([ $came = 5 ] && echo yes)"
home; ok "and the bar is back in its place after them all" "$([ "$L $T" = "$WAS" ] && echo yes)"; shot 14i-search-after
# The bar at the top of the screen: the grid hangs under it, the field first
for n in 1 2 3; do home; [ "$T" -lt 700 ] && break; X=$(px "$L+(10+14+22)*$D"); Y=$(px "($T+$BB)/2")
adb shell "input motionevent DOWN $X $Y; sleep 1; for i in 1 2 3 4 5 6 7 8; do input motionevent MOVE \$(($X+i*40)) \$(($Y-i*160)); done; input motionevent UP $((X+320)) $(($Y-1280))"; sleep 3; done
home; ok "the bar was carried to the top" "$([ "$T" -lt 700 ] && echo yes)"
open_grid; adb shell input tap $(mid field)
ok "under a bar at the top, the field is first and all of it clear of the keyboard" "$(is "s['searching'] and k and f[1]-p[1]<60 and p[3]<=k and p[1]<400")"; shot 14g-search-top
adb shell input text cal; sleep 1; is "s['query']=='cal'" >/dev/null; shot 14h-search-top-answers
adb shell input keyevent KEYCODE_HOME; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 2
adb shell settings put secure show_ime_with_hard_keyboard 0; adb shell wm size reset; adb shell wm density reset
if adb logcat -d | grep -A2 "FATAL EXCEPTION" | grep -q "Process: $PKG"; then echo "::error::Fold Taskbar crashed while searching"; adb logcat -d | grep -A25 "FATAL EXCEPTION" | head -40; exit 1; fi
NOW=$(adb shell pidof $GB | tr -d '\r')
if [ $fails -gt 0 ] && [ -z "$AGAIN" ] && { [ -z "$CONTROL" ] || [ -n "$SHAKY" ] || [ "$NOW" != "$KB" ]; }; then
  echo "::warning::Search: the emulator's own keyboard hung, dragged or died under this run (process $KB, now $NOW; control:${CONTROL:- nothing}$SHAKY), so its failures say nothing of the grid. Once more, from the start"
  adb shell input keyevent KEYCODE_HOME; AGAIN=1 exec bash .github/search.sh; fi
[ $fails -gt 0 ] && { echo "::error::$fails search check(s) failed"; exit 1; }
exit 0
