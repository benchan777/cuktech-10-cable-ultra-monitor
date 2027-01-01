# macOS release archive

## 0.26.58

- Show the percentage of total energy next to each Wh reading in the graph tooltip. Both shows a combined percentage when both outputs were active.

## 0.26.57

- Inspect cumulative Wh and its share of the full recording with a turquoise progress bar in the collapsible Energy stats panel.
- Compare two samples with Set reference or the R key. Full-recording energy, average power and peak power remain available while zoomed.

## 0.26.56

- Keep original part numbers when an intermediate recording is deleted. Synology shares the surviving numbers with Android 0.33.22 and later.

## 0.26.55

- Keep inherited recording names when an earlier part is deleted locally or through Synology. Individual custom titles still take priority.

## 0.26.54

- Later parts of a long session use the first part’s name in Recordings, search and graph titles. Individual titles still take priority. Existing and synced recordings update automatically.

## 0.26.53

- Show part numbers for long sessions in Recordings and graph titles. Existing and synced recordings qualify when their shared readings match. Custom titles stay editable.

## 0.26.52

- Name a USB product from Recordings or Monitor on either output. Existing and future automatic titles follow the device name. Individual recording titles take priority.
- Sync device names and resets through Synology with Android 0.33.17. Search by USB ID after renaming.

## 0.26.51

- Press ⌘F in Settings to find controls. Expand All and Collapse All manage the main sections while keeping nested disclosures independent.
- Choose Short sessions, Sensitive, Extended idle or Restore defaults. Undo a preset from the same panel. The info button explains how both outputs affect recording.
- Review recent syncs on this Mac, including transfer counts and partial failures. History starts with this update and stays local.
- Check preview and recording storage, open the recording folder in Finder and see when the preview cache is empty.
- Restore launch and reconnect defaults from the Connection menu, with Undo. Saved keys and notification preferences stay intact.

## 0.26.50

- Fixed the white border around the Mac app icon by using a native Icon Composer asset with separate cable and graphite layers.

## 0.26.49

- Updated the Mac icon with a rounded graphite background, a larger cable meter and cyan and yellow readouts.

## 0.26.48

- Right-click a recording to copy its ID or the last verified Synology filename for the current destination.

## 0.26.47

- Reduced the size of the app icon while keeping every standard and Retina resolution.

## 0.26.46

- **Previous segment** explains why an earlier part of an ongoing recording stays locked. Hover over the label for details.
- Expand **Range stats** below the graph for minimum, time-weighted average, peak power and energy in the visible range. Both shows combined output. OUT1, OUT2 and Input show their own power and energy. Smoothing does not change the results.
- Click **Sampling → Excluded intervals** to open the graph at a gap. Click again to advance through the session or use the arrows in the graph to move between gaps in that recording.

## 0.26.45

- Hover inside a sampling gap to see its bounds, duration and effect on combined energy. Click Coverage to open Sampling and compare estimated and excluded time.

## 0.26.44

- Enabling two-way sync now turns on automatic sync by default. The confirmation explains this before you proceed. Existing sync preferences are preserved.

## 0.26.43

- Unidentified devices now get recording titles such as **27 W charging session**. The title uses the highest combined output measured at one instant, including brief peaks.
- Existing recordings pick up automatic titles as the library loads. Custom names and recognized devices keep priority. Files, timestamps and sync identifiers stay unchanged.
- Search by custom or automatic title. Clear a custom name to restore automatic naming across synced devices.

## 0.26.42

- See gaps directly in recording previews and use the clearer 0–5 W idle power scale. Session efficiency stays blank (—%) until input energy is measurable at the displayed precision.
- Browse filtered recordings with less repeated work during live readings. See current sort and output choices in the menu and press Escape to clear search.
- Track and cancel long CSV imports and exports. Cancelling before an export finishes writing preserves the existing file.
- Refined the graph selector, status contrast, device details, brightness controls and accessibility while keeping the cyan navigation tabs.

## 0.26.41

- Keep the Recordings filter menu open when live updates arrive while browsing Sort by or Output.

## 0.26.40

- Monitor remembers zoom, time range and sampling options. The plot grows with taller windows. Open the current recording directly from Monitor or a recording sparkline.
- Open multiple recordings side by side. Inspect a point to hold the view, then choose Return to live. The active card follows accepted recording samples between saves.
- Search and sort recordings, mark local favourites from the context menu, and filter by output or sync status.
- Switch directly from an inactive output to the active one. Battery percentages and zero readings are easier to read.
- Collapse Settings sections and hide saved Synology connection details. Connection details start hidden.

## 0.26.39

