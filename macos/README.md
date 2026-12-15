# Current for CUKTECH 10 Cable Ultra

An independent, local SwiftUI monitor for the C2C615U. Version 0.1 is a read-only Bluetooth diagnostic app with a separate interactive demo. Requires Apple silicon and macOS 27.2.1 or later. No Intel slice, cloud service, Xiaomi login, external SDK, or dependency manager.

## Run on your Mac

1. Install and launch Xcode 27.2.1 or newer, including the macOS SDK.
2. Open Current.xcodeproj, select Current and My Mac, then press Command-R. The project uses local signing. Alternatively, in this folder run the commands below.

```sh
bash build.sh
open build/Current.app
```

The build script runs the Swift checks and verifies the architecture, minimum version, Bluetooth usage description and signature of the local app. This source package has no precompiled or notarized binary.

## First hardware check

1. Power the cable. Disconnect nRF Connect and close Xiaomi Home so the phone releases its link. Leave the cable registered.
2. Choose Scan and allow Bluetooth access. Select the product 30415 entry. The short identifier is local to CoreBluetooth. A name-only match has lower confidence.
3. Under Diagnostics check for FE95 and characteristic 0004. The captured firmware was 2.1.1_0016. A newer version can differ. Read firmware retries the same read. Signal strength refreshes every five seconds.
4. Unplug and reconnect power to check automatic reconnect. Disconnect stops automatic retries. If permission is denied, enable Current under System Settings → Privacy & Security → Bluetooth.
5. Copy report copies service and characteristic IDs, properties, connection events and firmware. It omits MAC addresses and raw payloads. Review before sharing. The log is held in memory. Optional notifications cover unexpected Bluetooth loss, which does not establish that charging stopped.

## Preview

Disconnect, then choose Demo. A one-minute synthetic history is followed by one simulated sample per second. The menu bar labels demo wattage. Graphs cover the last 1, 5 or 15 minutes. CSV exports include a demo source column. Energy uses trapezoidal integration, skipping gaps longer than five seconds. Save session starts a fresh recording. Sessions roll over at 3,600 samples. Exit or quit discards the unsaved segment. Saved sessions are stored locally under the sandbox's Application Support/Current/Sessions.json. The preset is saved in local preferences. Demo switches do not change the sample waveform or send commands. The Shortcuts action opens the monitor.

## Protocol status

The observed FE95 advertisement starts with 10 59 CF 76 00 and includes the cable address. It identifies product 30415, MiBeacon v5 and registered Standard authentication. The advertisement carries no power samples. The concrete GATT adapter only performs discovery, RSSI and the firmware read. It issues no writes. Xiaomi authentication, encrypted transport, live charging telemetry, device settings, factory reset, and firmware installation are unavailable. Do not assume a successful Bluetooth connection means the application session is authorized.

Sources/Core.swift parses inner MIoT envelopes and typed get-property responses. It is tested against synthetic frames and has no access to encrypted packets. Before integrating live data, establish an authorized Xiaomi session, validate the behavior of 001A and 001B with this firmware and decode the actual string layouts for 2.5, 2.6 and 2.12 under known loads. Confirm property values by reading back changes. Do not use demo values for live state. The CUKTECH version 90 plugin was absent from the APK.

The confirmed UI maps to service 2 properties 1, 2, 3, 13 and 14 for display settings, services 3 and 4 properties 6 and 7 for safe charging and UFCS, and service 4 property 8 for SCP. The brightness UI uses 10–100. The public schema lists additional settings that the observed app does not show.

[MIoT schema](https://miot-spec.org/miot-spec-v2/instance?type=urn:miot-spec-v2:device:fitting:0000A0D1:njcuk-c2c615:1)

Run bash test.sh to check Swift parsing, decoder fixtures, data handling and a simulated connection lifecycle. The mock is for state transitions only. It cannot check Apple framework compatibility, entitlements or hardware.
