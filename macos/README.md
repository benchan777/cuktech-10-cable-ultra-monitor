# Cuktech for CUKTECH 10 Cable Ultra

An independent, local SwiftUI monitor for the C2C615U. Version 0.26.58 supports experimental owner-authorized Standard BLE sessions. Requires Apple silicon and macOS 27.2.1 or later. No Intel slice, cloud service, Xiaomi login, external SDK, or dependency manager.

## Remember a device name

Right-click a recording and choose **Name Device for All Recordings**, or click its pencil and open **Device**. Choose the USB product ID if more than one was captured. You can also edit a connected device in Monitor. Use Reset to restore the built-in name.

The name applies to existing and future automatic titles on either output. All units sharing the USB vendor and product ID share the name. Recordings without a valid ID keep their fallback titles. Search by name or USB ID to find recordings after a change.

Long sessions split at 3,600 samples. Recordings shows **Part 1 · Sonos Play**, **Part 2 · Sonos Play** and so on when the last reading of one full segment matches the first reading of the next. Later parts follow the name of Part 1, including when you rename it. You can override the name of any later part. Clear that override to follow Part 1 again. The prefix is separate from your editable title. Both apps calculate it from the recordings they have, including older recordings. Filtering or sorting keeps the numbers intact. If you delete Part 2 from a three-part recording, Part 1 and Part 3 keep their original numbers. Synology stores these numbers separately from editable names in Cuktech Metadata. Both devices need this update to show the gap. Deleting only the first or last part of an intact session retains the usual numbering behavior. When you delete Part 1, the next surviving part keeps the inherited name as an editable recording title. Synology shares this title with other devices. Titles you set on individual parts stay intact.

A recording-specific title takes priority and continues to sync through Synology. When both apps use the same Synology folder, automatic sync or **Sync now** also shares USB names and resets. Install macOS 0.26.52 and Android 0.33.17 or later. Existing local device names are included on the next full sync. With sync off, edits stay local until sync resumes.

Each edit writes a new revision under **Cuktech Metadata**. The filename includes the USB vendor and product IDs, revision time and content digest. The file contains the name in plain UTF-8. Anyone with folder access can read it. A reset publishes an empty name. Cleanup retains the latest revision, including resets. The newest edit by device clock wins. Older names without timestamps use revision zero. Equal timestamps use the higher digest as a consistent tie-breaker. If the wrong name wins, edit it once after syncing. Recording deletion does not remove the shared device name.

## Settings shortcuts and history

Use ⌘F in Settings. Search opens matching sections temporarily. Escape clears the query. Expand All and Collapse All remember the main sections independently of nested disclosures.

Recording presets keep the idle detection switch unchanged. Short sessions changes only confirmation and timeout to 2 s and 15 s. Sensitive uses 0.05 W, 2 s confirmation, 15 s idle and 5 s buffers. Extended idle keeps the threshold and uses 3 s confirmation, 300 s idle and 5 s buffers. Restore defaults uses 0.10 W, 3 s confirmation, 120 s idle, 5 s buffers and discards idle-only recordings. The Connection menu restores only launch and reconnect. Undo is available until the affected values are edited or the control is dismissed.

Recent syncs on this Mac shows five entries and can expand to 50. The local history records timing, trigger, operation counts and broad failure categories. Unchanged background polls are skipped and consecutive automatic no-change syncs are combined. Turning off sync or forgetting the destination clears history. Clear History leaves recordings and deletion markers untouched.

Storage measures local recording files and generated previews separately while the section is visible. Show in Finder opens the recording folder. Use Recordings for deletions so they can be tracked for sync.

## Signed updates

From 0.26.2 onward, published builds use a persistent [release identity](signing/README.md). During the transition, macOS may ask for the login Keychain password again. After verifying the update, choose **Always Allow** to remember this app. Gatekeeper may still ask for approval.

## Run on your Mac

1. Install and launch Xcode 27.2.1 or newer, including the macOS 27.0 SDK.
2. Open Cuktech.xcodeproj, select Cuktech and My Mac, then press Command-R. The project uses local signing. Alternatively, in this folder run the commands below.

```sh
bash build.sh
open build/Cuktech.app
```

The build script runs the Swift checks and verifies the architecture, minimum version, Bluetooth usage description and signature of the local app. This source package has no precompiled or notarized binary.

## First hardware check