- Show a green cloud checkmark for synced recordings in light and dark mode.

## 0.26.38

- Rename recordings inline. Return saves, Escape cancels, and clicking outside saves. Clear a name to restore its automatic title.
- Keep the recordings list, graph viewer, selection and CSV actions available during NAS sync. Merge and delete wait for sync to finish.
- Run sync Keychain operations off the main thread and skip transfer indicators for unchanged recordings.

## 0.26.37

- Enlarge the cable and extend the graphite background to the edges of the Mac icon.

## 0.26.36

- Show the dual USB-C cable and its cyan and yellow meter on the app icon and window toolbar.

## 0.26.35

- Recognize Anker Prime 26K 300W (`291A:110A`), Anker Prime 27K 250W (`04B4:F665`) and Anker MagGo 2 Pro 10K 25W (`291A:0001`) on both outputs.
- Custom names still take priority. Devices reporting the same USB ID share a name.
- Remove the temporary USB byte comparison and pinning controls. Standard USB IDs remain available in Settings → Device → Cable information.

## 0.26.34

- Compare live USB readings for OUT1 and OUT2 under **Settings → Diagnostics → Connection log and checks**. Each row shows the vendor and product IDs followed by bytes 5 and 6 in hexadecimal.
- Choose **Pin readings**, then reconnect the device or switch ports while keeping Settings open. Compare the live and pinned values. A dash means no current identification, while `00 00` is a pair of reported zeros.
- The meaning of these bytes is unknown. They stay in memory and do not affect names, saved recordings, sync or diagnostic reports.

## 0.26.33

- Recognize iPhone 17 Pro (05AC:7519) on either output. Custom names still take priority.

## 0.26.32

- Switch graph profiles without copying each sample. Native recordings skip unused CSV text storage.
- Scale the navigator directly from raw extrema. Reuse one working buffer across Auto traces and reuse tick labels and widths while the scale is stable.
- Combine rapid inspector updates during drawing and locate recent live readings by timestamp, with a fallback for clock changes.
- Reuse recording order and selection information. Group NAS metadata off the main thread.
- Add repeatable graph performance checks through 100,000 samples. No changes to the recording format, sampling or sync intervals.

## 0.26.31

- The bottom navigator uses adaptive voltage, power and current ranges across the entire recording and keeps raw peaks visible.
- Input initially shows input voltage, input power and active output power. Input trace preferences reset once and are saved separately for each active port combination.
- The viewer identifies quiet outputs and quiet time ranges, uses fewer gridlines and shortens tick labels.
- Smooth keeps cumulative energy on the original samples. Recording files and CSV exports are unchanged.
- Higher contrast makes the selected time range easier to see in the navigator.

## 0.26.30

The recording viewer’s **Auto** scale helps keep small power and current fluctuations in perspective. Power spans at least 2 W and current at least 0.2 A. Each minimum grows to 20% of the average reading in the visible time window when that is larger. Shared power axes use the largest visible trace average.

Fit all, Zero-based, manual limits, the live Monitor graph and exported readings are unchanged.

## 0.26.29

- **Both** opens single-output sessions with the active port’s power and energy. Dual-output sessions show both power traces and Combined. Idle recordings show an empty state.
- Each graph group remembers its own trace selection. Both also remembers separate choices for each combination of active ports. The old shared cable selection resets once.
- Monitor measurement colors and compact activity durations match Android 0.33.0.

## 0.26.28

- The graph viewer draws one line when Combined exactly matches a selected output. Both tiles retain their values. Hover over a selected tile to emphasize its line.
- Choose **Auto**, **Fit all** or **Zero-based** from the vertical scale menu. Auto uses a minimum voltage span of 0.5 V. The amber off-scale menu explains clipped samples.
- The viewer remembers **Raw / Smooth** between sessions. Larger labels, a roomier inspector, brighter energy traces and a taller navigator with clearer handles improve readability.
- Idle output detection follows the selected measurements at the displayed precision. Recording data and CSV exports are unchanged.

## 0.26.27

- Compare input, output and combined power on one wattage axis. Select the off-scale count to see readings above and below each measurement’s limits and choose **Fit all samples**.
- Turn on **Smooth** for a five-sample moving average. It stops at gaps and leaves the original readings and CSV exports intact.
- Idle outputs show an empty state. The viewer uses updated cards, consistent trace colors, “Combined” labels and three-decimal readings.
- Recording names appear above the date and time.

## 0.26.26

- Graph tooltips switch sides to keep the selected point visible.
- Short recordings hide the time range selector when “All” is the only option.
- The NAS options button in Settings now matches the height and background of nearby controls.

## 0.26.25

