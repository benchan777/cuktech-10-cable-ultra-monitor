# Cuktech for Android

A native Kotlin and Jetpack Compose client for the CUKTECH 10 Cable Ultra (C2C615U, Xiaomi product 30415). The first Android alpha was tested with a Pixel 11 Pro and cable firmware 2.1.1_0016. Overnight background recording passed a real-world test on an Android phone.

## Remember a device name

Expand a recording, tap **Rename**, then tap **Name device for all recordings**. Choose the USB product ID if more than one was captured. You can also edit a connected device in Monitor. Use Reset to restore the built-in name.

The name applies to existing and future automatic titles on either output. All units sharing the USB vendor and product ID share the name. Recordings without a valid ID keep their fallback titles. Search by name or USB ID to find recordings after a change.

Long sessions split at 3,600 samples. Recordings shows **Part 1 · Sonos Play**, **Part 2 · Sonos Play** and so on when the last reading of one full segment matches the first reading of the next. Later parts follow the name of Part 1, including when you rename it. You can override the name of any later part. Clear that override to follow Part 1 again. The prefix is separate from your editable title. Both apps calculate it from the recordings they have, including older recordings. Filtering or sorting keeps the numbers intact. If you delete Part 2 from a three-part recording, Part 1 and Part 3 keep their original numbers. Synology stores these numbers separately from editable names in Cuktech Metadata. Both devices need this update to show the gap. Deleting only the first or last part of an intact session retains the usual numbering behavior. When you delete Part 1, the next surviving part keeps the inherited name as an editable recording title. Synology shares this title with other devices. Titles you set on individual parts stay intact.

A recording-specific title takes priority and continues to sync through Synology. When both apps use the same Synology folder, automatic sync or **Sync now** also shares USB names and resets. Install macOS 0.26.52 and Android 0.33.17 or later. Existing local device names are included on the next full sync. With sync off, edits stay local until sync resumes.

Each edit writes a new revision under **Cuktech Metadata**. The filename includes the USB vendor and product IDs, revision time and content digest. The file contains the name in plain UTF-8. Anyone with folder access can read it. A reset publishes an empty name. Cleanup retains the latest revision, including resets. The newest edit by device clock wins. Older names without timestamps use revision zero. Equal timestamps use the higher digest as a consistent tie-breaker. If the wrong name wins, edit it once after syncing. Recording deletion does not remove the shared device name.

## Synology File Station connection test

