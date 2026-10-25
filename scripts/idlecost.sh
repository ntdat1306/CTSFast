#!/usr/bin/env bash
# Measures what CTS Fast costs while idle (e.g. with the floating button on).
# Usage: scripts/idlecost.sh [seconds=60]
# Prints CPU time used by the app process during the window, frames it rendered, wakelocks, alarms
# and memory. Leave the phone untouched (screen on) while it runs.
set -u
export MSYS_NO_PATHCONV=1
ADB="${ADB:-adb}"
SECS="${1:-60}"
PID=$("$ADB" shell pidof com.ctsfast | tr -d '\r')
[ -z "$PID" ] && { echo "com.ctsfast is not running"; exit 1; }
TICKS=$("$ADB" shell getconf CLK_TCK 2>/dev/null | tr -d '\r'); TICKS=${TICKS:-100}

cpu() { "$ADB" shell cat /proc/"$PID"/stat | awk '{print $14 + $15}'; }
frames() { "$ADB" shell dumpsys gfxinfo com.ctsfast | grep -m1 "Total frames rendered" | grep -oE '[0-9]+'; }

"$ADB" shell dumpsys gfxinfo com.ctsfast reset >/dev/null
C0=$(cpu); F0=$(frames)
sleep "$SECS"
C1=$(cpu); F1=$(frames)

echo "pid $PID, window ${SECS}s"
echo "CPU time used:     $(( (C1 - C0) * 1000 / TICKS )) ms"
echo "Frames rendered:   $(( ${F1:-0} - ${F0:-0} ))"
APP_UID=$("$ADB" shell pm list packages -U com.ctsfast | grep -oE 'uid:[0-9]+' | cut -d: -f2)
# Only the currently held locks (section "Wake Locks: size=N"), not the acquire/release history.
echo "Wakelocks held:    $("$ADB" shell dumpsys power | sed -n '/^Wake Locks: size=/,/^$/p' | grep -c "uid=$APP_UID")"
echo "Alarms scheduled:  $("$ADB" shell dumpsys alarm | grep -ci 'com.ctsfast')"
echo "Jobs scheduled:    $("$ADB" shell dumpsys jobscheduler | grep -ci 'u0a.*com.ctsfast')"
"$ADB" shell dumpsys meminfo com.ctsfast | grep -E "TOTAL PSS|TOTAL RSS" | head -2 | sed 's/^ */Memory: /'
