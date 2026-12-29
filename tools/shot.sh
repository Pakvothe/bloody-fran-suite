#!/usr/bin/env bash
# shot.sh APP OUT.png ["input commands"] [WxH/DPI]: runs the installed app on a virtual display, leaving the phone's own
# screen alone, and tiles one frame per second into OUT.png. Commands are `input` ones separated by `;`, plus `sleep N`:
#   shot.sh calculator /tmp/a.png "tap 150 978; sleep 1; text 12"
# Needs scrcpy (.cache/scrcpy, or SCRCPY=path) and ffmpeg; BLOODY_DEVICE is the adb serial.
set -euo pipefail
. "$(dirname "$0")/env.sh"; S=${BLOODY_DEVICE:-$(adb devices | awk '$2=="device"{print $1; exit}')}
SC=${SCRCPY:-$ROOT/.cache/scrcpy/scrcpy}; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT; LIM=${LIMIT:-14}; export ADB=$(command -v adb)
EMU=$(adb -s "$S" shell getprop ro.kernel.qemu < /dev/null | tr -d '\r')
# A virtual display takes the keyboard away from whoever is typing on a real phone.
if [ "$EMU" != 1 ] && [ -z "${PHONE_IS_FREE:-}" ] && adb -s "$S" shell dumpsys power < /dev/null | grep -q "mWakefulness=Awake"; then
  echo "the phone is in use: try later"; exit 75
fi
exec 9> "$ROOT/.cache/phone.lock"; flock 9   # one app at a time on the phone
timeout $((LIM + 20)) env -u LD_LIBRARY_PATH "$SC" -s "$S" --no-window --no-audio --no-clipboard-autosync \
  --new-display="${4:-1080x2340/420}" --no-vd-system-decorations --start-app="${PKG:-ar.fran.bloody.$1}" --record="$T/v.mp4" --time-limit="$LIM" > "$T/log" 2>&1 & P=$!
D=; for _ in $(seq 40); do D=$(grep -oE "New display.*id=[0-9]+" "$T/log" | grep -oE "[0-9]+$" || true); [ -n "$D" ] && break; sleep .25; done
[ -n "$D" ] || { cat "$T/log"; exit 1; }
sleep 3
printf '%s\n' "${3:-}" | tr ';' '\n' | while read -r c; do
  case $c in "") ;; sleep*) $c ;; *) adb -s "$S" shell "input -d $D $c" < /dev/null; sleep .25 ;; esac
done
wait $P || true
env -u LD_LIBRARY_PATH ffmpeg -v error -y -i "$T/v.mp4" -vf "fps=1,scale='if(gt(iw,ih),900,360)':-1,tile=${TILE:-7x2}" -frames:v 1 "$2"
adb -s "$S" logcat -d -b crash -t 200 | grep -A12 "ar.fran.bloody.$1" || echo "no crashes"
