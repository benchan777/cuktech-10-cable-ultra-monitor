# Recording graph viewer • implementation handoff

Use this guide to port the graph changes to another app. The reference is Cuktech for macOS 0.26.31 and Android 0.33.2. Map units and measurement identifiers to the target data model. The numerical constants below are display choices for USB charging data, independent of sensor resolution or measurement accuracy.

## What changed and why

1. The earlier viewer changes introduced separate Both, OUT1, OUT2 and Input profiles, one shared wattage axis, duplicate-line suppression, optional smoothing, and Auto, Fit all and Zero-based views. Voltage got a 0.5 V minimum span. Zoom and inspection share a time coordinate across profiles.
2. macOS 0.26.30 and Android 0.33.1 extended **main-chart Auto** to power and current. A small amount of noise around a steady load had been filling the chart vertically. A fixed floor helps at low loads, while a proportional floor gives similar visual weight to a 1% fluctuation at different charging levels.
3. macOS 0.26.31 and Android 0.33.2 extend those rules to the **bottom navigator**. Previously it fit the full recording tightly, making stable readings look erratic in the overview even when the main chart looked calm. This update also changes Input defaults, quiet-range feedback, labels and energy rendering. The Mac selection region has stronger contrast. Android already had a distinct outline and dimmed exterior.

Scope this work to the recording viewer. Leave acquisition, integration, saved data, CSV, monitoring, recording-list sparklines and sync untouched.

## Two views of the same samples

| Display | Time extent | Initial vertical bounds | Apply minimum span? |
| --- | --- | --- | --- |
| Main Auto | Visible interval | Existing focused range, with real outliers marked | Yes |
| Main Fit all | Visible interval | Actual finite extrema | No |
| Main Zero-based | Visible interval | Actual finite extrema plus zero | No |
| Explicit limits | User's chosen interval | Preserve specified limits and existing partial-limit rules | Never override a fixed bound |
| Navigator | Entire recording | Actual finite extrema, including outliers | Yes |

The navigator combines two independent decisions. It includes every real peak like Fit all and imposes a minimum display span like Auto. Calling Auto alone may clip a peak. Calling Fit all alone reintroduces exaggerated noise. Reusing the main chart's current bounds makes the overview jump while dragging. Use separate flags or a dedicated navigator mode. The two charts can have different bounds even with the same rules.

## Scaling algorithm

For each selected trace, take finite samples in the appropriate time extent **before** smoothing, downsampling or clipping. Ignore missing readings, infinities and NaNs. Include genuine zeros. Compute the arithmetic sample mean, then take its absolute value. This is neither RMS nor the mean of absolute values. For bidirectional data, positive and negative values can cancel. Reassess this policy for that domain.

| Unit | Minimum total vertical span | Example |
| --- | --- | --- |
| V | 0.5 V | 11.96–11.98 V expands to about 11.72–12.22 V |
| W | max(2 W, 0.20 × abs(mean W)) | Mean 20 W needs at least 4 W of span |
| A | max(0.2 A, 0.20 × abs(mean A)) | Mean 1.7 A needs at least 0.34 A |
| Wh, Ah, %, other | No added adaptive floor | Preserve the existing unit-specific behavior |

The percentage is the **total** span. At 100 W the minimum is 20 W, roughly 90–110 W for a centered steady load. It is not ±20 W. The power crossover is 10 W and the current crossover is 1 A. These are lower bounds. Padding, tick rounding and real variation can increase the final range.

```text
for each axis group:
    stats = finite per-trace summaries over this view's time extent
    skip traces with no finite readings when forming the union
    if no usable traces: show unavailable state and continue
    lo = minimum of trace lower bounds
    hi = maximum of trace upper bounds
    reference = maximum of abs(mean) across individual usable traces
    minimum = spanRule(unit, reference)
    if adaptive and hi - lo < minimum:
        midpoint = lo + (hi - lo) / 2
        lower = midpoint - minimum / 2
        if lo >= 0: lower = max(0, lower)
        lo = lower
        hi = lower + minimum
    apply ordinary padding and round ticks outward
    verify final bounds cover the requested interval
```

Group simultaneous wattage traces on one scale. For input at 21 W and output at 20 W, use the larger mean, giving a 4.2 W floor. Do not add readings, pool samples or average the two means. If one trace reaches 60 W, the full navigator must include 60 W. A nonnegative low-end clamp must shift the upper bound too. A 0.1 W load needs at least 0–2 W. Keep signed ranges for actual negative readings. Provide a nonzero fallback span for constant values in other units.

## Rendering and performance