1. Power the cable. Disconnect nRF Connect and close Xiaomi Home so the phone releases its link. Leave the cable registered.
2. Choose Scan and allow Bluetooth access. Select the product 30415 entry. The short identifier is local to CoreBluetooth. A name-only match has lower confidence.
3. In Settings → Device, check the firmware version. The app reads it automatically when connecting. Signal strength refreshes every five seconds.
4. Unplug and reconnect power to check automatic reconnect. Disconnect stops automatic retries. If permission is denied, enable Cuktech under System Settings → Privacy & Security → Bluetooth.
5. Open Settings → Diagnostics to copy a report or clear the log. The last 600 events stay in memory. Reports omit the token, Bluetooth service inventory, raw telemetry, packet counters and device aliases. Review before sharing.

## Automatic recording

Under **Settings → Recording activity**, automatic idle detection starts enabled. While the status reads **Waiting for activity**, the live graph keeps running. By default, either port must exceed 0.10 W continuously for three seconds. The app includes up to five seconds of readings before the first qualifying sample. The threshold applies to each output separately.

When both outputs are at or below the threshold, the idle countdown starts. With the default timeout, if charging resumes within two minutes, the pause stays in the same recording. Otherwise the app saves through five seconds after the last active reading and waits for the next device. A lost connection or sample interval over two seconds restarts the confirmation timer. The app keeps the uncertain tail in memory, so a process interruption can lose that unconfirmed portion.

- For a low-power accessory, reduce the threshold to 0.01 W or 0 W. Turn off automatic detection to record continuously.
- Click the pencil beside a recording value or choose **Custom…** from its menu. Enter whole seconds or minutes and seconds (`95` or `1:35`), then choose **Save**. You can return to any preset. Existing preferences carry over.
- Start confirmation accepts 0–300 seconds. Zero starts recording on the first qualifying reading. Idle timeout accepts 1–3,600 seconds. The before and after buffers each accept 0–600 seconds. The activity threshold accepts 0–140 W with up to three decimal places.
- Live recording ends at the timeout even if the requested after-activity buffer is longer. Timing depends on when the cable reports a reading.
- Idle-only recordings are discarded by default. Turn that option off to save standby periods separately.

## Synology File Station sync

Recording sync now shows a status indicator, aligned connection details and a relative timestamp. Hover over the info icon for sync intervals. Forget connection is in the ellipsis menu.

Sync is optional. **Deletions propagate to all devices using the same folder.** Back up important recordings separately. If the app reports an older NAS layout, leave the files in place and sync once with [Android 0.31.0-beta6](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/android-v0.31.0-beta6) before retrying. Current folders need no conversion.

1. Open **Settings → Recording sync → Synology File Station**. Use the same NAS IPv4 address, HTTPS port (normally 5001), account and File Station folder as Android. For example, enter `/home/Custom App Storage/Cuktech 10 Ultra Cable`. The account needs read, write, folder creation and delete permissions.
2. Leave the fingerprint blank for normal macOS certificate validation. For a certificate that does not match the IP, choose **Retrieve certificate**, compare the complete SHA-256 fingerprint against DSM through a trusted connection, and approve only a match. The approved fingerprint pins that certificate. If it changes, forget the connection and verify the new certificate before signing in again.
3. Enter the DSM username, password and a current authenticator code. Enable **Remember connection in Keychain** and choose **Test connection**. The test lists the folder and writes, reads and removes a temporary file. It does not sync recordings. A successful test shows the time and whether the connection was saved. “Test did not start” means validation stopped the test before contacting DSM.
4. Enter a fresh code, choose **Enable two-way sync** and confirm. Check the result and last successful sync. Mac and Android use separate device trust. Enabling two-way sync turns on **Automatic sync** by default. Turn it off for manual transfers. If DSM grants trust, the Mac can sync unattended. Without trust, provide a new code for manual sync. Password and trusted device credentials are stored in Keychain. Codes are never saved.
5. Update both apps (macOS 0.26.0 and Android 0.31.0-beta1 or later) and enable automatic sync with a trusted DSM connection. The apps check a small revision file in Cuktech Metadata using the existing File Station connection. The target interval is 5 seconds in Recordings and 30 seconds elsewhere in the foreground. Checks back off after failures. Local changes still trigger sync and **Sync now** remains available. The Mac checks about once a minute while minimized. Use **Sync now** to pick up changes made without a revision update. It cannot run while the Mac is asleep or the app has quit. **Turn off sync** clears local device trust and keeps the connection. **Forget connection** also removes the saved password. Revoke the Mac in DSM to remove server-side trust.

