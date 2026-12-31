#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export JAVA_HOME="${JAVA_HOME:-$HOME/Library/Java/temurin-17/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
GRADLE_BIN="${GRADLE_BIN:-$HOME/Library/Gradle/gradle-8.10.2/bin/gradle}"

cd "$PROJECT_DIR"
VERSION_NAME="$(sed -n 's/.*versionName = "\([^"]*\)".*/\1/p' "$PROJECT_DIR/app/build.gradle.kts" | head -n 1)"
VERSION_NAME="${VERSION_NAME:-1.4.0}"

mkdir -p "$PROJECT_DIR/releases"

if [ -f "$PROJECT_DIR/keystore.properties" ]; then
  "$GRADLE_BIN" testDebugUnitTest assembleRelease "$@"
  OUT_APK="$PROJECT_DIR/releases/LiteKey-v${VERSION_NAME}-release.apk"
  cp "$PROJECT_DIR/app/build/outputs/apk/release/app-release.apk" "$OUT_APK"
  echo "Signed Release APK ready at: $OUT_APK"
else
  "$GRADLE_BIN" testDebugUnitTest assembleDebug "$@"
  OUT_APK="$PROJECT_DIR/releases/LiteKey-v${VERSION_NAME}-debug.apk"
  cp "$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk" "$OUT_APK"
  echo "Debug APK ready at: $OUT_APK"
fi
