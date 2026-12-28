#!/usr/bin/env bash
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; mkdir -p shots; cp /dev/null shots/x
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 25
adb shell svc power stayon true; adb shell settings put global hide_error_dialogs 1
adb shell wm density 280; adb shell wm size 1503x1568; sleep 4
put() { adb uninstall $PKG >/dev/null; adb install $1 | tail -1; sleep 2
adb shell am start -W -n $PKG/.MainActivity --es shape PAIR --es pinned com.android.settings,com.android.chrome,com.google.android.apps.messaging,com.android.camera2,com.google.android.deskclock >/dev/null; sleep 4
adb shell settings put secure enabled_accessibility_services $PKG/.TaskbarService; adb shell settings put secure accessibility_enabled 1; sleep 8
}
sed '/^open_grid; H=/,$d' .github/search.sh > /tmp/mini.sh
cat >> /tmp/mini.sh <<'M'
adb shell log -t FTDIAG "== HOME"; S=$SECONDS; r=never
for t in $(seq 1 16); do adb shell input tap $(px "$L+(10+14+22)*$D") $(px "($T+$BB)/2"); sleep 1.5; stand | grep -q '"open":true' && { r=$((SECONDS-S)); break; }; done
echo "TRIAL $NAME $r"; adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es drawer close >/dev/null
adb shell settings put secure show_ime_with_hard_keyboard 0; adb shell wm size reset; adb shell wm density reset
M
mini() { adb logcat -G 4M; timeout 200 bash /tmp/mini.sh > /tmp/mini.out 2>&1; grep -E "TRIAL|control:" /tmp/mini.out; grep -q "TRIAL.*never" /tmp/mini.out && tail -6 /tmp/ftd; }
sed -i 's/adb logcat -c/adb logcat -c -b crash/' /tmp/mini.sh
( while true; do adb logcat -v time -s FTDIAG >> /tmp/ftd 2>/dev/null; sleep 1; done ) &
LOG=$!
curl -sSL -o main.apk https://github.com/cerniera-studio/fold-taskbar/releases/download/build-250/FoldTaskbar.apk; ls -la main.apk
for round in 1 2 3; do put main.apk; for n in 1 2; do export NAME="MAIN-$round$n"; mini; done
put $(ls app/build/outputs/apk/debug/*.apk | head -1); for n in 1 2; do export NAME="JOB18-$round$n"; mini; done; done
kill $LOG; pkill -f "logcat -v time"; exit 0