When DSM rejects a previously trusted sign-in, Cuktech pauses automatic sync and displays a sign-in action. Allow notifications to receive a system alert as well. Open the alert to go to Recording sync. Enter a fresh authenticator code and choose **Sync now**. If your password changed, turn off sync and set up the saved connection again. Temporary session timeouts do not trigger this alert.

Completed recordings remain compressed locally. The NAS uses Android-compatible binary files with millisecond timing and SHA-256 verification. The maximum size is 16 MiB per recording. Unchanged verified recordings skip conversion. The current segment waits until it closes. Completed segments can upload and remain protected during recovery. Keep **Cuktech Metadata** with the recordings. It contains titles, temporary deletion markers and consolidated deletion history. After seven days, sync can consolidate markers into the history index so offline devices still see prior deletions. A missing file alone never deletes a recording. Use the app to rename or delete. Concurrent title changes use the newest revision. Conflicting recording data stops sync and preserves both copies.

In **Settings → Recording sync**, choose **Clean up NAS metadata** and confirm **Sync and clean up**. A normal sync applies pending changes, including deletions. Cleanup then consolidates deletion markers immediately, verifies the replacement index, and removes superseded indexes and old name revisions. The current name and deletion history stay available to devices that sync later. Only one device needs to run cleanup. Automatic seven-day consolidation continues.

The completion summary counts removed files and the net change in metadata content bytes, including the replacement index. Actual disk usage depends on the NAS filesystem, recycle bin and snapshots. A single marker can be smaller than a new index. If a connection drops or two devices clean up at once, retry after syncing. Cleanup only targets recognized metadata files. Keep the consolidated index so old recordings cannot return from offline devices.

For a first check, sync a disposable recording from each platform, compare both outputs and the graph, rename one, then delete only the test recording. Verify the other device reflects each change after sync.

## Manage recordings

You can now rename a recording while it is in progress. Click the pencil beside the title or right-click the card and choose **Rename**. Clear the name and save to restore the automatic title. Renaming leaves measurements untouched. The lock still prevents deletion and merging. With automatic NAS sync enabled, the name syncs once the recording is eligible.

Each row shows its duration beside the date. Double-click anywhere on a recording card outside its controls to expand or collapse it. This includes the output readings, sample count, empty space and expanded chart. Checkboxes and action buttons respond independently. The disclosure arrow also works with a single click. Right-click a completed recording or use the checkboxes and press ⌘R to rename one, ⇧⌘M to merge several or ⌘Delete to request deletion.

Choose **Save** to apply your title. Names appear in the list and graph viewer. The list uses 12-hour local time with AM or PM. CSV timestamps remain in UTC.

- **Both** opens single-output sessions with the active port’s power and energy. Dual-output sessions show both power traces and Combined. Idle recordings show an empty state.
- Each graph group remembers its own trace selection. Both and Input remember preferences per active port combination.
- Monitor measurement colors and compact activity durations match Android 0.33.0.

The [navigator](../docs/viewer/adaptive-scaling.md) uses the full recording and retains peaks. Input starts with voltage, input power and power for each active output. Input preferences reset once with this update. Smooth keeps cumulative Wh on the original readings.

The recording viewer’s **Auto** scale helps keep small power and current fluctuations in perspective. Power spans at least 2 W and current at least 0.2 A. Each minimum grows to 20% of the average reading in the visible time window when that is larger. Shared power axes use the largest visible trace average.

Fit all, Zero-based, manual limits, the live Monitor graph and exported readings are unchanged.

In the recording viewer, all visible power traces share one wattage scale. Click the off-scale count to see how many readings fall above or below each measurement’s limits. **Fit all samples** includes those readings for the current time window. Choose **Auto** for focused scaling with a minimum voltage span of 0.5 V, **Fit all** to include outliers, or **Zero-based** to include zero and the full range. Choose **Restore Limits** to resume custom limits after Fit all or Zero-based. Auto clears custom limits for the current group.

Hover over a selected tile to highlight its line. When Combined exactly matches a selected output across the recording, the viewer draws the output once and keeps both readings. OUT1 and OUT2 show an empty state when all selected traces are missing or round to zero at three decimals.

