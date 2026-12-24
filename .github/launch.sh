#!/usr/bin/env bash
# Fold Taskbar in the four shapes of the Fold: settings on the cover and the main screen, each upright
# and turned, and the bar itself over the home screen on the main screen both ways round (it hides on
# the cover by design). The glass in dp from Mechack's screenshots: cover about 411 x 960, main about
# 859 x 896; the emulator stops at 1920 px, so density is lowered to keep the dp.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar
APK=$(ls app/build/outputs/apk/debug/*.apk | head -1)
for i in $(seq 1 30); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break; sleep 2; done
sleep 30
adb install -r "$([ -f before.apk ] && echo before.apk || echo "$APK")"
adb shell svc power stayon true; adb shell settings put system screen_off_timeout 1800000
adb logcat -c
mkdir -p shots
shot() { alive "$1"; adb exec-out screencap -p > "shots/$1.png"; echo "shot $1"; }
calm() {  # a slow emulator can raise an "isn't responding" dialog: choose Wait
  adb shell dumpsys window | grep -q "Application Not Responding" && { tap_text "wait" || adb shell input keyevent KEYCODE_BACK; sleep 2; }; true
}
settings() { adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 6; }
size() { adb shell wm density $2; adb shell wm size $1; sleep 3; }
for s in "1-cover-portrait 823x1920 320" "2-cover-landscape 1920x823 320" "3-main-portrait 1503x1568 280" "4-main-landscape 1568x1503 280"; do
  set -- $s
  size $2 $3; settings; shot "$1-settings"
  adb shell input swipe 300 1200 300 200 300; sleep 0.6; adb shell input swipe 300 1200 300 200 300; sleep 1.5
  shot "$1-settings-lower"
done
# The bar: switch the service on (the emulator allows it from the shell) and go home
SVC="$PKG/.TaskbarService"
echo "service: $SVC"
adb shell settings put secure enabled_accessibility_services "$SVC"
adb shell settings put secure accessibility_enabled 1
# Already switched on, then updated over: what it may do has to follow without switching it off and on
sleep 6; adb shell dumpsys accessibility | grep -i -m3 capabilities; adb install -r "$APK"; sleep 8
echo "after the update:"; adb shell dumpsys accessibility | grep -i -m3 capabilities
for s in "5-main-portrait-bar 1503x1568 280" "6-main-landscape-bar 1568x1503 280"; do
  set -- $s
  size $2 $3
  adb shell input keyevent KEYCODE_HOME; sleep 5; shot "$1-home"
  adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 5; shot "$1-over-app"
done
# Spia's lamps (redrawn 30 Nov 2026): one of each kind from a debug-only preview, over home and an app
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es spia preview >/dev/null; sleep 2
adb shell input keyevent KEYCODE_HOME; sleep 0.5; shot "6s-spia-blooming"; sleep 4; shot "6s-spia-home"
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 5; shot "6s-spia-over-app"
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es spia off >/dev/null; sleep 2
# Lume (Fluido phase 1, 18 Nov 2026): signals injected into the bar's Senso, Lume photographed as it
# offers each moment and recedes, and what Senso decided read back from files/senso.json
fails=0
inject() { adb shell "am broadcast -a com.cerniera.senso.INJECT -p $PKG $1" >/dev/null; }
# Lume is off by default (21 Nov 2026): switch it on as the Fluido switch would
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es lume on >/dev/null; sleep 4
expect() {
  got=$(adb shell run-as $PKG cat files/senso.json | tr -d '\r' | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["offered"] or "none")' 2>/dev/null)
  if [ "$got" = "$2" ]; then echo "::notice::Lume $1: Senso offered $got"
  else echo "::error::Lume $1: expected $2, Senso offered ${got:-nothing readable}"; fails=$((fails+1)); fi
}
size 1503x1568 280
adb shell input keyevent KEYCODE_HOME; sleep 5
inject "--ez clear true --es at 14:00 --es undismiss all"; sleep 2;                                      shot "10a-lume-at-rest"; expect at-rest none
inject "--es rain_in 40 --es rain_chance 80"; sleep 1;                                                    shot "10b-lume-rain-offered"; expect rain rain_coming
sleep 4;                                                                                                  shot "10c-lume-rain-receded"
inject "--ez clear true --es at 14:00 --es event_in 20 --es event_title Dentist --es event_where 'Park Square'"; sleep 1; shot "10d-lume-leaving-soon"; expect leaving leaving_soon
# Listening is offered only while now playing is off the bar (26 Nov 2026): with it on, Lume stays at rest
inject "--ez clear true --es at 14:00 --es playing Teardrop --es artist 'Massive Attack' --es headphones true"; sleep 1; expect listening-with-now-playing none
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es music off >/dev/null; sleep 3
adb shell input keyevent KEYCODE_HOME; sleep 4
inject "--ez clear true --es at 14:00 --es playing Teardrop --es artist 'Massive Attack' --es headphones true"; sleep 1; shot "10e-lume-listening"; expect listening listening
inject "--es dismiss listening"; sleep 1;                                                                 shot "10f-lume-listening-dismissed"; expect dismissed none
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es music on >/dev/null; sleep 3
adb shell input keyevent KEYCODE_HOME; sleep 4
inject "--es undismiss all --ez clear true --es at 14:00 --es rain_in 40 --es rain_chance 80"; sleep 4
size 1568x1503 280
adb shell input keyevent KEYCODE_HOME; sleep 4
inject "--ez clear true --es at 14:00"; sleep 2
inject "--es event_in 15 --es event_title Dentist --es event_where 'Park Square'"; sleep 1;            shot "10g-lume-leaving-landscape"
# What Senso sees, in the settings
size 1503x1568 280
inject "--ez clear true --es at 14:00 --es rain_in 40 --es rain_chance 80 --es event_in 70 --es event_title Dentist --es event_where 'Park Square'"; sleep 2
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es open fluido >/dev/null; sleep 6; shot "11a-settings-fluido"
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es open senso >/dev/null; sleep 6; shot "11a2-settings-senso"
adb shell input swipe 400 1200 400 400 400; sleep 1.5; shot "11b-settings-senso-moments"
adb shell input swipe 400 1200 400 400 400; sleep 1.5; shot "11c-settings-senso-signals"
# The settings page's own state at this point (30 Nov 2026: it stayed at the top reading "Off")
adb logcat -d -t 600 > shots/logcat-settings.txt 2>/dev/null
adb shell dumpsys activity activities | grep -E "ResumedActivity|mFocusedApp|foldtaskbar" | head -20 > shots/activities.txt
adb shell settings get secure enabled_accessibility_services >> shots/activities.txt
# Dittico's leaf over Settings, upright then turned: being born, at rest, part-way through the wait
leaf() {
  adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard
  adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 4
  adb shell am start -n $PKG/.MainActivity -f 0x10018000 --es open dittico
  sleep 0.45; shot "$1-leaf-born"
  sleep 1.2; shot "$1-leaf-rest"
  sleep 2.2; shot "$1-leaf-waiting"
  sleep 4.5; shot "$1-leaf-gone"
  adb logcat -d -s Dittico:I | tail -5; adb logcat -d | grep -A25 -E "FATAL EXCEPTION|Crash|Kit" | grep -iE "dittico|foldtaskbar|exception|at com.|Caused" | head -30
  adb shell dumpsys activity activities | grep -m2 -E "mResumedActivity|topResumedActivity"
}
size 1503x1568 280; sleep 6; leaf 8-main-portrait
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 3
leaf 9-main-turned
adb shell settings put system user_rotation 0; sleep 2
size 823x1920 320; adb shell input keyevent KEYCODE_HOME; sleep 4; shot "7-cover-bar-hidden"
# ---- Cucitura (18 Dec 2026): a silent session of our own plays, and real touches run along the crease.
# Read back: the phone's volume, what the player was told, and whether a tap and a flick got through.
adb shell cmd notification allow_listener $PKG/$PKG.MediaListener; sleep 2
seamlog() { adb logcat -d -s Cucitura:I | tr -d '\r'; }
vol() { adb shell cmd media_session volume --stream 3 --get | tr -d '\r' | sed -n 's/.*volume is \([0-9]*\).*/\1/p'; }
need() { if [ "$2" = "yes" ]; then echo "::notice::Cucitura $1"; else echo "::error::Cucitura $1: failed"; fails=$((fails+1)); fi; }
play() { adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es cucitura $1 >/dev/null; }
press() { adb shell "input motionevent DOWN $1 $2"; }
drag() { adb shell "input motionevent MOVE $1 $2"; }
lift() { adb shell "input motionevent UP $1 $2"; }
size 1503x1568 280; adb shell settings put system user_rotation 0
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 4
play music; sleep 1.2; shot "12a-seam-introduced"; sleep 4; shot "12b-seam-at-rest"
adb shell dumpsys window windows | grep -A3 "Cucitura" | grep -iE "Cucitura|frame" | head -20 > shots/seam-windows.txt
need "two strips while music plays" $([ "$(adb shell dumpsys window windows | grep -cE 'Window #[0-9]+.*Cucitura strip')" = 2 ] && echo yes)
adb shell cmd media_session volume --stream 3 --set 5 >/dev/null
# Volume: rest, then up the lower third
press 751 1180; sleep 0.6; drag 751 1150; drag 751 1110; drag 751 1070; sleep 0.4; shot "12c-seam-volume"; lift 751 1070; sleep 1
v=$(vol); echo "volume 5 -> $v"; need "volume rises up the crease (5 to $v)" $([ "${v:-0}" -gt 5 ] && echo yes)
# Scrub: rest, then up the upper third
adb logcat -c; press 751 480; sleep 0.6; drag 751 440; drag 751 400; drag 751 360; sleep 0.5; shot "12d-seam-scrub"; lift 751 360; sleep 1
seamlog; need "scrub tells the player to move on" $([ "$(seamlog | sed -n 's/.*seek to \([0-9]*\).*/\1/p' | tail -1)" -gt 760000 ] 2>/dev/null && echo yes)
# A flick from the crease is the app's: handed on, volume and place untouched
adb logcat -c; b=$(vol); adb shell input swipe 751 1200 751 950 120; sleep 2; shot "12e-flick-passed-on"
seamlog; need "a flick is passed on" $(seamlog | grep -q "passed on" && [ "$(vol)" = "$b" ] && echo yes)
adb logcat -c; adb shell input tap 751 420; sleep 3; shot "12f-tap-passed-on"
need "a tap is passed on" $(seamlog | grep -q "passed on" && echo yes)
# The film: a slide takes it at once, no rest
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 3
play film; sleep 3; adb logcat -c; b=$(vol); adb shell input swipe 751 1180 751 1080 250; sleep 1
need "in a film a slide answers at once ($b to $(vol))" $([ "$(vol)" -gt "$b" ] && echo yes)
# Turned: left third volume, right third scrub
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 6
read W H <<< "$(adb shell dumpsys window displays | tr -d '\r' | grep -oE 'cur=[0-9]+x[0-9]+' | head -1 | sed 's/cur=//;s/x/ /')"
Y=$((H/2)); echo "turned ${W}x$H"
b=$(vol); press 350 $Y; drag 320 $Y; drag 280 $Y; drag 240 $Y; sleep 0.4; shot "12g-seam-turned-volume"; lift 240 $Y; sleep 1
need "turned, left along the left third is quieter ($b to $(vol))" $([ "$(vol)" -lt "$b" ] && echo yes)
X=$((W-400)); adb logcat -c; press $X $Y; drag $((X+40)) $Y; drag $((X+90)) $Y; sleep 0.4; shot "12h-seam-turned-scrub"; lift $((X+90)) $Y; sleep 1
need "turned, the right third scrubs" $(seamlog | grep -q "seek to" && echo yes)
adb shell settings put system user_rotation 0; sleep 4
# Nothing playing, and the cover: no strips at all
play stop; sleep 3
need "nothing playing, nothing there" $([ "$(adb shell dumpsys window windows | grep -cE 'Window #[0-9]+.*Cucitura')" = 0 ] && echo yes)
play music; sleep 2; size 823x1920 320; sleep 4
need "never on the cover" $([ "$(adb shell dumpsys window windows | grep -cE 'Window #[0-9]+.*Cucitura')" = 0 ] && echo yes)
play stop; adb shell cmd notification disallow_listener $PKG/$PKG.MediaListener; sleep 2
# ---- Pictures for the studio's site (4 Dec 2026): the bar over Solco, as the hinge pair and as the
# capsule, with sample pinned apps and the all-apps grid open. Nothing here fails the run.
tap_text() {  # tap the first element whose text or description matches $1 (any case)
  rm -f ui.xml; for try in 1 2 3; do  # the dump fails while the screen is busy: ask again
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1 && break; sleep 3
  done
  [ -f ui.xml ] || { echo "no screen dump for '$1'"; return 1; }
  b=$(python3 - "$1" <<'PY'
import re,sys
x=open('ui.xml',encoding='utf-8').read(); want=sys.argv[1].lower()
for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    if want in (m.group(1).lower(), m.group(2).lower()):
        a,b,c,d=map(int,m.groups()[2:]);print((a+c)//2,(b+d)//2);break
PY
)
  [ -n "$b" ] && { adb shell input tap $b; echo "tapped $1"; return 0; }; echo "no '$1' on screen"; return 1
}
size 1503x1568 280
if [ -f solco.apk ]; then
  adb install -r solco.apk >/dev/null && echo "Solco installed"
  # The live picker can't be driven reliably on the emulator, so the home wallpaper is a still of a Solco
  # style: Solco's own picture of Orbita on the main screen, with the picker's bar and panel cropped away
  if [ -f solco-wall.png ]; then
    python3 tools/solco_wall.py
    adb push wall.png /data/local/tmp/wall.png >/dev/null; adb shell chmod 644 /data/local/tmp/wall.png
    adb shell run-as $PKG mkdir -p files; adb shell run-as $PKG cp /data/local/tmp/wall.png files/wall.png
    adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es wallpaper set >/dev/null; sleep 5
    adb logcat -d -s FoldTaskbar:* | grep -m1 'showcase wallpaper'
  fi
  adb shell input keyevent KEYCODE_HOME; sleep 3
  echo "wallpaper: $(adb shell dumpsys wallpaper | grep -m1 -o 'mWallpaperComponent=[^ ]*')"; shot "wp-home"
fi
# Home, and not before it has really drawn its wallpaper (24 Dec 2026): the pictures had been of black, or of the
# settings still on top. The launcher can hang (black home, Home ignored), and restarting it is what sometimes
# hangs it, so it is only restarted when asking hasn't brought it. Fails if home never shows.
home() {
  local go="am start -W -a android.intent.action.MAIN -c android.intent.category.HOME" L round try
  L=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1 | cut -d/ -f1)
  for round in 1 2 3 4; do
    [ $round -gt 1 ] && [ -n "$L" ] && { echo "restarting the launcher"; adb shell am force-stop "$L"; sleep 2; }
    adb shell $go >/dev/null; sleep 5; calm
    [ -f wall.png ] || { sleep 3; return 0; }
    for try in 1 2 3 4 5 6 7 8; do
      adb exec-out screencap -p > home.png; python3 tools/home_shows.py home.png wall.png && { sleep 2; return 0; }
      sleep 3
    done
  done
  echo "::warning::The home screen never drew its wallpaper"; return 1
}
# A picture for the site, or none: never one of a black screen
show() { if [ "$HOME_UP" = 1 ]; then shot "$1"; else echo "::warning::$1 left out: home wasn't showing behind it"; fi; }
PIN="com.android.settings,com.android.chrome,com.google.android.apps.messaging,com.android.camera2,com.google.android.deskclock,com.google.android.calendar,com.google.android.apps.photos,com.google.android.youtube,com.google.android.gm,com.google.android.apps.maps"
for shape in PAIR CAPSULE; do
  adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es shape $shape --es pinned "$PIN" >/dev/null; sleep 2
  home && HOME_UP=1 || HOME_UP=0; show "showcase-$(echo $shape | tr A-Z a-z)-home"
done
home && HOME_UP=1 || HOME_UP=0; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer open >/dev/null; sleep 3; calm; show "showcase-capsule-allapps"
adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 1
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 5; calm; shot "showcase-capsule-over-app"
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es shape PAIR >/dev/null; sleep 2
home && HOME_UP=1 || HOME_UP=0
adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer open >/dev/null; sleep 3; calm; show "showcase-pair-allapps"
adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null; sleep 1

adb shell wm size reset; adb shell wm density reset
adb logcat -d > logcat.txt
adb shell run-as $PKG cat files/senso.json > shots/senso.json 2>/dev/null
adb shell "run-as $PKG cat shared_prefs/fold_taskbar_log.xml" > shots/event-log.xml 2>/dev/null
# Only Fold Taskbar's own crashes count (the emulator's Bluetooth and Gmail fall over on their own)
if grep -A 2 "FATAL EXCEPTION" logcat.txt | grep -q "Process: $PKG"; then
  grep -A 40 "FATAL EXCEPTION" logcat.txt | grep -E "AndroidRuntime" | head -40 | sed 's/^.*AndroidRuntime: //' | while IFS= read -r line; do echo "::error::$line"; done
  exit 1
fi
[ $fails -gt 0 ] && { echo "::error::$fails Lume or Cucitura check(s) failed"; exit 1; }
echo "::notice::Fold Taskbar ran in every shape without a crash"
exit 0
