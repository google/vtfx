# Throughput of the core on ART (2026-12)

A record of the measurements of the core's throughput on a device, made in 2026-12 for the optimizations from `a9891a64ad5e4f2406067e329cb786b119bd3998` to `e456e7b329490f4651168b5ba5fa74abe39726c8` and for printing runs of UTF-8 at once (`f3286283b6f4f39937f45f5ead842ac8d8d352b0`), and of what the profiles on ART showed. It is not kept up to date: `scripts/benchmark.py` measures the current values.

## Setup

The numbers come from two sources, and each section says which. The sections "Before and after" and "JIT and code compiled ahead of time", and the first part of "Printing runs of UTF-8 at once", come from `scripts/benchmark.py`, which anyone can run again. The other sections come from a benchmark app written for the investigation and not kept in the repository, measured on 2026-12-16 and 2026-12-17 before the commits were made; its numbers are not comparable with those of `scripts/benchmark.py`.

`scripts/benchmark.py`:

- A Pixel 9 (Android 16, user build), reached over adb from a device lab, on 2026-12-17. The thermal status stayed 0 (none) throughout, and the battery at 27 to 32 °C.
- `scripts/benchmark.py --serial SERIAL`, without `--node`: the rendering scenes of section 5 and the throughput of section 17 of [device-checks.md](../device-checks.md), after install and compiled with `speed`.
- Three builds, alternated in three rounds, nine runs in all: `251a07c1f46f97f8031453522c39b3dcf0a9ff18`, before the optimizations; `61f2813dddf4d697759347f3feb451240cf14473`, after the first three; and `e456e7b329490f4651168b5ba5fa74abe39726c8`, after all eight.
- The runs of one build on the device differed by at most 4 %. The JVM's runs, on the development machine, differed by up to a quarter.

The benchmark app outside the repository:

- It fed `TerminalSession` a recording of tmux, the output of `seq`, ASCII prose, output with many SGRs, Japanese with emoji, and a cmatrix-like redraw, in writes of 4 KiB into 80 × 24 and 200 × 60 with 10,000 lines of scrollback, compiled with `speed`. It also fed the same bytes to alacritty_terminal through JNI. `simpleperf record -g` recorded the profiles.
- A Pixel 9 (Android 16, user build), reached over adb from a device lab. Warmed up twice, then seven runs of each build, alternating with alacritty_terminal; the medians are given. The same build measured again 70 minutes later differed by at most 3 %.

## Before and after

From `scripts/benchmark.py`. The median of the three runs of each build, with the lowest and the highest in parentheses, in MB/s.

| Workload | Before | After the first three | After all eight | After / before |
|---|---|---|---|---|
| ascii | 106.4 (106.0–107.1) | 134.4 (133.6–135.4) | 314.9 (311.9–316.8) | 2.96 |
| sgr | 73.9 (73.4–76.4) | 94.1 (92.3–94.3) | 178.9 (178.9–180.5) | 2.42 |
| cjk | 80.0 (79.9–80.6) | 85.1 (84.7–86.6) | 137.0 (136.8–137.3) | 1.71 |
| recordings | 119.1 (118.8–121.0) | 125.1 (124.7–127.7) | 194.7 (194.7–196.8) | 1.63 |

Compiled with `speed`: ascii 108.4 → 130.9 → 310.2, sgr 74.0 → 90.1 → 174.8, cjk 75.8 → 79.6 → 126.1, recordings 117.7 → 122.9 → 191.2. On the JVM: ascii 337.7 → 328.6 → 539.8, sgr 120.0 → 144.4 → 182.7, cjk 183.6 → 176.5 → 350.7, recordings 159.9 → 157.8 → 209.2.

The rendering scenes did not change: the UI thread's drawing p50 stayed at 2.9 to 3.4 ms in `full` and 0.9 to 1.2 ms in `scroll`. In `flood`, at 60 Hz, every build showed 59.4 to 59.8 frames per second and at most 0.3 % janky frames, while the throughput with the display rose from 88.0 to 90.9 MB/s to 180.0 to 181.5, and that without one from 96.1 to 100.0 to 189.4 to 190.6.

On the benchmark app outside the repository, against alacritty_terminal on the same device, the core was 0.53 to 1.36 times as fast after the first three (slower on `seq`, SGR, Japanese, and cmatrix), and 1.14 to 3.50 times with the other five, measured on the same changes before they were committed: tmux 1.8, `seq` 1.2 to 1.3, ASCII prose 2.9 to 3.5, SGR 1.6 to 1.9, Japanese 1.1 to 1.2, and cmatrix 1.5 to 1.6.

## JIT and code compiled ahead of time

From `scripts/benchmark.py`. The app compiled with `speed` ran no faster than after install: after all eight, ascii 310.2 MB/s compiled against 314.9 after install, sgr 174.8 against 178.9, cjk 126.1 against 137.0, recordings 191.2 against 194.7. Japanese was 5 to 8 % slower compiled in all three builds. ART compiled every method of vtfx in each of the three builds with `speed` (`dex2oat` statistics on the device), so the gap is not a method left to the interpreter. Point 5 of topic 4 of [decisions/0089](../decisions/0089-performance.md), no Baseline Profiles in the libraries, still holds.

## Printing runs of UTF-8 at once

