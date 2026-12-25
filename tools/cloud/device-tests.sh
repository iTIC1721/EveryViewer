#!/bin/bash
# The instrumented tests on the emulator of tools/cloud/emulator.sh; run it in the background.
#   tools/cloud/device-tests.sh                             the tests the JVM can't run (NeedsDevice, NeedsInk)
#   tools/cloud/device-tests.sh com.tabpdf.ink.InkInputTest these classes (also Class#method)
set -e
cd "$(dirname "$0")/../.."
export ANDROID_HOME=${ANDROID_HOME:-/opt/android-sdk}
ADB="$ANDROID_HOME/platform-tools/adb -s emulator-5554"

./gradlew assembleDebug assembleDebugAndroidTest --console=plain -q
# Gradle's daemon would take memory and time from the emulator.
./gradlew --stop > /dev/null
$ADB install -r -t app/build/outputs/apk/debug/app-debug.apk > /dev/null
$ADB install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk > /dev/null

if [ $# -gt 0 ]; then what="-e class $(IFS=,; echo "$*")"
else what="-e annotation org.junit.experimental.categories.Category"; fi
# The WebView's very first start after the emulator's takes longer than the app waits for a page: once before the tests.
if [ -z "$($ADB shell getprop debug.webview_started | tr -d '\r')" ]; then
  $ADB shell am instrument -w -e patience 10 -e timeout_msec 600000 -e class com.tabpdf.doc.WebHtmlTest#scriptsBuildThePage \
    io.github.itic1721.everyviewer.test/androidx.test.runner.AndroidJUnitRunner > /dev/null
  $ADB shell setprop debug.webview_started 1
fi
# A test that never ends (waitForIdleSync on a screen that never rests) fails after ten minutes.
$ADB shell am instrument -w -e patience 10 -e timeout_msec 600000 $what \
  io.github.itic1721.everyviewer.test/androidx.test.runner.AndroidJUnitRunner | tee /tmp/device-tests.txt
# `am instrument` ends with 0 whatever the tests did.
grep -q '^OK (' /tmp/device-tests.txt
