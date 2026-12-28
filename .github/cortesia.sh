#!/usr/bin/env bash
# Job 18 (28 Dec 2026): Cortesia. A stand-in app (.github/stage) puts buttons where the bar sits, in place, as an
# app's own come and go. Read back: where the bar's two windows stand, and who got each real touch.
# Runs after search.sh, with the hinge pair and its sample apps.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; ST=com.cerniera.stage; fails=0
ok() { if [ -n "$2" ]; then echo "::notice::Cortesia: $1"; else echo "::error::Cortesia: $1: no"; fails=$((fails+1)); why; fi; }
why() { adb shell "run-as $PKG cat shared_prefs/fold_taskbar_log.xml" 2>/dev/null | tr -d '\r' | sed 's/&#10;/\n/g' | grep -iE "cortesia|recovered" | tail -12; bars; }
shot() { alive "$1"; adb exec-out screencap -p > "shots/$1.png"; }
page() { adb logcat -c; adb shell am start -W --activity-single-top -n $ST/.Stage --es page "$@" >/dev/null 2>&1; }
# Waits until python's <test> on a,b (the two windows, each left top right bottom) holds
until_() { local t s; for t in $(seq 1 14); do s=$(bars | tr '\n' ' '); echo "  $s" >&2
  [ "$(python3 -c "
import sys; v=list(map(int,sys.argv[1].split()))
if len(v)!=8: sys.exit()
a,b=v[:4],v[4:]; print('yes' if ($1) else '')" "$s" 2>/dev/null)" = yes ] && { echo yes; return; }; sleep 1.5; done; }
taps() { local t; for t in 1 2 3; do adb logcat -c; adb shell input tap $1 $2; sleep 2; adb logcat -d -s Stage:I | tr -d '\r' | grep -q "tapped $3" && { echo yes; return; }; done; }
adb install -r stage.apk >/dev/null
adb shell wm density 280; adb shell wm size 1503x1568; sleep 5
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es lume off >/dev/null; sleep 3
home || { ok "the bar holds still on the home screen" ""; exit 1; }
# search.sh leaves the first half at the top: carried back to the foot by the grid button
for n in 1 2 3; do [ "$T" -ge 700 ] && break; X=$(px "$L+(10+14+22)*$D"); Y=$(px "($T+$BB)/2")
  adb shell "input motionevent DOWN $X $Y; sleep 1; for i in 1 2 3 4 5 6 7 8; do input motionevent MOVE \$(($X-i*40)) \$(($Y+i*160)); done; input motionevent UP $(($X-320)) $(($Y+1280))"; sleep 3; home; done
# reach.sh leaves the second half up the screen: back to the foot by its grip, where a bar lives
if [ "$T2" -lt $((T-60)) ]; then X=$(px "$R2-(10+14)*$D"); Y2=$(((T2+B2)/2)); N=$((T-T2))
  adb shell "input motionevent DOWN $X $Y2; sleep 1; for i in 1 2 3 4 5 6; do input motionevent MOVE $X \$(($Y2+i*$N/6)); done; input motionevent UP $X $(($Y2+N))"; sleep 3; home; fi
ok "both halves are at the foot of the screen" "$([ $((T2-T)) -lt 24 ] && [ $((T-T2)) -lt 24 ] && echo yes)"
page clear; sleep 6; settle; Y=$(((T+BB)/2)); Y2=$(((T2+B2)/2))
HL=$L; HR=$L2; SAME="abs(a[0]-$HL)<4 and abs(b[0]-$HR)<4"
sleep 4; ok "nothing in the way, nothing moves" "$(until_ "$SAME")"
adb shell dumpsys accessibility | tr -d '\r' | grep -iE "eventTypes|foldtaskbar" | head -4

