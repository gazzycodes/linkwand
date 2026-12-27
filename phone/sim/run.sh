#!/bin/bash
# The PC side without Windows and the phone side without Android, on this computer. Needs pc and sim to be built.
cd "$(dirname "$0")"; W=$(mktemp -d); ../../pc/target/debug/examples/fake_pc $W/pc 47180 > $W/pc.log 2>&1 & P=$!
sleep 0.7; LC_ALL=C.UTF-8 build/install/sim/bin/sim http://127.0.0.1:47180 $W/phone; R=$?; kill $P; [ -s $W/pc.log ] && tail -20 $W/pc.log; rm -rf "$W"; exit $R