- Cache the full-recording axis summaries and overview paths separately from the main plot. Invalidate them for new data, selected traces, profile or size changes. The viewport and cursor only move overlays. A pan should not rescan the full recording for the navigator.
- Preserve first, last, minimum and maximum samples in chronological order per horizontal pixel bucket. Break paths at gaps or missing data. Compute bounds from original samples before bucketing so narrow peaks remain visible.
- Project the selection with elapsed time. Left = (visibleStart − firstTime) / fullDuration. Width = visibleDuration / fullDuration. Clamp the handles to the strip. Center a single sample and guard against a zero duration. Dim the exterior and keep the selection outline distinct from the inspection cursor.
- Keep the navigator raw even in Smooth mode. Keep the inspector, markers and exports on the original sample. For eligible main-chart lines, average the current sample and up to two neighbors on each side, stopping at gaps and missing values.
- Preserve the recorded cumulative Wh line in both modes. Smoothing a running total changes its apparent value and can pull boundary samples outside the visible focus. On Android the old path classified the smoothed value a second time, snapping it to the top or bottom. Classify off-scale status once from the raw reading. For in-range samples project the display value through the padded axis. Never turn a moving average into an outlier marker. The Mac already classified the raw sample first.

## Trace selection and readability

- Detect activity across the **whole** recording. A port is active if any finite sample of its power or energy has magnitude at least 0.0005 W or Wh respectively, matching the three-decimal inspector. Sequential use counts as two active ports. Adapt this threshold to the target app's precision.
- In Both, start with power and energy for one active output. With two active outputs, show both power traces and Combined. Keep the Combined tile but draw a single line if the selected Combined series exactly duplicates an output.
- In Input, start with voltage, input power and power for each active output. A zero-watt inactive output on a shared axis can flatten the input trace. Leave every tile available. Store explicit preferences separately by profile and active-port combination. The new Input preference key deliberately resets the old shared Input selection once.
- For a quiet output, distinguish no activity recorded from no activity in selected traces. If the user zooms into a quiet section of an otherwise active recording, show a range-specific message and keep the navigator usable. A constant nonzero cumulative energy trace is still a valid reading.
- Reduce horizontal grid density using available height. The Mac uses 4–9 intervals at roughly 55 points each. Android uses 3–8 at roughly 54 dp each after reserving space for labels. Use one set of labels per shared axis. Strip trailing fractional zeros, preserve integer zeros, normalize negative zero and ensure adjacent ticks remain distinguishable. Keep exact sample and export precision independent of axis label formatting.

## Reference files

| Responsibility | Android | macOS |
| --- | --- | --- |
| Statistics, ranges, profile masks | [Chart.kt](../../android/src/main/java/app/cuktech/viewer/Chart.kt) | [Chart.h](../../macos/Sources/Viewer/Chart.h) |
| Drawing, selection, caching | [GraphViewer.kt](../../android/src/main/java/app/cuktech/viewer/GraphViewer.kt) | [GraphView.h](../../macos/Sources/Viewer/GraphView.h) |
| Time windows and focus | [GraphData.kt](../../android/src/main/java/app/cuktech/viewer/GraphData.kt) | [GraphCore.h](../../macos/Sources/Viewer/GraphCore.h) |
| Regression examples | [PortGraphTest.kt](../../android/src/test/java/app/cuktech/viewer/PortGraphTest.kt) | [CableTest.c](../../macos/Tests/Viewer/CableTest.c) |

Android builds the overview in `Timeline` with `full = true` and `navigator = true`. The Mac uses `KMScaleNavigator` in `kmViewerChart` with a reset copy of the graph. Keep this internal. Users still choose Auto, Fit all or Zero-based for the main plot.

## Acceptance checks for the other app

1. Feed 12 V ±0.01 V for a full session. At a 0.5 V span the 0.02 V peak-to-peak change occupies at most 4% of the plot height. Inspect both charts.
2. Test steady 5 W, 20 W and 100 W loads. Require minimum spans of 2, 4 and 20 W. At 0.5 A, 1.7 A and 5 A require 0.2, 0.34 and 1 A. Allow outward tick rounding.
3. Insert a one-sample spike far outside the nominal band. The navigator must retain the spike. Zoom away from it. Only the main plot should refit.
4. Pan a narrow window over a linear Wh ramp with Smooth enabled. Compare against Raw. The Wh line must agree at both boundaries. Ensure real gaps remain disconnected and deliberate clipping still produces markers.
5. Try an absent input sensor, an entirely idle output, two sequential loads, a manually re-enabled zero trace and a single-sample recording. Check preference restoration, valid axes and escape from a quiet range.
6. Compare exports before and after. Inspect a known sample in both modes. No measurement or integrated total should change.
7. Profile a long recording during continuous dragging. Verify overview path construction is independent of cursor movement. Inspect labels on the smallest supported phone and desktop window.

## Prompt to give Codex

> Inspect the existing recording graph viewer and map its code to this guide. Implement adaptive full-session navigator scaling, preserving raw extrema and cached paths, together with the main Auto rules where missing. Preserve other scale modes and user limits. Fix smoothing and clipping at viewport boundaries, keep cumulative Wh raw, use activity-aware defaults and legible axes, and add regression tests. Preserve the target app's native controls and existing data model. Explain any differences in units or signed measurements before applying USB-specific thresholds. Report test results and remaining device checks.
