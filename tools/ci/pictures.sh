#!/usr/bin/env bash
# Makes the emulator's pictures small enough to keep.
sudo apt-get install -y -q imagemagick >/dev/null 2>&1
mkdir -p ci-out
find ci-out -name '*.png' | while read -r f; do
  convert "$f" -resize 540x "${f%.png}.jpg" 2>/dev/null && rm "$f"
done
exit 0
