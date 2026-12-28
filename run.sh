mkdir -p shots; P=com.castle.sefirah; X="timeout 25 adb"
ms(){ date +%s%3N; }
shot(){ $X exec-out screencap -p > shots/$1.png; timeout 10 import -window root -crop 1280x800+0+0 +repage shots/$1-pc.png; }
texts(){ $X shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; $X exec-out cat /sdcard/u.xml | grep -oE 'text="[^"]+"[^>]*bounds="[^"]*"' | sed -E 's/" .*bounds=/" /' | head -40; }
tap(){ $X shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; b=$($X exec-out cat /sdcard/u.xml | grep -oE "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -oE '[0-9]+' | tail -4 | tr '\n' ' '); set -- $b; [ -n "$4" ] && $X shell input tap $((($1+$3)/2)) $((($2+$4)/2)); sleep 2; }
export DISPLAY=:9; Xvfb :9 -screen 0 1280x800x24 >/dev/null 2>&1 & sleep 2; openbox >/dev/null 2>&1 &
eval $(dbus-launch --sh-syntax); dunst >/dev/null 2>&1 &
(dbus-monitor --profile "interface='org.freedesktop.Notifications',member='Notify'" ; ) > notify.txt 2>&1 &
(timeout 400 dbus-monitor "interface='org.freedesktop.Notifications',member='Notify'" | while IFS= read -r l; do echo "$(ms) $l"; done) > notify2.txt 2>/dev/null &
python3 udp.py > udp.txt 2>&1 &
sleep 25; chmod +x dl/*.AppImage; T0=$(ms); (./dl/*.AppImage > shots/desktop.log 2>&1 &)
$X shell settings put global hide_error_dialogs 1; $X shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null; $X install dl/*.apk; for p in POST_NOTIFICATIONS READ_CONTACTS READ_SMS SEND_SMS RECEIVE_SMS READ_PHONE_STATE READ_CALL_LOG BLUETOOTH_CONNECT BLUETOOTH_SCAN; do $X shell pm grant $P android.permission.$p 2>/dev/null; done
$X shell cmd notification allow_listener $P/sefirah.notification.NotificationListener
$X shell cmd deviceidle whitelist +$P >/dev/null
$X shell am start -W -n $($X shell cmd package resolve-activity --brief $P | tail -1) >/dev/null; sleep 5
tap Next; tap Next; tap Finish; sleep 3; echo "--- after setup"; tap Wait; texts; shot b1
for i in $(seq 20); do grep -q serverPort\\\|port udp.txt && break; sleep 2; done; echo "--- udp"; cat udp.txt | head -4; ss -lntu | grep -E ':51[4-6][0-9]'
echo "--- pairing"
W=$(xdotool search --name "Sefirah" | tail -1); xdotool windowsize $W 1280 800 windowmove $W 0 0 windowactivate $W
pc(){ timeout 10 import -window root -crop 1280x800+0+0 +repage /tmp/p.png; convert /tmp/p.png -resize 200% /tmp/q.png; at=$(timeout 40 tesseract /tmp/q.png - --psm 11 tsv 2>/dev/null | awk -F'\t' -v w="$1" '$12==w{printf "%d %d\n",($7+$9/2)/2,($8+$10/2)/2}' | tail -1); echo "$1 at $at"; [ -n "$at" ] && xdotool mousemove $at click 1; sleep 3; }
pc started; tap "Add Device"; sleep 4; texts; shot b2
tap runner; T1=$(ms); shot b3; pc Accept; pc Connect; shot b3b; sleep 4; shot b4; texts
for n in 1 2 3; do t=$(ms); $X shell "cmd notification post -S messaging --conversation Test --message Ann:hello$n tag$n body$n" >/dev/null; echo "posted hello$n $t"; sleep 5; done
$X shell dumpsys battery set level 37; sleep 5; shot b5; $X shell dumpsys battery set level 36; sleep 3; shot b6
echo "--- notify"; grep -E "hello|Notify|string" notify2.txt | tail -60
echo "--- mem"; ps -eo rss,args | grep -i [s]efirah | head -5; tail -40 shots/desktop.log
find ~/.local/share ~/.config -iname '*sefirah*.log' 2>/dev/null | head; tail -60 $(find ~/.local/share -path '*efirah*' -name '*.log' 2>/dev/null | head -1) 2>/dev/null
$X logcat -d -t 400 | grep -iE "sefirah" | tail -40
pkill -f AppImage; pkill -f Sefirah; pkill Xvfb; pkill dunst; pkill dbus-monitor; pkill -f udp.py; exit 0
