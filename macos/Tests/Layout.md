# Live layout checks on macOS

Check at the minimum window width of 860 points and at the default width of 1010 points. Compare before and after at the same window size. Use the same session where possible.

| Change | Expected result |
| --- | --- |
| Output crosses 9.9 to 10.0 or 99.9 to 100.0 W | The W stays in place on each card. |
| Voltage crosses 10 V while current varies | Both units stay aligned and the decimal points remain steady. |
| Battery changes from 99% to 100% or becomes unavailable | The device name keeps its space. A missing reading never appears as 0%. |
| Switch between small and large loads until the graph rescales | The left edge of the plot stays fixed. |
| Menu bar wattage gains a digit or becomes unavailable | Adjacent status items and the popover buttons stay put. |
| Signal changes between two and three digits | The signal bars and connection controls stay put. |
| Drag brightness between 99% and 100% | Both ends of the slider track stay put. |
| A recording reaches 99,999 samples | The count stays on one line with clear space before the sparkline. Check both active and saved cards. |
| Expand a recording, then collapse it by double-clicking | The sparkline, Combined value and buttons stay centered on the three summary lines. The graph below uses the full card width. |
| Session total gains a digit in history | The sparkline and CSV button stay put. |
| Refresh settings while cached values are visible | The toggles and status text keep their starting positions. |
| Hover over graph samples with different digit counts | The tooltip follows the pointer without resizing. |

Also check light and dark appearances, reduced motion, keyboard control and VoiceOver. Confirm the device rename button, graph zoom, automatic scrolling, battery fill and settings read-back still work.

### Recording sync and combined energy

- At 860 and 1010 points, check that Combined session energy fits beside Combined output and each port retains its own Session value.
- Expand Recording sync. Check alignment with a long folder path. Verify the info tooltip, automatic switch and the Forget connection confirmation in the ellipsis menu.
- Check that syncing, sign-in, failure and pending states replace Up to date. Successful sync should show one status and the time. Check Today, Yesterday and an older date.
