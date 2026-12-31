#!/usr/bin/env bash
# Builds the phone app and its test into out/.
# usage: apk.sh <build number>
set -eu
(cd phone && ./gradlew --no-daemon :app:assembleRelease :app:assembleReleaseAndroidTest -PbuildNumber="$1")
mkdir -p out
cp phone/app/build/outputs/apk/release/app-release.apk out/app.apk
cp phone/app/build/outputs/apk/androidTest/release/app-release-androidTest.apk out/test.apk
