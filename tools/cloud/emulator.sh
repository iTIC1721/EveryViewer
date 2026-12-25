#!/bin/bash
# An Android emulator in a Claude cloud session: tools/cloud/emulator.sh start 30|35, … stop
# There is no KVM there, so it runs on software emulation (unsupported by Google, one CPU core):
# starting takes 5 minutes or more. Run it in the background.
set -e
export ANDROID_HOME=${ANDROID_HOME:-/opt/android-sdk}
export ANDROID_AVD_HOME=$HOME/avd ANDROID_I_WANT_MY_TCG=yes
ADB="$ANDROID_HOME/platform-tools/adb -s emulator-5554"

case "$1" in
  start)
    api=${2:?30 or 35}
    mkdir -p $ANDROID_AVD_HOME
    [ -d $ANDROID_AVD_HOME/api$api.avd ] || echo no | $ANDROID_HOME/cmdline-tools/latest/bin/avdmanager \
      create avd -n api$api -k "system-images;android-$api;aosp_atd;x86_64" -d pixel_4 > /dev/null
    setsid nohup $ANDROID_HOME/emulator/emulator -avd api$api -port 5554 -accel off -no-window -no-audio \
      -no-boot-anim -gpu swiftshader_indirect -no-snapshot -no-metrics -cores 4 -memory 3072 > /tmp/emulator.log 2>&1 &
    for i in $(seq 1 500); do
      if [ "$($ADB shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then
        $ADB shell "input keyevent KEYCODE_WAKEUP; svc power stayon true"
        echo "Android $($ADB shell getprop ro.build.version.release) is up after ${SECONDS}s"
        exit 0
      fi
      sleep 3
    done
    echo "not up after ${SECONDS}s; see /tmp/emulator.log" >&2
    exit 1 ;;
  stop) $ADB emu kill ;;
  *) echo "usage: $0 start 30|35 | stop" >&2; exit 2 ;;
esac
