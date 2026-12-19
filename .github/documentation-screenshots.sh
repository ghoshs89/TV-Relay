#!/usr/bin/env bash
# Run on a disposable emulator. Captures use generated media and the demo account.
set -euo pipefail
source .github/smoke-test.sh
layout=$1
case "$layout" in
  tv)
    adb shell wm size 1920x1080
    adb shell wm density 320
    ;;
  phone)
    adb shell wm size 1080x2340
    adb shell wm density 420
    ;;
  *) exit 2 ;;
esac
fixture=$(mktemp -d)
# Two audio tracks (English and Hindi), so the player's Audio panel has something to choose from.
ffmpeg -hide_banner -loglevel error -f lavfi -i testsrc2=size=640x360:rate=24 \
  -f lavfi -i sine=frequency=440 -f lavfi -i sine=frequency=660 -t 20 \
  -map 0:v -map 1:a -map 2:a -c:v libx264 -preset ultrafast \
  -pix_fmt yuv420p -c:a aac -ac 2 -metadata:s:a:0 language=eng -metadata:s:a:1 language=hin \
  -f mpegts "$fixture/demo.ts"
python3 tools/fake-provider/fake_provider.py --port 8099 --ts "$fixture/demo.ts" \
  --channels 200 --movies 100 --series 100 > "$fixture/provider.log" 2>&1 &
provider=$!
trap 'kill "$provider" 2>/dev/null || true' EXIT
curl --retry 10 --retry-connrefused --retry-delay 1 -fsS http://localhost:8099/player_api.php > /dev/null
if ! ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon 2>&1 | tee "$fixture/gradle.log"; then
  grep -E "^e: |FAILURE:|Exception:|Could not " "$fixture/gradle.log" | head -n 15 | while IFS= read -r line; do
    echo "::error::${line:0:300}"
  done
  exit 1
fi
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

adb logcat -c || true
# Keep gallery progress visible on the runner even if instrumentation stops responding.
timeout -k 5s 21m adb logcat -v brief -s RelayTest:I AndroidRuntime:E &
gallery_log=$!
trap 'kill "$gallery_log" "$provider" 2>/dev/null || true' EXIT
timeout -k 5s 9m adb shell am instrument -w -r \
  -e class dev.relay.tv.DocumentationScreenshotsTest -e gallery "$layout" \
  dev.relay.tv.test/androidx.test.runner.AndroidJUnitRunner | tee "$fixture/instrumentation.log" || true
gallery_ok=0
grep -qF 'OK (1 test)' "$fixture/instrumentation.log" && gallery_ok=1
if (( ! gallery_ok )); then
  if grep -Eq 'AssertionError|FAILURES!!!|INSTRUMENTATION_STATUS_CODE: -2' "$fixture/instrumentation.log"; then
    if [[ -n ${RUNNER_TEMP:-} ]]; then touch "$RUNNER_TEMP/relay-terminal"; fi
  fi
fi
connected || exit 1
# Extra captures are best effort: say which were skipped and why.
echo "::group::Screenshots skipped by the gallery test"
adb logcat -d -s RelayTest:I | tail -40 || true
echo "::endgroup::"

mkdir -p "gallery-$layout"
(adb shell run-as dev.relay.tv ls "files/gallery-$layout" 2>/dev/null || true) | tr -d '\r' | while IFS= read -r image; do
  if [[ "$image" == *.jpg ]]; then
    adb exec-out run-as dev.relay.tv cat "files/gallery-$layout/$image" < /dev/null > "gallery-$layout/$image"
    test -s "gallery-$layout/$image"
  fi
done

# On the TV layout, also check that the remote can move through Live TV, Movies and Series, and through every row of
# Settings → "What this device can play" (its remote branch only runs on a TV).
nav_ok=1
if [ "$layout" = tv ]; then
  timeout -k 5s 10m adb shell am instrument -w -r -e class dev.relay.tv.TvNavigationTest,dev.relay.tv.ui.DeviceReportDialogTest \
    dev.relay.tv.test/androidx.test.runner.AndroidJUnitRunner | tee "$fixture/navigation.log" || true
  grep -qE '^OK \([0-9]+ tests?\)' "$fixture/navigation.log" || nav_ok=0
fi

if [ "$gallery_ok" = 0 ] || [ "$nav_ok" = 0 ]; then
  if grep -Eq 'AssertionError|FAILURES!!!|INSTRUMENTATION_STATUS_CODE: -2' "$fixture/navigation.log" 2>/dev/null; then
    if [[ -n ${RUNNER_TEMP:-} ]]; then touch "$RUNNER_TEMP/relay-terminal"; fi
  fi
  connected || exit 1
  adb logcat -d -v time > "$fixture/logcat.txt" || true
  echo "::group::What Relay logged (last 200 lines)"
  grep -E "Relay/|RelayTest|dev\.relay|AndroidRuntime|FATAL|ANR" "$fixture/logcat.txt" | tail -400 || true
  echo "::endgroup::"
  echo "::group::Screen when the tests ended"
  timeout -k 5s 20s adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 && adb shell cat /sdcard/ui.xml | python3 tools/bench/uidump.py || true
  echo "::endgroup::"
  python3 - "$fixture" "$layout" "$gallery_ok" "$nav_ok" <<'PY' || true
import re, sys

fixture, layout, g_ok, n_ok = sys.argv[1:5]

def emit(title, lines):
    text = "\n".join(lines).strip()
    if not text:
        return
    if len(text) > 3500:
        text = "...(truncated)\n" + text[-3480:]
    esc = text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    print(f"::error title={title}::{esc}")

def read(path):
    try:
        with open(path, errors="replace") as f:
            return f.read().splitlines()
    except OSError:
        return []

fail_lines = []
pat = re.compile(r"(INSTRUMENTATION_STATUS: (test|stack|shortMsg|longMsg)=|AssertionError|FAILURES)")
if g_ok == "0":
    fail_lines += [f"[gallery:{layout}] {l}" for l in read(f"{fixture}/instrumentation.log") if pat.search(l)][:20]
if n_ok == "0":
    fail_lines += [f"[tv-nav] {l}" for l in read(f"{fixture}/navigation.log") if pat.search(l)][:30]
emit("Test failures", fail_lines)

if n_ok == "0":
    logcat = read(f"{fixture}/logcat.txt")
    relay_test = [l for l in logcat if "RelayTest" in l][-80:]
    emit("RelayTest log", relay_test)
    app_pat = re.compile(r"(Relay/(Nav|Focus|Live|Library|Player)|AndroidRuntime|FATAL|ANR|Exception)")
    app_log = [l for l in logcat if app_pat.search(l)][-45:]
    emit("Relay app log", app_log)
PY
  [ "$gallery_ok" = 1 ] || echo "::error::The $layout gallery test failed."
  [ "$nav_ok" = 1 ] || echo "::error::The TV navigation test failed."
  exit 1
fi
