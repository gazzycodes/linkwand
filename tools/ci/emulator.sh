#!/usr/bin/env bash
# Installs the finished build on the emulator, uses it, and gathers pictures and the report.
set -u
api=$1; out=ci-out; mkdir -p $out
adb wait-for-device; adb shell svc power stayon true; adb shell input keyevent 82
# A slow machine makes the phone's own apps time out while it starts; their boxes would cover the test.
adb shell settings put global hide_error_dialogs 1; adb shell settings put secure anr_show_background 0; sleep 20; adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1; adb shell input keyevent 3; sleep 3
adb install -r out/app.apk && adb install -r out/test.apk || exit 1
# The PC side calls the phone, and this is the way in.
adb forward tcp:47111 tcp:47111; adb logcat -c || true; adb logcat -G 8M || true
timeout 1500 adb shell am instrument -w ${ONLY:+-e only "'$ONLY'"} com.uruj.sidekick.test/com.uruj.sidekick.E2e | tee $out/run.txt
if [ -z "${ONLY:-}" ]; then
  # Does the link come back by itself? After the process dies, after an update, and after the phone restarts.
  on() { curl -s -d '{"do":"state"}' http://127.0.0.1:47180/do | jq -r '.phones[0].on'; }; back() { for i in $(seq ${2:-45}); do [ "$(on)" = true ] && { echo "  ok    $1  ($i s)"; return; }; sleep 1; done; echo "  FAIL  $1"; }
  gone() { for i in $(seq 20); do [ "$(on)" != true ] && return; sleep 1; done; }
  pc() { curl -s -d "$1" http://127.0.0.1:47180/$2; }; tapon() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; b=$(adb shell cat /sdcard/u.xml | grep -o "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o '\[[0-9,]*\]\[[0-9,]*\]' | tr '[],' '   '); [ -n "$b" ] && set -- $b && adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); }
  { echo "- Pairing by camera"; adb shell pm grant com.uruj.sidekick android.permission.CAMERA; pc '{"do":"pair","on":true}' do >/dev/null; link=$(pc '{"do":"state"}' do | jq -r .pairing.link); pc "$(jq -nc --arg c "$link" '{t:"x",poster:"/tmp/pc/code.png",code:$c}')" fake >/dev/null; adb emu virtualscene-image wall /tmp/pc/code.png
    adb shell am start -n com.uruj.sidekick/.ui.MainActivity >/dev/null; sleep 3; tapon "Scan the code on your PC"; for i in $(seq 25); do [ "$(pc '{"do":"state"}' do | jq -r '.pairing.asking.name // empty')" ] && break; sleep 1; done; adb exec-out screencap -p > $out/shots-code.png; [ $i -lt 25 ] && echo "  ok    the camera read the code  ($i s)" || { echo "  FAIL  the camera read the code"; adb shell "am start -a android.intent.action.VIEW -d '$(pc '{"do":"state"}' do | jq -r .pairing.link)' com.uruj.sidekick" >/dev/null; sleep 2; tapon Pair; sleep 6; }; pc '{"do":"answer","yes":true}' do >/dev/null; back "paired by camera"; adb emu virtualscene-image wall /tmp/pc/monitor.png
    echo "- Coming back"; adb shell input keyevent 3
    # Turning the phone in the hand: flat, leaning back, flat again. Only later changes count, so the start doesn't.
    sees() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | grep -q "$2" && echo "  ok    $1" || echo "  FAIL  $1"; adb exec-out screencap -p > $out/shots-$3.png; }
    adb emu sensor set acceleration 0:0.5:9.7 >/dev/null; adb shell am start -n com.uruj.sidekick/.ui.MainActivity -a open.control --es page control >/dev/null; sleep 4; sees "lying flat, the trackpad" "Change these buttons" flat
    adb emu sensor set acceleration 0:6.2:7.5 >/dev/null; sleep 3; sees "leaning back, the remote" '"Previous"' lean; adb emu sensor set acceleration 0:0.5:9.7 >/dev/null; sleep 3; sees "flat again, the trackpad" "Change these buttons" flat2; adb shell input keyevent 3
    adb root >/dev/null 2>&1; sleep 3; adb wait-for-device; adb forward tcp:47111 tcp:47111; adb shell 'kill -9 $(pidof com.uruj.sidekick)'; gone; back "after its process died" 90
    adb install -r out/app.apk >/dev/null 2>&1; gone; back "after an update"
    adb reboot; sleep 5; adb wait-for-device; for i in $(seq 90); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 1; done; adb forward tcp:47111 tcp:47111; back "after the phone restarted, without opening the app" 100; } | tee -a $out/run.txt
fi
adb logcat -d -b crash > $out/crash.txt || true
adb logcat -d | grep -E "E2E|AndroidRuntime|uruj|sidekick|ActivityTaskManager|ForegroundService" | tail -600 > $out/log.txt || true
adb pull /sdcard/Android/data/com.uruj.sidekick/files/shots $out/ >/dev/null 2>&1 || true
cp /tmp/pc/log.txt $out/pc.txt || true
grep -q "ALL GOOD" $out/run.txt && ! grep -q "FAIL" $out/run.txt
