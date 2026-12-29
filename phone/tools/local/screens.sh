#!/bin/bash
# Draws every screen with the PC side running next to it. Pictures land in build/shots. Optional: the name of one test.
cd "$(dirname "$0")"; rm -rf build/test-results; W=$(mktemp -d); ../../../pc/target/debug/examples/fake_pc $W 47181 > $W/log 2>&1 & P=$!
timeout ${SECONDS_MAX:-170} gradle -q --console=plain test -Dpc=47181 ${1:+--tests "*$1*"} > $W/out 2>&1; R=$?
grep -E "^e: |wrong|Could not" $W/out | head -20; grep -hE "^  (ok|FAIL)|^(java|kotlin|org)\..*(Error|Exception)|at com.uruj" build/test-results/test/*.xml | cut -c1-240 | if [ -n "$1" ]; then head -80; else grep -v "^  ok"; fi
kill $P; [ -s $W/log ] && tail -5 $W/log; rm -rf "$W"; exit $R
