#!/bin/bash
set -e

echo "==> Compiling music Release binary..."
swift build -c release

APP_NAME="Music.app"

echo "==> Assembling $APP_NAME..."
rm -rf "$APP_NAME"
mkdir -p "$APP_NAME/Contents/MacOS"
mkdir -p "$APP_NAME/Contents/Resources"

# Copy executable
cp .build/release/music "$APP_NAME/Contents/MacOS/"

# Copy Info.plist
cp music/Resources/Info.plist "$APP_NAME/Contents/"

# Compile app icon assets
if [ -d "music/Resources/Assets.xcassets" ]; then
    echo "==> Compiling application icons..."
    actool music/Resources/Assets.xcassets \
      --compile "$APP_NAME/Contents/Resources" \
      --platform macosx \
      --minimum-deployment-target 15.0 \
      --app-icon AppIcon \
      --accent-color AccentColor \
      --output-partial-info-plist /tmp/assetcatalog_generated_info.plist || true
fi

# Code sign
echo "==> Signing application bundle..."
codesign --force --deep --sign - \
  --entitlements music/Resources/music.entitlements \
  "$APP_NAME"

# Package into DMG
echo "==> Packaging into DMG image..."
STAGING_DIR="dmg_staging"
DMG_NAME="music.dmg"
rm -rf "$STAGING_DIR" "$DMG_NAME" Music.dmg dist
mkdir -p "$STAGING_DIR"
ditto "$APP_NAME" "$STAGING_DIR/$APP_NAME"
ln -s /Applications "$STAGING_DIR/Applications"

hdiutil create -volname "Music" -srcfolder "$STAGING_DIR" -ov -format UDZO "$DMG_NAME"
rm -rf "$STAGING_DIR"
cp "$DMG_NAME" Music.dmg 2>/dev/null || true

echo "=========================================="
echo "==> Build successful!"
echo "  1. App bundle: $APP_NAME"
echo "  2. DMG image:  $DMG_NAME (and Music.dmg)"
echo "=========================================="
