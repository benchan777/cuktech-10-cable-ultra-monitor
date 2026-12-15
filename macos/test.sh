#!/bin/bash
set -eu
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -f "$tmp/checks" "$tmp/link" "$tmp/Radio.swift"; rmdir "$tmp"' EXIT
swiftc -frontend -parse Sources/*.swift
swiftc Sources/Core.swift Tests/main.swift -o "$tmp/checks"
"$tmp/checks"
cat Tests/Mock/Stubs.swift > "$tmp/Radio.swift"
sed '/^import /d' Sources/Radio.swift >> "$tmp/Radio.swift"
swiftc Sources/Core.swift "$tmp/Radio.swift" Tests/Mock/main.swift -o "$tmp/link"
"$tmp/link"
