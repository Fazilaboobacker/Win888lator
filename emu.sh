#!/bin/bash
P=com.win888lator.app; n=0
shot(){ n=$((n+1)); adb exec-out screencap -p > shots/$(printf %02d $n)-$1.png; echo "== $1: $(adb shell dumpsys activity activities | grep -m1 topResumedActivity)"; }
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
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1
adb shell cmd role get-role-holders android.app.role.HOME
adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null; sleep 40; shot first
for i in $(seq 1 14); do adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | grep -o 'text="[^"]\+"' | head -12 | tr '\n' ' '; echo; grep -q x /dev/null; sleep 15; done
shot after-install
tap "Skip" ; sleep 3; tap "Proceed"; sleep 5; tap "Skip"; sleep 5; shot after-skip
adb shell cmd role add-role-holder android.app.role.HOME $P; adb shell cmd role get-role-holders android.app.role.HOME
adb shell am start -a android.settings.SETTINGS >/dev/null; sleep 4; adb shell input keyevent HOME; sleep 6; shot home-key
adb shell am start -a android.settings.SETTINGS >/dev/null; sleep 3; adb shell input keyevent SLEEP; sleep 3; adb shell input keyevent WAKEUP; sleep 1; adb shell wm dismiss-keyguard; sleep 6; shot unlock
adb shell am start -n $P/com.winlator.star.playnite.PlayniteThemesActivity; sleep 5; shot themes
tap "Import from a link"; sleep 3; adb shell input text "github.com/davidkgriggs/PS5ish"; sleep 1; shot link; adb shell input keyevent ENTER; sleep 25; shot imported
adb shell input keyevent BACK; sleep 5; shot theme-home; adb shell input keyevent HOME; sleep 5; shot theme-home2
adb shell input keyevent DPAD_DOWN; sleep 1; adb shell input keyevent DPAD_DOWN; sleep 1; shot theme-focus
tap "Menu"; sleep 3; shot drawer; adb shell input keyevent BACK; sleep 2
adb shell settings put system user_rotation 0; sleep 4; shot theme-portrait; adb shell settings put system user_rotation 1; sleep 4
tap "Home screen"; sleep 3; shot switch; tap "is the home screen"; sleep 6; shot switched-off
adb shell cmd role get-role-holders android.app.role.HOME; adb shell input keyevent HOME; sleep 4; shot home-key-off
adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null; sleep 6; tap "Home screen"; sleep 2; tap "is the home screen"; sleep 5; shot ask-again
adb logcat -d > shots/logcat.txt; grep -E "FATAL|AndroidRuntime|HomeLauncher|PlayniteThemes|UiSounds" shots/logcat.txt | head -60
adb reboot; adb wait-for-device; sleep 60; shot after-reboot
exit 0
