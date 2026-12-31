#!/usr/bin/env bash
# Installs the finished build on the emulator, uses it, and gathers pictures and the report.
# usage: PART=<use|allow|pair|webcam> emulator.sh <Android version>. ONLY names single steps of "use".
set -u
api=$1
part=${PART:-use}
out=ci-out
. "$(dirname "$0")/common.sh"
mkdir -p $out

adb wait-for-device
adb shell svc power stayon true
adb shell input keyevent 82
# A slow machine makes the phone's own apps time out while it starts; their boxes would cover the test.
adb shell settings put global hide_error_dialogs 1
adb shell settings put secure anr_show_background 0
sleep 20
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1
adb shell input keyevent 3
sleep 3

# keep_logs <what to look for> <lines>
keep_logs() {
  adb logcat -d -b crash >$out/crash.txt || true
  adb logcat -d | grep -E "$1" | tail -"$2" >$out/log.txt || true
  cp /tmp/pc/log.txt $out/pc.txt || true
}
clear_log() {
  adb logcat -c || true
  adb logcat -G 8M || true
}
all_good() { grep -q "ALL GOOD" $out/run.txt && ! grep -q "FAIL" $out/run.txt; }

if [ "$part" = pair ]; then
  set -o pipefail
  timeout 1500 tools/ci/pair.sh $out | tee $out/run.txt
  r=$?
  keep_logs "AndroidRuntime|uruj|linkwand|InputMethod" 600
  exit $r
fi

if [ "$part" = allow ]; then
  # Two versions can only follow each other when both carry the same signature, so both get a throwaway one here.
  signer=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)/apksigner
  curl -sfL -o /tmp/old.apk https://github.com/gazzycodes/linkwand/raw/apk/LinkWand.apk
  cp out/app.apk /tmp/new.apk
  [ -s /tmp/old.apk ] || cp /tmp/new.apk /tmp/old.apk
  keytool -genkeypair -keystore /tmp/k.p12 -storepass 123456 -alias k -keyalg RSA -dname CN=test -validity 9 2>/dev/null
  for f in old new; do "$signer" sign --ks /tmp/k.p12 --ks-pass pass:123456 /tmp/$f.apk; done
  for i in 1 2 3; do
    convert -size 400x300 plasma:red-blue /tmp/p$i.png 2>/dev/null || cp /tmp/pc/home/photo.png /tmp/p$i.png
    adb push /tmp/p$i.png /sdcard/Pictures/p$i.png >/dev/null
    # Newer versions take the first way to hear of a new picture, older ones the second.
    adb shell "content call --uri content://media --method scan_file --arg /sdcard/Pictures/p$i.png" >/dev/null 2>&1
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
      -d file:///storage/emulated/0/Pictures/p$i.png >/dev/null
  done
  adb install -r out/app.apk || exit 1
  adb forward tcp:47111 tcp:47111
  clear_log
  timeout 1500 python3 tools/ci/allow.py "$api" $out /tmp/old.apk /tmp/new.apk | tee $out/run.txt
  keep_logs "AndroidRuntime|uruj|linkwand" 500
  all_good
  exit
fi

adb install -r out/app.apk && adb install -r out/test.apk || exit 1
# The PC side calls the phone, and this is the way in.
adb forward tcp:47111 tcp:47111
clear_log
only=${ONLY:-}
[ "$part" = webcam ] && only=Webcam
timeout 2700 adb shell am instrument -w ${only:+-e only "'$only'"} $APP.test/$APP.E2e | tee $out/run.txt
# Out of time: say so, and stop it, or it goes on pressing buttons while the next tests run.
if ! grep -q "INSTRUMENTATION_CODE" $out/run.txt; then
  fail "the test ended before its last step" | tee -a $out/run.txt
  adb shell am force-stop $APP.test
  adb shell am force-stop $APP
fi
[ "$part" = webcam ] && tools/ci/tilt.sh | tee -a $out/run.txt
[ -z "$only" ] && tools/ci/again.sh "$api" $out | tee -a $out/run.txt

[ "$part" = webcam ] &&
  adb logcat -d | grep -iE "camera|codec|omx|c2\.|graphicbuffer|gralloc" | head -1500 >$out/camera.txt
keep_logs "E2E|AndroidRuntime|uruj|linkwand|ActivityTaskManager|ForegroundService" 600
adb pull /sdcard/Android/data/$APP/files/shots $out/ >/dev/null 2>&1 || true
all_good
