#!/usr/bin/env bash
# Job 39 (1 Jan 2027): Isola on the cover screen. A stand-in app (.github/stage) gives real call and map
# notifications and a real media session; every touch below is a real one. The cover at 823x1920, 320 dpi.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; ST=com.cerniera.stage; fails=0; mkdir -p shots
K=2
ok() { if [ -n "$2" ]; then echo "::notice::Isola: $1"; else echo "::error::Isola: $1: no. $(stand)"; fails=$((fails+1)); adb logcat -d -s Isola:I | grep "sees" | tail -1; adb logcat -d -s Isola:I | grep -E "pull" | tail -12; adb logcat -d | grep -iE "InputDispatcher|WindowManager.*[Tt]ouch" | tail -6; adb exec-out screencap -p > "shots/x-failed-$fails.png"; log | tail -6; fi; }
shot() { alive "$1"; adb exec-out screencap -p > "shots/$1.png"; }
log() { adb shell "run-as $PKG cat shared_prefs/fold_taskbar_log.xml" 2>/dev/null | tr -d '\r' | sed 's/&#10;/\n/g' | grep -iE "isola|recovered|stopped"; }
stand() { adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es isola stand >/dev/null; sleep 0.5; adb logcat -d -s Isola:I | grep -o 'stand {.*' | tail -1 | cut -c7-; }
is() { local t o; for t in $(seq 1 ${2:-8}); do o=$(stand); [ "$(echo "$o" | python3 -c "
import sys,json
try: s=json.loads(sys.stdin.read())
except Exception: sys.exit()
g=s.get
print('yes' if ($1) else '')" 2>/dev/null)" = yes ] && { echo yes; return; }; sleep 0.5; done; }
live() { adb logcat -c; adb shell "am broadcast -n $ST/.Live --es live $*" >/dev/null; }
did() { local t; for t in 1 2 3 4 5 6; do adb logcat -d -s Stage:I | tr -d '\r' | grep -q "did $1" && { echo yes; return; }; sleep 0.5; done; }
# Taps, in dp, measured from the island's own touch window: X from its left (or, negative, its right), Y from the top
tap() { local p t; for t in 1 2 3; do p=$(stand | python3 -c "
import sys,json
b=json.loads(sys.stdin.read())['pad']; x=$1
print(round((b[0] if x>=0 else b[2])+x*$K), round($2*$K))" 2>/dev/null); [ -n "$p" ] && { adb shell input tap $p; return; }; echo "its place couldn't be read for a tap, try $t"; sleep 1; done; }
drag() { local p; p=$(stand | python3 -c "
import sys,json
b=json.loads(sys.stdin.read())['pad']; m=(b[0]+b[2])//2
print(round(m+($1)*$K), round($2*$K), round(m+($3)*$K), round($4*$K), $5)" 2>/dev/null); [ -n "$p" ] && adb shell input swipe $p; }

adb wait-for-device; adb install -r app.apk >/dev/null; adb install -r -g stage.apk >/dev/null
# Since Android 14 only phone and alarm apps are given this unasked; the stand-in is playing a phone
adb shell appops set $ST USE_FULL_SCREEN_INTENT allow
echo "::notice::Isola: on Android $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"
adb shell settings put global hide_error_dialogs 1; adb shell settings put system screen_off_timeout 1800000
adb shell input keyevent 82; adb shell wm density 320; adb shell wm size 823x1920; sleep 4
adb shell cmd notification allow_listener $PKG/.MediaListener
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.TaskbarService; adb shell settings put secure accessibility_enabled 1
sleep 3; adb shell input keyevent KEYCODE_HOME; sleep 4
ok "nothing live: it isn't there" "$(is "not g('glass') and g('pad') is None" 3)"; shot 01-nothing

# Music
live play
ok "music hangs round the top of the cover, closed" "$(is "g('kind')=='MUSIC' and not g('open') and g('pad')" 16)"; sleep 1.5; shot 02-music
ok "its touch is at least 48 dp deep and no wider than it need be" "$(is "g('pad')[3]-g('pad')[1]>=96 and g('pad')[2]-g('pad')[0]<=460")"
ok "the gauge stands where the track does" "$(is "0.29<g('part')<0.5")"
tap 50 20; ok "a tap opens it" "$(is "g('open')")"; sleep 1.5; shot 03-music-open; echo "::notice::Isola: opening drew $(stand)"
tap -42 74; ok "pause reaches the player" "$(did pause)"; ok "and it says so" "$(is "not g('playing') and g('open')")"; sleep 0.6; shot 04-music-paused
adb logcat -c; tap -42 74; ok "play reaches it too" "$(did play)"
adb logcat -c; drag -60 148 90 148 600; ok "a slide along the tile moves through the track" "$(did seek)"
ok "to where the finger left it" "$(is "0.68<g('part')<0.82")"; shot 05-music-moved
drag 0 90 0 30 250; ok "pushed up, it closes" "$(is "not g('open') and g('kind')=='MUSIC'")"
drag 0 20 0 150 350; ok "pulled down, it opens" "$(is "g('open')")"
# Held half way, it stays with the finger
tap 40 20; sleep 1
B=$(stand | python3 -c "import sys,json; b=json.loads(sys.stdin.read())['pad']; print((b[0]+b[2])//2)")
adb shell "input motionevent DOWN $B 30; for y in 50 70 90 110 130 150 170; do input motionevent MOVE $B \$y; done"; sleep 1; shot 06-held-half-way; adb shell input motionevent UP $B 170; sleep 1

# Directions, with the music a touch away
live nav --es far "'350 m'"; ok "directions take the island from music" "$(is "g('kind')=='NAV' and g('n')==2 and g('short')=='350 m'")"; sleep 1.5; shot 07-nav-and-music
live nav --es far "'120 m'"; ok "the gauge fills towards the turn" "$(is "0.6<g('part')<0.7")"; sleep 1; shot 08-nav-nearer
tap -30 20; ok "the round mark changes over" "$(is "g('kind')=='MUSIC'")"
drag -30 20 45 20 250; ok "and so does a slide sideways" "$(is "g('kind')=='NAV'")"
tap 50 20; is "g('open')" >/dev/null; sleep 1.5; shot 09-nav-open

# A call
live ring; ok "a call takes the island and opens by itself" "$(is "g('kind')=='CALL' and g('open') and g('ringing')")"; sleep 1.5; shot 10-call
adb logcat -c; tap -107 74; ok "answer is the call's own button" "$(did answer)"
ok "answered, it closes and counts" "$(is "g('kind')=='CALL' and not g('open') and not g('ringing') and g('short').startswith('0:')")"; sleep 2; shot 11-call-under-way
tap 50 20; is "g('open')" >/dev/null; sleep 1.2; shot 12-call-open
adb logcat -c; tap -42 74; ok "hang up is too" "$(did hangup)"; ok "the call over, directions are back" "$(is "g('kind')=='NAV'")"
live ring; is "g('ringing')" >/dev/null; sleep 1; adb logcat -c; tap -42 74; ok "decline is the outer one" "$(did decline)"
is "g('kind')=='NAV'" >/dev/null; tap 50 20; is "g('open')" >/dev/null; sleep 1; adb logcat -c; tap -47 74; ok "End ends the route" "$(did exit)"; ok "and leaves the music" "$(is "g('kind')=='MUSIC' and g('n')==1")"

live silence; live play; sleep 1
# In front of a bright app; its own app; put away; the shade; locked
adb shell am start -W -n $PKG/.MainActivity >/dev/null 2>&1; sleep 3; shot 13-over-an-app
adb shell am start -W -n $ST/.Stage >/dev/null 2>&1; ok "it leaves for the app it speaks of" "$(is "g('pad') is None" 10)"
adb shell input keyevent KEYCODE_HOME; sleep 2; ok "and is back after" "$(is "g('kind')=='MUSIC'" 10)"
drag 0 30 0 2 150; ok "pushed up when closed, it goes away" "$(is "g('pad') is None")"
live play; sleep 1; ok "and stays away while the same music plays on" "$(is "g('pad') is None" 2)"
live silence; sleep 1; live play; ok "new music brings it back" "$(is "g('kind')=='MUSIC'")"
adb shell cmd statusbar expand-notifications; ok "it gives way to the shade" "$(is "g('pad') is None" 12)"; adb shell cmd statusbar collapse
ok "and returns" "$(is "g('pad')" 12)"
adb shell input keyevent KEYCODE_SLEEP; sleep 2; ok "screen off, it is gone" "$(is "not g('glass')")"; adb shell input keyevent KEYCODE_WAKEUP; sleep 1; adb shell wm dismiss-keyguard; sleep 2
ok "unlocked, it is back" "$(is "g('kind')=='MUSIC'" 14)"

# Turned; then ordinary phones, larger text, and the main screen, which is the bar's
# (the emulator's own home screen never turns, so it is turned over our settings page)
adb shell am start -W -n $PKG/.MainActivity >/dev/null 2>&1; adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 5
ok "turned, it hangs from the middle of the long edge" "$(is "abs((g('pad')[0]+g('pad')[2])/2-960)<20 and not g('open')" 14)"; shot 14-turned
tap 50 20; ok "turned, it opens whole" "$(is "g('open') and g('pad')[0]>=0 and g('pad')[3]<=823 and g('pad')[2]<=1920")"; sleep 1.2; shot 15-turned-open; tap 90 20; adb shell settings put system user_rotation 0; sleep 3; adb shell input keyevent KEYCODE_HOME; sleep 2
for s in "small 720x1280 320" "s22 1080x2316 480" "flip 1080x2640 420"; do set -- $s; adb shell wm density $3; adb shell wm size $2; sleep 12; K=$(python3 -c "print($3/160)")
  ok "$1: it is there" "$(is "g('kind')=='MUSIC'" 10)"; tap 50 20; ok "$1: opens inside the screen" "$(is "g('open') and g('pad')[0]>=0 and g('pad')[2]<=int('$2'.split('x')[0])")"; sleep 1.2; shot 16-$1; tap 40 20; ok "$1: a tap closes it" "$(is "not g('open')")"; done
adb shell settings put system font_scale 1.3; sleep 3; live ring; is "g('ringing')" >/dev/null; sleep 1.5; shot 17-flip-large-text; live callend; adb shell settings put system font_scale 1.0
adb shell wm density 280; adb shell wm size 1503x1568; ok "on the main screen it isn't there" "$(is "not g('glass') and g('pad') is None" 12)"; sleep 2; shot 18-main
adb shell wm size 823x1920; adb shell wm density 320; ok "folded again, it comes back" "$(is "g('kind')=='MUSIC'" 14)"
adb shell settings put global animator_duration_scale 0; K=2; sleep 1; tap 50 20; ok "with animations off it is simply open" "$(is "g('open')")"; shot 19-still; adb shell settings put global animator_duration_scale 1
live silence; ok "the music over, nothing is left" "$(is "not g('glass') and g('pad') is None")"
adb logcat -b crash -d | grep -q "Process: $PKG" && { echo "::error::Isola: the bar crashed"; adb logcat -b crash -d | tail -25; fails=$((fails+1)); }
log | tail -40
[ $fails -gt 0 ] && { echo "::error::$fails Isola check(s) failed"; exit 1; }
exit 0
