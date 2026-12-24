#!/usr/bin/env bash
# Build, sign and publish a numbered Mirror release on main. Will says for each build whether Mirror Public gets it too
# (since 2026-12-24): PUBLIC=1 publishes both, in one commit, from the same code and with the same number. Without it Mirror
# Public is still built, as a check, but keeps its last published build.
#   Mirror         updates/mirror-vN.apk                + updates/version.json
#   Mirror Public  updates/public/mirror-public-vN.apk  + updates/public/version.json
# Each app's self update reads only its own version.json from raw.githubusercontent.com (main branch).
# Usage: scripts/release.sh N "notes"             builds, commits and pushes
#        DRY_RUN=1 scripts/release.sh N "notes"   builds and checks both; leaves updates/ and git alone
#        PUBLIC=1 scripts/release.sh N "notes"    the same, for Mirror Public too
# SESSION_URL (optional) adds a Claude-Session line to the commit.
set -euo pipefail
N="$1"; NOTES="${2:-Mirror v$N}"
REPO=ws487-1/mirror-tv
cd "$(dirname "$0")/.."
unset MIRROR_REMOTE_LIST # only for private one-off copies: a published build never carries a list address
# Android 7+ guard (round 20): walk the app on API 24 and 35 first; assembleRelease also fails on any unguarded
# newer-Android call (lint NewApi is fatal in app/build.gradle.kts)
./gradlew --no-daemon -q :app:testDebugUnitTest --tests '*Android7Smoke*'

SDK="${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' local.properties)}"
AAPT=$(ls "$SDK"/build-tools/*/aapt2 | sort -V | tail -1)
OUT=build/release-apks; rm -rf "$OUT"; mkdir -p "$OUT"
build() { # edition, expected app id, APK path
  ./gradlew --no-daemon -q :app:assembleRelease -Pedition="$1" -PversionCode="$N" -PversionName="$N"
  cp app/build/outputs/apk/release/app-release.apk "$3"
  # an APK in the wrong channel would never install as an update: stop before publishing anything
  local info; info=$("$AAPT" dump badging "$3")
  [[ "$info" == "package: name='$2' versionCode='$N'"* ]] || { echo "$3 is not $2 v$N" >&2; exit 1; }
}
build main im.wills.mirror "$OUT/mirror-v$N.apk"
build public im.wills.mirror.pub "$OUT/mirror-public-v$N.apk"
if [ -n "${DRY_RUN:-}" ]; then ls -l "$OUT"; exit 0; fi

publish() { # folder, APK name without -vN
  local dir="$1" base="$2" apk="$1/$2-v$N.apk"
  mkdir -p "$dir"; cp "$OUT/$base-v$N.apk" "$apk"
  printf '{"versionCode": %s, "versionName": "v%s", "size": %s, "apkUrl": "https://raw.githubusercontent.com/%s/main/%s"}\n' "$N" "$N" "$(stat -c %s "$apk")" "$REPO" "$apk" > "$dir/version.json"
  # keep the three newest APKs in the tree (older ones stay in git history)
  ls "$dir/$base"-v*.apk | sort -V | head -n -3 | xargs -r git rm -q --cached --ignore-unmatch
  ls "$dir/$base"-v*.apk | sort -V | head -n -3 | xargs -r rm -f
}
publish updates mirror
if [ -n "${PUBLIC:-}" ]; then publish updates/public mirror-public; fi
git add updates scripts
git commit -q -m "Release v$N: $NOTES" -m "Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>${SESSION_URL:+
Claude-Session: $SESSION_URL}"
git -c push.negotiate=true push -q origin main
