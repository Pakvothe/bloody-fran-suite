#!/usr/bin/env bash
# measure.sh APP: cold start (median of 5), memory and what stays alive after leaving. It opens the app on the device.
set -euo pipefail
. "$(dirname "$0")/env.sh"; S=${BLOODY_DEVICE:-$(adb devices | awk '$2=="device"{print $1; exit}')}; P=ar.fran.bloody.$1
sh() { adb -s "$S" shell "$@" < /dev/null; }
if [ "$(sh getprop ro.kernel.qemu | tr -d '\r')" != 1 ] && [ -z "${PHONE_IS_FREE:-}" ] && sh dumpsys power | grep -q "mWakefulness=Awake"; then echo "the phone is in use: try later"; exit 75; fi
ACT=$(sh cmd package resolve-activity --brief -c android.intent.category.LAUNCHER "$P" | tail -1 | tr -d '\r')
for _ in 1 2 3 4 5; do sh am force-stop "$P"; sleep 1; sh am start -W -n "$ACT" | awk '/TotalTime/{print $2}' | tr -d '\r'; done | sort -n | sed -n 3p | sed 's/$/ ms cold start/'
sleep 2
# Graphics is mostly the screen buffers, which grow with the resolution: shown apart.
sh dumpsys meminfo "$P" | awk '/^ *Graphics:/{g=$2} /TOTAL PSS:/{t=$3} /^ *TOTAL:/{if(!t)t=$2} END{printf "%d MB memory of its own + %d MB graphics (PSS)\n",(t-g)/1024,g/1024}'
sh input keyevent 3; sleep 3
echo "services: $(sh dumpsys activity services "$P" | grep -c 'ServiceRecord{' || true), wake locks: $(sh dumpsys power | grep -c "WAKE_LOCK.*$P" || true)"