- Expanded recordings use the “Combined session energy” heading and show OUT1 and OUT2 totals once in the header. Hover over a renamed recording’s title to see the original label.
- Recording activity menus have a common width. The NAS options button uses the same bordered style as the adjacent controls.
- The connection popover shows “Authenticated” and the cable firmware version when available.
- Sampling duration follows the recording list format, such as 1m27s. Interval measurements retain their precision.

## 0.26.24

- Settings uses subtle pencil icons and equal-width value menus for recording activity. The theme selector aligns with the right edge, and the NAS options menu sits beside the other sync actions.
- Recording cards now have 12-point gaps. Monitor and Recordings share the same green recording indicator.
- Monitor shows “Combined session energy” without repeating device names. Recording details retain their device names.

## 0.26.23

- Monitor, Recordings and Settings share 12-point side margins and 16-point gaps between cards. Native scrollbars sit at the window edge.
- Settings cards expand to the available width, and switches align along the right edge.
- Display and Settings switches use the smaller charging control size. Recording selection checkboxes and graph timestamps are unchanged.

## 0.26.22

- Cable settings now shows a neutral availability count and uses less vertical space. Connection errors and cable confirmations remain visible.
- Display controls align on the right. The brightness slider has a smooth track and still applies whole percentages.
- The graph aligns its first and last timestamps inward to keep them readable at the edges.
- Monitor cards use narrower margins, with the native scrollbar at the window edge.

## 0.26.21

- OUT1 and OUT2 now show power above energy on the left, with green voltage and amber current aligned on the right.
- Cable settings groups charging modes by row, with a column for each output, an availability count and a compact refresh button. Display settings have their own section with a brightness slider, percentage, Apply button, rotation and interface lock.
- Click anywhere on a collapsed Live graph or Cable settings card to expand it. Both arrows point right when collapsed and down when expanded. Only the arrow collapses an open card.
- Scroll over the expanded live graph card to zoom. Scrolling elsewhere on Monitor moves the page.

## 0.26.20

In Recordings, click **×** beside the selection count or press **Escape** to clear the selection. This works with individual checkboxes, Shift-click ranges and Select All. **Select All** stays available until every eligible recording is checked.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.19. Apple has not notarized this build.

## 0.26.19

Recordings now shows the total count and changes to “3 of 13 selected” as you select recordings. Select All becomes Deselect All once every eligible recording is checked. Locked recordings count toward the total and stay out of bulk actions.

The toolbar shows Rename for one selection, Merge for two or more, and Delete Selected only with a selection. Sync now and Open CSV remain available during selection when configured.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.18. Apple has not notarized this build.

## 0.26.18

In **Settings → Recording sync**, choose **Clean up NAS metadata** and confirm **Sync and clean up**. A normal sync applies pending changes, including deletions. Cleanup then consolidates deletion markers immediately, verifies the replacement index, and removes superseded indexes and old name revisions. The current name and deletion history stay available to devices that sync later. Only one device needs to run cleanup. Automatic seven-day consolidation continues.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.17. Apple has not notarized this build.

## 0.26.17

Double-click anywhere outside a recording card’s controls to expand or collapse it, including the output readings, sample count, empty space and chart. The chevron still works with one click. Checkboxes, Shift-click range selection and action buttons work independently.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.16. Apple has not notarized this build.

## 0.26.16

Recording checkboxes and action buttons now handle clicks independently of double-click expansion. Ordinary checkbox clicks update the selection directly. Shift-click still selects a range of completed recordings. Double-click the title, date, sparkline, combined energy or card background to expand or collapse the recording.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.15. Apple has not notarized this build.

## 0.26.15

In Recordings, check a recording and Shift-click another checkbox to select the range in either direction. Locked recordings are skipped. Existing selections are preserved.

Manual idle trimming has been removed. Automatic idle detection and its buffers still work as before. Previously trimmed recordings remain readable and can still sync.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.14. Apple has not notarized this build.

## 0.26.14

Expanded recordings now have a subtle teal background, a muted outline around the entire card and a 20 pt gap before the next recording. Collapsed cards keep their compact spacing. Selected cards retain their brighter outline.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.13. Apple has not notarized this build.

## 0.26.13

You can now rename a recording while it is in progress. Click the pencil beside the title or right-click the card and choose **Rename**. Clear the name and save to restore the automatic title.

Renaming leaves measurements untouched. The lock still prevents deletion, merging and trimming. With automatic NAS sync enabled, the name syncs once the recording is eligible.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.12. Apple has not notarized this build.

## 0.26.12

