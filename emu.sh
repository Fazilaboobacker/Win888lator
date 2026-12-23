#!/bin/bash
P=com.win888lator.app; n=0
cat > show.py <<'P'
import re,xml.etree.ElementTree as E
try:
  for e in E.parse('u.xml').iter('node'):
    t=(e.get('text') or e.get('content-desc') or '').replace('\n',' ')[:60]; f=e.get('focused')=='true'
    b=list(map(int,re.findall(r'-?\d+',e.get('bounds'))))
    if t or f or (e.get('clickable')=='true'): print(('   *' if f else '    ')+f"[{b[0]},{b[1]} {b[2]-b[0]}x{b[3]-b[1]}] {t}")
except Exception as x: print('   dump failed',x)
P
shot(){ echo "== $1: $(adb shell dumpsys activity activities | grep -m1 topResumedActivity | grep -o '[a-z.A-Z0-9]*/[a-z.A-Z0-9]*')"; rm -f u.xml; adb shell rm -f /sdcard/u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml u.xml >/dev/null 2>&1; python3 show.py | head -${2:-45}; }
tap(){ for i in 1 2 3; do adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml u.xml 2>/dev/null
  c=$(python3 - "$1" <<'P'
import re,sys,xml.etree.ElementTree as E
try:
  for e in E.parse('u.xml').iter('node'):
    if sys.argv[1].lower() in (e.get('text')+'|'+e.get('content-desc')).lower():
      a=list(map(int,re.findall(r'\d+',e.get('bounds')))); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
except Exception as x: print('',file=sys.stderr)
P
); if [ -n "$c" ]; then adb shell input tap $c; echo "tapped $1 at $c"; return 0; fi; sleep 2; done; echo "NOT FOUND: $1"; return 1; }
adb root; sleep 3; adb wait-for-device
adb shell getprop ro.product.cpu.abilist
APK=$(find apk -name "*.apk" | head -1); ls -la "$APK"
if ! adb shell getprop ro.product.cpu.abilist | grep -q arm64; then
  # No ARM translation here: the app's own screens without its native libraries.
  cp "$APK" a.apk; zip -q -d a.apk 'lib/*' 'META-INF/*'; BT=$(ls -d $ANDROID_HOME/build-tools/* | tail -1)
  $BT/zipalign -f 4 a.apk b.apk; keytool -genkeypair -keystore k.jks -storepass testtest -keypass testtest -alias k -keyalg RSA -dname CN=t -validity 99 2>/dev/null
  $BT/apksigner sign --ks k.jks --ks-pass pass:testtest b.apk; APK=b.apk
fi
adb install -g "$APK" || exit 1
adb shell appops set $P MANAGE_EXTERNAL_STORAGE allow
adb logcat -G 16M; adb logcat -c
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1
W=com.android.settings; go(){ adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; }
other(){ adb shell am start -a android.settings.DATE_SETTINGS >/dev/null; sleep 4; }
go; sleep 60; shot first
for k in Skip Proceed "Set up later" Next Continue Finish; do tap "$k" && sleep 4; done; shot after-setup
D=/data/data/$P/files/imagefs/home; adb shell "ls -la $D"
adb shell am force-stop $P
cat > c.json <<'J'
{"id":1,"name":"Test","screenSize":"1280x720","wineVersion":"proton-10.0-4-arm64ec"}
J
adb push c.json /data/local/tmp/ >/dev/null
adb shell "mkdir -p $D/xuser-1/.wine/drive_c/users/xuser/Desktop && cp /data/local/tmp/c.json $D/xuser-1/.container"
for g in "Alpha Game" "Beta Game" "Gamma Game" "Delta Game" "Epsilon Game" "Zeta Game"; do printf '[Desktop Entry]\nName=%s\nExec=wine C:\\\\a.exe\nType=Application\nStartupWMClass=a.exe\n\n[Extra Data]\n' "$g" > g.desktop; adb push g.desktop /data/local/tmp/ >/dev/null; adb shell "cp /data/local/tmp/g.desktop '$D/xuser-1/.wine/drive_c/users/xuser/Desktop/$g.desktop'"; done
adb shell "chown -R \$(stat -c %u:%g /data/data/$P/files) /data/data/$P/files/imagefs/home; restorecon -R /data/data/$P/files/imagefs/home"
go; sleep 25; shot lab-home; for k in Skip Finish; do tap "$k" && sleep 3; done
echo "-- the app asks to be home:"; shot role-question 20
adb shell cmd role add-role-holder android.app.role.HOME $P; adb shell input keyevent BACK; sleep 2
other; adb shell input keyevent HOME; sleep 6; shot home-key 8
other; adb shell input keyevent SLEEP; sleep 3; adb shell input keyevent WAKEUP; sleep 1; adb shell wm dismiss-keyguard; sleep 6; shot unlock 8
adb shell am start -n $P/com.winlator.star.playnite.PlayniteThemesActivity >/dev/null; sleep 5; shot themes
tap "Import from a link"; sleep 3; adb shell input text "github.com/davidkgriggs/PS5ish"; sleep 1; adb shell input keyevent ENTER; sleep 30; shot imported
adb shell input keyevent BACK; sleep 6; shot theme-home
adb shell input keyevent DPAD_RIGHT; sleep 1; adb shell input keyevent DPAD_RIGHT; sleep 2; shot theme-right2
adb shell input keyevent DPAD_DOWN; sleep 2; shot theme-down 30
adb shell input keyevent DPAD_UP; sleep 1; adb shell input keyevent DPAD_UP; sleep 2; shot theme-up2 30
tap "Menu"; sleep 3; shot drawer 25; adb shell input keyevent BACK; sleep 2
tap "Settings"; sleep 4; shot settings 15; adb shell input keyevent BACK; sleep 3; shot back-home 12
adb shell settings put system user_rotation 0; sleep 5; shot theme-portrait; adb shell settings put system user_rotation 1; sleep 5
adb shell am start -n $P/com.winlator.star.playnite.PlayniteThemesActivity >/dev/null; sleep 4; tap "Grid of covers"; sleep 1; adb shell input keyevent BACK; sleep 5; shot theme-grid
tap "Home screen"; sleep 3; shot switch 30; tap "is the home screen"; sleep 7; shot switched-off 6
adb shell cmd role get-role-holders android.app.role.HOME; other; adb shell input keyevent HOME; sleep 4; shot home-key-off 4
go; sleep 7; shot reopened 12; tap "Home screen"; sleep 2; tap "is the home screen"; sleep 6; shot ask-again 20
adb shell cmd role add-role-holder android.app.role.HOME $P; adb shell input keyevent BACK; sleep 3
adb shell am start -n $P/com.winlator.star.XServerDisplayActivity --ei container_id 1 >/dev/null; sleep 12; shot game 6; adb shell input keyevent HOME; sleep 5; shot home-with-game 12
adb shell am force-stop $P; go; sleep 15; shot after-kill 12
adb logcat -d | grep -E "FATAL EXC|Process: com.win|HomeLauncher|PlayniteThemes|UiSounds|FAST_YIELD" -A6 | grep -v uiautomator | head -80
adb reboot; adb wait-for-device; sleep 70; shot after-reboot 14
exit 0
