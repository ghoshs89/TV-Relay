#!/usr/bin/env bash
# Run on a fresh, rootable AOSP emulator before the APK is published.
set -Eeuo pipefail
source .github/smoke-test.sh
trap 'rc=$?; echo "::error::reliability-test.sh failed (exit $rc) at line $LINENO: $BASH_COMMAND"' ERR
apk=$1
shift
# Every remaining argument is a signed APK to upgrade from (the last pre-release, and the stable release).
baselines=("$@")
tmp=$(mktemp -d)
ffmpeg -hide_banner -loglevel error -f lavfi -i testsrc2=size=320x180:rate=24 \
  -f lavfi -i sine=frequency=440 -t 55 -c:v libx264 -preset ultrafast \
  -pix_fmt yuv420p -c:a aac -f mpegts "$tmp/test.ts"
ffmpeg -hide_banner -loglevel error -i "$tmp/test.ts" -map 0 -c copy -t 24 \
  -hls_time 2 -hls_playlist_type vod -hls_segment_filename "$tmp/segment%02d.ts" "$tmp/index.m3u8"
python3 tools/fake-provider/fake_provider.py --port 8099 --ts "$tmp/test.ts" --hls-dir "$tmp" \
  --channels 20 --movies 20 --series 10 > "$tmp/provider.log" 2>&1 &
provider=$!
trap 'kill "$provider" 2>/dev/null || true' EXIT
for _ in $(seq 15); do
  if curl -fsS http://localhost:8099/player_api.php > /dev/null 2>&1; then break; fi
  sleep 1
done
curl -fsS http://localhost:8099/player_api.php > /dev/null

if ! timeout -k 15s "${CONNECTED_TIMEOUT:-12m}" ./gradlew :app:connectedDebugAndroidTest --no-daemon 2>&1 | tee "$tmp/connected.log"; then
  if grep -Eq 'AssertionError| > .* FAILED$' "$tmp/connected.log" ||
     grep -rEq '<failure[ >]|AssertionError' app/build/outputs/androidTest-results/connected 2>/dev/null; then
    if [[ -n ${RUNNER_TEMP:-} ]]; then touch "$RUNNER_TEMP/relay-terminal"; fi
  fi
  python3 - <<'PY' || true
