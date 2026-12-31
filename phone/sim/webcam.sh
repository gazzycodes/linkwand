#!/bin/bash
# A pretend phone films into the whole PC side, with real decoding and drawing but without Windows. Needs
# fake_studio and sim to be built.
cd "$(dirname "$0")"
W=$(mktemp -d)
${STUDIO:-../../pc/target/release/examples/fake_studio} $W/pc 47182 > $W/pc.log 2>&1 &
P=$!
sleep 0.7
LINKWAND_PC=$P LC_ALL=C.UTF-8 build/install/sim/bin/sim http://127.0.0.1:47182 $W/phone webcam ../../tools/webcam/figure.h264
R=$?
kill $P
[ -s $W/pc.log ] && tail -20 $W/pc.log
[ -n "$KEEP" ] && cp $W/phone/seen.png "$KEEP"
rm -rf "$W"
exit $R
