# Cuktech for CUKTECH 10 Cable Ultra

An independent, local SwiftUI monitor for the C2C615U. Version 0.13 supports experimental owner-authorized Standard BLE sessions and separate demo data. Requires Apple silicon and macOS 27.2.1 or later. No Intel slice, cloud service, Xiaomi login, external SDK, or dependency manager.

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
3. Under Settings → Device → Cable information check for FE95 and characteristic 0004. The captured firmware was 2.1.1_0016. A newer version can differ. Read firmware retries the same read. Signal strength refreshes every five seconds.
4. Unplug and reconnect power to check automatic reconnect. Disconnect stops automatic retries. If permission is denied, enable Cuktech under System Settings → Privacy & Security → Bluetooth.
5. Copy report copies service and characteristic IDs, properties, connection events and firmware. It omits MAC addresses and raw payloads. Review before sharing. The 600-event log stays in memory and includes timing, setting values, reply metadata, packet failures, and session events. Optional notifications cover unexpected Bluetooth loss, which does not establish that charging stopped.

## Preview

Disconnect, then choose Settings → Advanced → Troubleshooting tools → Start demo. A one-minute synthetic history is followed by one simulated sample per second. The menu bar labels demo wattage. Graphs cover the last 1, 5 or 15 minutes. CSV exports include a demo source column. Energy uses trapezoidal integration, skipping gaps longer than five seconds. Save session starts a fresh recording. Sessions roll over at 3,600 samples. Exit or quit discards the unsaved segment. Saved sessions are stored locally under the sandbox's Application Support/Cuktech/Sessions.json. The preset is saved in local preferences. Demo switches do not change the sample waveform or send commands. The Shortcuts action opens the monitor.

## Protocol status

The Monitor authorization panel accepts an existing 12-byte Xiaomi Standard BLE token as 24 hexadecimal characters. Type it in the secure field or choose a plain text file containing only the token. The file remains on disk. Choose Authenticate to start verification. This app cannot enroll a new owner or obtain this token from Xiaomi. Keep it private. Only save a verified key in Keychain if desired. Forget removes the local copy. Disconnect ends the session. Device credentials and raw power strings are excluded from Copy report.

The handshake, encrypted MIoT v2 reads, manual refresh and brightness control are experimental. Unknown formats remain visible as raw text in Settings → Advanced → Diagnostics & logs. After authorization, the app listens for encrypted MIoT v2 property changes. Power decoding uses the 2.5 and 2.12 layouts inferred from tsunglung/esphome-cuktech-ble revision 00c0d8f. Displayed measurements expire after 15 seconds without fresh data. The live CSV records up to 3,600 output samples and includes input values received within the preceding two seconds. Live history saves on the first sample, every 30 seconds and at disconnect. Sessions are segmented at 3,600 samples and share a boundary sample for integration. The monitor accumulates OUT1, OUT2 and combined Wh until disconnect. Live five-second loss and efficiency are estimates and require two readings within two seconds, positive input of at least 0.1 W and output no greater than input.

The Monitor tab loads one setting at a time and checks each change with a targeted read. Display, rotation, lock, page, individual safe charging, UFCS and OUT2 SCP are experimental. The user verified brightness changes and telemetry on 0.4. Reset stays disabled. After one successful login with a saved key in 0.5, the app looks for that cable on launch unless disabled under Diagnostics. App Intents metadata requires an Xcode build.

## Passive capture

Under Settings, scan and choose Listen, then mark Idle, OUT1, OUT2 or Both as the load changes. Connect & listen moves from advertisements to GATT, using the same capture. Repeat the load sequence. Only 0005, 001A, 001B, 001C and vendor 5F01 are subscribed. CoreBluetooth configures notification descriptors. The app reads firmware, 0005 and the vendor value, with no device commands or login. A pending read and a notification share a callback on macOS. Sample labels the first value after a read request on a subscribed characteristic. Markers repeat reads when possible. End capture stops and disconnects. CSV retains up to 12,000 recent rows locally in memory until export, replacement or quit. The known MiBeacon hardware address is masked. Review other binary data before sharing.

## Version 0.7
Monitor combines input, total and per-port energy with the controls. Settings refresh automatically after login. Cached values belong to the selected peripheral and firmware and are disabled until live confirmation. Diagnostics has individual read retries. On firmware 2.1.1_0016 lock and page reads are manual until successful. Rotation zero is displayed as Off if reported. It is not written by this app.

