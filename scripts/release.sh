#!/usr/bin/env bash
# Builds both signed apps and publishes them, which makes the update appear inside each app.
set -euo pipefail
cd "$(dirname "$0")/.."
notes="${1:?Usage: scripts/release.sh \"What changed\"}"
[ -f keystore.properties ] || { echo "keystore.properties is missing" >&2; exit 1; }

code=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
name=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
repo=$(sed -n 's/.*"REPO", "\\"\(.*\)\\"".*/\1/p' app/build.gradle.kts)
./gradlew assembleRelease --console=plain -q

out=build/release
rm -rf "$out"
mkdir -p "$out"
# publish <flavor> <file name> <update file>: one APK for every phone, plus a smaller one for 64-bit phones.
publish() {
  local apks=app/build/outputs/apk/$1/release
  cp "$apks/app-$1-universal-release.apk" "$out/$2.apk"
  cp "$apks/app-$1-universal-release.apk" "$out/$2-$name.apk"
  cp "$apks/app-$1-arm64-v8a-release.apk" "$out/$2-$name-arm64.apk"
  CODE=$code NAME=$name NOTES=$notes BASE="https://raw.githubusercontent.com/$repo/downloads" FILE="$out/$2-$name" python3 - > "$out/$3" <<'PY'
import hashlib, json, os
e = os.environ
def apk(path):
    return {"url": f"{e['BASE']}/{os.path.basename(path)}", "sha256": hashlib.sha256(open(path, "rb").read()).hexdigest()}
print(json.dumps({
    "versionCode": int(e["CODE"]), "versionName": e["NAME"], "notes": e["NOTES"],
    **apk(e["FILE"] + ".apk"), "arm64": apk(e["FILE"] + "-arm64.apk"),
}, indent=2))
PY
  cat "$out/$3"
}
publish client NexAssist update.json
publish admin NexAssist-Admin update-admin.json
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
cp "$out"/* "$tree"/
git -C "$tree" add -Af
git -C "$tree" commit -q -m "Publish NexAssist $name"
git -C "$tree" push -q origin downloads
echo "Published $name"
