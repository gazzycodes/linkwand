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
adb logcat -d -b crash > $out/crash.txt || true
adb logcat -d | grep -E "E2E|AndroidRuntime|uruj|sidekick|ActivityTaskManager|ForegroundService" | tail -600 > $out/log.txt || true
adb pull /sdcard/Android/data/com.uruj.sidekick/files/shots $out/ >/dev/null 2>&1 || true
cp /tmp/pc/log.txt $out/pc.txt || true
grep -q "ALL GOOD" $out/run.txt
