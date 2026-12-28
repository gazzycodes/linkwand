#!/usr/bin/env bash
# The PC side for the pretend phone, with a few files in its folders and a picture of its monitor.
set -eu
mkdir -p /tmp/pc pc/app; p=out/fake_pc
# For the webcam it takes the PC side that also decodes and draws. The machine has no graphics card, so a driver that does without.
# It draws small, as on PCs without a graphics card, because the pretend phone needs most of this machine.
if [ "${PART:-}" = webcam ]; then p=out/fake_studio; export SIDEKICK_SLOW=1 SIDEKICK_UI=$PWD/pc/app/ui SIDEKICK_RECORD=/tmp/pc/recorded.h264; sudo apt-get install -y -q mesa-vulkan-drivers ffmpeg >/dev/null; fi
chmod +x $p; nohup $p /tmp/pc 47180 > /tmp/pc/log.txt 2>&1 &
for i in $(seq 50); do curl -s -o /dev/null http://127.0.0.1:47180/ && break; sleep .2; done
h=/tmp/pc/home; echo hello > $h/note.txt; echo again > $h/note2.txt; head -c 150000000 /dev/urandom > $h/big.bin; echo "a report" > $h/Documents/Report.pdf
curl -s -d "{\"t\":\"x\",\"poster\":\"$h/photo.png\",\"code\":\"a photo\"}" http://127.0.0.1:47180/fake
curl -s -d '{"t":"x","poster":"/tmp/pc/monitor.png"}' http://127.0.0.1:47180/fake; ls -l $h /tmp/pc
