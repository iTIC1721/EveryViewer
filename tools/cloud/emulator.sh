#!/bin/bash
# An Android emulator in a Claude cloud session: tools/cloud/emulator.sh start 30|35, … stop
# There is no KVM there, so it runs on software emulation (unsupported by Google, one CPU core):
# starting takes 5 minutes or more. Run it in the background.
set -e
export ANDROID_HOME=${ANDROID_HOME:-/opt/android-sdk}
export ANDROID_AVD_HOME=$HOME/avd ANDROID_I_WANT_MY_TCG=yes
ADB="$ANDROID_HOME/platform-tools/adb -s emulator-5554"

# Up and staying up. The system process may die of a time limit right after the first start, and
# sys.boot_completed stays 1 while it starts again: the same process has to answer twice, 20 s apart.
settled() {
  [ "$($ADB shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] || return 1
  local pid
  pid=$($ADB shell pidof system_server 2>/dev/null) && [ -n "$pid" ] && answers || return 1
  sleep 20
  [ "$($ADB shell pidof system_server 2>/dev/null)" = "$pid" ] && answers
}
answers() {
  $ADB shell "input keyevent KEYCODE_WAKEUP && svc power stayon true && pm path android" > /dev/null 2>&1 &&
    $ADB shell am get-started-user-state 0 2>/dev/null | grep -q RUNNING_UNLOCKED
}

case "$1" in
  start)
    api=${2:?30 or 35}
    mkdir -p $ANDROID_AVD_HOME
    [ -d $ANDROID_AVD_HOME/api$api.avd ] || echo no | $ANDROID_HOME/cmdline-tools/latest/bin/avdmanager \
      create avd -n api$api -k "system-images;android-$api;aosp_atd;x86_64" -d pixel_4 > /dev/null
    setsid nohup $ANDROID_HOME/emulator/emulator -avd api$api -port 5554 -accel off -no-window -no-audio \
      -no-boot-anim -gpu swiftshader_indirect -no-snapshot -no-metrics -cores 4 -memory 3072 > /tmp/emulator.log 2>&1 &
    if [ $api -gt 30 ]; then
      # Android's own time limits, made 20 times longer: it kills apps, ours too, that start this slowly.
      # Read when the system starts, so set early and start it over.
      until [ "$($ADB shell echo ok 2>/dev/null | tr -d '\r')" = ok ]; do sleep 1; done
      $ADB root > /dev/null; sleep 3; $ADB wait-for-device
      $ADB shell 'setprop ro.hw_timeout_multiplier 20; stop; sleep 2; setprop sys.boot_completed 0; start'
    fi
    until settled; do
      if [ $SECONDS -gt 1500 ]; then echo "not up after ${SECONDS}s; see /tmp/emulator.log" >&2; exit 1; fi
      sleep 3
    done
    # ATD images come with drawing turned off: finished ink strokes, which wait for a frame, never arrive.
    $ADB shell setprop debug.hwui.drawing_enabled 1
    echo "Android $($ADB shell getprop ro.build.version.release) is up after ${SECONDS}s" ;;
  stop) $ADB emu kill ;;
  *) echo "usage: $0 start 30|35 | stop" >&2; exit 2 ;;
esac
