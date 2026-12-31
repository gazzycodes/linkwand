#!/usr/bin/env bash
# After everything was used once: pairing with the camera, how the phone is held, the keyboard's copies, and whether the
# link comes back by itself after the app's process dies, after an update and after the phone restarts.
# usage: again.sh <Android version> <folder for pictures and reports>
set -u
api=$1
out=$2
. "$(dirname "$0")/common.sh"

on() { [ "$(state '.phones[0].on')" = true ]; }
off() { ! on; }
back() {
  local t=$SECONDS
  if until_true "${2:-45}" on; then ok "$1" "$((SECONDS - t)) s"; else fail "$1"; fi
}
# Just after a start Android can be too busy to read the screen out, so it's asked up to three times.
reads() { page | grep -q "$1"; }
sees() {
  until_true 3 reads "$2"
  say $? "$1"
  shot "$3"
}
asked() { [ -n "$(state '.pairing.asking.name // empty')" ]; }

echo "- Pairing by camera"
adb shell pm grant $APP android.permission.CAMERA
ask '{"do":"pair","on":true}' >/dev/null
fake "$(jq -nc --arg c "$(state .pairing.link)" '{t:"x",poster:"/tmp/pc/code.png",code:$c}')" >/dev/null
adb emu virtualscene-image wall /tmp/pc/code.png
open_app
sleep 3
tap "Scan the code on your PC"
until_true 25 asked
r=$?
shot code
say $r "the camera read the code"
if [ $r != 0 ]; then
  # The rest needs a paired phone, so it gets the code as a link.
  adb shell "am start -a android.intent.action.VIEW -d '$(state .pairing.link)' $APP" >/dev/null
  sleep 2
  tap Pair
  sleep 6
fi
ask '{"do":"answer","yes":true}' >/dev/null
back "paired by camera"
adb emu virtualscene-image wall /tmp/pc/monitor.png

echo "- How it's held"
# Turning the phone in the hand: flat, leaning back, flat again. This emulator reckons gravity from all its sensors, and
# as none tells of a turn, it takes a while to believe it, unlike a phone that is really laid down. So it gets longer,
# and what it said is kept.
hold() { adb emu sensor set acceleration "$1" >/dev/null; }
gravity() {
  adb shell dumpsys sensorservice 2>/dev/null | grep -A11 -i "gravity.*last" | grep "ts=" >>/tmp/gravity.txt || true
}
adb shell input keyevent 3
hold 0:0.5:9.7
adb shell am start -n $SCREEN -a open.control --es page control >/dev/null
sleep 4
sees "lying flat, the trackpad" '"More"' flat
hold 0:6.2:7.5
sleep 3
sees "leaning back, the remote" '"Previous"' lean
rm -f /tmp/gravity.txt
gravity
hold 0:0.5:9.7
for i in $(seq 40); do
  gravity
  sleep .3
done
sees "flat again, the trackpad" '"More"' flat2
echo "        gravity: $(sort -u /tmp/gravity.txt | sed 's/.*ts=\([0-9.]*\).*) */\1 /; s/,//g' | sort -n -u |
  awk 'NR % 3 == 1 { printf "%s;", $0 }')"
adb shell input keyevent 3

echo "- The keyboard's copies"
adb root >/dev/null 2>&1
sleep 3
adb wait-for-device
adb forward tcp:47111 tcp:47111
back "the link is back after adb started anew" 60
adb shell "content call --uri content://$APP.bridge --method there" 2>&1 | grep -q "not for this app"
say $? "a stranger is turned away"
# The published keyboard is installed, so its real signature is checked. The words come from here, in its name. That way
# of speaking in another app's name needs Android 12.
if [ "$api" -ge 31 ]; then
  heard() { fake '{"t":"log"}' | grep -q "$1"; }
  knock() {
    adb shell "CLASSPATH=/data/local/tmp/k.jar app_process / Keyboard $uid $keyboard $1 '${2:-}'" 2>&1 |
      tr -d '\r' | tail -1
  }
  keyboard=com.urujlabs.thumbolt
  [ -s out/thumbolt.apk ]
  say $? "the published keyboard is here"
  adb install -r out/thumbolt.apk >/dev/null
  adb push out/keyboard.dex /data/local/tmp/k.jar >/dev/null
  uid=$(user_of $keyboard)
  echo "        $keyboard, $(version $keyboard)"
  same "it is told that a PC is there" "there=true" "$(knock there | grep -o 'there=[a-z]*')"
  same "its copy is taken" "sent=true" "$(knock copied by-keyboard-1)"
  until_true 5 heard by-keyboard-1
  say $? "and is on the PC"
  set_to clip_in false
  sleep 2
  same "with copies to the PC off it isn't" "sent=false" "$(knock copied by-keyboard-2)"
  set_to clip_in true
  sleep 3
  ! until_true 4 heard by-keyboard-2
  say $? "nor later"
  same "on again, the next one is" "sent=true" "$(knock copied by-keyboard-3)"
  until_true 5 heard by-keyboard-3
  say $? "and is on the PC too"
fi

echo "- And back again"
# Off to the PC from here on. It must still be off after everything that follows, on the phone itself too.
set_to clip_in false
sleep 3
adb shell "kill -9 \$(pidof $APP)"
until_true 20 off
back "after its process died" 90
sleep 50
on
say $? "and a minute later it is still there"
{
  adb shell pidof $APP
  adb shell dumpsys activity services $APP
  adb logcat -d -t 4000 | grep -iE "linkwand|uruj|ForegroundService"
} >"$out/died.txt" 2>&1

adb install -r out/app.apk >/dev/null 2>&1
until_true 20 off
back "after an update"

started() { [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; }
adb reboot
sleep 5
adb wait-for-device
until_true 90 started
adb forward tcp:47111 tcp:47111
back "after the phone restarted, without opening the app" 100
same "the clipboard is as it was left" "false true" "$(state '"\(.settings.clip_in) \(.settings.clip_out)"')"
open_app
sleep 6
sees "and the phone says so" "Only from the PC" ways
set_to clip_in true
sleep 2
sees "and follows" "Both ways" ways2