Only verified frames can advance the 64-counter receive window. A late frame cannot replace a newer reading for the same field. USB vendor/product codes and battery percentages are experimental, based on the ESPHome layout for properties 2.9 and 2.5. They expire after 4 seconds without a fresh report in version 0.8 and are excluded from the copied report and power CSV.

## Version 0.8
Click the pencil to name a recognized device. Names apply to the same USB vendor and product on either port. Battery graphics include the reported percentage and disappear when unavailable. Efficiency and loss average paired power samples over five seconds. Live watts and energy still use unrounded individual readings. Protocol switches indicate allowed charging modes. The active contract is unknown.

## Version 0.9

Automatic telemetry drives the monitor. Refresh requests one update of power and brightness. The recurring poll has been removed.

Open Device energy and sampling in Monitor or Sessions. Energy integrates adjacent samples using a continuous clock. Legacy recordings use saved wall times. Coverage is the fraction of time between the first and latest readings in intervals up to two seconds. Intervals above two seconds through five seconds contribute an estimate included in displayed totals. Longer gaps contribute no energy. The app cannot account for charging outside the recording window. Input energy, loss and efficiency use intervals with input readings at both ends. Loss can be negative because the cable samples input and output asynchronously.

A device total combines both ports for a USB vendor and product pair. Devices sharing those IDs are grouped. Unidentified and changing IDs are pooled separately. Session files on this Mac include the reported USB product identifiers. Power CSV and copied reports omit those identifiers and custom names.

Diagnostics shows interval statistics, offset changes in unrecognized fields, and calibration. Each cable starts with a multiplier of 1.000 per output. At a steady reference load, divide independently measured watts by uncorrected cable watts and apply the result to the corresponding port. The allowed range is 0.800 to 1.200. Future output watts and Wh reflect this adjustment. Voltage, current and input remain unadjusted. CSV includes factors, elapsed seconds and interval classifications. No protocol detection is performed.

## Version 0.10

After authentication, click the connection indicator for session details, last output time and Refresh. Green indicates fresh output, yellow indicates a connection or authorization in progress, orange indicates no new output for 15 seconds, red indicates failed authentication and gray indicates disconnection. Diagnostics contains the firmware version and saved-key removal.

The monitor shows combined output in cyan, input in blue, efficiency in mint and loss in amber. Each output card retains device and battery details when reported, watts, volts, amps and session energy. The power curve appears before Cable settings. Expand Cable settings to change charging and screen controls. The disclosure arrow remembers the last state locally. The session summary follows the settings panel.

## Version 0.11

The Monitor toolbar and range controls use SwiftUI glass. Appearance defaults to System. Settings lets you choose Light or Dark. The app respects macOS contrast, transparency and motion preferences. Hover over a chart to read the nearest sample for both ports. Its vertical range follows the visible peak. Gaps longer than five seconds break the curves.

Sessions shows device names and small power charts. Expand each recording for measured energy, sampling and the full chart. Use the checkboxes or Select All, then Delete Selected. Review the count before confirming. The active recording is locked. Previously saved segments are separate recordings. Identifiers and names represent USB product pairs and may be shared across devices. Older sessions without identifiers show Unidentified device.

Settings replaces Diagnostics. Connection holds connection and notification preferences. Device contains cable information, firmware refresh and Keychain management. Measurements contains sampling statistics and output calibration. Under Advanced, Diagnostics & logs contains the report, packet summary, raw fields and connection log. Troubleshooting tools contains manual checks, capture tools and demo mode. Expanded Settings groups are remembered locally.

## Version 0.12

The compact toolbar retains the cable model and version beside Cuktech. Connection controls sit at the trailing edge. Navigation remains fixed above scrolling content with the top edge effect disabled. The window uses midnight charcoal in dark mode with solid teal and warm graphite output cards, a lighter slate for nested panels and muted blue-gray outlines. Light mode retains its system background and white cards. Measurement colors and chart gradients are unchanged.

## Version 0.13

Use the centered title-bar tabs or ⌘1, ⌘2 and ⌘3 to switch pages. Narrow windows show symbols with tooltips. The graph menu remembers Power, Accumulated energy, Voltage, Current or Bluetooth signal across launches. Hover to inspect samples. Energy is cumulative from the start of the live session or saved recording segment, independent of the visible range. CSV exports include output Wh. Bluetooth signal is a single cable reading in dBm collected approximately every five seconds. Signal samples are saved separately in the local session history. Older recordings and demos have no Bluetooth history.

On Monitor, choose Reset Session beside Export CSV and confirm Save and Reset. The current recording is saved before totals and history clear. If the save fails, the recording continues. Calibration, settings and the authenticated connection remain active.
