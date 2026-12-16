- Open recording graphs with one shared sample collection across Both, OUT1, OUT2 and Input. Compute additional scales on demand and reuse measurement statistics.
- Reuse scaling buffers, tick labels and measured widths. Build graph paths in the drawing cache as the visible interval changes.
- Locate recent live samples by timestamp, falling back to a full scan if the clock moves backward.
- Avoid refreshing recording previews for remote title edits. Move sync directory scans off the main thread and combine recording protection and progress checks.
- Add repeatable graph performance checks through 100,000 samples. No changes to recording formats, sampling or sync intervals.

Android 12 or later. Install over the existing app to retain recordings and preferences.

## SHA-256

    fc03c0e297706a685d78655b6e00fe9ade3eefc192cf95e82a45ec445c988176  Cuktech-Android-0.33.3.apk