The viewer remembers your **Raw / Smooth** choice. **Smooth** averages up to two neighboring samples on either side of each reading without crossing gaps. The inspector, sample markers, overview, scale calculations and exported data retain the original readings. The viewer rounds measurement readouts to three decimal places.

Right-click a recording and choose **Copy Recording ID** to get its lowercase UUID. **Copy Synology Filename** copies the last verified .bin filename for the enabled sync destination. It stays unavailable until the recording has synced. Paste either value into File Station search.

Click a checkbox in **Recordings**, then Shift-click another checkbox to add all completed recordings between them to your selection. Locked rows are skipped. The toolbar shows the selected count out of all recordings. Click **×** beside the count or press **Escape** to clear any selection. **Select All** remains available while any eligible recording is unchecked. Select one recording to rename it or several to merge them.

In **Recordings**, select two or more completed recordings and choose **Merge**. Confirm to save a separate recording labeled **Merged**. The originals stay available. Each output keeps its own energy total, even if a device changes ports. You can delete them independently after checking the merged result.

Recordings are ordered by time. A shared reading at an automatic segment boundary counts once. By default, time between recordings counts toward duration and reduces coverage. Enable **Remove gaps** in the merge dialog to skip that time in the graph, duration and coverage. The option starts off for each merge. Both modes preserve pauses inside the original recordings and never add energy at a join.

CSV keeps the original UTC timestamps. When gaps are removed, the two samples at a join share an elapsed time and the second has an `excluded` interval. The updated viewer separates their plot positions by one millisecond so you can inspect both readings. The new recording has a continuous cumulative energy total for each output and includes the original measurements, device IDs, battery levels and Bluetooth readings. Export CSV includes the electrical readings and interval status.

Choose either cable or demo recordings with power readings. Active recordings and earlier segments of an active session stay locked for merging and deletion. Overlaps and backwards clock changes are rejected. To bound memory use, each merge accepts up to 100,000 power and Bluetooth samples combined.

## Version 0.16

The live graph starts expanded. Use its chevron to hide or show the plot. The app remembers your choice and keeps the recording status and elapsed time visible. Recording continues while the plot is hidden. Hover over the graph for exact readings.

The monitor uses cyan for combined power, purple for combined session energy, blue for input power, green for input voltage and amber for input current.

Combined session energy groups live averages, totals for both outputs and expandable sampling details. USB ID `05AC:7122` defaults to iPad Mini A20 Pro. Any custom name takes priority.

If your Mac has only a Sessions.json archive, open [macOS 0.26.9](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/v0.26.9) once before upgrading. Existing Recordings-v1 libraries and any archived backup remain in place.

Cuktech stores each recording under Current/Recordings-v1 in Application Support. New recordings include a time-based power preview. Older previews are refreshed in memory on demand, preserving recording revisions and the original files. Periodic checkpoints and exports run in the background. Reset, rollover and disconnect wait for storage.

## Version 0.15

- Monitor shows combined output watts, combined session Wh, input watts, voltage and current. Combined session energy shows five-second efficiency and power loss under Live. The session totals use the full recording.
- Click anywhere on a collapsed Live graph or Cable settings card to expand it. Click the downward arrow on the left to collapse it.
- Scroll vertically over the expanded live graph card to zoom the time axis between 10 seconds and 60 minutes. The newest reading remains at the right edge. Select 1, 5 or 15 minutes to return to a preset. Hover to inspect a sample. Click to hold the graph and its readout while recording continues. Select **Latest** or change the range to resume following.
- With automatic reconnect enabled, temporary Bluetooth loss preserves totals for the same cable. On relaunch after unexpected termination, authenticate the same cable to resume its latest local checkpoint. Automatic login requires a saved key and Connect on launch. A manual disconnect, a normal quit or a reset ends the recording. Unsaved readings after the last checkpoint can be lost. Reconnection gaps are excluded from energy and marked in the CSV.
- Session files and CSV exports now include each output’s reported battery percentage. A blank CSV field means the reading was unavailable. Earlier sessions still open. Segments in a continuing recording are protected from deletion until it ends.

## Version 0.14

Settings starts with Recording activity, followed by Appearance, Connection, Device, Diagnostics and About. Diagnostics starts collapsed. Once authenticated, use the two screen lock checks to read Interface lock or Locked page. The release removes passive capture and raw field inspection. Developers can still run the demo through Settings → About in a Debug build. Previously saved demo recordings remain accessible.

## Protocol status

