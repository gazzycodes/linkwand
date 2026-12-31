#!/usr/bin/env bash
# Gets the published keyboard, Thumbolt, and builds two small helpers that run on the emulator: Keyboard.java speaks in
# the keyboard's name, Copy.java copies something the way any app does. Everything lands in out/.
set -eu
curl -sfL -o out/thumbolt.apk https://github.com/gazzycodes/thumbolt/raw/apk/Thumbolt.apk
[ -s out/thumbolt.apk ]
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
android=$(ls -d "$ANDROID_HOME"/platforms/android-3[5-9]/android.jar | head -1)
# build <class> <oldest Android version it runs on> <file>
build() {
  local d
  d=$(mktemp -d)
  javac -d "$d" -cp "$android" "tools/ci/$1.java"
  "$tools/d8" --min-api "$2" --output "$d/out.jar" "$d"/*.class
  mv "$d/out.jar" "out/$3"
}
build Keyboard 31 keyboard.dex
build Copy 29 copy.dex
ls -l out
