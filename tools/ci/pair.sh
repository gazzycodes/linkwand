#!/usr/bin/env bash
# One evening of somebody who moves from Sidekick to LinkWand and types with Thumbolt, our keyboard: all three as people
# download them, with their real signatures, because the keyboard and the app each check the other's. The PC side is the
# pretend one. Files: out/pair/{Sidekick,Thumbolt,LinkWand,LinkWand-before}.apk
set -u
out=$1
. "$(dirname "$0")/common.sh"
SIDEKICK=com.uruj.sidekick
KEYBOARD=com.urujlabs.thumbolt
bad=0

# How often the PC got these words.
times() { fake '{"t":"log"}' | jq --arg w "$1" '[.[] | tostring | select(contains($w))] | length'; }
came_once() {
  same "$2" 1 "$(times "$1")"
}
never_came() { same "$2" 0 "$(times "$1")"; }
arrived() { [ "$(times "$1")" -gt 0 ]; }
shows() { page | grep -qF "$1"; }
installed() { adb shell pm path "$1" | grep -q package; }
copy() { adb shell "CLASSPATH=/data/local/tmp/c.jar app_process / Copy ${1:-}" >/dev/null 2>&1; }
snap() {
  sleep 1
  shot "pair-$1"
}

# The phones the PC knows, and how many of them are connected that weren't known before.
known() { state '[.phones[].id] | tojson'; }
new_ones() { ask '{"do":"state"}' | jq -r --argjson b "$1" '[.phones[] | select(.on) | .id] - $b | length'; }
is_new() { [ "$(new_ones "$1")" = 1 ]; }