import glob, xml.etree.ElementTree as ET
for p in glob.glob("app/build/outputs/androidTest-results/connected/**/*.xml", recursive=True):
    root = ET.parse(p).getroot()
    for tc in root.findall("testcase"):
        f = tc.find("failure")
        if f is None:
            f = tc.find("error")
        if f is not None:
            msg = (f.text or f.get("message") or "").strip().splitlines()[:6]
            text = f"{tc.get('classname')}.{tc.get('name')}: " + " | ".join(msg)
            print("::error::" + text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A"))
PY
  connected || exit 1
  adb logcat -d -v brief | grep -E 'Relay/(Player|Timeshift|Focus|Epg)' | tail -120 || true
  crash=$(adb logcat -d -b crash 2>/dev/null | grep -E 'FATAL EXCEPTION|Process:|java\.|kotlin\.' | head -8 | tr '\n' ' ' || true)
  [ -n "$crash" ] && echo "::error::androidTest crash: ${crash:0:300}"
  exit 1
fi
if adb shell pm path dev.relay.tv | grep -q '^package:'; then
  adb uninstall dev.relay.tv
fi
bash .github/smoke-test.sh "$apk"
adb uninstall dev.relay.tv

# Upgrade each published APK in place. The fixture uses the preference keys and a synthetic provider.
# Only the disposable CI emulator has root.
upgrade_from() {
baseline=$1
echo "Upgrade check from $baseline"
if adb shell pm path dev.relay.tv | grep -q '^package:'; then
  adb uninstall dev.relay.tv
fi
adb install "$baseline"
adb shell am start -W -n dev.relay.tv/.MainActivity
adb shell am force-stop dev.relay.tv
# adbd can close the transport during a root restart, even if the command
# reports failure. Check the emulator's actual shell UID after reconnecting.
for attempt in 1 2 3; do
  timeout -k 5s 15s adb wait-for-device
  if [[ "$(adb shell id -u 2>/dev/null | tr -d '\r')" == 0 ]]; then break; fi
  adb root || true
  sleep 2
done
timeout -k 5s 15s adb wait-for-device
if [[ "$(adb shell id -u | tr -d '\r')" != 0 ]]; then
  echo "CI emulator could not restart adbd as root for the upgrade fixture."
  exit 1
fi
adb shell am force-stop dev.relay.tv
prefs=/data/user/0/dev.relay.tv/shared_prefs
python3 - "$tmp/relay.xml" "$(basename "$baseline")" <<'PY'
import json
import sys
import xml.etree.ElementTree as ET

data = {
    "account": {"name": "Upgrade test", "hosts": ["http://10.0.2.2:8099"],
                "username": "bench", "password": "bench"},
    "profiles": [
        {"id": "fixture", "name": "Upgrade profile"},
        {"id": "kids", "name": "Kids upgrade profile", "kids": True, "birthYear": 2020,
         "kidsApproved": ["t:demo"], "kidsChannels": ["v:demo"]},
    ],
    "settings": {"setupDone": True, "subSize": 3, "autoNext": False},
    "fav_fixture": [{"kind": "movie", "id": 100001, "name": "Upgrade favourite"}],
    "hist_fixture": [{"key": "movie:100001", "kind": "movie", "title": "Upgrade movie",
                      "streamId": "100001", "ext": "mp4", "position": 60000,
                      "duration": 600000, "updated": 1795520000000}],
}
if sys.argv[2] == "Relay-1.0.221.apk":
    data["mdb_out"] = [{"kind": "watch", "tv": False, "tmdb": 123, "at": 1795520000000}]
if sys.argv[2] == "Relay-1.0.235.apk":
    import hashlib
    account_key = hashlib.sha256(b'["bench","http://10.0.2.2:8099"]').hexdigest()
    data["download_account_ids"] = {account_key: "fixture-owner"}
    data["settings"].update(addonUrls=["https://example.invalid/addon"], mdbSyncProfile="off")
    data["marks_fixture"] = {"movie:100001": {"watched": True, "thumb": 8, "at": 1795520000000}}
xml = ET.Element("map")
for key, value in data.items():
    ET.SubElement(xml, "string", name=key).text = json.dumps(value)
ET.SubElement(xml, "string", name="last_profile").text = "fixture"
ET.ElementTree(xml).write(sys.argv[1], encoding="utf-8", xml_declaration=True)
PY
adb push "$tmp/relay.xml" /data/local/tmp/relay-upgrade-fixture.xml
adb shell "mkdir -p $prefs && owner=\$(stat -c '%u:%g' /data/user/0/dev.relay.tv) &&
  chown \$owner $prefs && chmod 771 $prefs &&
  cp /data/local/tmp/relay-upgrade-fixture.xml $prefs/relay.xml &&
  chown \$owner $prefs/relay.xml && chmod 660 $prefs/relay.xml &&
  restorecon -R $prefs"
if [[ "$baseline" == *1.0.221.apk || "$baseline" == *1.0.235.apk || "$baseline" == *2.0.267.apk ]]; then
  dir=/data/user/0/dev.relay.tv/files
  python3 - "$tmp/downloads.json" "$dir" "$baseline" <<'PYFIXTURE'
import json
import sys

path, directory, baseline = sys.argv[1:]
records = [
    dict(key=f"movie:{i}", kind="movie", title=name, streamId=str(i), ext="ts",
         dir=folder, file=f"{name}.ts", state=state, bytes=5, total=5)
    for i, name, state, folder in (
        (1, "completed", "DONE", directory),
        (2, "partial", "RUNNING", directory),
        (3, "paused", "PAUSED", directory + "/missing-drive"),
    )
]
if baseline.endswith(("1.0.235.apk", "2.0.267.apk")):
    for index, record in enumerate(records):
        record.update(localId=f"fixture-{index}", accountId="fixture-owner")
if baseline.endswith("2.0.267.apk"):
    # A direct-provider partial from before providerExt, owned by a different account.
    records[1].update(state="PAUSED", bytes=4, total=12, partialUri="content://fixture/partial.ts.part",
                      validator='"fixture-v1"', representation="a" * 64)
with open(path, "w") as out:
    json.dump(records, out)
PYFIXTURE
  adb push "$tmp/downloads.json" /data/local/tmp/relay-legacy-downloads.json
  adb shell "mkdir -p $dir &&
    owner=\$(stat -c '%u:%g' /data/user/0/dev.relay.tv) &&
    cp /data/local/tmp/relay-legacy-downloads.json $dir/downloads.json &&
    printf 'media' > $dir/completed.ts &&
    printf 'part' > $dir/partial.ts.part &&
    chown \$owner $dir $dir/downloads.json $dir/completed.ts $dir/partial.ts.part &&
    restorecon -R $dir"
fi
bash .github/smoke-test.sh "$apk"
if [[ "$baseline" == *1.0.221.apk || "$baseline" == *1.0.235.apk || "$baseline" == *2.0.267.apk ]]; then
  test "$(adb shell cat "$dir/completed.ts")" = "media"
  test "$(adb shell cat "$dir/partial.ts.part")" = "part"
  if [[ "$baseline" == *2.0.267.apk ]]; then
    adb pull "$dir/downloads.json" "$tmp/upgraded-downloads.json"
    python3 - "$tmp/downloads.json" "$tmp/upgraded-downloads.json" <<'PYCHECK'
import json, sys
before, after = [json.load(open(p)) for p in sys.argv[1:]]
assert len(before) == len(after)
for old, new in zip(before, after):
    for field in ("localId", "accountId", "key", "file", "ext", "partialUri", "validator", "representation", "bytes", "total"):
        assert new.get(field) == old.get(field), field
    assert not new.get("providerExt")
assert after[1]["state"] == "PAUSED"
PYCHECK
  fi
  if [[ "$baseline" == *1.0.235.apk ]]; then
    adb shell cat "$dir/downloads.json" | python3 -c 'import json,sys; records=json.load(sys.stdin); assert [(r["localId"],r["accountId"]) for r in records] == [(f"fixture-{i}","fixture-owner") for i in range(3)]'
  fi
  echo "Upgrade preserved the completed file and unfinished partial."
fi
adb pull "$prefs/relay.xml" "$tmp/upgraded.xml"
python3 - "$tmp/relay.xml" "$tmp/upgraded.xml" <<'PY'
import json
import sys
import xml.etree.ElementTree as ET

before, after = (dict((node.attrib["name"], node.text) for node in ET.parse(p).getroot()) for p in sys.argv[1:])
for key in ("profiles", "fav_fixture", "hist_fixture", "settings"):
    assert json.loads(before[key]) == json.loads(after[key]), f"Upgrade changed {key}"
assert before["last_profile"] == after["last_profile"]
for key in ("marks_fixture", "download_account_ids"):
    if key in before: assert json.loads(before[key]) == json.loads(after[key]), key
if "mdb_out" in before:
    assert json.loads(after.get("mdb_out", "[]")) == [], "Legacy MDBList operations survived upgrade"
print("Signed upgrade preserved profiles, parental approvals, favourite, watch entry, resume position and settings.")
PY
adb uninstall dev.relay.tv
}
for b in "${baselines[@]}"; do upgrade_from "$b"; done
