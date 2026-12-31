#!/usr/bin/env bash
# Installs the finished build on the emulator, uses it, and gathers pictures and the report.
set -u
api=$1; out=ci-out; mkdir -p $out
adb wait-for-device; adb shell svc power stayon true; adb shell input keyevent 82
# A slow machine makes the phone's own apps time out while it starts; their boxes would cover the test.
adb shell settings put global hide_error_dialogs 1; adb shell settings put secure anr_show_background 0; sleep 20; adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1; adb shell input keyevent 3; sleep 3
if [ "${PART:-use}" = pair ]; then set -o pipefail; timeout 1500 tools/ci/pair.sh $out | tee $out/run.txt; r=$?; adb logcat -d | grep -E "AndroidRuntime|uruj|linkwand|InputMethod" | tail -600 > $out/log.txt || true; cp /tmp/pc/log.txt $out/pc.txt || true; exit $r; fi
if [ "${PART:-use}" = allow ]; then
  # Two versions can only follow each other when both carry the same signature, so both get a throwaway one here.
  b=$(ls -d $ANDROID_HOME/build-tools/* | sort -V | tail -1); curl -sfL -o /tmp/old.apk https://github.com/gazzycodes/linkwand/raw/apk/LinkWand.apk; cp out/app.apk /tmp/new.apk
  keytool -genkeypair -keystore /tmp/k.p12 -storepass 123456 -alias k -keyalg RSA -dname CN=test -validity 9 2>/dev/null; [ -s /tmp/old.apk ] || cp /tmp/new.apk /tmp/old.apk; for f in old new; do $b/apksigner sign --ks /tmp/k.p12 --ks-pass pass:123456 /tmp/$f.apk; done
  for i in 1 2 3; do convert -size 400x300 plasma:red-blue /tmp/p$i.png 2>/dev/null || cp /tmp/pc/home/photo.png /tmp/p$i.png; adb push /tmp/p$i.png /sdcard/Pictures/p$i.png >/dev/null; adb shell "content call --uri content://media --method scan_file --arg /sdcard/Pictures/p$i.png >/dev/null 2>&1; am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///storage/emulated/0/Pictures/p$i.png >/dev/null"; done
  adb install -r out/app.apk || exit 1; adb forward tcp:47111 tcp:47111; adb logcat -c || true; adb logcat -G 8M || true
  timeout 1500 python3 tools/ci/allow.py $api $out /tmp/old.apk /tmp/new.apk | tee $out/run.txt
  adb logcat -d -b crash > $out/crash.txt || true; adb logcat -d | grep -E "AndroidRuntime|uruj|linkwand" | tail -500 > $out/log.txt || true; cp /tmp/pc/log.txt $out/pc.txt || true
  grep -q "ALL GOOD" $out/run.txt && ! grep -q "FAIL" $out/run.txt; exit
fi
adb install -r out/app.apk && adb install -r out/test.apk || exit 1
# The PC side calls the phone, and this is the way in.
adb forward tcp:47111 tcp:47111; adb logcat -c || true; adb logcat -G 8M || true
[ "${PART:-}" = webcam ] && ONLY=Webcam && export ONLY
timeout 2700 adb shell am instrument -w ${ONLY:+-e only "'$ONLY'"} com.urujlabs.linkwand.test/com.urujlabs.linkwand.E2e | tee $out/run.txt
# Out of time: say so, and stop it, or it goes on pressing buttons while the next tests run.
grep -q "INSTRUMENTATION_CODE" $out/run.txt || { echo "  FAIL  the test ended before its last step" | tee -a $out/run.txt; adb shell am force-stop com.urujlabs.linkwand.test; adb shell am force-stop com.urujlabs.linkwand; }
[ "${PART:-}" = webcam ] && tools/ci/tilt.sh | tee -a $out/run.txt
if [ -z "${ONLY:-}" ]; then
  # Does the link come back by itself? After the process dies, after an update, and after the phone restarts.
  on() { curl -s -d '{"do":"state"}' http://127.0.0.1:47180/do | jq -r '.phones[0].on'; }; back() { for i in $(seq ${2:-45}); do [ "$(on)" = true ] && { echo "  ok    $1  ($i s)"; return; }; sleep 1; done; echo "  FAIL  $1"; }
  gone() { for i in $(seq 20); do [ "$(on)" != true ] && return; sleep 1; done; }
  pc() { curl -s -d "$1" http://127.0.0.1:47180/$2; }; tapon() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; b=$(adb shell cat /sdcard/u.xml | grep -o "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o '\[[0-9,]*\]\[[0-9,]*\]' | tr '[],' '   '); [ -n "$b" ] && set -- $b && adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); }
  { echo "- Pairing by camera"; adb shell pm grant com.urujlabs.linkwand android.permission.CAMERA; pc '{"do":"pair","on":true}' do >/dev/null; link=$(pc '{"do":"state"}' do | jq -r .pairing.link); pc "$(jq -nc --arg c "$link" '{t:"x",poster:"/tmp/pc/code.png",code:$c}')" fake >/dev/null; adb emu virtualscene-image wall /tmp/pc/code.png
    adb shell am start -n com.urujlabs.linkwand/.ui.MainActivity >/dev/null; sleep 3; tapon "Scan the code on your PC"; for i in $(seq 25); do [ "$(pc '{"do":"state"}' do | jq -r '.pairing.asking.name // empty')" ] && break; sleep 1; done; adb exec-out screencap -p > $out/shots-code.png; [ $i -lt 25 ] && echo "  ok    the camera read the code  ($i s)" || { echo "  FAIL  the camera read the code"; adb shell "am start -a android.intent.action.VIEW -d '$(pc '{"do":"state"}' do | jq -r .pairing.link)' com.urujlabs.linkwand" >/dev/null; sleep 2; tapon Pair; sleep 6; }; pc '{"do":"answer","yes":true}' do >/dev/null; back "paired by camera"; adb emu virtualscene-image wall /tmp/pc/monitor.png
    echo "- Coming back"; adb shell input keyevent 3
    # Turning the phone in the hand: flat, leaning back, flat again. This emulator reckons gravity from all its sensors, and as none tells of
    # a turn, it takes a while to believe it, unlike a phone that is really laid down. So it gets longer, and what it said is kept. Only later changes count, so the start doesn't.
    sees() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | grep -q "$2" && echo "  ok    $1" || echo "  FAIL  $1"; adb exec-out screencap -p > $out/shots-$3.png; }
    adb emu sensor set acceleration 0:0.5:9.7 >/dev/null; adb shell am start -n com.urujlabs.linkwand/.ui.MainActivity -a open.control --es page control >/dev/null; sleep 4; sees "lying flat, the trackpad" '"More"' flat
    adb emu sensor set acceleration 0:6.2:7.5 >/dev/null; sleep 3; sees "leaning back, the remote" '"Previous"' lean; rm -f /tmp/gravity.txt; adb shell dumpsys sensorservice | grep -A11 -i "gravity.*last" | grep "ts=" >> /tmp/gravity.txt || true; adb emu sensor set acceleration 0:0.5:9.7 >/dev/null; for i in $(seq 40); do adb shell dumpsys sensorservice 2>/dev/null | grep -A11 -i "gravity.*last" | grep "ts=" >> /tmp/gravity.txt || true; sleep .3; done; sees "flat again, the trackpad" '"More"' flat2; echo "        gravity: $(sort -u /tmp/gravity.txt | sed 's/.*ts=\([0-9.]*\).*) */\1 /; s/,//g' | sort -n -u | awk 'NR % 3 == 1 { printf "%s;", $0 }')"; adb shell input keyevent 3
    adb root >/dev/null 2>&1; sleep 3; adb wait-for-device; adb forward tcp:47111 tcp:47111; ways() { pc '{"do":"state"}' do | jq -r '"\(.settings.clip_in) \(.settings.clip_out)"'; }
    back "the link is back after adb started anew" 60; echo "- The keyboard's copies"; adb shell "content call --uri content://com.urujlabs.linkwand.bridge --method there" 2>&1 | grep -q "not for this app" && echo "  ok    a stranger is turned away" || echo "  FAIL  a stranger is turned away"
    # Our keyboard under its first name and under its new one. The published ones are installed, so their real signature is checked. The words come from here, in their name.
    [ $api -ge 31 ] && for f in keyboard thumbolt; do
      [ -s out/$f.apk ] || { echo "  FAIL  the published $f is here"; continue; }
      id=$($(ls -d $ANDROID_HOME/build-tools/* | sort -V | tail -1)/aapt dump badging out/$f.apk | grep -oE "^package: name='[^']*" | cut -d"'" -f2); adb install -r out/$f.apk >/dev/null && adb push out/keyboard.dex /data/local/tmp/k.jar >/dev/null; u=$(adb shell dumpsys package $id | grep -oE "(userId|appId)=[0-9]+" | head -1 | cut -d= -f2); echo "        $id, $(adb shell dumpsys package $id | grep -oE 'versionName=[^ ]*' | head -1)"
      kb() { adb shell "CLASSPATH=/data/local/tmp/k.jar app_process / Keyboard $u $id $1 '${2:-}'" 2>&1 | tr -d '\r' | tail -1; }; heard() { for i in $(seq 20); do pc '{"t":"log"}' fake | grep -q "$1" && return 0; sleep .2; done; return 1; }; says() { [ "$2" = "$3" ] && echo "  ok    $1  ($3)" || echo "  FAIL  $1  ($3)"; }
      says "$f is told that a PC is there" "there=true" "$(kb there | grep -o 'there=[a-z]*')"; says "its copy is taken" "sent=true" "$(kb copied by-$f-1)"; heard by-$f-1 && echo "  ok    and is on the PC" || echo "  FAIL  and is on the PC"
      pc '{"do":"set","key":"clip_in","value":false}' do >/dev/null; sleep 2; says "with copies to the PC off it isn't" "sent=false" "$(kb copied by-$f-2)"; pc '{"do":"set","key":"clip_in","value":true}' do >/dev/null; sleep 3; heard by-$f-2 && echo "  FAIL  nor later" || echo "  ok    nor later"; says "on again, the next one is" "sent=true" "$(kb copied by-$f-3)"; heard by-$f-3 && echo "  ok    and is on the PC too" || echo "  FAIL  and is on the PC too"
    done
    # Off to the PC from here on. It must still be off after everything that follows, on the phone itself too.
    pc '{"do":"set","key":"clip_in","value":false}' do >/dev/null; sleep 3
    echo "- And back again"; adb shell 'kill -9 $(pidof com.urujlabs.linkwand)'; gone; back "after its process died" 90; sleep 50; [ "$(on)" = true ] && echo "  ok    and a minute later it is still there" || echo "  FAIL  and a minute later it is still there"; { adb shell pidof com.urujlabs.linkwand; adb shell dumpsys activity services com.urujlabs.linkwand; adb logcat -d -t 4000 | grep -iE "linkwand|uruj|ForegroundService"; } > $out/died.txt 2>&1
    adb install -r out/app.apk >/dev/null 2>&1; gone; back "after an update"
    adb reboot; sleep 5; adb wait-for-device; for i in $(seq 90); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 1; done; adb forward tcp:47111 tcp:47111; back "after the phone restarted, without opening the app" 100; [ "$(ways)" = "false true" ] && echo "  ok    the clipboard is as it was left" || echo "  FAIL  the clipboard is as it was left ($(ways))"; adb shell am start -n com.urujlabs.linkwand/.ui.MainActivity >/dev/null; sleep 6; sees "and the phone says so" "Only from the PC" ways; pc '{"do":"set","key":"clip_in","value":true}' do >/dev/null; sleep 2; sees "and follows" "Both ways" ways2; } | tee -a $out/run.txt
fi
adb logcat -d -b crash > $out/crash.txt || true
[ "${PART:-}" = webcam ] && adb logcat -d | grep -iE "camera|codec|omx|c2\.|graphicbuffer|gralloc" | head -1500 > $out/camera.txt
adb logcat -d | grep -E "E2E|AndroidRuntime|uruj|linkwand|ActivityTaskManager|ForegroundService" | tail -600 > $out/log.txt || true
adb pull /sdcard/Android/data/com.urujlabs.linkwand/files/shots $out/ >/dev/null 2>&1 || true
cp /tmp/pc/log.txt $out/pc.txt || true
grep -q "ALL GOOD" $out/run.txt && ! grep -q "FAIL" $out/run.txt
