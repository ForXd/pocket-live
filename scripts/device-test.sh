#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-or-later
# Usage: ANDROID_SERIAL=emulator-5554 scripts/device-test.sh ClassA,ClassB#method [-e key value ...]
set -euo pipefail
: "${ANDROID_SERIAL:?Set ANDROID_SERIAL to the dedicated test device}"
classes=${1:?Provide comma-separated instrumentation test classes}
shift
[[ "$classes" =~ ^[A-Za-z0-9_]+(#[A-Za-z0-9_]+)?(,[A-Za-z0-9_]+(#[A-Za-z0-9_]+)?)*$ ]] || exit 2
runner=org.streampocket.devtest.test/androidx.test.runner.AndroidJUnitRunner
if [[ ",$classes," == *,ApkUpdaterDeviceTest[#,]* ]]; then
    # Revoking this inside instrumentation can kill the target process.
    adb shell appops set org.streampocket.devtest REQUEST_INSTALL_PACKAGES deny
fi
log=$(mktemp)
trap 'rm -f "$log"' EXIT
adb shell am instrument -w -e class "org.streampocket.${classes//,/,org.streampocket.}" "$@" "$runner" | tee "$log"
# am instrument can return zero even on assertion failure, crash or a misspelled filter.
grep -Eq '^OK \([1-9][0-9]* tests?\)[[:space:]]*$' "$log"