The Monitor authorization panel accepts an existing 12-byte Xiaomi Standard BLE token as 24 hexadecimal characters. Type it in the secure field or choose a plain text file containing only the token. The file remains on disk. Choose Authenticate to start verification. This app cannot enroll a new owner or obtain this token from Xiaomi. Keep it private. Only save a verified key in Keychain if desired. Forget removes the local copy. Disconnect ends the session. Device credentials and raw power strings are excluded from Copy report.

The handshake, encrypted MIoT v2 reads, manual refresh and brightness control are experimental. After authorization, the app listens for encrypted MIoT v2 property changes. Power decoding uses the 2.5 and 2.12 layouts inferred from tsunglung/esphome-cuktech-ble revision 00c0d8f. Displayed measurements expire after 15 seconds without fresh data. The live CSV records up to 3,600 output samples and includes input values received within the preceding two seconds. Live history saves on the first sample, every 30 seconds and at disconnect. Sessions are segmented at 3,600 samples and share a boundary sample for integration. The monitor accumulates OUT1, OUT2 and combined Wh through temporary connection loss. Live five-second loss and efficiency are estimates and require two readings within two seconds, positive input of at least 0.1 W and output no greater than input.

The Monitor tab loads one setting at a time and checks each change with a targeted read. Display, rotation, lock, page, individual safe charging, UFCS and OUT2 SCP are experimental. The user verified brightness changes and telemetry on 0.4. Factory reset stays disabled. After one successful login with a saved key in 0.5, the app looks for that cable on launch unless disabled under Settings → Connection. App Intents metadata requires an Xcode build.

## Version 0.7
Monitor combines input, total and per-port energy with the controls. Settings refresh automatically after login. Cached values belong to the selected peripheral and firmware and are disabled until live confirmation. On firmware 2.1.1_0016 lock and page reads are manual until successful. Rotation zero is displayed as Off if reported. It is not written by this app.

Only verified frames can advance the 64-counter receive window. A late frame cannot replace a newer reading for the same field. USB vendor/product codes and battery percentages are experimental, based on the ESPHome layout for properties 2.9 and 2.5. They expire after 4 seconds without a fresh report in version 0.8 and are excluded from the copied report. Power CSV omits USB identifiers.

## Version 0.8
For unrecognized devices the default label includes the USB vendor and product IDs, such as USB 04B4:F6E8. Click the pencil to assign a custom name. Names apply to the same USB vendor and product on either port. Battery graphics include the reported percentage and disappear when unavailable. Efficiency and loss average paired power samples over five seconds. Live watts and energy still use unrounded individual readings. Protocol switches indicate allowed charging modes. The active contract is unknown.

## Version 0.9

Automatic telemetry drives the monitor. Refresh requests one update of power and brightness. The recurring poll has been removed.

Open Sampling under Combined session energy in Monitor or Recordings. Energy integrates adjacent samples using a continuous clock. Legacy recordings use saved wall times. Coverage is the fraction of time between the first and latest readings in intervals up to two seconds. Intervals above two seconds through five seconds contribute an estimate included in displayed totals. Longer gaps contribute no energy. The app cannot account for charging outside the recording window. Input energy, loss and efficiency use intervals with input readings at both ends. Loss can be negative because the cable samples input and output asynchronously.

Energy stays with the output that delivered it, including when the connected device changes ports. Session files on this Mac include the reported USB product identifiers. Power CSV and copied reports omit those identifiers and custom names.

New readings use the cable’s voltage and current directly. Earlier recordings retain their original wattage and energy values. CSV keeps the original factor columns for compatibility.

## Version 0.10

After authentication, click the connection indicator for session details, last output time and Refresh. Green indicates fresh output, yellow indicates a connection or authorization in progress, orange indicates no new output for 15 seconds, red indicates failed authentication and gray indicates disconnection. Settings → Device contains the firmware version and saved-key removal.

The monitor shows combined output in cyan, input in blue, efficiency in mint and loss in amber. Each output card retains device and battery details when reported, watts, volts, amps and session energy. The power curve appears before Cable settings. Expand Cable settings to change charging and screen controls. The disclosure arrow remembers the last state locally. The session summary follows the settings panel.

## Version 0.11

The Monitor toolbar and range controls use SwiftUI glass. Appearance defaults to System. Settings lets you choose Light or Dark. The app respects macOS contrast, transparency and motion preferences. Hover over a chart to read the nearest sample for both ports. Its vertical range follows the visible peak. Gaps longer than five seconds break the curves.