Use **Test connection** to verify the folder before enabling [two-way NAS sync](#two-way-nas-sync). The test only transfers a temporary file.

1. In DSM, check **Package Center → Installed → File Station**. It is normally preinstalled. Confirm the package is running and the account has File Station access. Use a dedicated non-administrator account with two-factor authentication and read/write access to one folder. Create that folder in File Station first.
2. On Android, open **☰ → Recording sync**. Enter the NAS IPv4 address without a protocol or port. Use the DSM HTTPS port (default 5001). Enter an existing File Station path such as `/Cuktech/Recordings`. The first component is the shared folder name. Omit the volume name.
3. Leave **Certificate SHA-256** blank for Android’s normal HTTPS checks. If the certificate uses a DNS name or is self-signed, tap **Retrieve certificate**. This inspects the leaf certificate over TLS using only the address and port. Compare all 64 SHA-256 digits with the certificate assigned to DSM on a trusted device over a trusted connection. Ignore spaces, colons and capitalization. Tap **Fingerprints match** only after checking. Cancel if unsure. If the certificate changes, verify the replacement independently before accepting it. You can still paste a fingerprint manually. Only the exact, unexpired certificate will be accepted when a fingerprint is set.
4. Enter the account name, password and a fresh six-digit authenticator code. Push-only approval and hardware keys are not supported by this test. **Remember connection** is off by default. If enabled, a successful test stores the connection details in app-private preferences and encrypts the password using Android Keystore. A saved password can only be used for the same address, port, account, folder and certificate setting. Use **Forget NAS connection** to remove it. One-time codes and session IDs are never persisted.
5. Tap **Test connection**. The test discovers the available APIs, signs in, lists at most one directory entry, uploads a small randomly named text file, downloads it for byte comparison, deletes the test file and attempts logout. If the test is interrupted or cleanup cannot be confirmed, check the folder for the indicated `cuktech-test-….txt` file. DSM may retain deleted files in its recycle bin.
6. To test external connectivity, turn off Wi-Fi and use mobile data. A home network may not route its own public IP back to DSM. If the test fails, share only the stage and error code. Keep your address, account, password and one-time code private.

DSM **106** means timeout, **107** means another login interrupted the session, **119** means DSM did not recognize the session ID, and **150** means the client IP changed. These codes alone do not indicate an incorrect authenticator code. The test passes the session ID in a request-scoped DSM cookie, including for multipart uploads. It never automatically retries a login or upload.

[Android test screen](docs/file-station.png) · [DSM Login API](https://global.synologydownload.com/download/Document/Software/DeveloperGuide/Os/DSM/All/enu/DSM_Login_Web_API_Guide_enu.pdf) · [File Station API](https://global.synologydownload.com/download/Document/Software/DeveloperGuide/Package/FileStation/All/enu/Synology_File_Station_API_Guide.pdf)

## Two-way NAS sync

Recording sync now shows status and the last successful sync together. Expand Connection details to view the server, folder and account. Tap the info icon for sync intervals. Forget connection is in the overflow menu and requires confirmation.

In **Recordings**, expand a recording and tap **⋮** beside Rename. **Copy Recording ID** copies its lowercase UUID. **Copy Synology Filename** copies the last verified .bin filename for the enabled sync destination. It stays unavailable until the recording has synced. Paste either value into File Station search.

Android sync is opt-in. After a successful File Station test with **Remember connection**, open **☰ → Recording sync**, enter a fresh six-digit authenticator code and tap **Enable two-way sync**. A connection saved in 0.29 works without another test. The first sync exchanges all completed recordings in both directions, including merged and trimmed copies. The current segment waits until it closes. Completed segments can upload and remain protected during recovery. Only use a folder whose writers you trust.

**Delete in Cuktech to delete everywhere.** Deleting a synced recording queues deletion from the NAS and other devices using the same folder. Other devices apply the deletion on their next sync. This includes devices that were offline. Back up important recordings separately before testing. The NAS recycle bin may retain removed files. A missing file alone never tells Cuktech to delete local data. Manually removing a file in File Station can cause it to be uploaded again.

- **Sync now** starts a transfer on demand. The panel shows the last successful time, local changes waiting for transfer, and any error. The local count excludes changes on other devices until the next check.
- **Automatic sync**. Update both apps (macOS 0.26.0 and Android 0.31.0-beta1 or later) and enable automatic sync with a trusted DSM connection. The apps check a small revision file in Cuktech Metadata using the existing File Station connection. The target interval is 5 seconds in Recordings and 30 seconds elsewhere in the foreground. Checks back off after failures. Local changes still trigger sync and **Sync now** remains available. Android checks about once a minute during background recording. The app no longer schedules sync jobs or requests startup at boot. When closed without an active recording, it catches up on reopening. Checks can use mobile data.

When DSM rejects a previously trusted sign-in, Cuktech pauses automatic sync and displays a sign-in action. Allow notifications to receive a system alert as well. Open the alert to go to Recording sync. Enter a fresh authenticator code and choose **Sync now**. If your password changed, turn off sync and set up the saved connection again. Temporary session timeouts do not trigger this alert.
- Turn **Automatic sync** off for manual transfers only. Deletions still apply on the next manual sync. **Turn off sync** stops transfers and clears this phone's local trusted-device credential. The last successful sync time remains visible until you forget or replace the saved connection. Pending deletions resume if you enable sync for the same address, port, account and folder again. Turn sync off before changing the connection or using **Forget NAS connection**. To revoke trust on DSM, remove Cuktech Android from the account's trusted devices.
- When DSM grants device trust, the app encrypts the returned device ID using Android Keystore, separately from the password. If DSM omits the ID or rejects a trusted sign-in, enter a fresh code for manual sync. Automatic sign-in pauses after an authentication rejection. One-time codes are never stored.
- A network interruption keeps local files and queued deletions for the next run. If the first enrollment cannot reach DSM, reconnect and enter a new code. A renewed certificate requires independent verification again if you pinned the old certificate.

### Files in the NAS folder

If the app reports an older NAS layout, leave the files in place and sync once with [Android 0.31.0-beta6](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/android-v0.31.0-beta6) before retrying. Current folders need no conversion.

Cuktech uses UUIDs to identify recordings and SHA-256 to check transferred files. It stores recordings in the selected folder and creates **Cuktech Metadata** there when needed. The DSM account must be able to create and access this subfolder. Keep these files together. Arbitrary CSV exports and other files are ignored. Transport uses HTTPS. The recording data on the NAS is readable by accounts with folder access.

| File | Purpose |
|---|---|
| `cuktech-v1-<uuid>-<sha256>.bin` | Original Android recording, including output readings, battery and signal history. Maximum 16 MiB per file. |
| `Cuktech Metadata/cuktech-v1-<uuid>-<revision>-<sha256>.name` | UTF-8 title prefixed with `title:`. The highest revision wins and the hash breaks ties. Manual metadata cleanup removes older revisions. |
| `Cuktech Metadata/cuktech-v1-<uuid>.deleted` | Temporary marker containing `Cuktech deletion v1 <uuid>`. Cuktech handles cleanup automatically. |
| `Cuktech Metadata/cuktech-deletions-v1-<sha256>.idx` | Combined history of deleted UUIDs. Keep this file to protect devices returning after a long absence. |

During sync, each updated installation tracks when it first sees or creates each marker in this folder. After seven days, the next successful sync on that device checks the markers, combines their IDs with existing history, uploads the index and verifies the downloaded bytes before removing individual files. The timer starts on first observation even for older markers. No extra background job is required. If automatic sync is off, use **Sync now**. Concurrent or interrupted updates may leave multiple indexes or duplicate markers until another successful sync.

In **Settings → Recording sync**, choose **Clean up NAS metadata** and confirm **Sync and clean up**. A normal sync applies pending changes, including deletions. Cleanup then consolidates deletion markers immediately, verifies the replacement index, and removes superseded indexes and old name revisions. The current name and deletion history stay available to devices that sync later. Only one device needs to run cleanup. Automatic seven-day consolidation continues.

The completion summary counts removed files and the net change in metadata content bytes, including the replacement index. Actual disk usage depends on the NAS filesystem, recycle bin and snapshots. A single marker can be smaller than a new index. If a connection drops or two devices clean up at once, retry after syncing. Cleanup only targets recognized metadata files. Keep the consolidated index so old recordings cannot return from offline devices.

The index contains a header `Cuktech deletions v1` and sorted, unique lowercase recording UUIDs, one per line, UTF-8 with a final LF. The filename includes the SHA-256 of those bytes. Indexes contain no names or measurements. An invalid index stops reconciliation. Restore a verified copy if needed. Treat every account that can write to this folder as trusted to delete recordings.

Two devices with different content for the same recording UUID trigger a conflict. The app preserves both copies and reports an error. A verified deletion marker takes precedence over an older recording or rename.

### First verification

1. Use a short disposable recording and check that **Sync now** reports success. Check the selected folder for a new recording.
2. On a second Android installation with the same folder, sync and compare the graph and recording title. Repeat sync to check that a duplicate does not appear.
3. Delete only the disposable recording while offline. Reconnect and sync both devices. Confirm the recording disappears from both lists, its data is removed from the NAS and the deletion marker appears in **Cuktech Metadata**.

## Automatic recording

Under **Settings → Recording activity**, automatic idle detection starts enabled. While the status reads **Waiting for activity**, the live graph keeps running. By default, either port must exceed 0.10 W continuously for three seconds. The app includes up to five seconds of readings before the first qualifying sample. The threshold applies to each output separately.

When both outputs are at or below the threshold, the idle countdown starts. With the default timeout, if charging resumes within two minutes, the pause stays in the same recording. Otherwise the app saves through five seconds after the last active reading and waits for the next device. A lost connection or sample interval over two seconds restarts the confirmation timer. The app keeps the uncertain tail in memory, so a process interruption can lose that unconfirmed portion.

- For a low-power accessory, reduce the threshold to 0.01 W or 0 W. Turn off automatic detection to record continuously.
- Choose **Custom…** from any recording value menu. Enter whole seconds or minutes and seconds (`95` or `1:35`), then choose **Save**. You can return to any preset. Existing preferences carry over.
- Start confirmation accepts 0–300 seconds. Zero starts recording on the first qualifying reading. Idle timeout accepts 1–3,600 seconds. The before and after buffers each accept 0–600 seconds. The activity threshold accepts 0–140 W with up to three decimal places.
- Live recording ends at the timeout even if the requested after-activity buffer is longer. Timing depends on when the cable reports a reading.
- Idle-only recordings are discarded by default. Turn that option off to save standby periods separately.

## Merge sessions

You can now rename a recording while it is in progress. Long-press a locked card to edit its name directly, or expand it and tap **Rename**. Long-pressing a completed recording still starts selection. Clear the name and save to restore the automatic title. Renaming leaves measurements untouched. The lock still prevents deletion and merging. With automatic NAS sync enabled, the name syncs once the recording is eligible.

In **Recordings**, long-press one completed recording and tap the pencil to rename it. Edit the title below the selection bar without expanding the recording. Selecting two or more replaces **Rename** with **Merge**. The trash icon still opens a delete confirmation. The toolbar shows the selected count out of all recordings when space permits. On narrow screens, the overflow menu holds Select all and Merge. You can also expand a recording and tap **Rename**. Enter a name and choose **Save**. To restore the automatic title, clear the name and save again. Names appear in the list and graph viewer and sync when two-way NAS sync is enabled. The list uses 12-hour local time with AM or PM. CSV timestamps remain in UTC.

In **Recordings**, tap **Select** or long-press a completed recording. Select two or more recordings and choose **Merge**. Confirm to save a separate recording labeled **Merged**. The originals stay available. Each output keeps its own energy total, even if a device changes ports. You can delete them independently after checking the merged result.

Recordings are ordered by time. A shared reading at an automatic segment boundary counts once. By default, time between recordings counts toward duration and reduces coverage. Enable **Remove gaps** in the merge dialog to skip that time in the graph, duration and coverage. The option starts off for each merge. Both modes preserve pauses inside the original recordings and never add energy at a join.

CSV keeps the original UTC timestamps. When gaps are removed, the two samples at a join share an elapsed time and the second has an `excluded` interval. The updated viewer separates their plot positions by one millisecond so you can inspect both readings. The new recording has a continuous cumulative energy total for each output and includes the original measurements, device IDs, battery levels and Bluetooth readings. Export CSV includes the electrical readings and interval status.

Choose either cable or demo recordings with power readings. Active recordings and earlier segments of an active session stay locked for merging and deletion. Overlaps and backwards clock changes are rejected. To bound memory use, each merge accepts up to 100,000 power and Bluetooth samples combined.

## Monitor

The live graph starts expanded. Use its chevron to hide or show the plot. The app remembers your choice and keeps the recording status and elapsed time visible. Recording continues while the plot is hidden. Tap or drag to freeze the visible graph while recording continues. Tap **Go live** or double-tap to return to live readings. Changing the metric, time range or tab also releases the hold. **Viewing history** indicates an inspected reading.

Tap or drag on the graph to see energy percentages in the tooltip, even with Energy stats collapsed. Each Wh trace uses that output’s full recording total. When both outputs were active, Both also shows the combined percentage. With no visible Wh trace, the tooltip uses the selected view’s total. Gaps and zero totals have no percentage.

**Energy stats** shows cumulative Wh at the inspected sample and its percentage of the full recording. The progress bar follows the cursor, even when zoomed. Both combines the two outputs. OUT1, OUT2 and Input use their own totals. Each part has its own total. The percentage is hidden when the total is zero or unavailable.

Choose **Set reference** to see the signed change in Wh from that sample. Moving earlier gives a negative change. Choose **Clear reference** to start over. Changing outputs clears the reference. On a small landscape display, expand **Energy stats** below the timeline.

Full recording statistics show total Wh, time-weighted average power and peak raw power. Input energy includes only intervals with readings at both ends. Estimated intervals count and excluded gaps do not. During live recording, the total grows with the recording.

Open **Range stats** below the recording graph to inspect the visible time range. The app uses raw readings for minimum, time-weighted average and peak, and integrates watts into Wh. It interpolates at the edges, includes estimated intervals and skips excluded gaps. Smooth only affects the display. Returning to a recent graph restores its output, traces, scales and inspection position. **Go live** resumes following an active recording.

Under **Sampling**, tap **Review excluded intervals** to inspect a snapshot. **Previous** and **Next** cycle through gaps. A **Previous segment** label marks earlier parts of an ongoing recording. They unlock when the session ends. The recording menu explains when a verified Synology filename becomes available.

The monitor uses cyan for combined power, purple for combined session energy, blue for input power, green for input voltage and orange for input current.

Combined session energy separates five-second readings, session totals and sampling. Saved sessions omit live readings. USB ID `05AC:7122` defaults to iPad Mini A20 Pro unless renamed.

Voltage sits on the left and current on the right in all three electrical rows. All four wattage readings align with their labels. The smaller W matches the port color on OUT1 and OUT2. Live values use tabular digits and reserved columns. The connection button shows Waiting, Connected or Stale. Tap it to check the last reading. Long names are shortened on the dashboard and remain editable by tapping the card. Graph inspection keeps the control row in place.

Tap or swipe between **Monitor** and **Recordings** below the header. Drag inside the graph to inspect a reading. Tap the upper-left menu button (☰) to slide **Settings** in from the left. Swipe left on the drawer, tap outside, use Back or tap × to return to the same tab. Swiping on the monitor still switches tabs or inspects the graph.

The drawer groups settings under **Recording**, **Preferences** and **Help**. Background recording stays at the top. **Recording activity** and **Recording sync** open full-width pages. Use the Back arrow or Android Back to return to the same place in the drawer. The sync row summarizes setup, verification, pending changes or the last successful sync. Open the page for the complete message.

Appearance, Connection, Device, Diagnostics and About open inline, one section at a time. The drawer remembers the most recently open section. Tap anywhere on a switch row to change it.

[Dark theme preview](docs/settings-drawer.png) · [Light theme with recording controls](docs/settings-activity.png)

- Tap **Connected** for authentication status, signal, last reading, **Refresh power** and **Disconnect**. A stale label appears after 15 seconds without a fresh output sample.
- The summary highlights combined watts and session Wh alongside input watts, volts and amps. Tap a recognized device card to rename the USB product.
- Change the graph type and time range above the plot. Tap **Reset session** on the graph and confirm to save and restart. For CSV export, expand the recording in **Recordings**.
- Expand **Combined session energy** to see five-second efficiency and loss alongside the separate session totals. Each section remembers its last state.

<img src="docs/monitor-demo.png" width="320" alt="Android monitor in demo mode with two outputs, energy and a live power graph">

## First connection

1. Install the APK from the [Android release](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/android-v0.33.24) on Android 12 or later.
2. Leave the cable registered, power it and disconnect the Mac client and Xiaomi Home. Enable Bluetooth and tap **Scan**. Allow Nearby devices access.
3. Connect to the **30415 · Standard · registered** entry. If multiple cables appear, compare the last two address bytes. A name-only match allows inspection but cannot start login.
4. Enter the same 24-character hexadecimal cable token used on macOS, or import a text file containing only that token. The file remains wherever you stored it. Optional saving encrypts the verified token with a device-local Android Keystore key. Cable monitoring works offline. The optional File Station test uses Android’s Internet permission.
5. After authentication, check that input and output measurements appear. Test each port separately, then swap the devices. Compare displayed voltage, current, watts and any reported battery levels with independent readings.
6. Try changing brightness, wait for confirmation and restore the initial value. Test charging controls with noncritical loads because changing modes may interrupt power. Lock and page checks may time out on firmware 2.1.1_0016. Only settings confirmed by a live read are writable.

## Using the app

- **Monitor** shows output power and energy per port and in total, input, five-second efficiency and loss, USB product aliases and battery percentages when reported. On each output card, read watts and watt-hours on the left, with voltage in green and current in orange on the right. Tap a known product to rename it. Product IDs may be shared between devices. Charging switches indicate enabled modes. The app cannot identify the negotiated protocol.
- **Cable settings** compares Safe charging and UFCS across OUT1 and OUT2. SCP is available only on OUT2. Tap the refresh icon to read the cable settings again. Drag between the sun icons to adjust brightness from 10% to 100%, then tap **Apply**. Choose the rotation interval using the segmented buttons or select a locked page when interface lock is enabled. Changing modes can briefly interrupt power.
- **Chart** offers power, cumulative energy, voltage, current and signal. Spread two fingers on the live chart to zoom in or pinch to zoom out. The time window follows the latest sample and ranges from 10 seconds to 60 minutes. Tap a time preset to reset it. Tap or drag to inspect a reading. Tap Go live to resume following. Signal readings are collected about every five seconds over Bluetooth.
- Tap a session row to expand the chart, statistics and CSV export. Tap **Select** to show checkboxes, select all, merge or delete. When space is limited, the folder icon opens a CSV and the checkbox icon enters selection mode. Back exits selection mode. A lock marks protected recordings.
- **Recordings** records locally, saving the first confirmed batch, approximately every 30 seconds while visible or 15 seconds in the background, on backgrounding and when disconnected. Every 3,600 samples starts another segment with one shared boundary sample. Reset saves the recording before clearing totals and keeps authentication. Export CSV from a saved recording. Select multiple recordings to delete them. Segments belonging to the live session are locked until reset or disconnect.
- **Energy** integrates power with elapsed time using the trapezoidal rule. Intervals above two through five seconds are estimated. Longer gaps and reconnect boundaries are excluded. Efficiency and conversion loss only use paired input/output readings. New readings use the cable’s voltage and current directly. Earlier recordings retain their original wattage and energy values.
- **Settings** includes system, light and dark themes, wallpaper colors, reconnect options, loss alerts, firmware, saved-key removal, diagnostics and version information. A connected-device foreground service uses an ongoing notification in place of the Mac menu bar. Allow notifications in Android settings to see it. Long-press the launcher icon for the monitor shortcut.
- **Diagnostics** keeps a local event log. Copy or clear it here. When authenticated, you can check Interface lock and Locked page manually. Reports omit the token, Bluetooth addresses, raw telemetry, packet counters and device aliases.

Session files, preferences and keys are local to each installation. An APK signed with a different key cannot update this installation in place. Export important sessions before uninstalling.

## Background recording

Open **Settings → Background recording** to check service status or tap **Stop recording & disconnect**. Stopping saves the current session, disconnects Bluetooth and leaves the app open. Charging continues. To start another session, return to Monitor and scan again.

- **Keep recording in background** is on by default. Turn it off to save and disconnect when the app leaves the screen, including when you lock the phone. Rotating the screen keeps the session running.
- With background recording enabled, swiping Cuktech away from Recents keeps monitoring active, even if you previously chose to stop on dismissal. Tap **Disconnect** in the notification or **Stop recording & disconnect** in Settings to end the session.

Connect and wait for live power before locking your phone or switching apps. Allow notifications to see combined power, both outputs and session energy. Expand the recording notification for color-coded output readings and elapsed time. Tap the notification to reopen Monitor or use **Disconnect** to stop. Denying notification permission hides these controls from the notification drawer. Connection loss alerts are optional.

The connected-device foreground service keeps the same Bluetooth stream and signal checks while the display is off. A timed CPU wake lock renews only while receiving recent output in the background. This can increase battery use. Disconnect to finish the recording.

With **Automatically reconnect** enabled, reconnecting to the same cable continues the totals. Without a saved key, you may need to authenticate again. If Android restarts the service on the same boot, recovery requires a saved key and automatic reconnect. Data since the last checkpoint may be lost. Bluetooth interruptions, Doze and Battery Saver can cause gaps. Force-stop, Android's active-app Stop button and reboot can end monitoring. Open the app again to start recording.

To check a Pixel, compare a foreground run against a steady load for at least 70 minutes with the display locked. Repeat with Battery Saver. Inspect **Combined session energy** and export each saved segment. Check coverage, interval status, timestamps, reported battery percentages and Wh. The last row of one segment is the first row of the next. Compare the sum of segment Wh to live Wh. Briefly interrupt Bluetooth range and confirm the next interval is excluded.

## Build and test

**Explore demo** is available only in debug builds. Previously saved demo sessions remain labeled in history.

Use JDK 17 or 21 with Android SDK platform 35 and Build Tools 35.0.0. Set ANDROID_HOME or use Android Studio to open this directory.

~~~sh
# Fast local iteration without release shrinking
./gradlew assembleDebug
# Focused checks for recording sync
./gradlew testDebugUnitTest --tests '*RecordingSyncTest' --tests '*FileStationTest'
# Full pre-release checks and optimized APK
./gradlew testDebugUnitTest lintDebug assembleRelease --profile
~~~

Gradle caches reusable outputs locally. Keep the daemon and build directory between iterations. The regular unit test task also runs the isolated `testDebugNasHttps` task. Its JVM uses the platform TLS provider while the other tests share a worker. Check both XML report directories under `build/test-results` when counting tests. Gradle timing reports are in `build/reports/profile`.

Release builds enable R8 optimization and resource shrinking. Keep the matching local build/outputs/mapping/release/mapping.txt for crash analysis.

The debug APK is in `build/outputs/apk/debug/`. For distribution, run `./gradlew assembleRelease` and sign the resulting unsigned APK with your own Android signing key. No signing key is in Git.

Tests cover Standard BLE proof and CCM compatibility with the Mac client, altered and duplicate messages, field decoding, request encoding, energy accounting, saved recordings, USB battery expiry, report privacy, Recents behavior and simulated Compose interactions. They cannot confirm physical Bluetooth timing, phone-specific background restrictions or cable firmware behavior.

The power field interpretation follows the macOS implementation, informed by [tsunglung/esphome-cuktech-ble](https://github.com/tsunglung/esphome-cuktech-ble) revision 00c0d8f.

## Session graphs

The [navigator](../docs/viewer/adaptive-scaling.md) uses the full recording and retains peaks. Input starts with voltage, input power and power for each active output. Input preferences reset once with this update. Smooth keeps cumulative Wh on the original readings.

The recording viewer’s **Auto** scale helps keep small power and current fluctuations in perspective. Power spans at least 2 W and current at least 0.2 A. Each minimum grows to 20% of the average reading in the visible time window when that is larger. Shared power axes use the largest visible trace average.

Fit all, Zero-based, manual limits, the live Monitor graph and exported readings are unchanged.

Expand a recording and tap **View graph** above its chart. During recording this opens a snapshot while new samples continue to be saved. Tap **Sampling** for the detailed timing breakdown.

- **Both** starts with power and energy for a single active port, or OUT1, OUT2 and Combined power when both were active. Each view remembers its own choices. Both and Input remember preferences per active port combination.
- Tap a tile to toggle its trace. Hold to isolate or restore. Identical output and Combined traces share a line. Wattage uses one scale. Cyan identifies OUT1, gold OUT2 and blue input power.
- **Auto** focuses on typical readings with at least 0.5 V of voltage range. Choose **Fit all** to include extremes or **Zero-based** to include zero as well. For a clipping breakdown, tap the amber count and choose **Off-scale details**. Edit limits for precise ranges.
- **Smooth** uses up to five samples without crossing gaps. Inspection values, the timeline and exported CSV keep the original data. Use **Graph options** (⋮) for CSV actions and for smoothing on compact displays.

## Recording order, graph range and sync indicators

Recording cards show a small power graph between the timestamp and duration when space allows. Cyan shows OUT1 and amber shows OUT2 on the same scale. The graph fits inside the existing text row and hides during selection or when the text needs more room.

The active recording stays at the top. Other recordings sort by start time, newest first. Ties put merged copies first and use the recording ID for stable ordering across devices. Live and saved recording durations use compact units such as 45s, 3m07s and 1h30m50s.

The live graph shows 1m, 5m, 15m and All beside the measurement selector when they fit. Narrow windows and larger text can still use a second row. The graph area keeps its original height.

Select **All** in Monitor to follow the full current session on any graph. Select All again after zooming to restore the full range. Older points are progressively thinned above the 3,600-reading window. The overview preserves the start and flags interruptions, but can omit short peaks. Use saved recordings for detailed inspection. Reset starts a fresh graph.

With NAS sync enabled, tap the circular arrows beside the recording count in Recordings to run two-way sync, including deletions. The app asks for a fresh verification code when needed.

The icon beside a recording shows whether it is waiting for recording to finish, pending sync, syncing, synced or failed. Synced reflects the last verified transfer for this destination. A new title or clearing a title queues a change. Automatic sync also checks after completion, rollover, reset, disconnect, idle timeout, merges and deletions. Changes made offline remain pending for retry. Check Recording sync for errors.
