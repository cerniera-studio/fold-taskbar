source .github/emu.sh; PKG=com.fergusonconsultancy.foldtaskbar; mkdir -p shots; sleep 25
adb install -r app/build/outputs/apk/debug/app-debug.apk; adb shell svc power stayon true; adb shell settings put global hide_error_dialogs 1
adb shell wm density 280; adb shell wm size 1503x1568; sleep 4
adb shell settings put secure enabled_accessibility_services $PKG/.TaskbarService; adb shell settings put secure accessibility_enabled 1; sleep 6
adb shell am start -W -n $PKG/.MainActivity --es shape PAIR --es pinned com.android.settings,com.android.chrome,com.google.android.apps.messaging,com.android.camera2,com.google.android.deskclock >/dev/null; sleep 4
bash .github/reach.sh; bash .github/search.sh
