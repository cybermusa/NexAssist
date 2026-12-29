#!/usr/bin/env bash
# Builds the signed app and publishes it, which makes the update appear inside the app.
set -euo pipefail
cd "$(dirname "$0")/.."
notes="${1:?Usage: scripts/release.sh \"What changed\"}"
[ -f keystore.properties ] || { echo "keystore.properties is missing" >&2; exit 1; }

code=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
name=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
repo=$(sed -n 's/.*"REPO", "\\"\(.*\)\\"".*/\1/p' app/build.gradle.kts)
./gradlew assembleRelease --console=plain -q

out=build/release
mkdir -p "$out"
cp app/build/outputs/apk/release/app-release.apk "$out/NexAssist.apk"
CODE=$code NAME=$name NOTES=$notes REPO=$repo SHA=$(sha256sum "$out/NexAssist.apk" | cut -d' ' -f1) python3 - > "$out/update.json" <<'PY'
import json, os
e = os.environ
print(json.dumps({
    "versionCode": int(e["CODE"]), "versionName": e["NAME"], "notes": e["NOTES"],
    "url": f"https://github.com/{e['REPO']}/releases/download/v{e['NAME']}/NexAssist.apk",
    "sha256": e["SHA"],
}, indent=2))
PY
cat "$out/update.json"
if [ "${DRY_RUN:-}" = 1 ]; then exit 0; fi
gh release create "v$name" "$out/NexAssist.apk" "$out/update.json" --repo "$repo" --title "NexAssist $name" --notes "$notes"