Active and saved cards in Recordings now use the same columns for sample counts, sparklines, combined energy, graph controls and CSV export. The green Recording indicator sits directly above the sample count, and a lock replaces the checkbox while recording.

The hidden delete button keeps its space so the controls stay in place when recording ends. Long titles fit on one line. Hover to see the full name.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.11. Apple has not notarized this build.

## 0.26.11

Saved graphs open directly from decoded measurements (#11). CSV export streams to disk, and Open CSV continues to support external files.

Older recordings reuse regenerated sparkline previews across launches. Use **Settings → Storage → Clear Cache** to remove generated previews. Recordings, names and NAS settings stay intact.

Automatic sync now schedules the next check when due, reducing idle wakeups. The recording format and sync intervals are unchanged.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.10. Apple has not notarized this build.

## 0.26.10

Recording previews use elapsed time and keep short peaks and dips from both ports. Older previews refresh in memory as cards appear. Unrecognized USB devices show the vendor and product IDs, matching Android. Custom names take precedence.

Removed the one-time Sessions.json importer. If your Mac has only a Sessions.json archive, open [macOS 0.26.9](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/v0.26.9) once before upgrading. Existing Recordings-v1 libraries and any archived backup remain in place.

If the app reports an older NAS layout, leave the files in place and sync once with [Android 0.31.0-beta6](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/releases/tag/android-v0.31.0-beta6) before retrying. Current folders need no conversion.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.9. Apple has not notarized this build.

## 0.26.9

Recording sync now shows a status indicator, aligned connection details and a relative timestamp. Hover over the info icon for sync intervals. Forget connection is in the ellipsis menu.

The Monitor and menu bar label energy across both outputs as Combined session energy (#12). Calculations and per-output readings are unchanged.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.8. Apple has not notarized this build.

## 0.26.8

Recording cards center the sparkline, Combined energy and actions across all three summary lines. Narrow windows use shorter output columns and a smaller preview to leave room for 99,999 samples.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.7. Apple has not notarized this build.

## 0.26.7

Automatic sync no longer runs a full reconciliation every 15 minutes. Lightweight revision checks and local change uploads continue. Use **Sync now** if an older client or interrupted transfer left the revision unchanged. This build includes the removal of arrow-key sample stepping in 0.26.6.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.6. Apple has not notarized this build.

## 0.26.6

The left and right arrow keys no longer step between samples in the recording and CSV viewer. Hover over the graph to inspect readings. Keyboard shortcuts for zoom, reset, trace visibility and closing the viewer remain available.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.5. Apple has not notarized this build.

## 0.26.5

The green lock and Recording label now sit above the sample count. Active and saved recordings share the same left alignment for names and timestamps. The active recording’s miniature graph narrows when space is tight.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.4. Apple has not notarized this build.

## 0.26.4

Recordings now scroll below the fixed navigation and action bars. An opaque background keeps text and charts out of the controls. A fine divider and soft shadow mark the top of the list. The compact recording cards and glass controls keep their existing sizes.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.3. Apple has not notarized this build.

## 0.26.3

Recording cards use less vertical space and sit closer together. Long titles still have two lines and a tooltip. The sparkline, combined energy, per-output readings, sample count and action buttons remain visible. Double-click a card to expand or collapse it.

Apple silicon, macOS 27.2.1 or later. Signed with the same self-signed certificate as 0.26.2. Apple has not notarized this build.

## 0.26.2

Mac releases now use a persistent self-signed certificate so macOS can recognize Cuktech across updates. Credentials stay in Keychain. After verifying the update, choose **Always Allow** if macOS asks for access to the existing entry. Keychain behavior has not yet been tested on a physical Mac.

Apple silicon, macOS 27.2.1 or later. Apple has not notarized this build. Gatekeeper can still prompt.

Signing certificate SHA-256 `37e4ece2956f36122f33280cdae864dae33deb24dadb55bd041ca57f0e703103`

## 0.26.1

When DSM rejects a previously trusted sign-in, Cuktech pauses automatic sync and displays a sign-in action. Allow notifications to receive a system alert as well. Open the alert to go to Recording sync. Enter a fresh authenticator code and choose **Sync now**. If your password changed, turn off sync and set up the saved connection again. Temporary session timeouts do not trigger this alert.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build.

## 0.26.0

Update both apps (macOS 0.26.0 and Android 0.31.0-beta1 or later) and enable automatic sync with a trusted DSM connection. The apps check a small revision file in Cuktech Metadata using the existing File Station connection. The target interval is 5 seconds in Recordings and 30 seconds elsewhere in the foreground. Checks back off after failures. Local changes still trigger sync and **Sync now** remains available.

The Mac checks about once a minute while minimized. A full check every 15 minutes while running catches missed updates, including changes from older clients.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build.

## 0.25.1

- The rename pencil sits beside the recording title with a compact, borderless button.
- A Combined label identifies the Wh total for OUT1 and OUT2 on each recording.
- Live and saved recordings use compact durations such as 1h30m50s, 3m07s and 45s.
- Choose **Sync now** beside Open CSV in Recordings to sync with your configured NAS, even when the list is empty. The app requests a fresh verification code if needed. This runs normal two-way sync, including deletions.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build.

## 0.25.0

- Recordings follow start time, newest first, with the active recording pinned and merged copies above originals at equal times. Mac duration labels show the time format.
- Choose **All** on any live graph to follow the whole session. Scroll to zoom and choose All to reset. The graph keeps a reduced overview of older readings while recording files retain their original detail.
- Recording icons show waiting, pending, syncing, synced or failed states for the selected NAS. Hover for details. Completed segments can upload while recovery remains protected. Automatic sync checks for queued changes after a transfer.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build.

## 0.24.7

- Mac uploads now send API, version and method first, matching the Android File Station request format. Error 101 identifies missing API fields more clearly.
- Pasting into NAS address, port, folder, certificate fingerprint, username and code fields strips stray edge line breaks and invisible formatting. Spaces in folder names and leading zeros in verification codes are preserved. Passwords remain unchanged.
- Retry Test connection with a fresh authenticator code.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Live verification against a Synology NAS and macOS clipboard testing remain pending.

## 0.24.6

- Mac now sends the DSM session ID in a request-scoped cookie and includes the security token header when available, matching Android. This addresses error 119 during the first folder check after sign-in.
- Separate messages explain an invalid session (119), a timeout (106), and an interrupted login (107).
- Retry Test connection with your DSM password and a fresh authenticator code.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Live verification against a Synology NAS remains pending.

## 0.24.5

- Mac File Station requests now use the same form encoding as Android, preserving field names such as `otp_code` and `_sid`.
- Sign-in errors distinguish a required second factor (403) from an incorrect verification code (404). Try Test connection with a fresh six-digit code.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Live verification against a Synology NAS remains pending.

## 0.24.4

- Retrieve certificate now uses the same address and port cleanup as Test connection, including invisible characters at the edges of pasted values.
- The form distinguishes an invalid IP address, an invalid HTTPS port and an actual connection failure. A new retrieval clears the old preview.
- Certificate retrieval needs only the address and port. Compare the fingerprint with DSM before approving it.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Live testing on Mac with a Synology NAS remains pending.

## 0.24.3

File Station connections with an approved SHA-256 fingerprint now use Apple's Network framework. The app checks the exact server certificate before sending a request. Leaving the fingerprint blank retains standard macOS HTTPS checks.

Connection errors distinguish certificate mismatches, timeouts, transport errors and HTTP failures. Redirects remain blocked.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Live testing with a physical Mac and Synology NAS remains pending.

## 0.24.2

- File Station setup accepts pasted paths with surrounding whitespace or trailing slashes. Internal spaces remain intact.
- Invalid settings identify the affected field and keep your credentials in the form if the test cannot start.
- Connection tests show progress, the failed step or a timestamped success message, and whether Keychain saved the connection. Enable sync separately with a fresh authenticator code.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Physical Mac and Synology testing remains pending.

## 0.24.1

Double-click a recording card in Recordings to expand its details. Double-click again to collapse it. The existing disclosure arrow remains available for single-click access.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Physical Mac interaction testing remains pending.

## 0.24.0

- Sync completed recordings, titles and deletions with Android using Synology File Station. Update all Android devices to 0.30.0-beta5 or later and run **Sync now** there before connecting your Mac. Keep a separate backup before enabling two-way deletions.
- In **Settings → Recording sync**, test the connection, save it in Keychain and enable sync with a fresh authenticator code. Automatic sync requires DSM device trust and runs while Cuktech is open.
- See duration beside each recording date. Right-click completed recordings or select them and use ⌘R to rename, ⇧⌘M to merge or ⌘Delete to delete with confirmation.
- Click the live graph to hold a reading. Choose **Latest** to follow current data. Recording continues during inspection.
- Review the threshold and timeout summary and expanded guidance under **Recording activity**.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Tested with simulated sync and Android binary interchange. Physical Mac, cable and Synology testing remains pending.

## 0.23.0

- Click the pencil in Recordings to name a completed recording. Clear the name and save to restore its automatic title.
- Recording timestamps now use 12-hour local time with AM or PM.
- Removed output calibration. New readings use unadjusted cable measurements. Earlier recordings and CSV files retain their values.
- Moved the dBm reading closer to the Bluetooth signal bars.
- Recording activity comes first in Settings. The remaining sections follow the same order as Android.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Physical Mac and cable testing remains pending.

## 0.22.0

- Select completed recordings and choose Merge. Enable Remove gaps to skip time between recordings. It starts off for each merge.
- Original recordings, UTC timestamps, internal pauses and energy totals are preserved. The viewer accepts CSV exports with both sides of a join at the same elapsed time.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Physical Mac and cable testing remains pending.

## 0.21.1

- Settings uses compact sections with aligned values, a segmented theme control and a shared Tools section for calibration and diagnostics.
- Edit any recording value directly with its pencil button or choose Custom… from the presets. The before and after buffers are grouped together.
- CSV export now lives in Recordings. The live graph retains Reset Session and CSV import is unchanged.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Physical Mac and cable testing remains pending.

## SHA-256

`e2dab42b268058dc72d344e646436537d9c5ed273a60478de839fdbdb5fb7ae5`

## 0.21

- Open Settings → Recording activity and choose Custom… in any value menu. Existing presets and saved preferences carry over.
- Set start confirmation to 0–300 seconds, idle timeout to 1–3,600 seconds, and each buffer to 0–600 seconds. Enter whole seconds or m:ss. Zero confirmation starts on the first qualifying reading.
- Enter a custom activity threshold from 0 to 140 W with up to three decimal places.
- Live recording ends at the idle timeout. Manual trimming uses the complete before and after buffers.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Physical Mac and cable testing remains pending.

## SHA-256

`62d8eae71c846a3e7ac133e3c16cd718f668f6a7a86fa0c8b4421711dd0d53ac`

## 0.20

- Automatic recording starts after either port exceeds 0.10 W for three seconds. The live graph stays available during standby.
- A two-minute idle timeout separates charging sessions without disconnecting. Short pauses stay in one recording. Bluetooth gaps restart the timer.
- Change the threshold, timeout, five-second buffers and idle-only recording preference in Settings → Recording activity. Disable automatic detection for continuous recording.
- Expand a completed recording and choose Trim idle time to save a separate copy with recalculated totals. Originals stay intact.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Physical Mac and cable testing remains pending.

## SHA-256

`b402227b87bba0fabcf13d3ffa95efc7dc7428a1c93edba24b0d6281aded6ba5`

## 0.19

- Find saved sessions and CSV import under Recordings. Existing recordings stay in place.
- Collapse the shorter live graph with its chevron. The graph starts expanded and remembers your choice. Status and elapsed time stay visible while recording continues.
- Hover for exact readings. Scroll to zoom, or choose a preset to reset the range. Saved graphs keep their original height.
- The Monitor now uses the same five metric colors as Android in light and dark mode.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple has not notarized this build. Automated checks passed. Physical Mac and cable testing remains pending.

## SHA-256

`06bf65b9056f55a95ca0569daa07f60315056e397f0e701a480eb6784c93e36c`

## 0.18.1

- Set either Y-axis limit independently. Blank fields show Auto with the calculated value and follow the visible data. Setting both still fixes the entire scale.
- Graph readings use up to six significant digits. Ticks can show more precision for narrow ranges. Calculations and CSV exports retain full precision.
- Inline session charts start on All. Choose the last 1, 5 or 15 minutes when shorter than the recording. The range stays selected across all five chart types, including Bluetooth signal.
- Monitor shows each output’s energy on its own card. Session details retain the breakdown. **Energy estimated during gaps** shows the portion already counted in output totals for gaps over 2 seconds and up to 5 seconds.

Apple silicon, macOS 27.2.1 or later. Cross-compiled and ad hoc signed. Apple notarization and physical Mac testing are pending.

SHA-256

`cf1d2b7b3bd6764d2aebb3637e8740fc7ee12e707aea9150575253d9002814ae`

## 0.18

Choose the chart button beside a recording in **Sessions** to inspect it in a separate window. Choose **Open CSV** or press Command-O to open a current Cuktech export or a seven-column KM003C CSV offline.

Compare both outputs, OUT1, OUT2 or input with a shared cursor and time range. Click tiles to toggle traces. Option-click to isolate or restore. Hover to inspect, use arrow keys to step, scroll or pinch to zoom and drag the overview to choose a time range.

Each trace has its own automatic scale, full range and editable limits. Dense recordings retain short peaks. Missing readings and excluded intervals break the trace. Save CSV exports the complete session snapshot.

[Viewer guide and previews](https://github.com/benchan777/cuktech-10-cable-ultra-monitor/tree/main/docs/viewer)

Requires Apple silicon and macOS 27.2.1 or later. Cross-compiled, ad hoc signed and not notarized by Apple. Packaging and portable graph tests passed. Physical Mac testing is pending.

SHA-256

`9a501bb3b51c6ed842f4cbaecb75f65b9a9f6291ec97faca2976e16cd14e51b1`

## 0.17

**Energy by output** replaces device-based energy grouping. Energy stays on the output that delivered it when a device changes ports. Combined session energy, product names and battery readings remain available.

In **Sessions**, select two or more completed recordings and choose **Merge**. Confirm to save a separate recording labeled **Merged**. The originals stay available. You can delete them independently after checking the merged result.

Recordings are ordered by time. A shared reading at an automatic segment boundary counts once. Time between separate recordings is marked as excluded, even for short gaps. It affects duration and coverage without adding energy. The new recording has a continuous cumulative energy total for each output and includes the original measurements, device IDs, battery levels and Bluetooth readings. Export CSV includes the electrical readings and interval status.

Choose either cable or demo recordings with power readings. Active recordings and earlier segments of an active session stay locked. Overlaps and backwards clock changes are rejected. To bound memory use, each merge accepts up to 100,000 power and Bluetooth samples combined.

Requires Apple silicon and macOS 27.2.1 or later. Ad hoc signed and not notarized by Apple. Physical Mac testing is pending.

SHA-256

`b05ec1610d5ba21b67294e96512218124796c25925fea63f22ad760a89da92e9`

## 0.16

Session energy groups five-second averages, combined session totals, energy per device and expandable sampling details. USB ID `05AC:7122` defaults to iPad Mini A20 Pro. Custom names still take priority.

Recording segments are compressed separately. The first launch migrates and verifies old sessions and keeps the original Sessions.json as a backup. History uses previews and loads full samples for details and export. Periodic saves and CSV writes run in the background. Reset and disconnect wait for storage.

The live window uses a circular buffer. Charts cache data, retain peaks and gaps when drawing long traces, and pause plotting while the main window is hidden. Hover uses the original samples. The menu bar reuses unchanged images. Release builds use size optimization and dead-code stripping.

Requires Apple silicon and macOS 27.2.1 or later. Ad hoc signed and not notarized by Apple. Automated logic and mock Bluetooth tests passed. Verification on a physical Mac is pending.

SHA-256

`bb51d4da8c22ff94fe9f6b3b4c493e524f3d027e3f9205e301f34b4d48bbaadc`

## 0.15.3

Combined output, Input, OUT1 and OUT2 show wattage directly under their labels, with smaller baseline-aligned W suffixes. The output cards retain cyan and amber units and reserve room for three-digit readings.

Requires Apple silicon and macOS 27.2.1 or later. Ad hoc signed and not notarized by Apple. Visual verification on macOS is pending.

SHA-256

`b0aef30e1a9feaa21ddbb3f423072d1ab21abba549aef15bccbc97da595aa219`

## 0.15.2

This update keeps the Mac dashboard steady as measurements change.

- OUT1 and OUT2 reserve separate space for watts, volts, amps and battery percentage. Narrow cards keep the Wh total visible and may hide its Session label.
- The graph reserves space for axis labels and hover details. Automatic scaling and live scrolling continue to work.
- The menu bar and Bluetooth signal use fixed widths. Missing readings show a dash, including in the menu bar popover.
- Session history reserves room for energy totals. The brightness slider, cached setting labels and progress indicator keep their space during refreshes.

Requires Apple silicon and macOS 27.2.1 or later. Ad hoc signed and not notarized by Apple. Visual verification on macOS is pending.

SHA-256

`49cefde978841fd543e07ae76ca184955f1a59b49034a77b48cd80ef13bbac65`

## 0.15.1

The graph time selector now uses three fixed-width buttons. Custom zoom durations appear alongside the presets so the buttons stay in place as the graph updates.

Requires Apple silicon and macOS 27.2.1 or later. The build is ad hoc signed and has not been notarized by Apple. Visual verification on macOS is pending.

SHA-256

`68719b895e6a3fe476c5988a7b2d534bb1eede11c2511cf66bdcc2cc212cebe4`

## 0.15

Download **Cuktech-0.15-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple silicon and macOS 27.2.1 or later. This build is ad hoc signed and has not been notarized by Apple.

- Resume a recording after a temporary Bluetooth disconnect or an unexpected app exit by reconnecting to the same cable. Downtime is excluded from energy. After an app exit, readings since the last checkpoint may be lost.
- Session files and CSV now include both battery percentages when available.
- Monitor emphasizes combined Wh and input voltage and current. Expand Session energy for five-second efficiency and power loss.
- Scroll over any live graph to zoom from 10 seconds to 60 minutes. Choose a time preset to reset.

Tested with simulated Bluetooth events and protocol fixtures. Physical Mac and cable testing is pending.

SHA-256

`564a26c5aa02638c80eaacaf9663edcd867500f0a9ed2c1d7a8e6eb6248ced22`

## 0.14

Download **Cuktech-0.14-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple silicon and macOS 27.2.1 or later. This build is ad hoc signed and has not been notarized by Apple.

- Open Settings → Diagnostics for connection logs, Copy report, Clear log and the two manual screen lock checks.
- Firmware is read automatically. Output calibration and About have their own sections. Sampling statistics stay with Monitor and Sessions.
- Removed passive capture, raw field inspection and service listings. Demo mode is available only in Debug builds. Existing history and power CSV exports remain available.

Tested with simulated Bluetooth events and protocol fixtures. Physical Mac and cable verification is pending.

SHA-256

`c81aab58df622478a90277cc2614702d07a458a570e0f0be9bc7ecc812785492`

## 0.13

Add session reset, selectable charts and title bar navigation.

Download **Cuktech-0.13-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`bce0e9d5d1cf33488d5b228b789f5b6639719f22d0376c808e966c0eab6ca022`

## 0.12

Refine the dark palette and compact the toolbar.

Download **Cuktech-0.12-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`d0687c9cf43f5369fa8e5270d759244d38622fd7935f8a04ef706805d500550c`

## 0.11

Add Liquid Glass navigation, Settings and session multi-selection.

Download **Cuktech-0.11-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`b575324cdf1b522f599d1a3f654b31e0118fccb0b8ecab32b3775047a278041d`

## 0.10

Compact the dashboard and group collapsible cable controls.

Download **Cuktech-0.10-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`526f5bfd8e66d3c3fb83c19de73386dc0b2bd0f0f4faac6b8ff1e6ebb0895802`

## 0.9

Improve energy accounting and report sampling coverage.

Download **Cuktech-0.9-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`e5b619c6c55731bc7775f41d884e7c1e770afe025c39ca30e0e09672179fae3d`

## 0.8

Add device names, battery graphics and rolling efficiency.

Download **Cuktech-0.8-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`6d7d7bf1e946ecc1f171777012c32287f84d01fcc1f4635bb1706cdfd5b00c22`

## 0.7

Integrate controls, USB identity and battery readings into Monitor.

Download **Cuktech-0.7-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`2b57cb4a04fd1d2615fda494b11b15aae944e19622a910c015ea5c6386577501`

## 0.6

Reassemble fragmented reports and verify cable settings.

Download **Cuktech-0.6-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`815ae3510d190b4ac753c6f043151e486c2fe0780be10edf69859876c64827dc`

## 0.5

Track energy per output and improve connection diagnostics.

Download **Cuktech-0.5-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`dd6c85f7ccaa4c2b551213daef9178613e5545b68919d85f2c5a39e769501a46`

## 0.4

Add authenticated monitoring, Keychain storage and brightness control.

Download **Cuktech-0.4-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`b7847992ba75f55b28fab189390271d20884557e668862c69d17fcd2d60346b6`

## 0.3

Add passive Bluetooth capture.

Download **Cuktech-0.3-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

SHA-256

`2c8814223660be687da55d6a8da69769219dc7b94bd016e86dfe81f26344bab8`

## 0.2

Rename Current to Cuktech and update the app icon.

Download **Cuktech-0.2-macOS-arm64.zip** and unzip it to get Cuktech.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

**Binary archive only.** The original 0.2 source snapshot is missing. The macos directory still contains the 0.1.1 baseline. The next available source is 0.3.

SHA-256

`d5baba02472e189198b0896ed971fd9067d5dde5fdca4089133de87df638ba7e`

## 0.1.1

Lower the macOS requirement to 27.2.1.

Download **Current-0.1.1-macOS-arm64.zip** and unzip it to get Current.app. Requires Apple Silicon and macOS 27.2.1 or later. This archived build is not notarized.

The archived Xcode project retains the 0.1 version label. The distributed app identifies itself as 0.1.1.

SHA-256

`805c8bf2b6c46622094e9e2edacbdd533060a310849029512173eecec2acf978`

## 0.1

Discover the cable and read firmware in Current.

Download **Current-0.1-macOS-arm64.zip** and unzip it to get Current.app. Requires Apple Silicon and macOS 27.3 or later. This archived build is not notarized.

SHA-256

`169d38676061d682906cb8c08a079a957aa05722933d84537e3fcca21c8b051d`

