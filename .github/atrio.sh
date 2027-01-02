#!/usr/bin/env bash
# Job 52 (2 Jan 2027): Atrio, the home screen, as the phone's real home app, with the family's real widgets from
# their latest builds. Every touch is a real one. Cover 411 x 960 dp at 320 dpi, main 859 x 896 dp at 280.
set +e
source .github/emu.sh
PKG=com.fergusonconsultancy.foldtaskbar; fails=0; mkdir -p shots
say() { adb shell am broadcast -a $PKG.SHOWCASE -p $PKG --es atrio $1 >/dev/null; }
# The last telling only; the log itself is kept, so what an app says of itself is still there to read
stand() { say tell; sleep 1; adb logcat -d -s Atrio:I | tr -d '\r' | python3 -c "
import sys,re
t=''
for l in sys.stdin:
    m=re.search(r'Atrio\s*: (\d+|end|none) ?(.*)',l)
    if m and m.group(1).isdigit(): t=('' if m.group(1)=='0' else t)+m.group(2)
print(t)"; }
shot() { alive "$1"; adb exec-out screencap -p > "shots/$1.png"; }
ok() { if [ -n "$2" ]; then echo "::notice::Atrio: $1"; else echo "::error::Atrio: $1: no. $(stand | cut -c1-900)"; fails=$((fails+1)); adb exec-out screencap -p > "shots/x-failed-$fails.png"; front; adb logcat -d -b crash | grep -A14 "Process: $PKG" | tail -18; fi; }
is() { local t o; for t in $(seq 1 ${2:-6}); do o=$(stand); [ "$(echo "$o" | python3 -c "
import sys,json
try: s=json.loads(sys.stdin.read())
except Exception: sys.exit()
print('yes' if ($1) else '')" 2>/dev/null)" = yes ] && { echo yes; return; }; sleep 1; done; }
at() { stand | python3 -c "
import sys,json
s=json.loads(sys.stdin.read()); b=$1
print((b[0]+b[2])//2,(b[1]+b[3])//2)" 2>/dev/null; }
# By position, as a finger does. Reading the whole screen (text, below) restarts the bar's service and takes seconds
press() { local X Y; read X Y <<< "$(at "$1")"; [ -n "$X" ] && adb shell input tap $X $Y || echo "  nothing at $1"; }
text() { # tap the first thing on screen whose words are $1
  for try in 1 2 3; do adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1 && break; sleep 2; done
  local b; b=$(python3 - "$1" <<'PY'
import re,sys
x=open('ui.xml',encoding='utf-8').read(); want=sys.argv[1].lower()
for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    if want in (m.group(1).lower(), m.group(2).lower()):
        a,b,c,d=map(int,m.groups()[2:]);print((a+c)//2,(b+d)//2);break
PY
); [ -n "$b" ] && { adb shell input tap $b; return 0; }; echo "  nothing says '$1'"; return 1; }
home() { adb shell input keyevent KEYCODE_HOME; sleep ${1:-2}; }
size() { adb shell wm density $2; adb shell wm size $1; sleep 6; home 3; }
# Each widget fills its place: what is drawn is as large as the room it has
# Nothing over anything else, nothing off the screen, and the page stops where the bar begins
whole() { stand | python3 -c "
import sys,json
s=json.loads(sys.stdin.read()); r=s['room']; b=[('clock',s['clock'])]+[(k,v['at']) for k,v in s['slots'].items()]+list(s['icons'].items())+([('dock',s['dock'])] if s['dock'] else [])
bad=[]
for n,x in b:
    if n!='dock' and (x[0]<r[0]-1 or x[1]<r[1]-1 or x[2]>r[2]+1 or x[3]>r[3]+1): bad.append(n+' leaves the room %s'%x)
    if x[2]-x[0]<84 or x[3]-x[1]<84: bad.append(n+' is small %s'%x)
for i in range(len(b)):
    for j in range(i+1,len(b)):
        p,q=b[i][1],b[j][1]
        if p[0]<q[2] and q[0]<p[2] and p[1]<q[3] and q[1]<p[3]: bad.append(b[i][0]+' over '+b[j][0])
print('; '.join(bad) if bad else 'whole' if len(s['icons'])>=4 else 'only %d icons'%len(s['icons']))" 2>&1 | tail -1; }
# Each widget is drawn as large as its place, give or take 4 px: none shrunk in it, none blank
full() { stand | python3 -c "
import sys,json
s=json.loads(sys.stdin.read()); bad=[]
for k,v in s['slots'].items():
    if not v['full']: continue
    w,h=v['at'][2]-v['at'][0],v['at'][3]-v['at'][1]; a,b=v['drawn']
    if a<w-4 or b<h-4: bad.append('%s %dx%d in %dx%d'%(k,a,b,w,h))
print('; '.join(bad) or 'full')" 2>&1 | tail -1; }
filled() { local w t0=$SECONDS; while :; do w=$(full); [ "$w" = full ] && break; [ $((SECONDS-t0)) -gt 24 ] && break; sleep 2; done
  [ "$w" = full ] && { ok "$1: every widget fills its place, after $((SECONDS-t0)) s" yes; return; }
  echo "::error::Atrio: $1: $w"; fails=$((fails+1)); }
late() { echo "== what it holds"; say tell; sleep 2; adb logcat -d -v time -s AtrioBlank | tail -30; echo "== Fold Widgets' own log"; adb logcat -d -v time | grep -E "\( *$(adb shell pidof com.fergusonconsultancy.foldwidgets | tr -d '\r ')\)|/Cerniera|FoldWidgets" | tail -120; echo "== crashes"; adb logcat -b crash -d -v time | tail -60; adb logcat -b events -d -v time | grep -E "am_(crash|kill|proc_died|proc_start|anr|low_memory).*" | grep -i fold | tail -30; adb shell dumpsys activity exit-info com.fergusonconsultancy.foldwidgets | tr -d "\r" | head -60; echo "== Android's"; adb shell dumpsys appwidget | tr -d '\r' | grep -A12 "MomentoWidget" | tail -30; adb logcat -d -v time | grep -iE "RemoteViews|AppWidgetHost|AppWidgetManager" | tail -40; echo "== end"; }
check() { local w; for t in 1 2 3 4 5; do w=$(whole); [ "$w" = whole ] && break; sleep 2; done; [ "$w" = whole ] || echo "  $1: $w"; ok "$1: everything in its place" "$([ "$w" = whole ] && echo yes)"; filled "$1"; }

adb wait-for-device; adb install -r app.apk >/dev/null
for a in family/*.apk; do [ -f "$a" ] && { adb install -r -g "$a" >/dev/null 2>&1 && echo "installed $a" || echo "::warning::Atrio: $a would not install"; }; done
echo "::notice::Atrio: on Android $(adb shell getprop ro.build.version.release | tr -d '\r')"
adb shell settings put global hide_error_dialogs 1; adb shell settings put system screen_off_timeout 1800000; adb shell input keyevent 82
WAS=$(adb shell cmd role get-role-holders android.app.role.HOME | tr -d '\r'); echo "home app before: $WAS"
ok "installing it asks nothing: the home app is unchanged" "$([ -n "$WAS" ] && [ "$WAS" != $PKG ] && echo yes)"
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.TaskbarService; adb shell settings put secure accessibility_enabled 1; sleep 3

# The settings say it, and "Look without switching" changes nothing
adb shell wm density 320; adb shell wm size 823x1920; sleep 4
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity --es atrio offer --es pinned com.android.chrome,com.google.android.dialer,com.google.android.apps.messaging,com.android.settings >/dev/null; sleep 3
adb shell cmd role add-role-holder android.app.role.HOME $PKG 0; sleep 2
ok "Android takes it as the home app" "$(adb shell cmd role get-role-holders android.app.role.HOME | grep $PKG)"
home 6; ok "the home gesture opens it" "$(is "s['room'][3]>0")"; shot 01-cover-first
[ $fails -gt 0 ] && { echo "::error::Atrio never opened"; exit 1; }
adb shell appwidget grantbind --package $PKG --user 0; adb logcat -G 16M; say bring; sleep 14
echo "widgets: $(stand | python3 -c "import sys,json; print({k:v['full'] for k,v in json.loads(sys.stdin.read())['slots'].items()})")"
ok "the family's widgets stand in their places" "$(is "sum(v['full'] for v in s['slots'].values())>=3")"; sleep 3; shot 02-cover
check "cover"; [ $fails -gt 0 ] && late; ok "the cover has its own dock" "$(is "s['dock']")"

# The main screen, with the bar
size 1503x1568 280; sleep 8; shot 03-main; check "main screen"; ok "the bar's own place, no second dock" "$(is "not s['dock'] and s['room'][3]<1568-90")"
ok "all six places are there" "$(is "len(s['slots'])==6")"
size 1568x1503 280; sleep 4; shot 04-main-turned; check "main screen turned"
size 1920x823 320; sleep 4; shot 05-cover-turned; check "cover turned"
size 1080x2340 480; sleep 3; shot 06-ordinary-phone; check "an ordinary phone, 360 x 780"
size 1503x1568 280; sleep 5

# All apps
adb shell input swipe 1100 1150 1100 500 250; sleep 2; ok "a slide up brings all apps" "$(is "s['tray'] and len(s['panels'])>=2")"; shot 07-tray
home 2; ok "home puts it away" "$(is "not s['tray']")"
read X Y <<< "$(at "list(s['icons'].values())[0]")"; FIRST=$(stand | python3 -c "import sys,json; print(list(json.loads(sys.stdin.read())['icons'])[0])")
adb shell input swipe $X $Y $X $Y 900; sleep 1; ok "holding an app opens its menu" "$(is "s['menu']==1")"; shot 08-menu
text "Hide"; adb exec-out screencap -p > shots/09-hidden.png & sleep 1; ok "Hide takes it off the home" "$(is "'$FIRST' in s['hidden'] and '$FIRST' not in s['icons']")"
press "s['undo']"; sleep 1; ok "Undo puts it back in its place" "$(is "'$FIRST' not in s['hidden'] and list(s['icons'])[0]=='$FIRST'")"
# Held and carried to the third seat
read X2 Y2 <<< "$(at "list(s['icons'].values())[2]")"
adb shell "input motionevent DOWN $X $Y; sleep 0.9; for i in 1 2 3 4 5 6 7 8 9 10 11 12; do input motionevent MOVE \$(($X+($X2-$X)*i/12)) \$(($Y+($Y2-$Y)*i/12)); done; sleep 0.5; input motionevent MOVE $X2 $Y2"; shot 10-carried; adb shell "input motionevent UP $X2 $Y2"; sleep 1
ok "an app carried along stays where it is put" "$(is "list(s['icons']).index('$FIRST')==2 and s['menu']==0")"
# A small widget, put in the large place from its menu
if [ "$(is "s['slots'].get('A',{}).get('full')" 1)" = yes ]; then read X Y <<< "$(at "s['slots']['A']['at']")"; adb shell input swipe $X $Y $X $Y 900; sleep 1; shot 11-widget-menu
  text "Put in the large place"; sleep 3; shot 12-swapped; ok "a widget goes to the large place" "$(is "s['menu']==0 and s['slots']['BIG']['full']")"; fi
# An app opens from the home, and home comes back with the bar in full
read X Y <<< "$(at "list(s['icons'].values())[0]")"; adb shell input tap $X $Y; sleep 4; front; ok "an app opens from the home" "$(front | grep -v $PKG/)"; home 4; ok "and home comes back" "$(front | grep HomeActivity)"; shot 13-home-again
# Search
adb shell input swipe 1100 1150 1100 500 250; sleep 2; ok "a slide up brings all apps again" "$(is "s['tray']")"; press "s['search']"; sleep 3; ok "the search takes the keyboard" "$(is "s['focus']=='EditText'")"; ok "and they stay while he types" "$(is "s['tray']")"; adb shell input text sett; sleep 2; ok "it looks for what he types" "$(is "s['asking']=='sett'")"; shot 14-search; adb shell input keyevent KEYCODE_ENTER; sleep 3; ok "search opens the first it finds" "$(front | grep -i settings | grep -v $PKG)"; home 3
adb shell am start -W --activity-clear-top -n $PKG/.MainActivity >/dev/null; sleep 2; for i in 1 2 3; do adb shell input swipe 750 1300 750 500 500; sleep 1; done; shot 14b-settings; home 3
size 823x1920 320; adb shell input swipe 400 1300 400 500 250; sleep 2; shot 15-cover-tray; home 2; shot 16-cover-again; check "the cover again"

if adb logcat -d -b crash | grep -q "Process: $PKG"; then echo "::error::Atrio: it crashed. $(adb logcat -d -b crash | grep -A8 "Process: $PKG" | head -10 | cut -c1-160)"; adb logcat -d -b crash | head -60; fails=$((fails+1)); fi
# If it keeps failing it stands aside, and the phone still has a home
for i in 1 2 3; do adb shell am crash $PKG; sleep 4; home 2; done; sleep 3; home 4; front
ok "failing three times running, it stands aside for the home app there was" "$(front | grep -v $PKG | grep -iE 'launcher|resolver|home')"; shot 17-stood-aside
[ $fails -gt 0 ] && { echo "::error::$fails Atrio check(s) failed"; exit 1; }
exit 0
