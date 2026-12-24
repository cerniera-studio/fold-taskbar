# Shared by the emulator's scripts (24 Dec 2026). With the emulator gone, "adb logcat" waits for it for
# ever: the run sat for 17 minutes, was cancelled, and never said why. So no call may wait without end,
# and the first picture that finds no emulator ends the run and says so.
adb() { timeout -k 5 150 "$(type -P adb)" "$@"; }
alive() { # WHERE
  for try in 1 2 3; do [ "$(timeout -k 5 20 "$(type -P adb)" shell echo up 2>/dev/null | tr -d '\r')" = up ] && return 0; sleep 3; done
  echo "::error::The emulator stopped answering at \"$1\": nothing from there on was tested"; exit 1
}
