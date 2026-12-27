#!/usr/bin/env bash
# Creates a test AVD, installing its system image and the emulator if missing.
# Usage: avd-create.sh <api> [name]
#   <api> is an SDK version such as 31, 35 or 37.1. The name defaults to api<api>.
#   AVD_TAG=google_apis (default, allows adb root)   AVD_DEVICE=pixel_7 (default)
set -euo pipefail

die() {
    echo "$1" >&2
    exit 1
}

api=${1:?usage: avd-create.sh <api> [name]}
name=${2:-api$api}
tag=${AVD_TAG:-google_apis}
device=${AVD_DEVICE:-pixel_7}
sdk=${ANDROID_HOME:?not set, run through mise or point it at the Android SDK}

case $(uname -m) in
    x86_64) abi=x86_64 ;;
    arm64 | aarch64) abi=arm64-v8a ;;
    *) die "No system images for $(uname -m)" ;;
esac
image=system-images/android-$api/$tag/$abi

# Installs only what's missing, existing packages aren't upgraded.
[[ -x $sdk/emulator/emulator ]] || android --no-metrics --sdk="$sdk" sdk install emulator
avds=$("$sdk/emulator/emulator" -list-avds)
! grep -Fxq -- "$name" <<< "$avds" || die "AVD $name already exists"
[[ -d $sdk/$image ]] || android --no-metrics --sdk="$sdk" sdk install "$image"

avdmanager create avd --name "$name" --package "${image//\//;}" --device "$device"
echo "Created $name"