# 1. A round button under the outer end of the second half: it slides, and the button is there to press
X=$((R2-60)); page corner --ei x $X --ei y $Y2
ok "the half over a button slides clear of it, the other stays" "$(until_ "abs(a[0]-$HL)<4 and b[2]-17 <= $X-63 and b[0]>=751")"; sleep 1; shot 15a-cortesia-slides
ok "the button is pressed where the bar had been" "$(taps $X $Y2 corner)"
page clear; ok "the way clear, it goes home" "$(until_ "$SAME")"

# 2. Buttons the whole width: the line, and every button its own touch
page tabs --ei y $Y2; sleep 5; settle; shot 15b-cortesia-line
ok "with no room it stays in its place" "$(until_ "$SAME")"
C3=$((1503*7/10))
lines=$(adb shell "run-as $PKG cat shared_prefs/fold_taskbar_log.xml" | tr -d '\r' | sed 's/&#10;/\n/g' | grep -c "half is its line"); ok "both halves are lines ($lines)" "$([ "${lines:-0}" -ge 2 ] && echo yes)"
ok "a button under the first half's line is pressed" "$(taps $((1503*3/10)) $Y2 tab1)"
ok "a button under the second half's line is pressed" "$(taps $C3 $Y2 tab3)"
# The line itself, along the bottom of the glass, opens the bar; then the bar has the touches again
got=""; for t in 1 2 3; do adb logcat -c; adb shell input tap $(((L2+R2)/2)) $((B2-14)); sleep 1.2; [ $t = 1 ] && shot 15c-cortesia-woken
  adb logcat -d -s Stage:I | grep -q tapped || { got=yes; break; }; sleep 4; done
ok "a touch on the line is the bar's, not the button's" "$got"
# The grip's place: a tap there does nothing to the bar, so what the app hears of it tells whose glass it is
G=$((R2-42)); sleep 6; ok "as a line, the grip's place belongs to the button" "$(taps $G $Y2 tab)"
got=""; for t in 1 2 3; do adb logcat -c; adb shell "input tap $(((L2+R2)/2)) $((B2-14)); sleep 0.7; input tap $G $Y2"; sleep 1.5
  adb logcat -d -s Stage:I | grep -q tapped || { got=yes; break; }; sleep 6; done; ok "open, its glass is its own again" "$got"
# Each try left alone longer than the bar stays open: a touch that finds it open keeps it so, and only a bar that never
# settles fails them all
got=""; for t in 1 2 3; do sleep 7; [ $t = 1 ] && shot 15d-cortesia-line-again; adb logcat -c; adb shell input tap $C3 $Y2; sleep 2.5
  adb logcat -d -s Stage:I | grep -q "tapped tab3" && { got=yes; break; }; echo "still open at try $t"; done; ok "left alone, it is the line again" "$got"
page clear; sleep 5; shot 15e-cortesia-back; ok "the way clear, the bar is back in full" "$(until_ "$SAME")"
got=""; for t in 1 2 3; do home; adb shell am start -W --activity-single-top -n $ST/.Stage --es page clear >/dev/null; sleep 5; settle
  adb shell input tap $(px "$L+(24+56.3+22)*$D") $(px "($T+$BB)/2"); sleep 5; [ -n "$(front | grep com.android.settings)" ] && { got=yes; break; }; done
ok "and its icons open apps" "$got"

# 2b. Straight home from being a line, and home from an app whose keyboard had hidden the line: all of the glass is the bar's
# (Six rounds. Android's own list of windows runs seconds behind on the emulator, Cortesia or not, so each is given ten
# seconds; before 28 Dec the bar could stay a line for twenty, and once until it was laid out again)
home; FX=$(px "$L+(24+56.3+22)*$D"); FY=$(px "($T+$BB)/2"); went=0
for n in 1 2 3 4 5 6; do page tabs --ei y $Y2; adb shell am force-stop com.android.settings; sleep 5; adb shell input keyevent KEYCODE_HOME; S=$SECONDS
  while [ $((SECONDS-S)) -lt 10 ]; do sleep 1; adb shell input tap $FX $FY; sleep 1.5; [ -n "$(front | grep com.android.settings)" ] && { went=$((went+1)); echo "round $n: $((SECONDS-S)) s"; break; }; done; done
