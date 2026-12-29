#!/usr/bin/env bash
# emulator.sh: starts the Android 10 emulator without a window, on emulator-5580. Without KVM it is slow.
set -euo pipefail
. "$(dirname "$0")/env.sh"
export ANDROID_AVD_HOME=$ROOT/.cache/avd ANDROID_SDK_ROOT=$SDK
GPU=swiftshader_indirect; if [ -w /dev/dri/renderD128 ]; then GPU=host; fi
ACCEL=(-accel on); if [ ! -w /dev/kvm ]; then ACCEL=(-accel off); export ANDROID_I_WANT_MY_TCG=yes; fi
adb -s emulator-5580 get-state > /dev/null 2>&1 && exit 0
setsid nohup nice "$SDK/emulator/emulator" -avd bloody29 -no-window -no-audio -no-boot-anim -no-snapshot "${ACCEL[@]}" \
  -gpu "$GPU" -port 5580 > "$ROOT/.cache/emulator.log" 2>&1 < /dev/null &
# The WebView of this image is of 2019 and loses the letters when the GPU paints them. Only its own drawing is changed.
( adb -s emulator-5580 wait-for-device root && sleep 3 && adb -s emulator-5580 wait-for-device shell \
  'echo "_ --disable-gpu-rasterization --disable-oop-rasterization" > /data/local/tmp/webview-command-line; chmod 644 /data/local/tmp/webview-command-line' ) > /dev/null 2>&1 &
