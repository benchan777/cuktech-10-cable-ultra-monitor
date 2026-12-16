# Recording viewer

Open **Recordings**. On Android, expand a recording and tap **View graph**. For an active recording, this opens a snapshot of the current segment while recording continues. Reopen it to see new readings. On Mac, click the chart icon beside a recording. **Open CSV** works even with an empty session list. On Mac you can also press Command-O.

![Mac mockup and simulated Android viewer at the five-minute mark](comparison.png)

[Mac mockup](mac.png) · [Android portrait](phone.png) · [Android landscape](wide.png)

All three views use a synthetic ten-minute charging session from the Android viewer test. The cursor is on sample 301 at five minutes. Android images come from Compose rendered with Robolectric on API 35 using a sample dark palette. The Mac illustration uses the chart engine’s trace coordinates and scales. System controls, fonts and window chrome are approximations.

## Session previews

Expand a session to see the full recording. **All** and any shorter 1, 5 and 15 minute windows are available. A shorter window ends at the last recorded sample. Switching between power, energy, voltage, current and Bluetooth signal keeps your selection. These controls are independent of the live chart.

## Compare readings

| View | Six selectable measurements |
| --- | --- |
| Both | OUT1 power, OUT2 power, combined output power, OUT1 energy, OUT2 energy, input power |
| OUT1 or OUT2 | Voltage, current, power, energy, combined output power, battery percentage |
| Input | Voltage, current, input power, OUT1 power, OUT2 power, combined output power |

The viewer starts at the first peak of combined output power. Switch views to inspect the same instant and time window. Each tile shows the selected reading rounded to six significant digits even if its trace is hidden. Follow the matching axis color. Different scales can make traces intersect even when their values differ.

| Action | Android | Mac |
| --- | --- | --- |
| Show or hide a trace | Tap its tile | Click its tile or use 1–6 in tile order |
| Isolate or restore | Hold a tile | Option-click a tile |
| Inspect | Touch and drag | Hover over the plot |
| Zoom | Pinch or use − and + | Scroll, pinch or use − and + |
| Pan | Slide two fingers | Drag the plot or scroll horizontally |
| Choose a time window | Drag the overview | Drag the overview |
| Show all time | Reset | Reset or 0 |

Use **Y-axis** for automatic scaling, full range or manual limits. Leave either field blank to follow the visible data on that side. For example, enter 15 as the minimum and leave the maximum on Auto. Only the display is rounded. Calculations and CSV exports keep the original precision. Isolated extremes can be marked at the edge of the focused plot. The off-scale count counts each timestamp once. Full range reveals the extremes without discarding your manual limits. Limits are separate for each view of the open recording.

## Data and performance

The current 20-column Cuktech export works on either platform, including merged sessions. Elapsed seconds determine spacing, with UTC as fallback. Missing readings and excluded intervals interrupt traces. Use **Save CSV** on a session to save the complete snapshot with all exported columns. Opening an external CSV leaves the file and session history unchanged.

Cuktech imports accept up to 100,000 readings and 64 MiB of text. The seven-column KM003C format accepts up to 65,535 readings and 16 MiB. Android counts characters and Mac counts bytes. Time must increase at millisecond precision. KM003C CSVs show voltage, current, power, energy, capacity and resistance as magnitudes. There is no meter download or raw counter correction for exported data.

The viewer parses off the UI thread, uses binary search for cursor selection and keeps the original values separate from drawing coordinates. Dense paths preserve the first, lowest, highest and last points per horizontal bin in chronological order. Moving the cursor reuses the plot paths.

## Validation

Adapted from the supplied KM003C viewer and tests for [Mac 2.0.2](https://github.com/benchan777/km003c-recordings/tree/12024c4a685dce8b1387bf20856568d2a3f94f86/app) and [Android 2.2.0](https://github.com/benchan777/km003c-recordings/tree/74747a6d5b85ad0630e744c0b4a1abc3b1735f1c/android). The synthetic fixtures are in the Android test resources.

Run `bash macos/test.sh` from the repository root and `gradle testDebugUnitTest lintDebug` from android. The suites exercise parsing, precision, scale selection, outliers, manual limits, dense peaks, timeline navigation and gaps. Android UI tests exercise portrait and landscape, gestures and per-view state. The Mac build was cross-compiled and checked structurally. Native Mac interactions, physical rotation, interrupted file operations and provider failures still need device testing.
