# The cost of drawing a proportional font (2026-12)

A measurement of the drawing of a style whose ASCII is not monospaced, which draws every cell on its own (section 7.3 of [emulation.md](../design/emulation.md)), made once as topic 3 of [decisions/0112](../decisions/0112-proportional-fonts.md) asks: against the drawing before 0112, which drew such a style in runs that drifted off the grid, and against the default monospace font. It is not kept up to date.

## Setup

- The sample app's `RenderBenchmark` in the benchmark build, run as section 5 of [device-checks.md](../device-checks.md) says, with the default font (`monospace`) and with `--es font sans-serif`, the system's proportional font.
- Before: `2db672916760661a26d9f021436edab52ee0e30a` with the sample app's `font` extra (`d4b5bd13aca8519724b8a05f9ab0f9e08383811f`) applied, the drawing before 0112. After: `e7f31ffd7259c04dd5fb0deaa70998ec57656c17`, with 0112.
- A Pixel 9 (Android 15, API 35), leased from a device lab, on 2026-12-14, with the refresh rate held at 120 Hz (`peak_refresh_rate` and `min_refresh_rate` set to 120), so that a frame has 8.3 ms. Three rounds of before and after with the default font, then before and after with `sans-serif`, twelve runs in all.
- The cell is the advance of `M`, which is wider in `sans-serif` than in `monospace`, so the screen has fewer columns with `sans-serif`, and the two fonts are not compared cell for cell. The headless session of `flood` takes the size of the shown one, so its throughput is compared as a share of `headlessMbps`.

## Results

The mean of the three runs of each build and font, in ms unless stated.

| Value | Default, before | Default, after | `sans-serif`, before | `sans-serif`, after |
|---|---|---|---|---|
| `drawP50` of `full` (UI thread) | 3.28 | 3.31 | 3.19 | 4.15 |
| `drawP90` of `full` | 4.88 | 4.85 | 4.59 | 5.96 |
| `commandP50` of `full` (render thread) | 1.84 | 1.82 | 1.62 | 2.93 |
| `p50` of `full`, whole frame | 9.13 | 9.18 | 8.89 | 11.18 |
| `drawP50` of `scroll` | 1.25 | 1.12 | 1.33 | 0.68 |
| `commandP50` of `scroll` | 3.33 | 3.20 | 3.07 | 5.33 |
| `drawP50` of `flood` | 2.43 | 2.46 | 1.86 | 4.42 |
| `p50` of `flood`, whole frame | 6.05 | 6.23 | 6.67 | 9.59 |
| `fps` of `flood` | 119.1 | 119.1 | 119.3 | 118.9 |
| `janky` of `flood` (%) | 16.8 | 16.7 | 11.9 | 86.7 |
| `mbps` / `headlessMbps` of `flood` | 86 % | 83 % | 88 % | 88 % |

`drawP50` of `full` and of `flood` varied by at most 0.35 ms between the runs of a cell. The other values varied more, most of all `drawP50` of `scroll` with the default font (0.65 to 1.40 ms) and its `commandP50` (1.88 to 4.05 ms), in both builds.

An earlier run on the same model at 60 Hz, four runs of the after build alternating the fonts, gave `drawP50` of `full` 2.96 ms with the default font and 4.26 ms with `sans-serif`, `flood` at 59.4 to 59.8 frames per second with at most 2 % janky frames, and a similar share of the headless throughput with both fonts.

## Findings

- The default font draws as before: every value is within the spread of the runs, as topic 1 of 0112 expects of a monospaced font. (The italic of `monospace`, which 0112 now draws cell by cell, is not in the benchmark's scenes.)
- With `sans-serif`, drawing every cell on its own made the UI thread's drawing of a screen that changes entirely about 30 % longer (`drawP50` of `full` 3.19 → 4.15 ms) and that of `flood` 2.4 times as long (1.86 → 4.42 ms), and the render thread's work grew with the number of `drawText` calls (`commandP50` of `full` 1.62 → 2.93 ms). The whole frame of `full` went from 8.9 to 11.2 ms. All of it stays far within the drawing targets of [decisions/0089](../decisions/0089-performance.md) (25 ms for `full`), which are set for the default font.
- `drawP50` of `scroll` halved with `sans-serif` (1.33 → 0.68 ms), while its `commandP50` grew (3.07 → 5.33 ms). One explanation, not checked: a new log line drawn as one string is shaped anew, while its single characters are shaped once and found again in the platform's text layout cache.
- At 120 Hz, `flood` kept the refresh rate (118.9 frames per second) and its share of the throughput without a display, but 87 % of its frames took longer than the 8.3 ms refresh interval (12 % before), against at most 2 % at 60 Hz. The frames overlap in the pipeline, so few vsyncs went without a frame, but the margin to the refresh interval is gone at 120 Hz.
- Whether the per-cell drawing is too slow to use, which would call for drawing runs with `Canvas.drawGlyphs` (topic 2 of 0112), depends on how much the long frames of `flood` at 120 Hz matter for a font that the documentation advises against: no frames were dropped in these scenes.
