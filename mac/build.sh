#!/bin/bash
# Zgradi "foqs. diktat.app" brez Xcode projekta: en swiftc, rocno sestavljen paket, lokalni podpis.
set -euo pipefail
cd "$(dirname "$0")"
BUILD="${1:-0}"
APP="build/foqs. diktat.app"
rm -rf build
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
swiftc -O -target arm64-apple-macos13.0 Sources/main.swift \
  -o "$APP/Contents/MacOS/FoqsDiktat" \
  -framework Cocoa -framework AVFoundation -framework Carbon -framework ApplicationServices
sed "s/__BUILD__/$BUILD/g" Info.plist > "$APP/Contents/Info.plist"
codesign --force --deep -s - "$APP"
cd build
ditto -c -k --keepParent "foqs. diktat.app" foqs-diktat-mac.zip
ls -la
