#!/usr/bin/env bash
# Measures CTS Fast cold starts on the connected device.
# Usage: scripts/coldbench.sh [runs=5] [--no-install]
# Installs the release APK, AOT-compiles it, then force-stops and launches TriggerActivity N times,
# printing the CTSFast timing lines. Note: every run really opens Circle to Search on the device.
set -u
cd "$(dirname "$0")/.."
ADB="${ADB:-adb}"
RUNS="${1:-5}"
if [ "${2:-}" != "--no-install" ]; then
  "$ADB" install -r app/build/outputs/apk/release/app-release.apk >/dev/null || exit 1
  "$ADB" shell cmd package compile -m speed -f com.ctsfast >/dev/null
fi
for i in $(seq 1 "$RUNS"); do
  "$ADB" logcat -c
  "$ADB" shell am force-stop com.ctsfast
  sleep 1
  "$ADB" shell am start -W -n com.ctsfast/.entry.TriggerActivity >/dev/null
  sleep 3
  echo "--- run $i"
  "$ADB" logcat -d -s CTSFast:* | grep -E "resolved|source=" | sed -E 's/.*CTSFast *: //; s/candidates:.*//'
  # Close CTS again before the next run.
  "$ADB" shell input keyevent KEYCODE_BACK
  sleep 1
done
