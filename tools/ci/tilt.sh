#!/usr/bin/env bash
# Tips the phone while its camera is live, and looks at what the PC makes of it. Then the recorded stream is checked.
set -u
out=ci-out
pc() { curl -s -d "$1" http://127.0.0.1:47180/do; }
cam() { pc '{"do":"cam:state"}' | jq -r "$1"; }
is() {
  for _ in $(seq "${4:-40}"); do
    [ "$(cam "$2")" = "$3" ] && {
      echo "  ok    $1"; return
    }
    sleep .25
  done
  echo "  FAIL  $1  ($(cam "$2"))"
}
hold() { adb emu sensor set acceleration "$1" >/dev/null; }
save() { pc "$(jq -nc --arg f "$PWD/$out/pc-$1.png" '{do:"cam:show",v:{save:$f}}')" >/dev/null; }
# Upright the phone films 4:3, so shoulders fit, and on its side it films wide.
shape() { is "$1 it films $2" '.about | if .w * 3 == .h * 4 then "4:3" elif .w * 9 == .h * 16 then "16:9" else "\(.w)x\(.h)" end' "$2"; }
echo "- Tilting"
pc '{"do":"cam:show","v":{"watch":["Meetings"]}}' >/dev/null
pc '{"do":"cam:look","id":"natural"}' >/dev/null
hold 9.7:0.4:0.6
# As the app's own notification would. Only the app itself may, or whoever owns the whole phone, like here.
adb shell su 0 am start -n com.urujlabs.linkwand/.ui.Inside -a open.webcam.live --es page webcam.live
is "live again after a new start" .flows true 100
sleep 3
save side
is "on its side it shows the face" .scene face
shape "on its side" 16:9
hold 3.0:0.4:9.2
t=$(date +%s%N)
is "tipped over, the picture cuts to the desk" .scene desk
echo "        after $((($(date +%s%N) - t) / 1000000)) ms"
sleep 2
save desk
adb exec-out screencap -p >$out/shots-tilt-desk.png
hold 6.6:0.4:7.2
sleep 1.5
is "half way back it stays" .scene desk
hold 9.7:0.4:0.6
is "back up, the face" .scene face
pc '{"do":"cam:set","patch":{"tilt":false}}' >/dev/null
hold 3.0:0.4:9.2
sleep 2
is "switched off, tilting does nothing" .scene face
pc '{"do":"cam:set","patch":{"tilt":true}}' >/dev/null
hold 9.7:0.4:0.6
for w in "0.4:9.7:0.6 upright" "-9.7:0.4:0.6 other-side"; do
  set -- $w
  hold "$1"
  sleep 3
  save "$2"
  case $2 in upright)
    shape upright 4:3
    adb exec-out screencap -p >$out/shots-tilt-upright.png
    ;;
  *) shape "on its other side" 16:9 ;; esac
  is "and the picture goes on" .flows true
done
hold 0:9.77:0.81
sleep 2
# Now the phone really turns in its pretend room, so what the PC shows has to stay upright each time.
for w in left head right upright2; do
  adb emu rotate >/dev/null
  sleep 5
  save "turned-$w"
  echo "        $w: $(cam '.about | "\(.w)x\(.h)"')"
done
pc '{"do":"cam:stop"}' >/dev/null
is "stopped" .live null
# Android ended the app meanwhile, and somebody goes back to it from the list of the last apps. That opens it, and
# nothing more.
adb shell input keyevent 3
sleep 2
adb shell 'su 0 kill -9 $(pidof com.urujlabs.linkwand)'
sleep 3
adb shell input keyevent 187
sleep 3
adb exec-out screencap -p >$out/shots-tilt-recents.png
adb shell input tap $(adb shell wm size | tr -d '\r' | sed 's/.* \([0-9]*\)x\([0-9]*\)/\1 \2/' | awk '{print int($1/2), int($2/2)}')
sleep 10
adb exec-out screencap -p >$out/shots-tilt-back.png
adb shell dumpsys activity activities | grep -m1 -iE "ResumedActivity.*linkwand" | cut -c1-120 || echo "  FAIL  the app is in front again"
is "back from the list of apps, the camera stays off" .live null
echo "- What the phone sent"
ls -l /tmp/pc/recorded.h264
ffprobe -v error -show_entries stream=codec_name,profile,width,height,color_range,color_space -of default=nw=1 /tmp/pc/recorded.h264
head -c 6000000 /tmp/pc/recorded.h264 >/tmp/part.h264
head -c 300000 /tmp/pc/recorded.h264 >$out/recorded.h264
ffmpeg -v error -i /tmp/part.h264 -frames:v 1 -update 1 -y $out/recorded.png 2>&1 | head -3
