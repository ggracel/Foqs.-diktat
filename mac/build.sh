#!/bin/bash
# Ponovni poskus gradnje 15. 12. (GitHub prej ni dodelil racunalnika za gradnjo).
# Zgradi "foqs. diktat.app" brez Xcode projekta: en swiftc, rocno sestavljen paket, lokalni podpis.
set -euo pipefail
cd "$(dirname "$0")"
BUILD="${1:-0}"
APP="build/foqs. diktat.app"
rm -rf build
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
# Ikona aplikacije iz mac/AppIcon.png (1024 px). Ce kaj ne uspe, gradnja gre naprej brez ikone.
if [ -f AppIcon.png ]; then
  ICS="build/AppIcon.iconset"
  mkdir -p "$ICS"
  for s in 16 32 128 256 512; do
    d=$((s * 2))
    sips -z $s $s AppIcon.png --out "$ICS/icon_${s}x${s}.png" >/dev/null || true
    sips -z $d $d AppIcon.png --out "$ICS/icon_${s}x${s}@2x.png" >/dev/null || true
  done
  if ! iconutil -c icns "$ICS" -o "$APP/Contents/Resources/AppIcon.icns"; then
    echo "OPOZORILO: ikone ni bilo mogoce narediti"
  fi
  rm -rf "$ICS"
fi
# Meje za preverjanje tipov: ce se prevajalnik zatakne pri enem izrazu, naj to javi kot napako, ne da visi.
swiftc -O -target arm64-apple-macos13.0 Sources/main.swift \
  -Xfrontend -solver-expression-time-threshold=15 \
  -Xfrontend -warn-long-expression-type-checking=400 \
  -Xfrontend -warn-long-function-bodies=1500 \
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
