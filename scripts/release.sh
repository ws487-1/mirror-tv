#!/usr/bin/env bash
# Build, sign and publish a numbered Mirror build into updates/ (APK + version.json) on main.
# The app's self update reads raw.githubusercontent.com/ws487-1/mirror-tv/main/updates/version.json.
# Usage: scripts/release.sh N "notes"
set -euo pipefail
N="$1"; NOTES="${2:-Mirror v$N}"
REPO=ws487-1/mirror-tv
cd "$(dirname "$0")/.."
# Android 7+ guard (round 20): walk the app on API 24 and 35 first; assembleRelease also fails on any unguarded
# newer-Android call (lint NewApi is fatal in app/build.gradle.kts)
./gradlew --no-daemon -q :app:testDebugUnitTest --tests '*Android7Smoke*'
./gradlew --no-daemon -q :app:assembleRelease -PversionCode="$N" -PversionName="$N"
mkdir -p updates
cp app/build/outputs/apk/release/app-release.apk "updates/mirror-v$N.apk"
SIZE=$(stat -c %s "updates/mirror-v$N.apk")
printf '{"versionCode": %s, "versionName": "v%s", "size": %s, "apkUrl": "https://raw.githubusercontent.com/%s/main/updates/mirror-v%s.apk"}\n' "$N" "$N" "$SIZE" "$REPO" "$N" > updates/version.json
# keep the three newest APKs in the tree (older ones stay in git history)
ls updates/mirror-v*.apk | sort -V | head -n -3 | xargs -r git rm -q --cached --ignore-unmatch
ls updates/mirror-v*.apk | sort -V | head -n -3 | xargs -r rm -f
git add updates scripts
git commit -q -m "Release v$N: $NOTES" -m "Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>" -m "Claude-Session: https://claude.ai/code/session_019Et1YiC84M5xLLP6wmovco"
git -c push.negotiate=true push -q origin main
