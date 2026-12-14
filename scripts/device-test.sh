#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-or-later
# Usage: ANDROID_SERIAL=emulator-5554 scripts/device-test.sh ClassA,ClassB#method [-e key value ...]
set -euo pipefail
: "${ANDROID_SERIAL:?Set ANDROID_SERIAL to the dedicated test device}"
classes=${1:?Provide comma-separated instrumentation test classes}
shift
[[ "$classes" =~ ^[A-Za-z0-9_]+(#[A-Za-z0-9_]+)?(,[A-Za-z0-9_]+(#[A-Za-z0-9_]+)?)*$ ]] || exit 2
runner=org.streampocket.devtest.test/androidx.test.runner.AndroidJUnitRunner
log=$(mktemp)
trap 'rm -f "$log"' EXIT
run_device_tests() {
    local selected="$1"
    shift
    adb shell am instrument -w -e class "org.streampocket.${selected//,/,org.streampocket.}" "$@" "$runner" | tee "$log"
    # am instrument can return zero even on assertion failure, crash or a misspelled filter.
    grep -Eq '^OK \([1-9][0-9]* tests?\)[[:space:]]*$' "$log"
}
if [[ ",$classes," == *,ApkUpdaterDeviceTest[#,]* ]]; then
    # Revocation kills the target UID. On Android 11 even granting kills it,
    # so run the installer case a second time with access already granted.
    adb shell appops set org.streampocket.devtest REQUEST_INSTALL_PACKAGES deny
    installer_case=ApkUpdaterDeviceTest#downloadVerifyRestorePermissionAndInstallerUseContentUri
    if [[ ",$classes," == *,ApkUpdaterDeviceTest,* || ",$classes," == *,"$installer_case",* ]] &&
        [[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -le 30 ]]; then
        run_device_tests "$classes" -e installerAccess denied "$@"
        adb shell appops set org.streampocket.devtest REQUEST_INSTALL_PACKAGES allow
        run_device_tests "$installer_case" -e installerAccess granted "$@"
        exit 0
    fi
fi
run_device_tests "$classes" "$@"
