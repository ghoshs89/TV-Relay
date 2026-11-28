#!/usr/bin/env bash
# Run on a disposable emulator. Captures use generated media and the demo account.
set -euo pipefail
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
ffmpeg -hide_banner -loglevel error -f lavfi -i testsrc2=size=640x360:rate=24 \
  -f lavfi -i sine=frequency=440 -t 20 -c:v libx264 -preset ultrafast \
  -pix_fmt yuv420p -c:a aac -f mpegts "$fixture/demo.ts"
python3 tools/fake-provider/fake_provider.py --port 8099 --ts "$fixture/demo.ts" \
  --channels 200 --movies 100 --series 100 > "$fixture/provider.log" 2>&1 &
provider=$!
trap 'kill "$provider" 2>/dev/null || true' EXIT
curl --retry 10 --retry-connrefused --retry-delay 1 -fsS http://localhost:8099/player_api.php > /dev/null
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

adb logcat -c || true
adb shell am instrument -w -r \
  -e class dev.relay.tv.DocumentationScreenshotsTest -e gallery "$layout" \
  dev.relay.tv.test/androidx.test.runner.AndroidJUnitRunner | tee "$fixture/instrumentation.log"
gallery_ok=0
grep -qF 'OK (1 test)' "$fixture/instrumentation.log" && gallery_ok=1

mkdir -p "gallery-$layout"
adb shell run-as dev.relay.tv ls "files/gallery-$layout" | tr -d '\r' | while IFS= read -r image; do
  if [[ "$image" == *.jpg ]]; then
    adb exec-out run-as dev.relay.tv cat "files/gallery-$layout/$image" < /dev/null > "gallery-$layout/$image"
    test -s "gallery-$layout/$image"
  fi
done

# On the TV layout, also check that the remote can move through Live TV, Movies and Series.
nav_ok=1
if [ "$layout" = tv ]; then
  adb shell am instrument -w -r -e class dev.relay.tv.TvNavigationTest \
    dev.relay.tv.test/androidx.test.runner.AndroidJUnitRunner | tee "$fixture/navigation.log"
  grep -qF 'OK (1 test)' "$fixture/navigation.log" || nav_ok=0
fi

if [ "$gallery_ok" = 0 ] || [ "$nav_ok" = 0 ]; then
  echo "::group::What Relay logged (last 200 lines)"
  adb logcat -d -v time | grep -E "dev\.relay|AndroidRuntime|FATAL|ANR| [IWED]/(App|Catalog|Library|Live|Focus|Lists|Suggestions|Trakt|Player)" | tail -200 || true
  echo "::endgroup::"
  echo "::group::Screen when the tests ended"
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 && adb shell cat /sdcard/ui.xml | python3 tools/bench/uidump.py || true
  echo "::endgroup::"
  [ "$gallery_ok" = 1 ] || echo "::error::The $layout gallery test failed."
  [ "$nav_ok" = 1 ] || echo "::error::The TV navigation test failed."
  exit 1
fi
