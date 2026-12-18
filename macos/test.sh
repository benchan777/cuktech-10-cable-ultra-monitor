#!/bin/bash
set -eu
cd "$(dirname "$0")"
if [[ $(uname) == Darwin ]]; then
    SDKROOT=$(xcrun --sdk macosx27.0 --show-sdk-path)
    export SDKROOT
fi
tmp=$(mktemp -d)
trap 'rm -f "$tmp/checks" "$tmp/link" "$tmp/Radio.swift" "$tmp/crypto.o"; rmdir "$tmp"' EXIT
swiftc -frontend -parse Sources/*.swift Tests/RecordingFilterChecks.swift
if [[ $(uname) == Darwin ]]; then
    swiftc Sources/RecordingFilters.swift Tests/RecordingFilterChecks.swift -o "$tmp/checks"
    "$tmp/checks"
fi
for name in GraphTest ChartTest CableTest Performance; do
    cc -I Sources/Viewer -O2 "Tests/Viewer/$name.c" -o "$tmp/checks" -lm
    "$tmp/checks" ../android/src/test/resources/mac.csv
done
args=()
if [[ $(uname) == Linux ]]; then cc -c Tests/Mock/crypto.c -o "$tmp/crypto.o"; args=("$tmp/crypto.o" -lcrypto -I Tests/Linux); fi
swiftc Sources/Core.swift Sources/Session.swift Sources/Storage.swift "${args[@]}" Tests/main.swift -o "$tmp/checks"
"$tmp/checks"
cat Tests/Mock/Stubs.swift > "$tmp/Radio.swift"
sed '/^import /d' Sources/Radio.swift >> "$tmp/Radio.swift"
swiftc Sources/Core.swift Sources/Session.swift Sources/Storage.swift "${args[@]}" "$tmp/Radio.swift" Tests/Mock/main.swift -o "$tmp/link"
"$tmp/link"
swiftc Sources/Core.swift Sources/Session.swift Sources/Storage.swift Sources/Wire.swift Sources/Sync.swift "${args[@]}" Tests/SyncChecks.swift -o "$tmp/checks"
"$tmp/checks" "$tmp"