# The PC calls one place. Here it's led to the port that this app listens on, which it opens once it has read the code.
# With two of them on a phone the second takes another one.
lead() {
  local port user
  # Asked first: inside the line below, adb would swallow the list that awk is waiting for.
  user=$(user_of "$1" </dev/null)
  port=$(adb shell cat /proc/net/tcp /proc/net/tcp6 </dev/null | tr -d '\r' |
    awk -v u="$user" '$4 == "0A" && $8 == u { split($2, a, ":"); print a[2] }' | head -1)
  [ -n "$port" ] || return 1
  adb forward tcp:47111 tcp:$((16#$port)) >/dev/null
  echo "        $1 listens on $((16#$port))"
}

codes=0
pair() {
  local app=$1 before code link led=0 i
  before=$(known)
  # The emulator keeps a picture it knows by name, so each code gets its own.
  codes=$((codes + 1))
  code=/tmp/pc/code-$codes.png
  ask '{"do":"addrs","list":["127.0.0.1:47111"]}' >/dev/null
  ask '{"do":"pair","on":true}' >/dev/null
  link=$(state .pairing.link)
  [ "$app" = $SIDEKICK ] && link=${link/linkwand:/sidekick:}
  fake "$(jq -nc --arg c "$link" --arg p "$code" '{t:"x",poster:$p,code:$c}')" >/dev/null
  adb emu virtualscene-image wall "$code" >/dev/null
  sleep 3
  adb forward --remove-all
  until_true 8 tap "Scan the code on your PC" || echo "        no button to scan with"
  for i in $(seq 60); do
    [ $led = 1 ] || { lead "$app" && led=1; }
    [ -n "$(state '.pairing.asking.name // empty')" ] && break
    # For a moment the emulator can still show the picture from before. Then the app says that the code is no longer
    # good, and people tap Try again.
    if [ $((i % 6)) = 0 ] && shows "no longer good"; then
      echo "        it was shown the old code and said so; trying again"
      tap "Try again"
    fi
    # Nothing read for this long: the emulator's camera sometimes stands still. A person would open it anew.
    if [ $led = 0 ] && [ $((i % 30)) = 0 ]; then
      echo "        no code read yet; opening the camera anew"
      shot "pair-waiting-$codes-$i"
      adb shell input keyevent 4
      sleep 2
      tap "Scan the code on your PC"
    fi
    sleep 1
  done
  ask '{"do":"answer","yes":true}' >/dev/null
  until_true 30 is_new "$before" && return 0
  echo "        the PC knows $(known), before that $before"
  echo "        $app is user $(user_of "$app"), and these listen:"
  adb shell cat /proc/net/tcp /proc/net/tcp6 | tr -d '\r' | awk '$4 == "0A" { print "        " $2, $8 }'
  return 1
}

allow_basics() {
  local p
  for p in CAMERA POST_NOTIFICATIONS; do adb shell pm grant "$1" android.permission.$p 2>/dev/null; done
}
# The questions after pairing, all put off.
skip_setup() {
  local i
  open_app
  sleep 2
  for i in $(seq 8); do
    shows "Not now" && ! shows "Sidekick can go now" && tap "Not now" || break
    sleep 1
  done
  tap Done
}
# A field to type in, so the keyboard is up and running as it is for people.
typing() {
  adb shell am start -a android.settings.APP_SEARCH_SETTINGS >/dev/null 2>&1
  sleep 3
  until_true 8 tap "Search settings"
  sleep 2
}
use_keyboard() {
  adb shell ime enable $KEYBOARD/.ime.KeyboardService >/dev/null
  adb shell ime set $KEYBOARD/.ime.KeyboardService >/dev/null
  [ "$(adb shell settings get secure default_input_method | tr -d '\r')" = $KEYBOARD/.ime.KeyboardService ]
}
# Android shows the clipboard only to the app in front and to the keyboard, so it's pasted into the field, as a person
# would.
pasted() {
  adb shell input keyevent 279
  sleep 1
  shows "$1"
}
from_pc() {
  fake "{\"t\":\"text\",\"text\":\"$1\"}" >/dev/null
  sleep 2
  until_true 5 pasted "$1"
  say $? "a copy on the PC can be pasted on the phone"
  sleep 5
  never_came "$1" "and the keyboard doesn't send it back"
}
# Copies to the PC off and on again: $1 to $2 are the words copied meanwhile and afterwards.
off_and_on() {
  set_to clip_in false
  sleep 2
  copy "$1"
  sleep 6
  never_came "$1" "with copies to the PC switched off they don't go"
  set_to clip_in true
  sleep 3
  copy "$2"
  until_true 12 arrived "$2"
  say $? "switched on again, they do"
  never_came "$1" "and the one in between isn't sent later"
}

echo "- Sidekick and the PC"
adb root >/dev/null 2>&1
sleep 3
adb wait-for-device
adb push out/copy.dex /data/local/tmp/c.jar >/dev/null
adb logcat -c
for f in Sidekick Thumbolt LinkWand LinkWand-before; do
  [ -s "out/pair/$f.apk" ] || {
    fail "the real $f is here"
    exit 1
  }
done
adb install -r out/pair/Sidekick.apk >/dev/null
adb install -r out/pair/Thumbolt.apk >/dev/null
for p in $SIDEKICK $KEYBOARD; do
  installed "$p"
  say $? "$p is on the phone" "$(version "$p")"
done
until_true 20 use_keyboard
say $? "Thumbolt is the phone's keyboard"
allow_basics $SIDEKICK
open_app $SIDEKICK
sleep 4
pair $SIDEKICK
say $? "Sidekick is paired"
snap 1-sidekick
typing
snap 2-typing
adb shell dumpsys input_method | grep -q "mBound.*=true\|mInputShown=true\|mHaveConnection=true"
say $? "the keyboard is running"

echo "- LinkWand is installed, not paired yet"
adb install -r out/pair/LinkWand.apk >/dev/null
allow_basics $APP
open_app
until_true 12 shows "Pair LinkWand before you remove Sidekick"
say $? "it says that pairing comes first"
shows "copies from your keyboard"
say $? "and that the keyboard's copies wait for it"
snap 3-not-paired
typing
copy words-one
sleep 8
never_came words-one "until then a copy stays on the phone, as it says"

echo "- Paired"
open_app
sleep 2
pair $APP
say $? "LinkWand is paired"
skip_setup
until_true 12 shows "Sidekick can go now"
say $? "it says that Sidekick can go now"
snap 4-paired
typing
copy words-two
until_true 12 arrived words-two
say $? "a copy reaches the PC by itself"
sleep 4
came_once words-two "once"
never_came words-one "and the one from before stays where it was"
from_pc from-the-pc
snap 5-pasted

echo "- Sidekick goes"
open_app
sleep 2
until_true 8 tap "Remove it"
sleep 3
snap 6-remove
until_true 8 tap "(Uninstall|UNINSTALL)"
sleep 2
until_true 4 tap OK
sleep 3
! installed $SIDEKICK
say $? "it's gone, by the button in LinkWand"
open_app
sleep 3
! shows Sidekick
say $? "and nothing speaks of it any more"
snap 7-gone
typing
copy words-three
until_true 12 arrived words-three
say $? "copies go on reaching the PC"
off_and_on words-four words-five

echo "- The version before this one, for somebody who has only LinkWand and Thumbolt"
adb uninstall $APP >/dev/null
for id in $(known | jq -r '.[]'); do ask "$(jq -nc --arg i "$id" '{do:"unpair",id:$i}')" >/dev/null; done
adb install out/pair/LinkWand-before.apk >/dev/null
was=$(version $APP)
[ -n "$was" ]
say $? "it is on the phone" "$was"
allow_basics $APP
open_app
sleep 4
pair $APP
say $? "it is paired"
skip_setup
typing
copy thumb-one
until_true 12 arrived thumb-one
say $? "a copy reaches the PC"
paired=$(known)

echo "- This version over it"
adb install -r out/pair/LinkWand.apk >/dev/null
[ "$(version $APP)" != "$was" ]
say $? "it goes over the one before" "$was, now $(version $APP)"
one_is_on() { [ "$(state '[.phones[] | select(.on)] | length')" = 1 ]; }
until_true 90 one_is_on && [ "$(known)" = "$paired" ]
say $? "the link is back by itself, with no new code"
typing
snap 8-updated
copy thumb-two
until_true 12 arrived thumb-two
say $? "a copy reaches the PC by itself"
sleep 4
came_once thumb-two "once"
came_once thumb-one "and the one from before isn't sent again"
from_pc to-thumbolt
snap 9-pasted
off_and_on thumb-three thumb-four

! adb logcat -d -b crash | grep -E "uruj"
say $? "nothing crashed"
[ $bad = 0 ]