Hover over the graph to see energy percentages in the tooltip, even with Energy stats collapsed. Each Wh trace uses that output’s full recording total. When both outputs were active, Both also shows the combined percentage. With no visible Wh trace, the tooltip uses the selected view’s total. Gaps and zero totals have no percentage.

**Energy stats** shows cumulative Wh at the inspected sample and its percentage of the full recording. The progress bar follows the cursor, even when zoomed. Both combines the two outputs. OUT1, OUT2 and Input use their own totals. Each part has its own total. The percentage is hidden when the total is zero or unavailable.

Choose **Set reference** to see the signed change in Wh from that sample. Moving earlier gives a negative change. Choose **Clear reference** to start over. Changing outputs clears the reference. You can also press **R** while hovering to set or clear the reference.

Full recording statistics show total Wh, time-weighted average power and peak raw power. Input energy includes only intervals with readings at both ends. Estimated intervals count and excluded gaps do not. During live recording, the total grows with the recording.

**Range stats** below the graph starts collapsed. It follows zooming and panning. Minimum and peak use raw readings inside the visible range. Average power and Wh include only the visible fraction of each valid interval, with linear interpolation at the edges. They include estimated intervals and skip exclusions and intervals missing a required reading. Both uses combined output power. The individual output and input pages use their respective power. Changing trace visibility or smoothing leaves these calculations unchanged.

Click **Excluded intervals** under **Sampling** to inspect a gap. Repeated clicks advance through the session, opening the corresponding segment. The graph arrows cycle within the open recording. A live interval still awaiting storage can open in a temporary Monitor snapshot. Earlier saved segments of an ongoing recording show **Previous segment** and unlock when the session ends.

Recordings shows device names and small power charts. Expand each recording for measured energy, sampling and the full chart. Use the checkboxes or Select All, then Delete Selected. Review the count before confirming. The active recording is locked. The history lists each saved segment separately. Identifiers and names represent USB product pairs and may be shared across devices. Older sessions without identifiers show Unidentified device.

Settings includes connection and notification preferences. Use Device for firmware information and Keychain management.

## Version 0.12

The compact toolbar retains the cable model and version beside Cuktech. Connection controls sit at the trailing edge. Navigation remains fixed above scrolling content with the top edge effect disabled. The window uses midnight charcoal in dark mode with solid teal and warm graphite output cards, a lighter slate for nested panels and muted blue-gray outlines. Light mode retains its system background and white cards. Measurement colors and chart gradients are unchanged.

## Version 0.13

Use the centered title-bar tabs or ⌘1, ⌘2 and ⌘3 to switch pages. Narrow windows show symbols with tooltips. The graph menu remembers Power, Accumulated energy, Voltage, Current or Bluetooth signal across launches. Hover to inspect samples. Energy is cumulative from the start of the live session or saved recording segment, independent of the visible range. CSV exports include output Wh. Bluetooth signal is a single cable reading in dBm collected approximately every five seconds. Signal samples are saved separately in the local session history. Older recordings and demos have no Bluetooth history.

To export CSV, open Recordings and choose CSV beside a recording. On Monitor, choose Reset Session on the live graph and confirm Save and Reset. The current recording is saved before totals and history clear. If the save fails, the recording continues. Settings and the authenticated connection remain active.

## Recording order, graph range and sync indicators

The active recording stays at the top. Other recordings sort by start time, newest first. Ties put merged copies first and use the recording ID for stable ordering across devices. Live and saved recording durations use compact units such as 45s, 3m07s and 1h30m50s.

Select **All** in Monitor to follow the full current session on any graph. Select All again after zooming to restore the full range. Older points are progressively thinned above the 3,600-reading window. The overview preserves the start and flags interruptions, but can omit short peaks. Use saved recordings for detailed inspection. Reset starts a fresh graph.

With NAS sync enabled, click **Sync now** beside **Open CSV** in Recordings to run two-way sync, including deletions. The app asks for a fresh verification code when needed.

The icon beside a recording shows whether it is waiting for recording to finish, pending sync, syncing, synced or failed. Synced reflects the last verified transfer for this destination. A new title or clearing a title queues a change. Automatic sync also checks after completion, rollover, reset, disconnect, idle timeout, merges and deletions. Changes made offline remain pending for retry. Check Recording sync for errors.
