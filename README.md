# CUKTECH 10 Cable Ultra Monitor

**Understand your charging performance. Every watt, every port, every session.**

Cuktech is an independent monitoring and recording app for the **CUKTECH 10 Cable Ultra 2-in-1 (C2C615U)**, available on macOS and Android.

Monitor charging in real time, automatically record charging sessions, analyze power delivery and synchronize your recording library across devices.

[Download for macOS](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/latest) · [Download for Android](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/android-v0.33.3) · [All releases](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases)

## Why use Cuktech over Mi Home?

Xiaomi Home (Mi Home) provides a convenient way to manage your cable and check its charging status. Cuktech takes monitoring further with detailed charging analysis, automatic recording, historical graphs and cross-platform access to your data.

Ever wondered…

- How much energy did your phone receive during a full charge?
- When did your device begin reducing its charging speed?
- How much power is lost between the cable’s input and outputs?
- Does connecting a second device affect charging performance?
- How do two different chargers compare under similar conditions?
- How much usable energy can your power bank deliver?

Cuktech gives you the measurements and tools to answer these questions.

## Features

### ⚡ Real-time monitoring

See exactly what is happening across both outputs and the cable’s input.

- Individual and combined output power
- Input power, voltage and current
- Per-port voltage, current and wattage
- Accumulated energy in watt-hours
- Live conversion efficiency and power loss
- Connected device identification and custom names
- Battery percentages when supported
- Bluetooth signal strength

Follow charging from your Mac’s menu bar or Android’s ongoing notification without keeping the main window open.

### 📈 Interactive live graphs

Visualize charging behavior as it happens.

- Power, voltage, current and energy graphs
- Simultaneous OUT1 and OUT2 monitoring
- Adjustable time ranges and interactive zoom
- Individual reading inspection
- Bluetooth signal history

Quickly identify charging fluctuations, power interruptions and changes in charging speed.

### 🔴 Automatic session recording

Cuktech can automatically detect when charging begins and ends.

- Configurable activity thresholds
- Adjustable start confirmation and idle timeout
- Capture readings immediately before and after charging activity
- Automatically discard idle-only recordings
- Continuous recording mode
- Background recording on Android
- Automatic local saving
- Rename recordings while charging continues

Connect your device, let it charge and review the results when you’re ready.

### 📊 Advanced graph viewer

Explore an entire charging session or zoom into a few seconds of activity.

| View | Measurements |
|---|---|
| Both | Individual and combined output power, energy by output and input power |
| OUT1 | Voltage, current, power, energy, combined output power and supported battery readings |
| OUT2 | Voltage, current, power, energy, combined output power and supported battery readings |
| Input | Input voltage, current and power alongside individual and combined output power |

The graph viewer includes the following tools.

- Interactive zooming and panning
- Adaptive graph scaling
- A full-session overview navigator
- Individual measurement toggles
- Automatic, full-range and custom axis limits
- Precise sample inspection
- Peak power identification
- CSV file support

Adaptive scaling keeps minor electrical fluctuations in perspective while preserving access to the original measurements.

[Explore the graph viewer](docs/viewer/README.md)

### 🔋 Energy and efficiency analysis

Understand how much energy enters the cable and how much reaches your devices.

| Measurement | What it tells you |
|---|---|
| Session input | Total energy supplied to the cable |
| Combined session energy | Total energy delivered across both outputs |
| Energy by output | Energy delivered through each port |
| Conversion loss | Difference between measured input and output energy |
| Session efficiency | Percentage of measured input energy delivered to the outputs |
| Coverage | How completely the charging session was captured |

Cuktech also identifies estimated energy during short measurement gaps and reports excluded intervals so you can assess the quality of each recording.

### 🗂️ Recording library

Find past charging sessions by their names and miniature power graphs.

- Automatically organized recording history
- Custom recording names
- Miniature charging graphs
- Expandable session statistics
- Multi-selection and bulk deletion
- Merge multiple recordings while preserving the originals
- CSV export for further analysis
- Open previously exported CSV files

Review a recording even while the current charging session continues.

### ☁️ Cross-device synchronization

Record a charging session on Android and analyze it later on your Mac.

Optional two-way synchronization through **Synology File Station** keeps your recording library consistent across devices.

- Automatic and manual synchronization
- Synchronization of completed recordings and their names
- Synchronized deletions
- Offline operation with automatic catch-up
- Authentication expiry notifications
- NAS metadata cleanup

Your recordings remain on your own devices and your own NAS. **Deleting a synced recording also removes it from the NAS and other connected devices on their next sync.**

### 🎛️ Cable settings

Manage supported cable settings directly from the app.

- Safe charging for each output
- UFCS charging controls
- SCP charging controls on OUT2
- Screen display controls
- Adjustable screen brightness
- Display rotation interval

Available settings depend on cable firmware. Changing charging modes may briefly interrupt power delivery.

### 🔒 Local-first and private

Cuktech communicates directly with your cable over Bluetooth.

- No Xiaomi account login within Cuktech
- No additional cloud account required
- Offline monitoring and recording
- Local recording storage
- Secure credential storage
- Optional synchronization through your own NAS
- No subscription required

You remain in control of your charging history.

## Designed for macOS and Android

Both apps share the same core monitoring, recording and analysis capabilities while following their respective platform’s design conventions.

| macOS | Android |
|---|---|
| Liquid Glass interface | Material You interface |
| Menu bar monitoring | Ongoing monitoring notification |
| Mouse and trackpad graph controls | Touch and pinch-to-zoom controls |
| Keyboard shortcuts | Touch-optimized recording management |
| Desktop recording analysis | Background mobile recording |
| System, light and dark themes | Dynamic colors, light and dark themes |

## Getting started

### Requirements

| Requirement | Details |
|---|---|
| Cable | CUKTECH 10 Cable Ultra 2-in-1 |
| Model | C2C615U |
| macOS | Apple silicon, macOS 27.2.1 or later |
| Android | Android 12 or later |
| Connection | Bluetooth |
| Authentication | Existing 24-character cable authentication token |

### Connecting your cable

1. Download and install Cuktech for your device.
2. Keep your cable registered in Mi Home.
3. Power the cable and disconnect Mi Home or any other app currently connected to it.
4. Open Cuktech and select **Scan**.
5. Select your cable and enter or import its authentication token.
6. Connect a device and begin monitoring.

Your cable’s authentication token is private. Never share it publicly.

## Downloads

| Platform | Download |
|---|---|
| macOS | [Download for Mac](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/latest) |
| Android | [Download APK](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/android-v0.33.3) |

Mac releases are self-signed and have not been notarized by Apple.

## Disclaimer

Cuktech is an independent project and is not affiliated with, endorsed by or sponsored by CUKTECH or Xiaomi.

Measurements are based on data reported by the cable. Results may vary with firmware, connected devices and measurement availability.
