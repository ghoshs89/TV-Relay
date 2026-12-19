#!/usr/bin/env bash
# Installs the release APK on an emulator, starts it, and fails if it crashes. This catches code
# that shrinking removed by mistake before the build is published to TVs.
set -euo pipefail

# Also sourced by the two emulator suites. Mark only confirmed transport loss for a fresh AVD.
adb() {
  local limit=30s
  if [[ ${1:-} == install ]]; then limit=90s; fi
  timeout -k 5s "$limit" adb "$@"
}

connected() {
  [[ $(timeout -k 2s 5s adb get-state 2>/dev/null || true) == device ]]
}

run_suite() {
  local rc=0
  bash "$@" || rc=$?
  if (( rc != 0 )) && [[ -n ${RUNNER_TEMP:-} && -n ${GITHUB_ENV:-} ]] &&
     [[ ! -e "$RUNNER_TEMP/relay-terminal" ]] && ! connected; then
    sleep 2
    if ! connected; then
      echo "RELAY_ADB_DROP=true" >> "$GITHUB_ENV"
    fi
  fi
  return "$rc"
}

if [[ ${BASH_SOURCE[0]} != "$0" ]]; then return 0; fi
if [[ ${1:-} == --suite ]]; then shift; run_suite "$@"; exit $?; fi
APK="${1:?Usage: smoke-test.sh APK}"
adb wait-for-device
adb install -r "$APK" || { echo "::error::The APK didn't install on the emulator."; exit 1; }
adb logcat -c
adb shell am start -W -n dev.relay.tv/.MainActivity
sleep 25
connected || exit 1
CRASH=$(adb logcat -d -b crash 2>/dev/null || true; adb logcat -d | grep -A40 "FATAL EXCEPTION" || true)
if ! adb shell pidof dev.relay.tv > /dev/null; then
  echo "::error::Relay stopped within 25 seconds of starting on the emulator."
  echo "$CRASH" | head -120
  exit 1
fi
if echo "$CRASH" | grep -q "dev.relay.tv"; then
  echo "::error::Relay crashed on the emulator."
  echo "$CRASH" | head -120
  exit 1
fi
echo "Relay started on the emulator and kept running."
