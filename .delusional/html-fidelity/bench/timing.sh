#!/usr/bin/env bash
# Open time and memory of HTML documents, the app's own layout ("old") against the WebView's ("web"),
# in one release build (invariants of contract.md). Git Bash, from .delusional/html-fidelity/.
#   bash bench/timing.sh <sample dir> <result dir>
# Builds the release APK (debug key unless keystore.properties) with -PhtmlBench -PbenchRelease;
# the debug app on the emulator is uninstalled first (signatures differ).
set -euo pipefail
export MSYS_NO_PATHCONV=1
IN="$1"; OUT="$2"; mkdir -p "$OUT"
DEV="${DEV:-emulator-5554}"; PKG=io.github.itic1721.everyviewer
ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
RUNNER="$PKG.test/androidx.test.runner.AndroidJUnitRunner"
if [ -z "${NO_BUILD:-}" ]; then
  (cd "$ROOT" && ./gradlew.bat -q -PhtmlBench -PbenchRelease "-PbenchTiming=$(cygpath -w "$IN")" assembleRelease assembleReleaseAndroidTest)
  adb -s $DEV uninstall $PKG >/dev/null 2>&1 || true
  adb -s $DEV uninstall $PKG.test >/dev/null 2>&1 || true
  adb -s $DEV install -r "$(cygpath -w "$ROOT/app/build/outputs/apk/release/app-release.apk")" >/dev/null
  adb -s $DEV install -r "$(cygpath -w "$(ls "$ROOT"/app/build/outputs/apk/androidTest/release/*.apk | head -1)")" >/dev/null
fi
names=$(ls "$IN" | sed 's/\.html$//')
adb -s $DEV shell am instrument -w -e class com.tabpdf.bench.OpenTiming -e mode warm -r $RUNNER > "$OUT/warm.log"
# Memory: largest total PSS of the app's process and of WebView's page processes, sampled each second
# while one engine alone opens every file 10 times.
for engine in old web; do
  mem="$OUT/memory-$engine.txt"; : > "$mem"
  adb -s $DEV shell am force-stop $PKG
  ( set +e +o pipefail
    while true; do
      app=$(adb -s $DEV shell dumpsys meminfo $PKG 2>/dev/null | grep -m1 "TOTAL PSS" | awk '{print $3}')
      web=$(adb -s $DEV shell dumpsys meminfo 2>/dev/null | sed -n '/Total PSS by process/,/Total PSS by OOM/p' | grep "com.google.android.webview:sandboxed_process" | awk '{gsub(/[,K:]/,"",$1); s+=$1} END {print s+0}')
      echo "${app:-0} ${web:-0}" >> "$mem"; sleep 1
    done ) & sampler=$!
  adb -s $DEV shell am instrument -w -e class com.tabpdf.bench.OpenTiming -e mode warm -e engines $engine $RUNNER > /dev/null
  kill $sampler 2>/dev/null || true
done
for engine in old web; do for n in $names; do for i in 1 2 3 4 5; do
  adb -s $DEV shell am force-stop $PKG
  adb -s $DEV shell am instrument -w -e class com.tabpdf.bench.OpenTiming -e mode cold -e engine $engine -e file $n -r $RUNNER >> "$OUT/cold.log"
done; done; done
cat "$OUT/warm.log" "$OUT/cold.log" | tr -d '\r' | sed -n 's/^INSTRUMENTATION_STATUS: timing=//p' > "$OUT/timing.txt"
python "$(dirname "$0")/timing_summary.py" "$(cygpath -w "$OUT")"
