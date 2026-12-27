#!/usr/bin/env bash
# Cold-boots an existing AVD headless, without audio, in a timezone with DST.
# Usage: avd-start.sh <avd> [emulator args...]
#   AVD_TZ=Europe/Berlin (default)   AVD_WINDOW=1 to show a window
set -euo pipefail

avd=${1:?usage: avd-start.sh <avd> [emulator args...]}
shift
emulator=${ANDROID_HOME:?not set, run through mise or point it at the Android SDK}/emulator/emulator
[[ -x $emulator ]] || { echo "No emulator in $ANDROID_HOME" >&2; exit 1; }

avds=$("$emulator" -list-avds)
if ! grep -Fxq -- "$avd" <<< "$avds"; then
    echo "No AVD named $avd. Available: ${avds:-none}" | paste -sd ' ' - >&2
    exit 1
fi

args=(-timezone "${AVD_TZ:-Europe/Berlin}" -no-audio -no-boot-anim -no-metrics -no-snapshot)
[[ ${AVD_WINDOW:-0} == 1 ]] || args+=(-no-window)
exec "$emulator" -avd "$avd" "${args[@]}" "$@"
