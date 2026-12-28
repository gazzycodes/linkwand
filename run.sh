set -x
mkdir -p shots; P=com.castle.sefirah
A=$(ls dl/*x86_64*.apk dl/*universal*.apk dl/*.apk 2>/dev/null | head -1); adb install $A
adb shell dumpsys package $P | grep -E "versionName|targetSdk"
adb shell dumpsys package $P | sed -n '/requested permissions/,/install permissions/p' | wc -l
dump(){ adb exec-out screencap -p > shots/$1.png; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb exec-out cat /sdcard/u.xml | grep -o 'text="[^"]*"[^>]*bounds="[^"]*"' | sed -E 's/ resource-id.*(clickable="[a-z]*").*bounds=/ \1 /' | grep -v 'text=""' | tee shots/$1.txt; }
tap(){ adb shell uiautomator dump /sdcard/u.xml >/dev/null; b=$(adb exec-out cat /sdcard/u.xml | grep -oE "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -oE '[0-9]+' | tail -4 | tr '\n' ' '); set -- $b; [ -n "$4" ] && adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); sleep 2; }
adb shell am start -W -n $(adb shell cmd package resolve-activity --brief $P | tail -1); sleep 6
dump a0; tap Next; dump a1; adb shell input swipe 500 1800 500 500; sleep 1; dump a2; tap Next; dump a3; tap Next; dump a4; tap Finish; dump a5
export DISPLAY=:9; Xvfb :9 -screen 0 1280x800x24 & sleep 2; openbox & 
I=$(ls dl/*x86_64*AppImage dl/*AppImage 2>/dev/null | head -1)
if [ -n "$I" ]; then chmod +x $I; (dbus-run-session -- $I > shots/desktop.log 2>&1 &) ; sleep 25; import -window root shots/pc0.png; ss -lntup | grep -E '51[4-6][0-9]'; tail -30 shots/desktop.log; fi
true
