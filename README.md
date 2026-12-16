# CUKTECH 10 Cable Ultra Monitor

Watch both charging ports live, record a full charge automatically and explore the results on your phone or Mac. Cuktech is an independent app for the **CUKTECH 10 Cable Ultra 2-in-1 (C2C615U)**.

**[Download for macOS](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/latest)** · **[Download for Android](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/android-v0.33.3)** · [All releases](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases)

## Why use Cuktech alongside Mi Home?

Keep your cable registered in Xiaomi Home (Mi Home). Use Cuktech to see how charging changes over time, compare sessions and keep your own history.

| What you want to know | Where to look |
| --- | --- |
| Did plugging in my phone slow down my laptop? | Compare OUT1 and OUT2 power before and after you connected the second device. |
| How much energy did each device receive? | Check watt-hours for each port and the combined session total. |
| When did fast charging slow down? | Find peak power in the graph viewer and follow the curve as charging tapers off. |
| How much energy did the cable lose? | Compare input and output energy, conversion loss and efficiency in the session summary. |

## Recordings

Set a power threshold and an idle timeout. Recording starts when either port becomes active and stops after both go idle. Short pauses stay in the same session. For low-power accessories, you can record continuously.

Find a charge by its name or miniature power graph. Rename a session while it runs, merge completed recordings while keeping the originals, or export the readings as CSV.

**macOS and Android** · Select any screenshot to enlarge it.

<p align="center">
  <a href="docs/screenshots/mac-recordings.png"><img src="docs/screenshots/mac-recordings.png" width="57%" alt="macOS Recordings list with power graphs, per-port energy and combined totals"></a>
  <a href="docs/screenshots/android-recordings.png"><img src="docs/screenshots/android-recordings.png" width="38%" alt="Android Recordings list showing the same sessions and their power graphs"></a>
</p>

## Graph viewer

Zoom into a few seconds while keeping the full session in view below. Switch between **Both**, **OUT1**, **OUT2** and **Input** without losing your place. Inspect individual readings, isolate a trace or set your own axis limits.

In this nine-minute charge, the cyan line shows power holding near 21 W while the purple line tracks accumulated energy. Both apps show the same recording.

<p align="center">
  <a href="docs/screenshots/mac-viewer.png"><img src="docs/screenshots/mac-viewer.png" width="70%" alt="macOS graph viewer with a power trace, cumulative energy and a tooltip for the selected sample"></a>
  <a href="docs/screenshots/android-viewer.png"><img src="docs/screenshots/android-viewer.png" width="24%" alt="Android graph viewer showing the same charge with a sample selected at 5 minutes 35 seconds"></a>
</p>

[Explore graph controls and supported CSV formats](docs/viewer/README.md)

## Live monitoring and cable controls

- Track voltage, current, power and energy. Check battery levels when reported, and follow charging from the Mac menu bar or Android notification.
- Review sampling coverage and see how much energy was estimated during brief gaps.
- Adjust screen brightness, display rotation and supported charging modes. Changing modes can briefly interrupt power.

## Storage and sync

Monitoring and recording work offline over Bluetooth. Recordings stay on your device unless you export them or enable optional two-way sync through Synology File Station.

Record on Android and review completed sessions on your Mac. Names and deletions sync too. **Deleting a synced recording removes it from the NAS and other devices on their next sync.**

## Getting started

You’ll need **Android 12 or later** or **an Apple silicon Mac running macOS 27.2.1 or later**. Mac builds are self-signed and have not been notarized by Apple.

1. Power the cable and disconnect Mi Home or any other app using its Bluetooth connection. Leave the cable registered.
2. Open Cuktech, choose **Scan** and select your cable.
3. Enter or import your private 24-character cable token. Keep it secret. Cuktech connects directly without your Xiaomi account password.

Cuktech is independent of CUKTECH and Xiaomi. Measurements come from the cable and may vary with firmware and connected devices.
