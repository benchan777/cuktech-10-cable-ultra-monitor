# Cuktech for CUKTECH 10 Cable Ultra

An independent, local SwiftUI monitor for the C2C615U. Version 0.4 supports experimental owner-authorized Standard BLE sessions and separate demo data. Requires Apple silicon and macOS 27.2.1 or later. No Intel slice, cloud service, Xiaomi login, external SDK, or dependency manager.

## Run on your Mac

1. Install and launch Xcode 27.2.1 or newer, including the macOS SDK.
2. Open Cuktech.xcodeproj, select Cuktech and My Mac, then press Command-R. The project uses local signing. Alternatively, in this folder run the commands below.

```sh
bash build.sh
open build/Cuktech.app
```

The build script runs the Swift checks and verifies the architecture, minimum version, Bluetooth usage description and signature of the local app. This source package has no precompiled or notarized binary.

## First hardware check

1. Power the cable. Disconnect nRF Connect and close Xiaomi Home so the phone releases its link. Leave the cable registered.
2. Choose Scan and allow Bluetooth access. Select the product 30415 entry. The short identifier is local to CoreBluetooth. A name-only match has lower confidence.
3. Under Diagnostics check for FE95 and characteristic 0004. The captured firmware was 2.1.1_0016. A newer version can differ. Read firmware retries the same read. Signal strength refreshes every five seconds.
4. Unplug and reconnect power to check automatic reconnect. Disconnect stops automatic retries. If permission is denied, enable Cuktech under System Settings → Privacy & Security → Bluetooth.
5. Copy report copies service and characteristic IDs, properties, connection events and firmware. It omits MAC addresses and raw payloads. Review before sharing. The log is held in memory. Optional notifications cover unexpected Bluetooth loss, which does not establish that charging stopped.

## Preview

Disconnect, then choose Demo. A one-minute synthetic history is followed by one simulated sample per second. The menu bar labels demo wattage. Graphs cover the last 1, 5 or 15 minutes. CSV exports include a demo source column. Energy uses trapezoidal integration, skipping gaps longer than five seconds. Save session starts a fresh recording. Sessions roll over at 3,600 samples. Exit or quit discards the unsaved segment. Saved sessions are stored locally under the sandbox's Application Support/Cuktech/Sessions.json. The preset is saved in local preferences. Demo switches do not change the sample waveform or send commands. The Shortcuts action opens the monitor.

## Protocol status

Monitor → Authorize accepts an existing 12-byte Xiaomi Standard BLE token as 24 hexadecimal characters. Type it in the secure field or choose a plain text file containing only the token. The file remains on disk. Choose Authenticate to start verification. This app cannot enroll a new owner or obtain this token from Xiaomi. Keep it private. Only save a verified key in Keychain if desired. Forget removes the local copy. Disconnect ends the session. Device credentials and raw power strings are excluded from Copy report.

The handshake, encrypted MIoT v2 reads, optional two-second polling and brightness control are experimental. Unknown formats remain visible as raw text in Diagnostics. After authorization, the app listens for encrypted MIoT v2 property changes. Power decoding uses the 2.5 and 2.12 layouts inferred from tsunglung/esphome-cuktech-ble revision 00c0d8f. Displayed measurements expire after 15 seconds without fresh data. The live CSV records up to 3,600 output samples and includes input values received within the preceding two seconds. Save this CSV before disconnecting. Energy spans the current session. The cable has not been tested with this implementation. Other writes and reset are disabled. App Intents metadata requires an Xcode build.

## Passive capture

Scan, choose Listen, then mark Idle, OUT1, OUT2 or Both as the load changes. Connect & listen moves from advertisements to GATT, using the same capture. Repeat the load sequence. Only 0005, 001A, 001B, 001C and vendor 5F01 are subscribed. CoreBluetooth configures notification descriptors. The app reads firmware, 0005 and the vendor value, with no device commands or login. A pending read and a notification share a callback on macOS. Sample labels the first value after a read request on a subscribed characteristic. Markers repeat reads when possible. End capture stops and disconnects. CSV retains up to 12,000 recent rows locally in memory until export, replacement or quit. The known MiBeacon hardware address is masked. Review other binary data before sharing.
