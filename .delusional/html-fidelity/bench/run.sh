#!/usr/bin/env bash
# Run the HTML fidelity bench on the connected emulator (Git Bash).
#   bench/run.sh <corpus dir>... -- <result dir>
# Builds debug + test APK with the bench, installs, copies the corpus into the app's files/bench-in,
# runs HtmlFidelityBench, pulls files/bench-out into <result dir>.
set -euo pipefail
export MSYS_NO_PATHCONV=1
PKG=io.github.itic1721.everyviewer
ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
dirs=()
while [ "$1" != "--" ]; do dirs+=("$1"); shift; done
shift
OUT="$1"
SERIAL="${ANDROID_SERIAL:-emulator-5554}"
A="adb -s $SERIAL"
if [ -z "${NO_BUILD:-}" ]; then
  (cd "$ROOT" && ./gradlew.bat -q assembleDebug assembleDebugAndroidTest -PhtmlBench)
  $A install -r -t "$(cygpath -w "$ROOT/app/build/outputs/apk/debug/app-debug.apk")" >/dev/null
  $A install -r -t "$(cygpath -w "$ROOT/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")" >/dev/null
fi
$A shell run-as $PKG rm -rf files/bench-in
$A shell run-as $PKG mkdir -p files/bench-in
for d in "${dirs[@]}"; do
  for f in "$d"/*.html; do
    n=$(basename "$f")
    $A exec-in run-as $PKG sh -c "cat > files/bench-in/$n" < "$f"
  done
done
$A shell input keyevent KEYCODE_WAKEUP
$A shell am instrument -w -e class com.tabpdf.bench.HtmlFidelityBench $PKG.test/androidx.test.runner.AndroidJUnitRunner | tail -5
rm -rf "$OUT"; mkdir -p "$OUT"
$A exec-out run-as $PKG tar cf - files/bench-out | tar xf - -C "$OUT" --strip-components=2
$A shell dumpsys package com.google.android.webview | grep -m1 versionName || true
