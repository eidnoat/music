#!/bin/bash
set -e

echo "==> Building Music for Android..."

cd android

if command -v gradle >/dev/null 2>&1; then
    GRADLE_CMD="gradle"
elif [ -f "./gradlew" ]; then
    chmod +x ./gradlew
    GRADLE_CMD="./gradlew"
else
    GRADLE_CMD="gradle"
fi

echo "==> Using Gradle: $GRADLE_CMD"
echo "==> Running assembleRelease..."
$GRADLE_CMD assembleRelease || $GRADLE_CMD assembleDebug

APK_PATH=""
if [ -f "app/build/outputs/apk/release/app-release-unsigned.apk" ]; then
    APK_PATH="app/build/outputs/apk/release/app-release-unsigned.apk"
elif [ -f "app/build/outputs/apk/release/app-release.apk" ]; then
    APK_PATH="app/build/outputs/apk/release/app-release.apk"
elif [ -f "app/build/outputs/apk/debug/app-debug.apk" ]; then
    APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
else
    APK_PATH=$(find app/build/outputs/apk -type f -name "*.apk" 2>/dev/null | head -n 1)
fi

cd ..

if [ -n "$APK_PATH" ] && [ -f "android/$APK_PATH" ]; then
    echo "==> Found APK: android/$APK_PATH"
    cp "android/$APK_PATH" music.apk
    cp "android/$APK_PATH" Music.apk
    echo "=========================================="
    echo "==> Build successful!"
    echo "  1. APK package: music.apk"
    echo "  2. APK package: Music.apk"
    echo "=========================================="
else
    echo "==> Error: Could not locate built APK."
    exit 1
fi
