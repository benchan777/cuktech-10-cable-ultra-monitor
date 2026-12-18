#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
if [[ $(uname -s) != Darwin || $(sysctl -n hw.optional.arm64) != 1 ]]; then
    echo "Cuktech requires an Apple silicon Mac running macOS 27.2.1 or later."
    exit 1
fi
./test.sh
xcodebuild -project Cuktech.xcodeproj -target Cuktech -configuration Release -sdk macosx27.0 ARCHS=arm64 ONLY_ACTIVE_ARCH=NO CONFIGURATION_BUILD_DIR="$PWD/build" build
app="$PWD/build/Cuktech.app"
test "$(lipo -archs "$app/Contents/MacOS/Cuktech")" = arm64
test "$(/usr/libexec/PlistBuddy -c 'Print :LSMinimumSystemVersion' "$app/Contents/Info.plist")" = 27.2.1
/usr/libexec/PlistBuddy -c 'Print :NSBluetoothAlwaysUsageDescription' "$app/Contents/Info.plist"
codesign --verify --strict "$app"
echo "Built $app"
if [[ ${1:-} == --release ]]; then
    version=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$app/Contents/Info.plist")
    bash signing/package.sh "$app" "$PWD/build/Cuktech-$version-macOS-arm64.zip"
fi
