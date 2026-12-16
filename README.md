# CUKTECH 10 Cable Ultra Monitor

Native macOS app for the CUKTECH 10 Cable Ultra (2-in-1), featuring live Bluetooth power monitoring, energy tracking, charging controls, and session history. Built for Apple Silicon.

This independent project targets the C2C615U. Native apps are available for Android and macOS.

## Session graphs

In Recordings, open a saved recording or choose Open CSV. [See the viewer, controls and supported formats](docs/viewer/README.md).

Both clients open saved measurements directly and stream CSV files on export. Android caches card summaries and sparklines. macOS caches regenerated previews for older recordings. Under **Settings → Storage**, choose **Clear Cache** to remove these generated files. The apps rebuild previews as needed. Recordings, names, NAS credentials and sync state are preserved.

## Android

See the [Android guide](android/README.md) for installation, testing, and a phone preview. The [Android release](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/android-v0.33.1) runs on Android 12 or newer. Optional [Synology File Station sync](android/README.md#two-way-nas-sync) includes deletions across Android and [macOS](macos/README.md#synology-file-station-sync) devices.

## macOS

Download the Apple Silicon ZIP from [Releases](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/latest) and extract the app. Starting with 0.26.2, Mac releases use a [persistent self-signed certificate](macos/signing/README.md). Apple has not notarized these builds. Check the SHA-256 against the [release archive](CHANGELOG.md) before opening.

See the [macOS guide](macos/README.md) for setup, building and testing. Keep device credentials private.

## History

The version commits were reconstructed from saved project snapshots and original app archives. Commit dates reflect the import. The first two builds were called Current.

The v0.2 tag records the app archive only. Its source was unavailable, so the macOS folder at that tag retains v0.1.1.
