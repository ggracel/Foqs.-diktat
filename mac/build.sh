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
# Podpis: stalen (lasten certifikat), ce je na voljo, sicer zacasen. S stalnim podpisom Mac
# po posodobitvi obdrzi dovoljenji za mikrofon in Dostopnost.
SIGNED="zacasen"
if [ -n "${SIGN_ID:-}" ]; then
  if codesign --force --deep -s "$SIGN_ID" ${SIGN_KEYCHAIN:+--keychain "$SIGN_KEYCHAIN"} "$APP"; then
    SIGNED="stalen"
  else
    echo "OPOZORILO: stalen podpis ni uspel, uporabljam zacasnega"
  fi
fi
if [ "$SIGNED" = "zacasen" ]; then
  codesign --force --deep -s - "$APP"
fi
echo "$SIGNED" > build/podpis.txt
codesign -d -r- "$APP" 2>&1 | tail -n 2 || true
cd build
ditto -c -k --keepParent "foqs. diktat.app" foqs-diktat-mac.zip
ls -la
