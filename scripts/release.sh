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
    "url": f"https://raw.githubusercontent.com/{e['REPO']}/downloads/NexAssist-{e['NAME']}.apk",
    "sha256": e["SHA"],
}, indent=2))
PY
cat "$out/update.json"
if [ "${DRY_RUN:-}" = 1 ]; then exit 0; fi

# The downloads branch holds only the newest version. Pushing it is what publishes the update.
tree=$(mktemp -d)
trap 'git worktree remove --force "$tree" 2>/dev/null || true' EXIT
if git ls-remote --exit-code --heads origin downloads >/dev/null; then
  git fetch -q origin downloads
  git worktree add -q -B downloads "$tree" FETCH_HEAD
  old=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["versionCode"])' "$tree/update.json")
  [ "$code" -gt "$old" ] || { echo "Raise versionCode above $old first" >&2; exit 1; }
else
  git worktree add -q --orphan -b downloads "$tree"
fi
rm -f "$tree"/*.apk
cp "$out/NexAssist.apk" "$tree/NexAssist.apk"
cp "$out/NexAssist.apk" "$tree/NexAssist-$name.apk"
cp "$out/update.json" "$tree/update.json"
git -C "$tree" add -Af
git -C "$tree" commit -q -m "Publish NexAssist $name"
git -C "$tree" push -q origin downloads
echo "Published $name"