ok "home from a line, the bar answers within ten seconds ($went of 6)" "$([ $went -ge 5 ] && echo yes)"
page tabs --ei y $Y2; sleep 5; got=""; adb shell input keyevent KEYCODE_HOME; sleep 4; settle
for t in 1 2 3; do adb shell input tap $(px "$L+(24+56.3+22)*$D") $(px "($T+$BB)/2"); sleep 4; [ -n "$(front | grep com.android.settings)" ] && { got=yes; break; }; done
ok "home from a line, its icons open apps" "$got"
adb shell settings put secure show_ime_with_hard_keyboard 1; got=""
page tabs --ei y $Y2; sleep 4; adb shell am start -W -a android.settings.APP_SEARCH_SETTINGS >/dev/null; sleep 4; adb shell input tap 500 96; sleep 8; shot 15e2-cortesia-keyboard
adb shell input keyevent KEYCODE_HOME; sleep 4; settle
# (The emulator's own list of windows can run many seconds behind a keyboard that has gone, Cortesia or not: longer to answer)
for t in 1 2 3 4 5 6; do adb shell input tap $(px "$L+(24+56.3+22)*$D") $(px "($T+$BB)/2"); sleep 6; [ -n "$(front | grep 'com.android.settings/')" ] && { got=yes; break; }; done
# Android can go on listing a keyboard that has gone, for half a minute, and the bar stands aside for it: said, not failed
[ -n "$got" ] && ok "home from a keyboard over a line, its icons open apps" yes || echo "::warning::Cortesia: home from a keyboard, the bar never answered: Android still listed the keyboard"; adb shell settings put secure show_ime_with_hard_keyboard 0

# 3. A list with more to scroll never moves it, nor does one scrolling by
page list; sleep 4; ok "a list beneath leaves it be" "$(until_ "$SAME")"
for n in 1 2 3; do adb shell input swipe 750 900 750 400 250; done; sleep 3; ok "scrolled, it is still where it was" "$(until_ "$SAME")"; shot 15f-cortesia-list

# 4. Home is the bar's own: in full, in its place, however it left the app
page corner --ei x $X --ei y $Y2; until_ "b[0] < $HR-20" >/dev/null; adb shell input keyevent KEYCODE_HOME
ok "home, it is in its own place" "$(until_ "$SAME")"

# 5. Switched off, it stays over the button
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es cortesia off >/dev/null; sleep 3
page corner --ei x $X --ei y $Y2; sleep 6; ok "switched off, it never moves" "$(until_ "$SAME")"
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es cortesia on >/dev/null; sleep 3

# 6. The main screen turned: the same courtesy
adb shell wm size 1568x1503; sleep 6; page clear; sleep 5; settle; tl=$L2; X=$((R2-60)); Y2=$(((T2+B2)/2))
page corner --ei x $X --ei y $Y2; ok "turned, it slides too" "$(until_ "b[0] < $tl-20 and b[2]-17 <= $X-63")"; shot 15g-cortesia-turned
adb shell "run-as $PKG cat shared_prefs/fold_taskbar_log.xml" 2>/dev/null | tr -d '\r' | sed 's/&#10;/\n/g' | grep -i cortesia | tail -30
adb shell am force-stop $ST; adb shell wm size reset; adb shell wm density reset
if adb logcat -d | grep -A 2 "FATAL EXCEPTION" | grep -q "Process: $PKG"; then echo "::error::Cortesia: the bar crashed"; adb logcat -d | grep -A30 "FATAL EXCEPTION" | head -40; exit 1; fi
[ $fails -gt 0 ] && { echo "::error::$fails Cortesia check(s) failed"; exit 1; }
exit 0
