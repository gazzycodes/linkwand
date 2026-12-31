#!/usr/bin/env bash
# One evening of somebody who moves from Sidekick to LinkWand and uses our keyboard: all three as people download them, with their real
# signatures, because the keyboard and the app each check the other's. The PC side is the pretend one.
set -u
out=$1; L=com.urujlabs.linkwand; S=com.uruj.sidekick; K=com.uruj.keyboard; bad=0
say() { if [ "$1" = 0 ]; then echo "  ok    $2  (${3:-})"; else bad=$((bad + 1)); echo "  FAIL  $2  (${3:-})"; fi; }
pc() { curl -s -m 10 -d "$1" http://127.0.0.1:47180/$2; }; log() { pc '{"t":"log"}' fake; }; times() { log | jq --arg w "$1" '[.[] | tostring | select(contains($w))] | length'; }
shot() { sleep 1; adb exec-out screencap -p > $out/shots-pair-$1.png; }
page() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml; }
has() { for i in $(seq ${2:-12}); do page | grep -qF "$1" && return 0; sleep 1; done; return 1; }
tapon() { local b; for i in $(seq 8); do b=$(page | grep -oE "(text|content-desc)=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o '\[[0-9,]*\]\[[0-9,]*\]' | tr '[],' '   '); [ -n "$b" ] && set -- $b && adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)) && return 0; sleep 1; done; return 1; }
copy() { adb shell "CLASSPATH=/data/local/tmp/c.jar app_process / Copy ${1:-}" 2>&1 | tr -d '\r' | tail -1; }
comes() { for i in $(seq 24); do [ "$(times "$1")" -gt 0 ] && return 0; sleep .5; done; return 1; }
# The phones the PC knows, and those of them that are connected.
known() { pc '{"do":"state"}' do | jq -c '[.phones[].id]'; }; came() { pc '{"do":"state"}' do | jq -r --argjson b "$1" '[.phones[] | select(.on) | .id] - $b | length'; }
# The PC calls one place; here it's led to the port that this app listens on, which it opens once it has read the code. With two of them on a phone the second takes another one.
lead() { local u p; u=$(adb shell dumpsys package $1 | grep -oE "(userId|appId)=[0-9]+" | head -1 | cut -d= -f2); p=$(adb shell cat /proc/net/tcp /proc/net/tcp6 | tr -d '\r' | awk -v u=$u '$4 == "0A" && $8 == u { split($2, a, ":"); print a[2] }' | head -1); [ -n "$p" ] || return 1; adb forward tcp:47111 tcp:$((16#$p)) >/dev/null; echo "        $1 listens on $((16#$p))"; }
codes=0; pair() { local before; before=$(known); codes=$((codes + 1)); pc '{"do":"addrs","list":["127.0.0.1:47111"]}' do >/dev/null; pc '{"do":"pair","on":true}' do >/dev/null; link=$(pc '{"do":"state"}' do | jq -r .pairing.link); [ $1 = $S ] && link=${link/linkwand:/sidekick:}; # The emulator keeps a picture it knows by name, so each code gets its own.
  pc "$(jq -nc --arg c "$link" --arg p "/tmp/pc/code-$codes.png" '{t:"x",poster:$p,code:$c}')" fake >/dev/null; adb emu virtualscene-image wall /tmp/pc/code-$codes.png >/dev/null; sleep 3
  adb forward --remove-all; led=0; tapon "Scan the code on your PC" || echo "        no button to scan with"; for i in $(seq 40); do [ $led = 1 ] || { lead $1 && led=1; }; [ -n "$(pc '{"do":"state"}' do | jq -r '.pairing.asking.name // empty')" ] && break
    # For a moment the emulator can still show the picture from before. Then the app says that the code is no longer good, and people tap Try again.
    [ $((i % 6)) = 0 ] && page | grep -qF "no longer good" && { echo "        it was shown the old code and said so; trying again"; tapon "Try again"; }; sleep 1; done; pc '{"do":"answer","yes":true}' do >/dev/null; for i in $(seq 30); do [ "$(came "$before")" = 1 ] && return 0; sleep 1; done; echo "        the PC knows $(known), before that $before"; return 1; }
give() { for p in CAMERA POST_NOTIFICATIONS; do adb shell pm grant $1 android.permission.$p 2>/dev/null; done; }
# A field to type in, so the keyboard is up and running as it is for people.
typing() { adb shell am start -a android.settings.APP_SEARCH_SETTINGS >/dev/null 2>&1; sleep 3; tapon "Search settings" >/dev/null; sleep 2; }

echo "- Sidekick, the keyboard and the PC"; adb root >/dev/null 2>&1; sleep 3; adb wait-for-device; adb push out/copy.dex /data/local/tmp/c.jar >/dev/null; adb logcat -c
for f in Sidekick keyboard LinkWand LinkWand-before thumbolt; do [ -s out/pair/$f.apk ] || { say 1 "the real $f is here"; exit 1; }; done
adb install -r out/pair/Sidekick.apk >/dev/null; adb install -r out/pair/keyboard.apk >/dev/null; for p in $S $K; do say $(adb shell pm path $p | grep -q package; echo $?) "$p is on the phone" "$(adb shell dumpsys package $p | grep -oE 'versionName=[^ ]*' | head -1)"; done
for i in $(seq 10); do adb shell ime enable $K/.ime.KeyboardService >/dev/null; adb shell ime set $K/.ime.KeyboardService >/dev/null; kb=$(adb shell settings get secure default_input_method | tr -d '\r'); [ "$kb" = $K/.ime.KeyboardService ] && break; sleep 2; done; say $([ "$kb" = $K/.ime.KeyboardService ]; echo $?) "it is the phone's keyboard" "$kb"
give $S; adb shell am start -n $S/.ui.MainActivity >/dev/null; sleep 4; pair $S; say $? "Sidekick is paired"; shot 1-sidekick
typing; shot 2-typing; say $(adb shell dumpsys input_method | grep -q "mBound.*=true\|mInputShown=true\|mHaveConnection=true"; echo $?) "the keyboard is running"
copy words-one >/dev/null; comes words-one; say $? "a copy reaches the PC by itself, through Sidekick"

echo "- LinkWand is installed, not paired yet"; adb install -r out/pair/LinkWand.apk >/dev/null; give $L; adb shell am start -n $L/.ui.MainActivity >/dev/null; has "Pair LinkWand before you remove Sidekick"; say $? "it says that pairing comes first"; has "copies from your keyboard" 3; say $? "and that the keyboard's copies wait for it"; shot 3-not-paired
typing; copy words-two >/dev/null; sleep 8; say $([ "$(times words-two)" = 0 ]; echo $?) "until then a copy stays on the phone, as it says" "$(times words-two) times"

echo "- Paired"; adb shell am start -n $L/.ui.MainActivity >/dev/null; sleep 2; pair $L; say $? "LinkWand is paired"; adb shell am start -n $L/.ui.MainActivity >/dev/null; sleep 2; for i in 1 2 3 4 5 6 7 8; do page | grep -qF "Not now" && ! page | grep -qF "Sidekick can go now" && tapon "Not now" || break; sleep 1; done; tapon Done; has "Sidekick can go now"; say $? "it says that Sidekick can go now"; shot 4-paired
typing; copy words-three >/dev/null; comes words-three; say $? "a copy reaches the PC through LinkWand"; sleep 4; say $([ "$(times words-three)" = 1 ]; echo $?) "once" "$(times words-three) times"; say $([ "$(times words-two)" = 0 ]; echo $?) "and the one from before stays where it was"
# Android shows the clipboard only to the app in front and to the keyboard, so it's pasted into the field, as a person would.
pc '{"t":"text","text":"from-the-pc"}' fake >/dev/null; r=1; for i in 1 2 3 4 5; do sleep 2; adb shell input keyevent 279; sleep 1; page | grep -qF "from-the-pc" && { r=0; break; }; done; say $r "a copy on the PC can be pasted on the phone"; shot 4-pasted; sleep 5; say $([ "$(times from-the-pc)" = 0 ]; echo $?) "and the keyboard doesn't send it back" "$(times from-the-pc) times"

echo "- Sidekick goes"; adb shell am start -n $L/.ui.MainActivity >/dev/null; sleep 2; tapon "Remove it"; sleep 3; shot 5-remove; tapon "(Uninstall|UNINSTALL)"; sleep 2; tapon OK; for i in $(seq 15); do adb shell pm path $S | grep -q package || break; sleep 1; done; adb shell pm path $S | grep -q package; say $([ $? != 0 ]; echo $?) "it's gone, by the button in LinkWand"
adb shell am start -n $L/.ui.MainActivity >/dev/null; sleep 3; page | grep -qF "Sidekick"; say $([ $? != 0 ]; echo $?) "and nothing speaks of it any more"; shot 6-gone
typing; copy words-four >/dev/null; comes words-four; say $? "copies go on reaching the PC"
pc '{"do":"set","key":"clip_in","value":false}' do >/dev/null; sleep 2; copy words-five >/dev/null; sleep 6; say $([ "$(times words-five)" = 0 ]; echo $?) "with copies to the PC switched off they don't" "$(times words-five) times"; pc '{"do":"set","key":"clip_in","value":true}' do >/dev/null; sleep 3; copy words-six >/dev/null; comes words-six; r=$?; say $r "switched on again, they do"
# When not: is it only late, only the first one, or does it stay that way?
[ $r = 0 ] || { echo "        the PC says $(pc '{"do":"state"}' do | jq -c '[.settings.clip_in, .settings.clip_out, (.phones[] | [.name, .on])]')"; for w in seven eight; do copy words-$w >/dev/null; sleep 12; echo "        words-six $(times words-six) times, words-$w $(times words-$w) times"; done; adb shell am start -n $L/.ui.MainActivity >/dev/null; shot 7-again; typing; copy words-nine >/dev/null; sleep 6; echo "        after the app was opened: words-nine $(times words-nine) times"; }
say $([ "$(times words-five)" = 0 ]; echo $?) "and the one in between isn't sent later"
# Whoever already has LinkWand and the keyboard under its new name, Thumbolt, puts this version over the one before.
T=com.urujlabs.thumbolt; echo "- Thumbolt, and LinkWand as it was before"; adb uninstall $L >/dev/null; for i in $(known | jq -r '.[]'); do pc "$(jq -nc --arg i $i '{do:"unpair",id:$i}')" do >/dev/null; done; adb install out/pair/LinkWand-before.apk >/dev/null; adb install -r out/pair/thumbolt.apk >/dev/null
v() { adb shell dumpsys package $1 | grep -oE 'versionName=[^ ]*' | head -1 | tr -d '\r'; }; was=$(v $L); say $([ -n "$was" ] && [ -n "$(v $T)" ]; echo $?) "both are on the phone, beside the keyboard's first version" "LinkWand $was, Thumbolt $(v $T)"
for i in $(seq 10); do adb shell ime enable $T/.ime.KeyboardService >/dev/null; adb shell ime set $T/.ime.KeyboardService >/dev/null; kb=$(adb shell settings get secure default_input_method | tr -d '\r'); [ "$kb" = $T/.ime.KeyboardService ] && break; sleep 2; done; say $([ "$kb" = $T/.ime.KeyboardService ]; echo $?) "Thumbolt is the phone's keyboard" "$kb"
give $L; adb shell am start -n $L/.ui.MainActivity >/dev/null; sleep 4; pair $L; say $? "LinkWand is paired"; adb shell am start -n $L/.ui.MainActivity >/dev/null; sleep 2; for i in 1 2 3 4 5 6 7 8; do page | grep -qF "Not now" && tapon "Not now" || break; sleep 1; done; tapon Done
typing; copy thumb-one >/dev/null; comes thumb-one; say $? "a copy reaches the PC"; id=$(known)

echo "- This version over it"; adb install -r out/pair/LinkWand.apk >/dev/null; say $([ "$(v $L)" != "$was" ]; echo $?) "it goes over the one before" "$was, now $(v $L)"; r=1; for i in $(seq 90); do [ "$(pc '{"do":"state"}' do | jq -r '[.phones[] | select(.on)] | length')" = 1 ] && { r=0; break; }; sleep 1; done; say $([ $r = 0 ] && [ "$(known)" = "$id" ]; echo $?) "the link is back by itself, with no new code" "$i s"
typing; shot 8-thumbolt; copy thumb-two >/dev/null; comes thumb-two; say $? "a copy reaches the PC by itself"; sleep 4; say $([ "$(times thumb-two)" = 1 ]; echo $?) "once" "$(times thumb-two) times"; say $([ "$(times thumb-one)" = 1 ]; echo $?) "and the one from before isn't sent again" "$(times thumb-one) times"
pc '{"t":"text","text":"to-thumbolt"}' fake >/dev/null; r=1; for i in 1 2 3 4 5; do sleep 2; adb shell input keyevent 279; sleep 1; page | grep -qF "to-thumbolt" && { r=0; break; }; done; say $r "a copy on the PC can be pasted on the phone"; shot 9-pasted; sleep 5; say $([ "$(times to-thumbolt)" = 0 ]; echo $?) "and Thumbolt doesn't send it back" "$(times to-thumbolt) times"
pc '{"do":"set","key":"clip_in","value":false}' do >/dev/null; sleep 2; copy thumb-three >/dev/null; sleep 6; say $([ "$(times thumb-three)" = 0 ]; echo $?) "with copies to the PC switched off they don't go" "$(times thumb-three) times"; pc '{"do":"set","key":"clip_in","value":true}' do >/dev/null; sleep 3; copy thumb-four >/dev/null; comes thumb-four; say $? "switched on again, they do"; say $([ "$(times thumb-three)" = 0 ]; echo $?) "and the one in between isn't sent later"
adb uninstall $K >/dev/null; typing; copy thumb-five >/dev/null; comes thumb-five; say $? "with the keyboard's first version gone, copies go on"
adb logcat -d -b crash | grep -E "uruj" ; say $([ $? != 0 ]; echo $?) "nothing crashed"; [ $bad = 0 ]
