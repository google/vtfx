# The cost of drawing a proportional font (2026-12)

A measurement of the drawing of a style whose ASCII is not monospaced, which draws every cell on its own (section 7.3 of [emulation.md](../design/emulation.md)), against the runs of the default monospace font, made once as topic 3 of [decisions/0112](../decisions/0112-proportional-fonts.md) asks. It is not kept up to date.

## Setup

- The sample app's `RenderBenchmark` in the benchmark build, run as section 5 of [device-checks.md](../device-checks.md) says, with the default font (`monospace`) and with `--es font sans-serif`, the system's proportional font.
- A Pixel 9 (Android 15, API 35) at 60 Hz, leased from a device lab, on 2026-12-14. Four runs, alternating the fonts: default, sans-serif, default, sans-serif.
- The cell is the advance of `M`, which is wider in `sans-serif` than in `monospace`, so the screen had fewer columns with `sans-serif`, and its `full` scene drew fewer cells per frame. The headless session of `flood` takes the size of the shown one, so `headlessMbps` differs between the fonts too, and the throughput is compared as a share of it.

## Results

Each cell gives the two runs of the font.

| Value | Default | `sans-serif` |
|---|---|---|
| `drawP50` of `full` (ms) | 2.73, 3.19 | 4.25, 4.26 |
| `drawP90` of `full` (ms) | 4.33, 5.14 | 6.15, 6.06 |
| `p50` of `full`, whole frame (ms) | 8.43, 9.07 | 11.61, 11.68 |
| `drawP50` of `scroll` (ms) | 0.65, 0.71 | 0.64, 0.66 |
| `drawP50` of `flood` (ms) | 2.71, 2.76 | 4.28, 4.25 |
| `fps` of `flood` | 59.8, 59.6 | 59.4, 59.4 |
| `janky` of `flood` (%) | 1.0, 0.0 | 1.7, 2.0 |
| `mbps` / `headlessMbps` of `flood` | 91.9 / 97.5, 88.3 / 95.6 (94 %, 92 %) | 76.4 / 80.7, 79.2 / 81.7 (95 %, 97 %) |

## Findings

- Drawing every cell on its own made the UI thread's drawing of a screen that changes entirely about 1.4 times as long (`drawP50` of `full` 3.0 → 4.3 ms on average), on fewer cells, and so did `flood`, whose frames show new rows. Both stay far within the targets of [decisions/0089](../decisions/0089-performance.md) (25 ms for `full`), which are set for the default font.
- `scroll` did not change: the line cache draws only the new line of each frame.
- `flood` kept the refresh rate with few janky frames, and the throughput kept its share of the throughput without a display.
- The per-cell drawing is fast enough for a font that the documentation advises against, so the alternative of drawing runs with `Canvas.drawGlyphs` (topic 2 of 0112) is not needed.
- A screenshot during a `sans-serif` run showed every glyph in its cell, narrow glyphs centered, and the block cursor on the grid.
