#!/usr/bin/env bash
# Pictures for the studio's site (4 Dec 2026): the bar over Solco, as the hinge pair and as the capsule, with sample
# pinned apps and the all-apps grid open. Nothing here fails the run but the bar itself crashing.
#
# On a fresh start of their own (24 Dec 2026): after all of launch.sh the emulator's home could stay black however
# often its launcher was restarted, and the site's pictures were of that. It is waited for no longer than
# HOME_BY allows, all told, so a home that never comes costs a picture and not the run.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar
mkdir -p shots
shot() { alive "$1"; adb exec-out screencap -p > "shots/$1.png"; echo "shot $1"; }
size() { adb shell wm density $2; adb shell wm size $1; sleep 3; }
calm() {  # a slow emulator can raise an "isn't responding" dialog: choose Wait
  adb shell dumpsys window | grep -q "Application Not Responding" && { tap_text "wait" || adb shell input keyevent KEYCODE_BACK; sleep 2; }; true
}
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
adb reboot; adb wait-for-device
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done
sleep 25; adb logcat -c; adb shell settings put global hide_error_dialogs 1
adb shell input keyevent 82; adb shell wm dismiss-keyguard; adb shell svc power stayon true
HOME_BY=$(( $(date +%s) + 240 ))
# Home, and not before it has really drawn its wallpaper. Fails if it doesn't, or the time for waiting is spent
home() {
  local go="am start -W -a android.intent.action.MAIN -c android.intent.category.HOME" L round try
  L=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1 | cut -d/ -f1)
  for round in 1 2 3; do
    [ $round -gt 1 ] && [ -n "$L" ] && { echo "restarting the launcher"; adb shell am force-stop "$L"; sleep 2; }
    adb shell $go >/dev/null; sleep 5; calm
    [ -f wall.png ] || { sleep 3; return 0; }
    for try in 1 2 3 4 5 6 7 8; do
      adb exec-out screencap -p > home.png; python3 tools/home_shows.py home.png wall.png && { sleep 2; return 0; }
      [ $(date +%s) -ge $HOME_BY ] && break 2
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
adb logcat -d > shots/logcat-showcase.txt
if grep -A 2 "FATAL EXCEPTION" shots/logcat-showcase.txt | grep -q "Process: $PKG"; then echo "::error::Fold Taskbar crashed while its pictures were taken"; grep -A 25 "FATAL EXCEPTION" shots/logcat-showcase.txt | head -40; exit 1; fi
exit 0
