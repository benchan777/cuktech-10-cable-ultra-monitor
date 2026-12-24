# CUKTECH 10 Cable Ultra Monitor

Watch both charging ports live, record a full charge automatically and explore the results on your phone or Mac. Cuktech is an independent app for the **CUKTECH 10 Cable Ultra 2-in-1 (C2C615U)**.

**[Download for macOS](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/latest)** · **[Download for Android](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/android-v0.33.16)** · [All releases](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases)

## What Cuktech adds beyond Mi Home

- **Saved recordings** — Automatically save charging sessions to a local library for later review.
- **Accumulated energy** — Track watt-hours (Wh) throughout each session for OUT1, OUT2 and both ports combined.
- **Efficiency and loss** — See how much input energy reached your devices and how much was lost during conversion.
- **Charging history** — Explore past sessions with interactive graphs, export readings to CSV or sync recordings between Android and macOS through a Synology NAS.

## Recordings

Automatically record when either port starts charging and stop after both go idle. Adjust the threshold and timeout or record continuously. Rename active sessions, merge completed recordings or export CSV files.

Recordings keep your custom names. Otherwise, Cuktech uses the device name or, for unidentified devices, the highest combined power measured at one instant (for example, **27 W charging session**). This also applies to older recordings. Clear a custom name to restore the automatic title.

**macOS on the left, Android on the right.** Select a screenshot to enlarge it.

<p align="center">
  <a href="docs/screenshots/mac-recordings.png"><img src="docs/screenshots/mac-recordings.png" width="57%" alt="macOS Recordings list with power graphs, per-port energy and combined totals"></a>
  <a href="docs/screenshots/android-recordings.png"><img src="docs/screenshots/android-recordings.png" width="38%" alt="Android Recordings list showing the same sessions and their power graphs"></a>
</p>

## Graph viewer

Inspect a single reading or zoom out to the whole session. Switch between **Both**, **OUT1**, **OUT2** and **Input** without losing your place. Here, power stays near 21 W in cyan while energy accumulates in purple.

<p align="center">
  <a href="docs/screenshots/mac-viewer.png"><img src="docs/screenshots/mac-viewer.png" width="70%" alt="macOS graph viewer with a power trace, cumulative energy and a tooltip for the selected sample"></a>
  <a href="docs/screenshots/android-viewer.png"><img src="docs/screenshots/android-viewer.png" width="24%" alt="Android graph viewer showing the same charge with a sample selected at 5 minutes 35 seconds"></a>
</p>

[Explore graph controls and supported CSV formats](docs/viewer/README.md)

## Live monitoring and cable controls

- Track voltage, current, power and energy. Check battery levels when reported, and follow charging from the Mac menu bar or Android notification.
- Review sampling coverage and see how much energy was estimated during brief gaps.
- Adjust screen brightness, display rotation and supported charging modes. Changing modes can briefly interrupt power.

## Getting started

Requires **Android 12 or later** or **macOS 27.2.1 or later on Apple silicon**. Mac builds are self-signed and have not been notarized by Apple.

### Get your cable token

1. Register your cable in Xiaomi Home. Cuktech needs its **24-character hexadecimal token** to connect over Bluetooth.
2. One option is [Xiaomi Cloud Tokens Extractor](https://github.com/PiotrMachowski/Xiaomi-cloud-tokens-extractor), a third-party tool that accesses your Xiaomi account. Review it before use. On a trusted computer, sign in with the cable owner’s account and select the same region as Xiaomi Home.
3. Find your C2C615U and copy its **TOKEN** field. The **BLE KEY** is a separate value. Keep the token and extractor output private.
4. Leave the cable registered, power it and disconnect Xiaomi Home or any other Bluetooth client. In Cuktech, choose **Scan**, select the cable and enter or import the token.

### Optional Synology NAS sync

**Monitoring and recording work offline without a NAS.** Automatic sync between Mac and Android requires a Synology NAS running File Station. You can also transfer CSV files manually.

1. In DSM, create a dedicated folder and give a non-admin account permission to read, write, create folders and delete files. Enable two-factor authentication.
2. On Mac, open **Settings → Recording sync → Synology File Station**. On Android, open **☰ → Recording sync**.
3. On both devices, enter the same NAS IPv4 address, HTTPS port (usually 5001) and File Station path, such as `/home/Cuktech`. If prompted, verify the certificate fingerprint against DSM before accepting it.
4. Enter the DSM account, password and authenticator code. Select **Remember connection** and **Test connection**. Once the test succeeds, enter a fresh code and choose **Enable two-way sync** on each device.

With a trusted connection, automatic sync is on by default when you enable two-way sync. Turn off **Automatic sync** for manual transfers. Completed recordings, names and deletions sync both ways. **Deleting a synced recording also removes it from the NAS and other devices on their next sync.**

[Mac setup details](macos/README.md#synology-file-station-sync) · [Android setup details](android/README.md#synology-file-station-connection-test)

Cuktech is independent of CUKTECH and Xiaomi. Measurements depend on the cable and its firmware.