From `scripts/benchmark.py`, on a Pixel 9 like that above (the same build), later on 2026-12-17, the thermal status 0 throughout and the battery at 30 to 35 °C: `0ad4a6dfe40d3e792e8e2770a4fd372d4ad64911`, whose core is that of `e456e7b329490f4651168b5ba5fa74abe39726c8`, alternated in three rounds with a build of the same main sources as `f3286283b6f4f39937f45f5ead842ac8d8d352b0`, which hands runs of UTF-8 from the parser to the emulator at once. The median of the three runs, with the lowest and the highest in parentheses, in MB/s after install:

| Workload | Before | After | After / before |
|---|---|---|---|
| ascii | 317.5 (314.4–322.5) | 316.2 (314.0–319.8) | 1.00 |
| sgr | 180.6 (179.0–180.7) | 177.6 (175.8–178.4) | 0.98 |
| cjk | 137.1 (136.6–137.8) | 256.7 (255.9–257.1) | 1.87 |
| recordings | 195.9 (195.6–196.8) | 207.6 (207.5–210.2) | 1.06 |

Compiled with `speed`: cjk 125.7 → 235.8, recordings 190.7 → 206.5, ascii and sgr within 1 %. The rendering scenes and `flood` did not change.

From the benchmark app outside the repository, on the same device, with the four workloads of `scripts/benchmark.py`, each repeated to about 20 MB, at 120 × 40: against alacritty_terminal, the core was 3.3 times as fast on ascii, 1.3 on sgr, 1.8 on cjk (0.97 before), and 2.1 on recordings.

The arena of clusters in the candidates below, measured alongside it, did not change the four workloads of `scripts/benchmark.py`: their Japanese has no clusters.

## What the profiles showed

From the benchmark app outside the repository: the profiles of `61f2813dddf4d697759347f3feb451240cf14473` on the device, against those on HotSpot:

- **Allocation**: ART calls `art_quick_alloc_*_tlab` for each allocation where HotSpot inlines it. The calls took 7.5 to 12 % of the benchmark's thread, and the garbage collector's thread another 5 to 21 % of the process, on the same large core. On `seq`, the collector ran three times in a measurement of about half a second. Allocations cost more on ART than the JVM's profiles suggest.
- **Array copies**: ART does not inline `Arrays.copyOf` and `System.arraycopy`. They take a call into native code from 32 elements, and a loop in the boot image below that. The copies of `Line.compact` took 17 % of SGR, 11 % of `seq`, and 10 % of Japanese.
- **Calls through interfaces**: the call from `Parser.parse` to `ParserHandler.csiDispatch` collides in ART's interface method table, and `art_quick_imt_conflict_trampoline` took 4.2 % of cmatrix.
- **Checks of class initialization**: `ProtocolLimits.MAX_PARAMETER` is a `val` rather than a `const val` (topic 3 of [decisions/0087](../decisions/0087-public-api.md)). Read in `Params.accept`, it made ART check the class's state for each digit of a parameter. `Params.accept` took 19.5 % of cmatrix on ART against 9.8 % on HotSpot.
- **Japanese**: `CharWidth`, 27 % on HotSpot, took 6.5 % on ART; `Line.compact` and its copies took 30 %, and making strings 6.4 %.

## Optimizations

From the benchmark app outside the repository. Each row is a commit; the effects are against the build before it, and the commit messages give them one by one. Together, the first three made `seq` about 2 to 3 times as fast, Japanese 1.3 to 1.5 times, tmux and ASCII prose at 200 × 60 1.2 to 1.3 times, and SGR 1.1 to 1.2 times; the others changed by less than 10 %.

| Change | Effect on the device |
|---|---|
| Track the end of the cells written on a line, so that compacting and clearing it stop there | (with the next two, above) |
| Reuse the clusters of a recycled line and a scratch buffer to build them | (as above) |
| Share empty arrays for blank and uniform lines in the scrollback | (as above) |
| No allocation for SGRs, character set designations, and modes that do not change | cmatrix +28 %, tmux +18 to 20 %, SGR +6 to 10 % |
| Handle CSI in the parser's loop, and parse parameters in locals with a bitmask for sub-parameters | cmatrix +22 %, tmux +14 %, SGR +9 % |
| Track whether every cell of a line has the clear style, and skip writing and scanning styles then | ASCII prose +44 to 49 %, Japanese +12 to 16 %, `seq` +7 % |
| Store the scrollback in rings of primitive arrays instead of an object per line | `seq` +74 to 96 %, ASCII prose +40 to 46 %, SGR +20 to 30 %, Japanese +16 to 18 % |

Moving the scrollback to rings of primitive arrays took the allocations of `seq` from 12.6 to 0.03 MB per MB of output, and the collections from 21 or 22 to none in seven measurements; those of ASCII prose went from 5.0 to 5.7 MB to 0.2 to 0.3. The allocation-free SGRs took those of cmatrix from 1.8 MB to none.

## Candidates left

Measured on the benchmark app outside the repository, as prototypes:

- Keep the clusters of the cells of a line in one arena instead of a string per cell: Japanese with emoji +27 to 37 %.
- Store the clusters of the scrollback in the same rings of primitive arrays: Japanese +7 to 8 %, and one ring structure for codes and styles instead of two copies.
- Parse CSI with up to two parameters without `Params`: cmatrix +21 to 22 %, tmux +19 %, but each SGR is then handled in two places.
- A two-level table of character widths: Japanese +4 to 8 %.

On a build with the arena, printing runs of UTF-8 at once, and the table of widths as well, the profiles showed `Parser.parse` and `Params.accept` as the largest part of tmux, SGR, and cmatrix, and the trampoline of calls through interfaces at 4.6 to 6.8 % of tmux and cmatrix.
