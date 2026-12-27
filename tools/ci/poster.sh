#!/usr/bin/env bash
# Hangs the pretend monitor in the emulator's pretend room, straight in front of the camera and a little turned.
# The emulator already stretches a poster to the shape of its picture, so the size here is square.
f=$(find "$ANDROID_HOME/emulator/resources" -name '*.posters' | head -1); echo "$f"; cat "$f"; ls "$(dirname "$f")"
cat > "$f" <<P
poster wall
size ${SIZE:-1 1}
position ${AT:-0 0 -2.1}
rotation ${TURN:-0 20 0}
default poster.png

poster table
size 0.3 0.3
position 0.780 -0.360 4.850
rotation -90 0 0
P
cat "$f"
