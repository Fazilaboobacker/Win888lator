#!/bin/bash
# Tests of the lock screen, the Apps tab and the key change on a virtual phone.
P=com.win888lator.app; PASS=0; FAIL=0
cat > show.py <<'P'
import re,sys,xml.etree.ElementTree as E
try:
  for e in E.parse('u.xml').iter('node'):
    t=(e.get('text') or e.get('content-desc') or '').replace('\n',' ')[:70]; f=e.get('focused')=='true'
    b=list(map(int,re.findall(r'-?\d+',e.get('bounds'))))
    if t or f: print(('   *' if f else '    ')+f"[{b[0]},{b[1]} {b[2]-b[0]}x{b[3]-b[1]}] {t}")
except Exception as x: print('   dump failed',x)
P
cat > find.py <<'P'
import re,sys,xml.etree.ElementTree as E
try:
  for e in E.parse('u.xml').iter('node'):
    t=(e.get('text') or '')+'|'+(e.get('content-desc') or '')
    q=sys.argv[1]
    if (q.lower() in t.lower()) if not q.startswith('=') else (q[1:] in t.split('|')):
      a=list(map(int,re.findall(r'\d+',e.get('bounds')))); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
except Exception: pass
P
dump(){ rm -f u.xml; for i in 1 2 3; do adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 && adb pull -q /sdcard/u.xml u.xml >/dev/null 2>&1 && [ -s u.xml ] && return; sleep 1; done; }
top(){ adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | grep -oE '[a-zA-Z0-9_.]+/[a-zA-Z0-9_.]+' | head -1; }
size(){ adb shell dumpsys window displays | grep -m1 -oE "cur=[0-9]+x[0-9]+" | cut -c5-; }
kg(){ adb shell dumpsys activity activities | grep -m1 -oE "KeyguardShowing=(true|false)" | cut -d= -f2; }
diag(){ echo "--- $1: disk $(df -h / | tail -1 | awk '{print $4}') free, memory $(free -m | awk '/Mem/{print $7}') MB free, emulator $(pgrep -c qemu-system)"; }
alive(){ [ "$(timeout 20 adb get-state 2>/dev/null)" = device ] && return; diag "THE VIRTUAL PHONE IS GONE"; sudo dmesg | tail -5; ls -la /tmp/android-runner 2>/dev/null | head; echo "RESULT stopped: $PASS passed, $FAIL failed before the virtual phone died"; exit 0; }
ok(){ alive; if [ "$1" = 0 ]; then PASS=$((PASS+1)); echo "OK    $2"; else FAIL=$((FAIL+1)); echo "FAIL  $2   <<< top=$(top) keyguard=$(kg) size=$(size)"; fi; }
isTop(){ sleep "${3:-0}"; for i in 1 2 3 4 5 6; do t=$(top); case "$t" in *$1*) ok 0 "$2"; return 0;; esac; sleep 1; done; ok 1 "$2"; return 1; }
has(){ dump; [ -n "$(python3 find.py "$1")" ]; ok $? "$2"; }
hasnt(){ dump; [ -z "$(python3 find.py "$1")" ]; ok $? "$2"; }
tap(){ for i in 1 2 3; do dump; c=$(python3 find.py "$1"); if [ -n "$c" ]; then adb shell input tap $c; sleep "${2:-1}"; return 0; fi; sleep 1; done; echo "      (not found: $1)"; return 1; }
hold(){ dump; c=$(python3 find.py "$1"); [ -n "$c" ] && adb shell input swipe $c $c ${2:-900}; }
pic(){ adb exec-out screencap -p > s.png 2>/dev/null; python3 - "$1" "${2:-900}" <<'P'
import sys,base64,io
from PIL import Image
im=Image.open('s.png').convert('RGB'); w=int(sys.argv[2]); im=im.resize((w,int(im.height*w/im.width))); b=io.BytesIO(); im.save(b,'JPEG',quality=62); d=base64.b64encode(b.getvalue()).decode()
for i in range(0,len(d),3000): print('IMG',sys.argv[1],i//3000,d[i:i+3000])
P
}
wk(){ adb shell dumpsys power | grep -oE 'mWakefulness=[A-Za-z]+' | head -1 | cut -d= -f2; }
off(){ adb shell input keyevent POWER; for i in $(seq 1 15); do case "$(wk)" in Asleep|Dozing) break;; esac; sleep 1; [ $i = 8 ] && adb shell input keyevent SLEEP; done; sleep "${1:-4}"; }
on(){ adb shell input keyevent POWER; for i in $(seq 1 15); do [ "$(wk)" = Awake ] && break; sleep 1; [ $i = 8 ] && adb shell input keyevent WAKEUP; done; sleep "${1:-3}"; }
# Our lock screen lies sideways on an upright screen: its "up" is to the right, or to the left when the phone is held the other way.
up(){ local s=$(size); local w=${s%x*} h=${s#*x}; case "$(top)" in *LockActivity*) if [ $h -gt $w ]; then local a=2 b=8; [ -n "$OTHERWAY" ] && a=8 b=2; adb shell input swipe $((w*a/10)) $((h*4/10)) $((w*b/10)) $((h*4/10)) 250; sleep "${1:-2}"; return; fi;; esac; adb shell input swipe $((w*4/10)) $((h*8/10)) $((w*4/10)) $((h*2/10)) 250; sleep "${1:-2}"; }
# Where "Swipe up" stands: at the picture's bottom.
hint(){ dump; python3 - <<'P'
import re,xml.etree.ElementTree as E
W=H=0
for e in E.parse('u.xml').iter('node'):
  b=list(map(int,re.findall(r'-?\d+',e.get('bounds')))); W=max(W,b[2]); H=max(H,b[3])
  if 'Swipe up' in (e.get('text') or '')+(e.get('content-desc') or ''): x=(b[0]+b[2])/2/W; y=(b[1]+b[3])/2/H; print('left' if x<0.3 else 'right' if x>0.7 else 'bottom' if y>0.7 else 'middle'); break
P
}
keys(){ dump; for d in $(echo $1 | grep -o .); do c=$(python3 find.py "=$d"); [ -n "$c" ] && adb shell input tap $c; sleep 0.3; done; c=$(python3 find.py "=Enter"); [ -n "$c" ] && adb shell input tap $c || adb shell input keyevent ENTER; }
pin(){ [ "$(kg)" = false ] && return; keys 1234; sleep "${1:-3}"; for i in 1 2 3; do for j in 1 2 3; do [ "$(kg)" = false ] && return; sleep 2; done; dump; grep -qE "pinEntry|key_enter|key1" u.xml || up 2; keys 1234; sleep 4; done; }
unpin(){ adb shell locksettings clear --old 1234 >/dev/null 2>&1; adb shell input keyevent WAKEUP; adb shell wm dismiss-keyguard; sleep 2; }
root(){ adb shell "$@"; }
pref(){ adb shell "grep -o 'name=\"$1\"[^/]*' /data/data/$P/shared_prefs/lock_screen.xml"; }
section(){ echo; echo "=== $1"; diag now; }

adb root; sleep 3; adb wait-for-device; adb logcat -G 16M; adb logcat -c
echo "ABIs $(adb shell getprop ro.product.cpu.abilist), Android $(adb shell getprop ro.build.version.release)"
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put system screen_off_timeout 600000; adb shell settings put global hide_error_dialogs 1
# A slow virtual phone takes a short press of the power button for a long one.
adb shell settings put global power_button_long_press 0; adb shell pm disable-user --user 0 com.google.android.googlequicksearchbox >/dev/null 2>&1
adb shell wm size 1096x2560; adb shell wm density 420

BT=$(ls -d $ANDROID_HOME/build-tools/* | sort -V | tail -1); KS=$PWD/keystore
if ! adb shell getprop ro.product.cpu.abilist | grep -q arm64; then
  echo "no ARM here: without the native libraries"; STRIPPED=1
  curl -sLo z.aar https://repo1.maven.org/maven2/com/github/luben/zstd-jni/1.5.2-3/zstd-jni-1.5.2-3.aar; unzip -qo z.aar 'jni/x86_64/*' -d z; mkdir -p lib; cp -r z/jni/x86_64 lib/; ls lib/x86_64
  for v in OLD NEW; do [ -n "${!v}" ] || continue; mv "${!v}" $v.a.apk; zip -q -d $v.a.apk 'lib/*'; zip -q -r $v.a.apk lib; $BT/zipalign -f 4 $v.a.apk $v.apk; rm $v.a.apk; done
else for v in OLD NEW; do [ -n "${!v}" ] && mv "${!v}" $v.apk; done; fi
if [ -z "$OWNKEY" ]; then
  # A key made here stands in for the real one: the same hand-over from the test key.
  keytool -genkeypair -keystore k.p12 -storetype PKCS12 -storepass testtest -alias k -keyalg RSA -keysize 4096 -dname CN=t -validity 99 2>/dev/null
  $BT/apksigner rotate --out k.lineage --old-signer --ks $KS/testkey.p12 --ks-key-alias testkey --ks-pass pass:android --set-installed-data true --set-shared-uid false --set-permission true --set-rollback false --set-auth false --new-signer --ks k.p12 --ks-pass pass:testtest
  $BT/apksigner sign --ks $KS/testkey.p12 --ks-key-alias testkey --ks-pass pass:android --next-signer --ks k.p12 --ks-pass pass:testtest --lineage k.lineage --rotation-min-sdk-version 28 --v4-signing-enabled false NEW.apk
elif [ -n "$STRIPPED" ]; then $BT/apksigner sign --ks $KS/testkey.p12 --ks-key-alias testkey --ks-pass pass:android NEW.apk; fi
[ -n "$STRIPPED" ] && [ -f OLD.apk ] && $BT/apksigner sign --ks $KS/testkey.p12 --ks-key-alias testkey --ks-pass pass:android OLD.apk
rm -f *.idsig; [ -f OLD.apk ] && OLD=OLD.apk; NEW=NEW.apk; KEYTEST=1; [ -n "$OWNKEY" ] && [ -n "$STRIPPED" ] && KEYTEST=
$BT/apksigner verify --print-certs -v $NEW | grep -E "Signer.*DN" | head -3

section "Install"
if [ -n "$OLD" ]; then
  adb install -g "$OLD" >/dev/null; ok $? "sd888-6 (public test key) installs"
  adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 20
  adb shell "echo kept > /data/data/$P/files/keep.txt; chown \$(stat -c %u:%g /data/data/$P/files) /data/data/$P/files/keep.txt"; adb shell am force-stop $P
fi
adb install -r -g "$NEW" > inst.txt 2>&1; ok $? "sd888-7 installs$([ -n "$OLD" ] && echo ' over it')"; grep -v '^$' inst.txt | cut -c1-600 | head
if ! grep -q Success inst.txt; then adb logcat -d | grep -E "PackageManager|PackageInstaller|installd|Signing|apksig" | tail -25; echo "RESULT stopped: not installed"; exit 0; fi
if [ -n "$OLD" ]; then
  [ "$(adb shell cat /data/data/$P/files/keep.txt)" = kept ]; ok $? "the app's data is still there"
  adb shell dumpsys package $P | grep -E "signatures=|Signing|versionName" | head -4
  if [ -n "$KEYTEST" ]; then adb install -r "$OLD" > inst.txt 2>&1; [ $? -ne 0 ]; ok $? "an APK with only the public test key is refused now: $(grep -oE 'INSTALL_[A-Z_]+' inst.txt | head -1)"; fi
fi
if [ "$WHAT" = update ]; then diag end; adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; isTop MainActivity "and it opens" 15; echo "RESULT $PASS passed, $FAIL failed"; exit 0; fi
adb shell appops set $P MANAGE_EXTERNAL_STORAGE allow
# The Windows part is only unpacked for the game test; elsewhere it counts as done.
[ "$WHAT" = game ] || adb shell "mkdir -p /data/data/$P/files/imagefs/.winlator && echo 22 > /data/data/$P/files/imagefs/.winlator/.img_version && chown -R \$(stat -c %u:%g /data/data/$P) /data/data/$P/files && restorecon -R /data/data/$P/files"
go(){ adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; }
BASE=MainActivity
if [ -n "$STRIPPED" ]; then
  BASE=LockSettings; go(){ adb shell am start -n $P/com.winlator.star.lock.LockSettingsActivity >/dev/null; }
  adb shell cmd role add-role-holder android.app.role.HOME $P
fi
go; sleep 25; [ "$WHAT" = game ] && { for i in $(seq 1 30); do adb shell ls /data/data/$P/files/imagefs/.winlator/.img_version >/dev/null 2>&1 && break; sleep 5; done; echo "unpacked after $((25+i*5)) s"; sleep 5; }
for k in Skip Proceed "Set up later" Next Continue Finish; do tap "$k" 3 >/dev/null; done
D=/data/data/$P/files/imagefs/home; adb shell am force-stop $P
echo '{"id":1,"name":"Test","screenSize":"1280x720","wineVersion":"proton-10.0-4-arm64ec"}' > c.json; adb push c.json /data/local/tmp/ >/dev/null
adb shell "mkdir -p $D/xuser-1/.wine/drive_c/users/xuser/Desktop && cp /data/local/tmp/c.json $D/xuser-1/.container"
for g in "Alpha Game" "Beta Game" "Gamma Game"; do printf '[Desktop Entry]\nName=%s\nExec=wine C:\\\\a.exe\nType=Application\nStartupWMClass=a.exe\n\n[Extra Data]\n' "$g" > g.desktop; adb push g.desktop /data/local/tmp/ >/dev/null; adb shell "cp /data/local/tmp/g.desktop '$D/xuser-1/.wine/drive_c/users/xuser/Desktop/$g.desktop'"; done
adb shell "chown -R \$(stat -c %u:%g /data/data/$P/files) /data/data/$P/files/imagefs/home; restorecon -R /data/data/$P/files/imagefs/home"
adb shell cmd role add-role-holder android.app.role.HOME $P
go; sleep 20; for k in Skip Finish; do tap "$k" 3 >/dev/null; done
[ -z "$STRIPPED" ] && adb shell input keyevent BACK; sleep 1; go; sleep 4; isTop $BASE "the app opens"

if [ "$WHAT" = game ]; then
  gone(){ adb logcat -b events -d | grep -E "wm_finish_activity|wm_destroy_activity|am_crash|am_proc_died|am_kill" | grep -E "win888|winlator" | tail -${1:-5} | cut -c1-230; }
  adb shell locksettings set-pin 1234; adb logcat -b events -c
  game(){ adb shell am start -n $P/com.winlator.star.XServerDisplayActivity --ei container_id 1 >/dev/null; sleep 25; echo "      $(top)"; }
  section "Control: a game and Android's own lock"
  st(){ echo "      $1: closed=$(kg) $(adb shell dumpsys window policy | grep -oE 'showing=[a-z]+|secure=[a-z]+|occluded=[a-z]+' | sort -u | tr '\n' ' ') $(adb shell dumpsys trust | grep -oE 'trusted=[0-9]|deviceLocked=[0-9]' | tr '\n' ' ') $(top)"; }
  go; sleep 5; off 3; on; st "app in front, off and on, Android's lock only"; up 2; pin 4; st "after the PIN"
  game; isTop XServerDisplayActivity "the game screen opens"; pic game 700; st "game"; off 5; st "game, screen off"; on; st "game, screen on"; up 3; pin 5; echo "      $(top)"; isTop XServerDisplayActivity "back in the game (no lock screen of ours)"; gone
  adb shell am force-stop $P; go; sleep 10
  adb shell am start -n $P/com.winlator.star.lock.LockSettingsActivity >/dev/null; sleep 4; tap "Win888lator's lock screen" 2; pref on; adb shell input keyevent BACK; sleep 2
  section "A game and our lock screen"; adb logcat -b events -c
  game; isTop XServerDisplayActivity "the game screen opens"; off 5; on; isTop LockActivity "over a game"; st "our lock screen over the game"; up 3; st "after the swipe"; pic gamepin 400; pin 5; isTop XServerDisplayActivity "back in the game"; sleep 4; isTop XServerDisplayActivity "and it stays there"; gone
  if ! top | grep -q XServer; then
    adb shell dumpsys activity exit-info $P | grep -E "reason=|description=|timestamp=" | head -8
    adb logcat -d -s LockScreen:* ActivityTaskManager:* | tail -30 | cut -c1-220; pic stuck 600; dump; python3 show.py | head
    echo "--- crash buffer"; adb logcat -b crash -d | tail -70 | cut -c1-230
    PID=$(adb logcat -b events -d | grep am_proc_died | grep win888 | tail -1 | grep -oE "\[0,[0-9]+" | cut -d, -f2); echo "--- last lines of process $PID"
    [ -n "$PID" ] && adb logcat -d | awk -v p=$PID '$3==p' | grep -vE "OpenGLRenderer|EGL_emu|HWUI|skia" | tail -90 | cut -c1-240
    echo "RESULT stopped for the crash: $PASS passed, $FAIL failed"; exit 0
  fi
  off 5; on; adb shell input gamepad keyevent BUTTON_A; sleep 2; pin 5; isTop XServerDisplayActivity "the same with the button"
  adb shell input keyevent HOME; sleep 3; adb shell am start -a android.settings.DATE_SETTINGS >/dev/null; sleep 3; off; on; up 3; pin 6; has "A game is still open" "from another app: asks about the open game"; pic asks 500; tap "Back to the game" 4; isTop XServerDisplayActivity "back in the game from there"; gone 8
  adb logcat -d | grep -E "FATAL EXC|ANR in com.win| E AndroidRuntime" | cut -c1-220 | head -20; echo "RESULT $PASS passed, $FAIL failed"; exit 0
fi

if [ "$WHAT" = gpu ]; then
  section "Which graphics hold"
  adb shell am start -n $P/com.winlator.star.playnite.PlayniteThemesActivity >/dev/null; sleep 6; alive; echo "GPU other page fine"
  adb shell am start -n $P/com.winlator.star.lock.LockSettingsActivity >/dev/null; for i in 1 2 3 4 5; do sleep 2; pic x 200 >/dev/null; done; alive; echo "GPU settings page fine"
  tap "Show it now" 3; echo "      $(top)"; pic ridge 1000; sleep 5; alive; echo "GPU lock screen fine"; up 3; echo "      $(top)"; alive
  tap "Orbit" 2; tap "Show it now" 3; pic orbit 1000; up 3; alive; echo "GPU second design fine"; echo "RESULT holds"; exit 0
fi

if [ "$WHAT" = stuck ] || [ "$WHAT" = stuckland ] || [ "$WHAT" = control ]; then
  adb shell am force-stop $P; adb shell "F=/data/data/$P/shared_prefs/lock_screen.xml; mkdir -p /data/data/$P/shared_prefs; printf '<?xml version=\"1.0\" encoding=\"utf-8\" standalone=\"yes\" ?>\n<map>\n<boolean name=\"on\" value=\"true\" />\n</map>\n' > \$F; chown -R \$(stat -c %u:%g /data/data/$P) /data/data/$P/shared_prefs; restorecon -R /data/data/$P/shared_prefs"; go; sleep 8; pref on
  [ "$WHAT" = control ] && { adb shell am force-stop $P; adb shell "sed -i 's/name=\"on\" value=\"true\"/name=\"on\" value=\"false\"/' /data/data/$P/shared_prefs/lock_screen.xml"; go; sleep 6; pref on; }
  [ "$WHAT" = stuck ] || { adb emu sensor set acceleration 9.81:0:0 >/dev/null; adb shell settings put system accelerometer_rotation 1; sleep 3; echo "      held in landscape: $(size)"; }
  adb shell locksettings set-pin 1234
  adb shell wm logging enable-text WM_DEBUG_ORIENTATION WM_DEBUG_APP_TRANSITIONS WM_DEBUG_SCREEN_ON WM_ERROR WM_DEBUG_CONFIGURATION 2>&1 | head -3
  adb logcat -c; adb logcat -b events -c; LAST=start
  # Input that does not come through within 12 s: Android holds it back.
  chk(){ local S=$SECONDS; timeout 45 adb shell input keyevent KEYCODE_UNKNOWN; [ $((SECONDS-S)) -lt 24 ] && { LAST="$1"; return; }
    echo "STUCK in round $N after: $1 (last good: $LAST)"
    adb shell dumpsys input | grep -iE "Dispatch(Enabled|Frozen)|FocusedApp|FocusedWindow|Pending|InboundQueue|OutboundQueue: length|waiting|Reason" | head -30 | cut -c1-200
    adb shell dumpsys window | grep -iE "Frozen|Freez|mWaiting|mCurrentFocus|mFocusedApp|mRotation|mSystemReady|mDisplayEnabled|mLastDisplayFreeze|mLastFinishedFreeze|mAppTransition|mOpeningApps|mClosingApps|mUnknownAppVis|mDeferredRotation|mPauseRotation|mRemoteRotation|ScreenRotation|mRotatingSeamlessly|mScreenOn|Keyguard(Occluded|Showing)" | sort | uniq -c | cut -c1-200 | head -60
    echo "--- log"; adb logcat -d -v time | grep -E "WindowManager|ActivityTaskManager|LockScreen|KeyguardViewMediator|SurfaceFlinger|DisplayPower|PowerManagerService|InputDispatcher|InputManager" | grep -vE "avc:|PackageWatchdog|is requesting orientation|Checking 0 opening|No focusable" | tail -${TAILN:-30} | cut -c1-250
    adb logcat -d -v time > full.txt; python3 - <<'P'
import re
L=open('full.txt',errors='replace').read().split('\n'); t=lambda l: (lambda m: int(m[1])*3600+int(m[2])*60+float(m[3]) if m else None)(re.match(r'\d+-\d+ (\d+):(\d+):([\d.]+)',l))
f=[t(l) for l in L if 'startFreezingDisplayLocked' in l]
print('--- full log around the last turn, turns:',len(f))
if f:
  n=0
  for l in L:
    x=t(l)
    if x and f[-1]-0.4<=x<=f[-1]+2.6 and not re.search(r'avc:|Relayout |is requesting orientation|Checking 0 opening|OpenGL|EGL_|gralloc|HWUI|GnssP|wifi|Wifi|audio|libc  ',l): print(l[:420]); n+=1
    if n>420: break
P
    echo "--- events"; adb logcat -b events -d -v time | grep -E "wm_|screen_toggled|power_screen|boot_progress_enable" | tail -50 | cut -c1-200
    sleep 30; echo "--- still after 45 s?"; S=$SECONDS; timeout 45 adb shell input keyevent KEYCODE_UNKNOWN; echo "    input took $((SECONDS-S)) s, $(wk)"; pic stuck 500
    adb shell input keyevent POWER & sleep 6; adb shell input keyevent POWER & sleep 8; S=$SECONDS; timeout 45 adb shell input keyevent KEYCODE_UNKNOWN; echo "    after the power button twice: input took $((SECONDS-S)) s"
    echo "RESULT stuck in round $N"; exit 0; }
  for N in $(seq 1 ${ROUNDS:-16}); do
    chk before; off 3; on; chk "screen on"; TT=$(top); S1=$(size); [ $((N%2)) = 1 ] && { adb shell input keyevent HOME; sleep 2; chk "home"; }; up 3; S2=$(size); chk "swipe"; pin 3; S3=$(size); chk "PIN"; FZ=$(adb shell dumpsys window | grep -m1 -oE "mLastDisplayFreezeDuration=[^ ]+ due to .*" | cut -c1-120)
    echo "      round $N at $SECONDS s: was $TT, now $(top) closed=$(kg), screen: lock $S1, PIN page $S2, open $S3; turns $(adb logcat -d | grep -c "startFreezingDisplayLocked"), window log lines $(adb logcat -d | grep -c "WindowManager"); $FZ"; [ $SECONDS -gt 2700 ] && break
    adb logcat -c
  done
  echo "RESULT never stuck in $N rounds"; exit 0
fi

section "Lock screen off (default)"
off; on; case "$(top)" in *LockActivity*) ok 1 "stays away while it is off";; *) ok 0 "stays away while it is off";; esac
adb shell wm dismiss-keyguard; sleep 2

section "Settings"
adb shell am start -n $P/com.winlator.star.lock.LockSettingsActivity >/dev/null; sleep 5; dump; python3 show.py | head -40
pic settings 700
if [ -n "$STRIPPED" ]; then
  adb shell am force-stop $P; adb shell "F=/data/data/$P/shared_prefs/lock_screen.xml; mkdir -p /data/data/$P/shared_prefs; printf '<?xml version=\"1.0\" encoding=\"utf-8\" standalone=\"yes\" ?>\n<map>\n<boolean name=\"on\" value=\"true\" />\n</map>\n' > \$F; chown -R \$(stat -c %u:%g /data/data/$P) /data/data/$P/shared_prefs; restorecon -R /data/data/$P/shared_prefs"; go; sleep 8
else tap "Win888lator's lock screen" 6; isTop LockSettings "switching it on stays on this page"; fi; pref on
tap "Controller button" 2; tap "Choose the button" 2; has "Press the controller button" "asks for a button"; pic learn 600
adb shell input gamepad keyevent BUTTON_START; sleep 2; echo "      key now: $(pref key) (108 = Start)"
[ -n "$(pref key | grep 108)" ]; ok $? "the pressed button is taken"
hasnt "Press the controller button" "and the question closes"
tap "Show it now" 4; isTop LockActivity "preview opens"; echo "      $(size)"; pic ridge 1100; up 2; isTop LockSettings "preview closes with a swipe"
[ -z "$STRIPPED" ] && { adb shell input keyevent BACK; sleep 2; }

if [ "$WHAT" = pingame ]; then
  section "A game under a PIN lock"
  off; on; isTop LockActivity "the lock screen, no PIN yet"; up; adb shell locksettings set-pin 1234; go; sleep 3
  off; on; echo "      closed: $(kg)"; [ "$(kg)" = true ]; ok $? "the PIN lock works on this phone"; up 3; pin 4; isTop MainActivity "open"
  for how in swipe button; do
    adb shell am start -n $P/com.winlator.star.XServerDisplayActivity --ei container_id 1 >/dev/null; sleep 15; isTop XServerDisplayActivity "$how: the game screen is open"
    off 5; on; isTop LockActivity "$how: our lock screen over the game"; [ "$(kg)" = true ]; ok $? "$how: the PIN lock is closed underneath"
    if [ $how = swipe ]; then up 3; else adb shell input gamepad keyevent BUTTON_START; sleep 3; fi
    [ "$(kg)" = true ]; ok $? "$how: still closed until the PIN"; pin 5; [ "$(kg)" = false ]; ok $? "$how: open after the PIN"; isTop XServerDisplayActivity "$how: back in the game"; sleep 4; isTop XServerDisplayActivity "$how: and it stays there"
  done
  adb shell am start -a android.settings.DATE_SETTINGS >/dev/null; sleep 3; off 5; on; up 3; pin 6; has "A game is still open" "from another app: asks about the open game"; tap "Back to the game" 4; isTop XServerDisplayActivity "back in the game from there"
  off 5; on; isTop LockActivity "over the game again"; adb shell wm dismiss-keyguard; sleep 2; keys 1234; sleep 5; isTop XServerDisplayActivity "the phone opens itself, as with a finger: the game"
  adb logcat -d | grep -E "FATAL EXC|ANR in com.win| E AndroidRuntime" | cut -c1-220 | head; adb logcat -d -s LockScreen:* | tail -12; echo "RESULT $PASS passed, $FAIL failed"; exit 0
fi

if [ "$WHAT" = front ] || [ "$WHAT" = frontgame ]; then
  section "Is it always in front?"
  off; on; up; adb shell locksettings set-pin 1234; go; sleep 3; off; on; up 3; pin 4
  n=0; bad=0; dumps=0
  if [ "$WHAT" = frontgame ]; then go(){ adb shell am start -n $P/com.winlator.star.XServerDisplayActivity --ei container_id 1 >/dev/null; }; go; sleep 20; echo "      $(top)"; pic thegame 500; adb shell top -b -n 1 -m 8 -o %CPU,NAME,ARGS | tail -9 | cut -c1-120; fi
  for app in settings own settings own settings own settings own settings own settings own; do
    [ $n = 0 ] && echo "      $(adb shell dumpsys activity processes | grep -E 'mHomeProcess' | cut -c1-120)"
    if [ $app = settings ]; then adb shell am start -a android.settings.DATE_SETTINGS >/dev/null; else go; fi; sleep 3
    adb logcat -c; adb logcat -b events -c; w=$(( (n % 3) * 2 + 1 )); off $w; T0=$(date +%s); on 3; n=$((n+1)); t=$(top); for z in 1 2 3 4 5 6; do echo "$t" | grep -q LockActivity && break; sleep 1; t=$(top); done; echo "      $(($(date +%s)-T0)) s after the power button, load $(adb shell cat /proc/loadavg | cut -d' ' -f1)"
    if echo "$t" | grep -q LockActivity; then echo "      $n $app, off $w s: in front"; else bad=$((bad+1)); echo "      $n $app, off $w s: NOT in front ($t) closed=$(kg)"
      if [ $dumps -lt 3 ]; then dumps=$((dumps+1)); adb logcat -d | grep -E "LockScreen:|ActivityTaskManager|ActivityStarter|BackgroundLaunch|KeyguardViewMediator|win888" | grep -vE "avc:" | cut -c1-260 | tail -40; echo "--- events"; adb logcat -b events -d | grep -E "wm_|screen_toggled|power_screen" | cut -c1-200 | tail -40; echo "--- tasks"; adb shell dumpsys activity activities | grep -E "Task\{|ActivityRecord\{|Keyguard|Occluded|mResumed|topResumed" | cut -c1-200 | head -40; fi
    fi
    up 3; pin 4; [ "$(kg)" = false ] || { up 3; pin 4; }
  done
  if [ "$WHAT" = front ]; then
    section "After Android's own launcher was used"
    adb shell am start -n com.google.android.apps.nexuslauncher/.NexusLauncherActivity >/dev/null; sleep 3; adb shell am start -a android.settings.DATE_SETTINGS >/dev/null; sleep 3
    adb logcat -c; off 6; on 5; echo "      first time: $(top) closed=$(kg)"; adb logcat -d | grep -E "LockScreen:|launch blocked" | cut -c1-120; up 3; pin 5; echo "      open: $(top) closed=$(kg)"
    go; sleep 6; echo "      in the app again: $(top)"; adb shell am start -a android.settings.DATE_SETTINGS >/dev/null; sleep 3
    off 3; on; isTop LockActivity "after opening the app once it shows again"; up 3; pin 5; [ "$(kg)" = false ]; ok $? "and opens"
  fi
  adb logcat -d | grep -E "FATAL EXC|ANR in com.win| E AndroidRuntime" | cut -c1-220 | head
  echo "RESULT $((n-bad)) of $n in front; $PASS passed, $FAIL failed"; exit 0
fi

section "No PIN, Sony-like swipe lock underneath"
isTop $BASE "back in the app"
off; on; isTop LockActivity "power button shows the lock screen"; echo "      $(size) keyguard=$(kg)"; s=$(size); [ ${s%x*} -lt ${s#*x} ]; ok $? "the screen is not turned"; [ "$(hint)" = left ]; ok $? "the picture lies in landscape"
adb emu sensor set acceleration -9.81:0:0 >/dev/null; sleep 3; h1=$(hint); adb emu sensor set acceleration 9.81:0:0 >/dev/null; sleep 3; h2=$(hint); echo "      held one way: $h1, the other: $h2"; [ "$h1" != "$h2" ] && [ -n "$h1" ] && [ -n "$h2" ]; ok $? "it follows the way the phone is held"; [ "$(hint)" = left ] || OTHERWAY=1; pic turned 700; up; isTop $BASE "a swipe opens it that way too"; adb emu sensor set acceleration 0:9.81:0 >/dev/null; sleep 2; off; on; echo "      after that: $(hint)"; [ "$(hint)" = left ] && OTHERWAY=
adb shell input tap 300 300; sleep 1; isTop LockActivity "a tap does not open it"
adb shell input gamepad keyevent BUTTON_X; sleep 1; isTop LockActivity "another button does not open it"
adb shell input keyevent BACK; sleep 1; isTop LockActivity "Back does not open it"
adb shell input keyevent HOME; sleep 3; isTop LockActivity "the home button does not get past it"
up; isTop $BASE "a swipe opens it, back where it was"; echo "      keyguard=$(kg)"
off; on; adb shell input gamepad keyevent BUTTON_START; isTop $BASE "the chosen button opens it" 2
off; on; c=$(dump; python3 find.py "Hold to open"); adb shell input tap $c; sleep 1; isTop LockActivity "a short tap on the circle is not enough"
hold "Hold to open"; isTop $BASE "holding the circle opens it" 2
if [ -z "$STRIPPED" ]; then
adb shell am start -a android.settings.DATE_SETTINGS >/dev/null; sleep 3; off; on; isTop LockActivity "over another app"; up 5; isTop $BASE "then the library opens"; has "=Apps" "with the tabs Games and Apps"; pic library 900

section "Library: Apps"
adb shell input gamepad keyevent BUTTON_R2; sleep 4; dump; python3 show.py | head -30; has "apps" "R2 shows the apps"; pic apps 1000
tap "=Settings" 4; case "$(top)" in *settings*) ok 0 "an app opens";; *) ok 1 "an app opens";; esac
adb shell input keyevent HOME; sleep 4; isTop $BASE "home comes back"
adb shell am start -n $P/com.winlator.star.apps.AppsActivity >/dev/null; sleep 4; hold "=Clock"; sleep 2; dump; python3 show.py | head -14; tap "Add to favourites" 2; has "Favourites" "favourites come first"
hold "=Clock"; sleep 1; tap "Add to Games" 6; adb logcat -d | grep -E "AndroidGames|PhoneApps" | tail -3; adb shell find /data/data/$P/files/android-games | head; adb shell ls /data/data/$P/files/android-games/.wine/drive_c/users/xuser/Desktop /data/data/$P/files/android-games 2>/dev/null | grep -i clock; ok $? "an app can go into Games"
pic appsown 900; adb shell input keyevent BACK; sleep 2
fi

section "With a PIN"
adb shell locksettings set-pin 1234; go; sleep 3
off; on; isTop LockActivity "over Android's PIN lock"; [ "$(kg)" = true ]; ok $? "which is closed underneath"; pic pinlock 700
up 3; dump; python3 show.py | head -20; python3 - <<'P'
import re; s=open('u.xml').read(); print('      PIN page:', 'pinEntry' in s or 'keyguard_pin' in s or 'key_enter' in s)
P
[ "$(kg)" = true ]; ok $? "a swipe alone does not open the phone"; echo "      PIN page is $(size)"; pic pinpage 500
adb shell input keyevent BACK; sleep 3; isTop LockActivity "closing the PIN page comes back to it"; [ "$(kg)" = true ]; ok $? "still locked"; pic again 700
up 3; keys 9999; sleep 4; [ "$(kg)" = true ]; ok $? "a wrong PIN does not open it"
pin 4; [ "$(kg)" = false ]; ok $? "the right PIN opens the phone"; isTop $BASE "and the app is there"
off; on; adb shell input gamepad keyevent BUTTON_START; sleep 3; [ "$(kg)" = true ]; ok $? "the button alone does not open the phone either"; pin 4; isTop $BASE "button, then PIN"
off; on; adb shell input keyevent HOME; sleep 3; isTop LockActivity "home with a PIN: the lock screen stays"; [ "$(kg)" = true ]; ok $? "still locked"
off 3; on; isTop LockActivity "off and on again"; up 3; pin 4; isTop $BASE "opens"
off; on; isTop LockActivity "the phone opened by itself, as a finger does"; adb logcat -c; adb shell wm dismiss-keyguard; sleep 2; keys 1234; sleep 4; isTop $BASE "our lock screen goes too"; [ "$(kg)" = false ]; ok $? "and the phone is open"; adb logcat -d -s LockScreen:* | tail -3

section "The time without a PIN"
adb shell settings put secure lock_screen_lock_after_timeout 1800000; adb shell svc power stayon false; adb shell settings put system screen_off_timeout 5000; sleep 30; echo "      screen $(adb shell dumpsys power | grep -oE 'mWakefulness=[A-Za-z]+' | head -1)"
adb shell input keyevent WAKEUP; sleep 3; adb shell settings put system screen_off_timeout 600000; isTop LockActivity "after the screen timed out"; echo "      keyguard=$(kg)"
[ "$(kg)" = false ]; ok $? "Android's lock is still open"; up 3; isTop $BASE "a swipe is enough, no PIN"
adb shell settings put secure lock_screen_lock_after_timeout 5000

section "Fingerprint"
adb shell am start -n com.android.settings/.biometrics.fingerprint.FingerprintSettings >/dev/null; sleep 4
for i in $(seq 1 45); do
  dump; T=$(python3 show.py | grep -vE '^ *\*? *\[[^]]*\] *$' | head -1 | cut -c1-90); [ "$T" != "$L" ] && echo "      $i $T"; L="$T"
  [ -n "$(python3 find.py "Done")" ] && break
  if grep -qE 'password_entry|Set a PIN|Re-enter your|Confirm your PIN|Enter your device PIN|Enter your PIN' u.xml; then adb shell input text 1234; adb shell input keyevent ENTER; sleep 3; continue; fi
  hit=; for k in "Imprint + PIN" "I agree" "=More" "=MORE" "=Agree" "=Next" "=NEXT" "=Start" "=Continue"; do c=$(python3 find.py "$k"); [ -n "$c" ] && { adb shell input tap $c; hit=1; sleep 1.5; break; }; done
  [ $i = 3 ] && python3 show.py | tail -12
  [ -z "$hit" ] && [ $i -lt 8 ] && adb shell input swipe 500 1900 500 500 200
  [ -z "$hit" ] && { adb emu finger touch 1 >/dev/null; sleep 0.5; adb emu finger remove >/dev/null 2>&1; }
done
dump; python3 show.py | head -6; tap "Done" 2; N=$(adb shell dumpsys fingerprint | grep -oE '"count":[0-9]+' | head -1); echo "      enrolled: $N"
go; sleep 4
if echo "$N" | grep -qE ':[1-9]'; then
  off 6; adb emu finger touch 1 >/dev/null; sleep 0.6; adb emu finger remove >/dev/null 2>&1; isTop $BASE "finger read: straight in, no lock screen" 4; [ "$(kg)" = false ]; ok $? "and the phone is open"
  [ -z "$STRIPPED" ] && { adb shell am start -a android.settings.DATE_SETTINGS >/dev/null; sleep 3; off 6; adb emu finger touch 1 >/dev/null; sleep 0.6; adb emu finger remove >/dev/null 2>&1; isTop $BASE "finger over another app: the library" 5; }
  off 6; adb emu finger touch 2 >/dev/null; sleep 0.6; adb emu finger remove >/dev/null 2>&1; sleep 2; adb shell input keyevent WAKEUP; isTop LockActivity "a wrong finger: the lock screen" 3; up 3; pin 4
else echo "SKIP  no finger could be enrolled"; fi

unpin; adb shell locksettings set-pin 1234
[ -n "$STRIPPED" ] && { adb logcat -d | grep -E "FATAL EXC|ANR in com.win| E AndroidRuntime" | cut -c1-220 | head -20; echo "RESULT $PASS passed, $FAIL failed"; exit 0; }
section "Themes"
adb shell am start -n $P/com.winlator.star.lock.LockSettingsActivity >/dev/null; sleep 4; tap "qylock themes" 12; dump; python3 show.py | head -16; pic catalog 700
fetch(){ for i in $(seq 1 20); do dump; [ -n "$(python3 find.py "=$1")" ] && break; adb shell input swipe 500 1700 500 900 500; sleep 1; done; tap "=$1" 2; for i in $(seq 1 30); do pref theme | grep -q "$2" && break; sleep 2; done; pref theme | grep -q "$2"; ok $? "$1 downloads and is in use"; }
fetch "Field" qylock-field; adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK; sleep 1
off; on 4; isTop LockActivity "with a picture"; pic field 1000; up 3; pin 4
adb shell am start -n $P/com.winlator.star.lock.LockSettingsActivity >/dev/null; sleep 4; tap "qylock themes" 4; fetch "Pixel · Coffee" qylock-pixel-coffee; adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK
off; on 5; pic coffee1 1000; sleep 2; adb exec-out screencap -p > s2.png; python3 - <<'P'
from PIL import Image, ImageChops
a=Image.open('s.png').convert('L'); b=Image.open('s2.png').convert('L'); h=ImageChops.difference(a,b).histogram(); n=sum(h[12:])/(a.width*a.height)
print('      changed between two pictures 2 s apart: %.1f%%'%(100*n))
P
adb logcat -d | grep -E "LockScreen|LockThemes" | tail -5; adb shell dumpsys media.resource_manager | grep -c "$P" ; sleep 22; pic dimmed 500; up 3; pin 4; isTop $BASE "opens with a video"
adb shell ls -la /data/data/$P/files/lock_themes /data/data/$P/files/lock_themes/qylock-pixel-coffee

section "It gives up after failing"
adb shell am force-stop $P; adb shell "sed -i 's/<\/map>/<int name=\"fails\" value=\"3\" \/><\/map>/; s/<int name=\"fails\" value=\"0\" \/>//' /data/data/$P/shared_prefs/lock_screen.xml"; go; sleep 8; off; on; t=$(top); case "$t" in *LockActivity*) ok 1 "switches itself off";; *) ok 0 "switches itself off";; esac; pref on; pref tripped
adb shell input keyevent 82; pin 3

section "Other interface styles"
unpin; [ -n "$STRIPPED" ] && { echo "RESULT $PASS passed, $FAIL failed"; exit 0; }
F=/data/data/$P/shared_prefs/winlator_theme.xml
for st in "deck deck false" "xmb deck true" "classic classic false"; do set -- $st
  adb shell am force-stop $P; adb shell "sed -i -E '/name=.(ui_style|simple_home|deck_xmb_home)./d; s/<\/map>/<string name=\"ui_style\">$2<\/string><boolean name=\"simple_home\" value=\"false\" \/><boolean name=\"deck_xmb_home\" value=\"$3\" \/>\n<\/map>/' $F"; go; sleep 14
  has "=All apps" "$1: the button is there"; pic style$1 500; tap "=All apps" 3; isTop AppsActivity "$1: it opens the apps"; adb shell input keyevent HOME; sleep 4; isTop $BASE "$1: home closes them"
done
echo; adb logcat -d | grep -E "FATAL EXC|ANR in com.win| E AndroidRuntime" | cut -c1-220 | head -60
echo; echo "RESULT $PASS passed, $FAIL failed"
exit 0
