# Checks on real devices

These are the checks that the emulator and the JVM cannot cover, with their steps. Agents run them on real devices that they reach over adb, record the results in the related decisions and documents, and handle results different from the expectation as bugs following the procedure in [reviews/README.md](reviews/README.md) ([decisions/0092](decisions/0092-device-checks-by-agents.md)). A check that needs a human, for a judgment of how something looks or feels or for hardware that an agent cannot drive, goes to section 3 of [review-queue.md](review-queue.md) with the evidence that the agent prepared. Section 16 says who runs each check. "What to tell us" at the end of a section lists what the result records, whoever ran it.

This file is the only description of what remains to be checked on real devices: what to check, the steps, and what was already checked on the emulator, on the JVM, and on devices. The design documents link here.

## 1. Preparation

The device is reachable over adb, for example connected to the development machine over USB with USB debugging enabled. Below, the device's serial is `SERIAL` (shown by `adb devices`).

```bash
./gradlew :vtfx-sample:assembleDebug
```

```bash
adb -s SERIAL install -r vtfx-sample/build/outputs/apk/debug/vtfx-sample-debug.apk
```

The sample app is a terminal connected to a fake host (a small shell that echoes input). `help` lists the commands. The extra key bar (Esc, Tab, Ctrl, Alt, arrows, Direct, Find) is shown only while the software keyboard is shown.

The extras that can be passed at startup are as follows. The activity is exported and any app could pass them, so only a debuggable build takes `logHostInput`, and only a debuggable build or the benchmark build (section 5) takes `benchmark`, `throughput`, and `snapshot` ([decisions/0089](decisions/0089-performance.md)).

| extra | Meaning |
|---|---|
| `--ez logHostInput true` | Writes the bytes sent to the host to logcat (tag `VtfxSampleHost`) in hex on every send |
| `--es locale ja` | The locale for Han glyphs (`TerminalStyle.localeList`) |
| `--ez passCtrlSpaceToIme true` | Leaves Ctrl+Space and Ctrl+Shift+Space of a hardware keyboard to the IME (`Terminal(passCtrlSpaceToIme = true)`, section 23) |
| `--ez benchmark true` | Runs the rendering benchmark |
| `--ez throughput true` | Runs the throughput benchmark (section 17); `--es workload NAME` measures only that workload, and `--es seconds N` measures each for N seconds instead of 3 |
| `--ez snapshot true` | Runs the snapshot benchmark (`VtfxSnapshotBenchmark`: `unchanged`, `oneLine`, `scroll`, and `allLines` on 120 × 40 colored text); `--es seconds N` measures each for N seconds instead of 3 |

Watch the bytes that reached the host in another terminal as follows. One line is one send.

```bash
adb -s SERIAL logcat -s VtfxSampleHost:I
```

```bash
adb -s SERIAL shell am start -S -n com.google.vtfx.sample/.MainActivity --ez logHostInput true
```

## 2. IMEs other than Gboard, voice input, handwriting input

Section 13 of [ime-contract.md](design/ime-contract.md). Gboard (English, Japanese, Korean) was checked with the emulator e2e (`scripts/e2e_ime.py`). Rows 2.1 to 2.6 and 2.9 are left for later, with no date set; rows 2.7 and 2.8 are run with the other checks ([decisions/0092](decisions/0092-device-checks-by-agents.md)).

The targets are three: Samsung Keyboard, SwiftKey, and Simeji. For each, start the app with logHostInput enabled, and tap the terminal to show the keyboard.

| # | Action | Expected |
|---|---|---|
| 2.1 | Type `ls` with the English layout (Direct off) | `6c` and `73` appear **one line per key press**. If nothing appears until pressing space or Enter, the IME is holding English words as composing text |
| 2.2 | Turn on Direct on the extra key bar and repeat 2.1 | One line per key |
| 2.3 | Type `にほんご` in Japanese input, convert, and commit (Direct off) | On commit, the UTF-8 of the converted text appears all at once. The composing characters are shown underlined at the terminal's cursor position and are not sent before committing |
| 2.4 | In the middle of 2.3, erase one character with BS | Nothing is sent during composition. BS after commit produces `7f` |
| 2.5 | Autocorrect (misspell in English and fix it with a suggestion) | `7f` for the wrong word, and the corrected word |

Then check the following with Gboard.

| # | Action | Expected |
|---|---|---|
| 2.6 | Speak a short English sentence with voice input (Gboard's microphone) | The recognized sentence appears when committed. The composing display overlays the terminal, and nothing is sent before committing |
| 2.7 | Write characters with Gboard's handwriting keyboard | The written characters appear when committed |
| 2.8 | Write characters directly on the terminal with a stylus (handwriting input on Android 14 and later). If it works, also try the erase gesture (a horizontal line over characters) | No expectation has been decided. Record whether handwriting starts and whether the written characters are sent. Handwriting gestures are not accepted (6.4 of [ime-contract.md](design/ime-contract.md)), so the erase gesture should send nothing and the app should not crash |

Then check the colors of composing text ([decisions/0103](decisions/0103-ime-colors-of-composing-text.md), section 7 of [ime-contract.md](design/ime-contract.md)) with Samsung Keyboard, which has not been checked.

| # | Action | Expected |
|---|---|---|
| 2.9 | In Japanese input, type `きょうはいいてんき`, move the cursor within the composing text, and convert into clauses and move between them, on dark and light terminal backgrounds | Any clause and cursor highlights from the IME's colored spans appear on the composing text, redrawing when the active clause or cursor moves, and the composing text stays readable |

What to tell us: the IME's name and version, the device and Android version, and the result of each row (whether as expected, and if not, the logcat output).

The colors of composing text ([decisions/0103](decisions/0103-ime-colors-of-composing-text.md)) were checked on 2026-11-14: on the `vtfx-probe` AVD (API 37, Gboard 18.5) and on a real device (API 35, Simeji 23.7), moving the IME's cursor within `きょうはいいてんき` and converting into clauses (`今日はいい天気`) and moving between them drew each IME's background and foreground colors over the composing text and redrew when only the spans changed; Microsoft SwiftKey 9.13 on the same device sends no spans ([research/ime-composing-spans.md](research/ime-composing-spans.md)). Samsung Keyboard (2.9) was not checked.

## 3. Physical keyboards

Connect a USB or Bluetooth keyboard.

### 3.1 Intercepting app shortcuts

Section 7.2 of [compose-input.md](design/compose-input.md). The sample app receives `Ctrl+Shift+K` with `onPreImeKeyEvent` of `Terminal`, before the IME, and shows the toast "Ctrl+Shift+K was taken by the app.".

On the emulator (Pixel 9 Pro AVD, API 36 Google Play image, the preinstalled Gboard in English), keys injected with `adb shell input keyboard keycombination` were caught: the toast appeared and nothing reached the host, while `Ctrl+C` still reached it as `03`. With the earlier sample, which used `Modifier.onPreviewKeyEvent`, Gboard consumed the same keys and resent them through `InputConnection` (`Ctrl+Shift+K` reached the host as `0b`). Check the same with a real physical keyboard, and with Gboard's Japanese, which the emulator did not have.

| # | Action | Expected |
|---|---|---|
| 3.1.1 | With the IME set to Gboard (English), tap the terminal and press `Ctrl+Shift+K` | The toast appears, and nothing appears in logcat |
| 3.1.2 | Then press `Ctrl+C` | `03` appears |
| 3.1.3 | Switch to Gboard's Japanese (romaji input) and repeat 3.1.1 | Same as 3.1.1 |

If `0b` appears in 3.1.1 and no toast appears, the IME received the key before `TerminalInputView.dispatchKeyEventPreIme`. Tell us the IME and the device.

`scripts/device_checks.py` runs these rows with a virtual USB keyboard made through uhid, whose keys take the path of a physical keyboard. On a Pixel XL (Android 10, Gboard 18.4), on 2026-10-26, all three rows were as expected: the toast appeared and nothing reached the host in English and in Japanese (romaji input), and `Ctrl+C` reached it as `03`. On a Pixel 8 (Android 15, Gboard 14.8), the same on 2026-10-26. Gboard's Japanese keyboard switches between kana and Latin input for physical keys on `Shift+Space`, which the script uses to choose the mode.

### 3.2 AltGr

Section 7.1 of [compose-input.md](design/compose-input.md), [decisions/0105](decisions/0105-altgr.md). When right Alt (`META_ALT_RIGHT_ON`) is held without left Alt, Ctrl, or Meta and produces a different character (or combining accent) in the layout's key character map, `KeyEventHandler` sends that character as text without Alt (or routes an AltGr combining accent, such as French `AltGr+2` for dead tilde, into dead-key composition). Keys without a distinct AltGr character and left Alt stay Alt-modified (`ESC` prefix).

In Settings → System → Keyboard → Physical keyboard, set the layout to German (rows 3.2.1–3.2.3) or French (rows 3.2.4–3.2.7).

| # | Action | Expected | If it is a bug |
|---|---|---|---|
| 3.2.1 | German: `AltGr+Q` | `40` (`@`) | `1b71` (ESC q) |
| 3.2.2 | German: `AltGr+7` | `7b` (`{`) | `1b37` or similar |
| 3.2.3 | German: Left `Alt+Q` | `1b71` (ESC q; the default behavior of Alt) | — |
| 3.2.4 | French: `AltGr+0` | `40` (`@`) | `1bc3a0` (ESC à) |
| 3.2.5 | French: `AltGr+3` | `23` (`#`) | `1b22` (ESC `"`) |
| 3.2.6 | French: `AltGr+2` then `n` | `c3b1` (`ñ`; Android's French layout maps `AltGr+2` to dead tilde) | `1bc3a9` (ESC é) then `6e` |
| 3.2.7 | French: Left `Alt+2` | `1bc3a9` (ESC é) | — |

`scripts/device_checks.py` runs rows 3.2.1–3.2.3 with a virtual USB keyboard whose layout it sets to German. On a Pixel XL (Android 10, Gboard 18.4), on 2026-10-26, all three rows were as expected, but not through `KeyEventHandler`: with Latin input, Gboard takes the keys of AltGr and commits the characters of the layout itself (`@`, `{`, and `€` for `AltGr+E`). With Japanese input, Gboard takes them too, and nothing reaches the host before it commits. With a US layout, `AltGr+Q` reaches the app and is sent as `1b71`, as Alt is. From Android 14, the layout of a physical keyboard is chosen on other screens of Settings, which the script does not drive yet, so 3.2 was not run on the Pixel 8.

On a real desktop device (API 37, Gboard 18.0.3), on 2026-12-01, with uhid virtual USB keyboards made through `hid -` whose German and French layouts were set per IME subtype in Physical keyboard settings: with Gboard (English US subtype), all rows 3.2.1–3.2.7 and German `AltGr+E` (`e282ac`, `€`) were as expected (Gboard consumes the keys itself). With an IME that does not consume keys (a minimal pass-through test IME, not in the repository), before [decisions/0105](decisions/0105-altgr.md) `KeyEventHandler` sent `1b71`, `1b37`, `1b65`, `1bc3a0`, `1b22`, and `1bc3a9` `6e`; with the AltGr handling of 0105, all rows 3.2.1–3.2.7 and German `AltGr+E` (`e282ac`), German `AltGr+A` (`1b61`, no AltGr character), German `Ctrl+AltGr+Q` (`1b11`), and French `AltGr+2` twice (`cb9c`) and `AltGr+2` then Space (`7e`) passed through `KeyEventHandler`.

### 3.3 Dead keys

Section 7.1 of [compose-input.md](design/compose-input.md), [decisions/0104](decisions/0104-dead-keys.md). With a layout that has dead keys, such as German or French, a dead key that reaches `KeyEventHandler` waits for the next key and composes with it.

Set the layout to German, as in 3.2, with an IME that passes the keys of a physical keyboard to the app.

| # | Action | Expected |
|---|---|---|
| 3.3.1 | Dead `´`, then `e` | `c3a9` (`é`) |
| 3.3.2 | Dead `´` twice | `c2b4` (`´`) |
| 3.3.3 | Dead `´`, then `x` | `c2b4 78` (`´x`) |
| 3.3.4 | Dead `^`, then `e`; on a French layout too | `c3aa` (`ê`) |

On a real desktop device (API 37) on 2026-12-01, with a virtual USB keyboard made with `hid -` over adb, its layout set to German and to French in the physical keyboard settings, and a minimal test IME that does not consume keys (not in the repository), all four rows were as expected, on both layouts where they apply; dead `^` twice sent `cb86` (`ˆ`), and a dead key then Space sent the layout's character for it (`'` for `´`, `^` for `^`), as `KeyCharacterMap.getDeadChar` gives. The build before dead keys were composed sent `e` for 3.3.1 and nothing for 3.3.2. With Gboard (18.0), Gboard took the dead keys itself and committed `é` and `ê`, so they did not reach `KeyEventHandler`.

### 3.4 Alt chords that the IME uses

Section 7.1 of [compose-input.md](design/compose-input.md), [decisions/0106](decisions/0106-alt-chords-before-the-ime.md). Gboard keeps some Alt chords for its own shortcuts (Alt+V for its clipboard, Alt+. for emoji). `TerminalInputView` sends keys held with Alt to the host before the IME, so they reach it as `ESC` and the key.

| # | Action | Expected |
|---|---|---|
| 3.4.1 | With Gboard (English), press `Alt+V` | `1b76`, and Gboard's clipboard does not open |
| 3.4.2 | Press `Alt+.` | `1b2e`, and the emoji picker does not open |
| 3.4.3 | Press `Alt+Left` | `1b5b313b3344` |
| 3.4.4 | With Gboard's Japanese (kana input), press `Alt+V` | `1b76` |
| 3.4.5 | With Gboard's Japanese, type `a` (composing `あ`), then press `Alt+V` | `e38182 1b76`: the composing text, then the key |

`scripts/device_checks.py` runs these rows. On a Pixel Tablet (Android 16, API 36, Gboard 16.2.4), on 2026-12-03, with a virtual USB keyboard made through uhid, the build before [decisions/0106](decisions/0106-alt-chords-before-the-ime.md) sent nothing for `Alt+V`, `Alt+.`, `Alt+Space`, `Ctrl+Alt+V`, and `Alt+Shift+V` with Gboard (English), while other Alt chords (`Alt+Q`, `Alt+W`, `Alt+1` to `Alt+3`, `Alt+Left`) and Ctrl chords reached the host. With 0106, all five rows were as expected, and `Alt+Space` sent `1b20`, `Ctrl+Alt+V` `1b16`, `Alt+Shift+V` `1b56`, and `k`, `a`, `Alt+Space` in Japanese `e3818b 1b20`. Rows 3.1.1, 3.1.2, and 15.2 were still as expected. On that device, the script's switching of Gboard's language reported a failure even when the switch took effect, so the rows were run with the same keys by a separate script. `Ctrl+C` while Gboard's Japanese had composing text sent nothing, as before 0106: Gboard takes it, and keys without Alt still go through the IME.

## 4. TalkBack

Section 11 of [compose-input.md](design/compose-input.md). On the emulator, only the node bounds and the tree structure were checked (because input from `adb` does not go through explore by touch).

The row nodes are marked as sensitive data. TalkBack declares `isAccessibilityTool`, so it should be able to read them. If it cannot, the mark may be the cause.

Enable Settings → Accessibility → TalkBack, open the sample app, and type `unicode` (with TalkBack enabled, touching a keyboard key once and lifting the finger types it).

| # | Action | Expected |
|---|---|---|
| 4.1 | Swipe right to move through the items in order | Each row of the terminal is read, one row at a time from the top |
| 4.2 | Put a finger on a row of the terminal and trace it (explore by touch) | The touched row is read, and the focus frame overlaps that row |
| 4.3 | Double-tap while the terminal has focus | The keyboard appears |
| 4.4 | Type `ls` with the keyboard and press Enter | `ls` is shown in the terminal, followed by a newline |
| 4.5 | Fill the scrollback with a few screens of lines (type `help` several times, or a line of text and Enter many times), then scroll back with TalkBack's scroll action (Scroll up / Scroll backward) | The display shows the lines a screenful earlier; scrolling forward returns to the screen |
| 4.6 | With a few screens of scrollback, put the focus on the first row, and move to the previous item (swipe left, or Action + Left arrow on a keyboard) | The display scrolls back a screenful, not to the oldest line, and the focus moves to the line just before the one it was on |
| 4.7 | Run `replay less`, and open TalkBack's menu with the focus on a row | There is no scroll action |

On a real device (API 37) with a keyboard, TalkBack's keyboard navigation (Action + Left and Right arrows) behaved as 4.6 expects in both directions, on the first move past the edge also right after the output filled the first screen, and on the alternate screen (`replay vim`) it moved on to the extra key bar without scrolling, with the node not scrollable; the scroll gestures and the menu of 4.5 and 4.7, and 4.1 to 4.4, were not run there.

## 5. Rendering performance

[decisions/0089](decisions/0089-performance.md). On the emulator (software GPU), only the UI thread's drawing time (`DRAW_DURATION`) was a target. On a real device, also check whether the time of the whole frame (`TOTAL_DURATION`) stays around 16 ms.

Run it with the following steps, or with `scripts/benchmark.py --serial SERIAL`, which writes the results to `build/reports/performance.md`. The benchmark runs in the benchmark build, a release build that is not debuggable, as an app that users install is, but profileable by the shell ([decisions/0089](decisions/0089-performance.md)): a debuggable build runs much slower.

```bash
./gradlew :vtfx-sample:assembleBenchmark
```

```bash
adb -s SERIAL install -r vtfx-sample/build/outputs/apk/benchmark/vtfx-sample-benchmark.apk
```

```bash
adb -s SERIAL logcat -c
```

```bash
adb -s SERIAL shell am start -S -W -n com.google.vtfx.sample/.MainActivity --ez benchmark true
```

Pass `--es font sans-serif` (or another system font family) to run the benchmark with that font instead of the default.

Wait about a minute and a half, then read the results.

```bash
adb -s SERIAL logcat -d -s VtfxRenderBenchmark:I -v raw
```

One line of JSON appears per `scenario` (`full`: the whole screen changes every time, `scroll`: colored log lines flow one at a time, `flood`: colored log lines fed without a break for 5 s, [decisions/0089](decisions/0089-performance.md)).

| Value | Target |
|---|---|
| `drawP50` of `full` (UI thread drawing) | ≤ 25 ms |
| `drawP50` of `scroll` | ≤ 10 ms |
| `p50` (whole frame) | Around 16 ms (on a 60 Hz device). Not a target; look at it for reference |
| `fps` and `janky` of `flood` (frames per second, and the share of frames longer than the refresh interval), and `mbps` against `headlessMbps` | On a Pixel XL, the reference device: `fps` ≥ 80 % of the refresh rate, `janky` ≤ 35 %, `mbps` ≥ 75 % of `headlessMbps`. On other devices, for reference |

What to tell us: the device model and Android version, and the JSON lines output.

Checked on a Pixel XL (Android 10, 60 Hz) on 2026-10-25, in two runs: `drawP50` of `full` 6.6 and 6.9 ms, of `scroll` 1.7 and 1.6 ms, with `p50` of the whole frame 14.5 and 15.3 ms in `full`; `flood` at 52.4 and 51.2 frames per second, with 27.5 % and 29.7 % janky frames, and 85 % and 88 % of the throughput without a display. Printing a large file over SSH, below, was not checked.

On 2026-10-26, with `scripts/benchmark.py`'s rendering scenes: a Galaxy A06 (Android 15, 60 Hz, a low-end phone) drew `full` in 7.2 ms and `scroll` in 3.5 ms (`drawP50`), and `flood` at 46.8 frames per second with 49.6 % janky frames and 87 % of the throughput without a display; a Galaxy S24 (Android 16, 120 Hz, Exynos 2400) drew `full` in 4.4 ms and `scroll` in 1.3 ms, and `flood` at 119.6 frames per second with no janky frames and 89 % of the throughput; a Pixel Tablet (Android 16, 60 Hz) drew `full` in 4.7 ms and `scroll` in 2.6 ms, and `flood` at 59.8 frames per second with no janky frames and 94 % of the throughput. The drawing targets hold on all three; the targets of `flood` are set for the Pixel XL only, and the Galaxy A06 is below them.

The snapshot benchmark (`--ez snapshot true`) measures `TerminalSession.snapshot()` alone, for a screen of 120 × 40 colored text that does not change (`unchanged`), where one line changes (`oneLine`), that scrolls by a line (`scroll`), and where every line changes (`allLines`). On a real phone (API 36, 60 Hz) on 2026-12-01, in four interleaved runs of each build, reusing the snapshots of unchanged lines took the median of `unchanged` from 28.5 to 0.33 µs, `oneLine` from 28.2 to 1.3 µs, and `scroll` from 30.0 to 1.0 µs, with `allLines` the same (30.0 and 29.9 µs); the scenes of the rendering benchmark stayed within the spread of the runs.

The `flood` scene measures the frames while output comes without a break, but not input. Also have the host print a large file without a break (for example `cat` of a file of several MB over SSH), and tell us whether the display keeps scrolling smoothly and keys typed meanwhile reach the host without a long delay ([decisions/0084](decisions/0084-session-and-threads.md)).

## 6. Han glyphs

Section 7.3 of [emulation.md](design/emulation.md). On the emulator (Android 17, system locale en-US), it was confirmed that with each of `--es locale ja` and `--es locale zh-CN`, the second line of the `unicode` command (骨 直 角 説) is drawn with Japanese and Chinese glyphs respectively.

What remains is whether it switches in the same way on devices where the manufacturer installed its own CJK font (Samsung and others). On a device whose system language is not Japanese, check the following.

```bash
adb -s SERIAL shell am start -S -n com.google.vtfx.sample/.MainActivity --es locale ja
```

Type `unicode` and check that the second line has Japanese glyphs (the bottom left of 直 connects into an L shape, the central vertical stroke of 角 does not pierce through the bottom, and the top right of 説 is shaped like ハ). Then start with `--es locale zh-CN` and check that the glyphs change.

On a Galaxy S24 (Android 16, One UI, which ships Samsung's own CJK font `SECCJK`), on 2026-10-26, the second line had the Japanese glyphs above with `--es locale ja`, and the Chinese ones with `--es locale zh-CN` (the bottom left of 直 without the L shape, the central stroke of 角 through the bottom), judged by an agent from screenshots.

## 7. Mouse and touchpad

Section 3 of [compose-input.md](design/compose-input.md). Only Compose's injected mouse events on Robolectric were checked (`TerminalMouseTest`). Use a Chromebook, Samsung DeX, or a tablet with a USB or Bluetooth mouse, start the sample app with `--ez logHostInput true`, and type `links`, then `help` a few times so that there is scrollback.

| # | Action | Expected |
|---|---|---|
| 7.1 | Turn the wheel up, then down | The scrollback scrolls 3 lines a notch, and back; nothing appears in logcat |
| 7.2 | Two-finger scroll on a touchpad, and a high-resolution wheel if there is one | Scrolls smoothly in proportion, not in jumps or not at all |
| 7.3 | Drag over some text; double-click a word; triple-click a line | The text, the word, the line are highlighted; no menu appears |
| 7.4 | Shift+click further on | The selection extends to there; after a double click (7.3), to the end of the word clicked |
| 7.5 | Right-click on the selection | The menu (Copy, Paste, Select all) appears at the pointer; Copy copies the selection |
| 7.6 | Ctrl+Shift+C after selecting | The selection is copied (the system's clipboard preview shows it) |
| 7.7 | Hover over a link, then hold Ctrl and move over it, then over plain text | The pointer is an I-beam over the link, a hand over it with Ctrl held, and an I-beam over plain text |
| 7.8 | Click a link, then Ctrl+click it | The click shows no dialog; the Ctrl+click shows the confirmation dialog |
| 7.9 | Type `mouse`, then click, drag, turn the wheel, right-click, and middle-click | logcat shows SGR reports (`1b5b3c...`): presses (`M`), releases (`m`), drags (`32;`), wheel (`64;`, `65;`) |
| 7.10 | With `mouse` on, Shift+drag | Text is selected, and nothing appears in logcat |
| 7.11 | Type `mouse off` | Clicks no longer appear in logcat |
| 7.12 | With a hardware keyboard attached, click the terminal | The terminal gets focus; note whether the software keyboard appears |
| 7.13 | Tap and drag on a touchpad (without pressing it down) | Note whether it acts as a mouse (7.3) or as a finger (a swipe scrolls) |
| 7.14 | Type `mouse` again, Shift+turn the wheel up, then (without Shift) hover, drag, click, and turn the wheel down until the display is back at the bottom; then click | While scrolled back: the pointer is an I-beam, the drag selects, the wheel scrolls, and nothing appears in logcat. Back at the bottom: the wheel and the click appear in logcat again |
| 7.15 | Double-click a word and keep the button down on the second click, then drag over the words before and after it; do the same with a triple click over lines | The selection grows and shrinks by whole words, then by whole lines; the word or line clicked stays selected |
| 7.16 | Type `mouse`, then hover over a link with and without Ctrl, Ctrl+click the link, and Ctrl+click plain text | The pointer is a hand over the link only with Ctrl; the Ctrl+click on the link shows the confirmation dialog and nothing appears in logcat; the Ctrl+click on plain text appears in logcat (`1b5b3c31363b...`) |
| 7.17 | Type `mouse off`, right-click a link whose text is not its URL, and choose Copy URL; then right-click it again and choose Open link | The whole link is highlighted, and the menu (Open link, Copy, Copy URL, Paste, Select all, some of them maybe behind the overflow button) appears at the link in the look of the menu of 7.5; the URL is copied; Open link shows the confirmation dialog |
| 7.18 | Long-press the same link with a finger, then tap elsewhere; tap the link | As 7.17, with the handles at the ends of the link; the tap elsewhere hides the menu; the tap on the link shows no dialog |

What to tell us: the device, the Android version, the mouse or touchpad, and each row's result. If the right button acts as Back, or the pointer does not change, tell us too.

The drag of 7.3 was run on a Pixel 9 (Android 15) on 2026-10-27, with a virtual USB mouse made with the `hid` shell command that moved a few pixels every 20 ms for 3 seconds: the selection followed the pointer over four rows. Before `3bed452827a78e9bf046198b74b6725a801b93c3`, the same drag selected a single cell and stopped, because a fine mouse reports several moves within a cell. The other rows were not run.

Row 7.2 was run for a touchpad on 2026-10-29, on an emulator (API 37) with a virtual touchpad that was driven by writing evdev events to it, in the sample app with `--ez logHostInput true`. Compose received the two-finger swipe as a pan of the mouse. At `7282d9bce3e143de4b0ed1b9ccbd3662db709e77` the swipe did nothing: the scrollback did not move, and with `mouse` on, nothing appeared in logcat. With the handling of the pan of the mouse in `terminalMouse` (section 3 of [compose-input.md](design/compose-input.md)), moving the fingers 400 of the touchpad's 900 units down scrolled the scrollback 6 lines back, and the same swipe up scrolled it back to the bottom. With `mouse` on, logcat showed 6 wheel-up reports (`64;`) for the swipe down and 7 wheel-down reports (`65;`) for the swipe up, at the pointer's cell; during `replay less`, on the alternate screen, it showed 6 Up arrow keys (`1b4f41`) for the swipe down and 6 Down arrow keys (`1b4f42`) for the swipe up. On 2026-10-29, a human tried the two-finger swipe with the same change on a real device with a touchpad and judged that the scrolling felt normal.

Rows 7.4 and 7.15 were run on a Pixel 9 (Android 16) on 2026-10-27 at `1277e9a818515f743f3d1a632dd607af31cc9464`, with the same kind of virtual USB mouse and a virtual USB keyboard for Shift, on the first line of the sample app. With the button held after a double click on "sample.", the selection was "sample. Type 'help'" with the pointer within "help", and "vtfx sample." with the pointer on "v". After a triple click, moving down a row selected both rows whole. Shift+click on the "t" of "the" after a double click on "sample." selected through "the". The long press of 7.15 remains unchecked: one injected with `input motionevent` selected nothing, not even the word, which points at the injection rather than at vtfx. The first double click right after the virtual keyboard was added selected nothing, and the next one selected; Gboard was switching to its mode for physical keyboards, which probably resized the terminal, and a resize drops the selection (section 4 of [compose-input.md](design/compose-input.md)). This was not investigated further.

Rows 7.7, 7.8, and 7.16 were run on a Pixel Tablet (Android 16) on 2026-11-05 at `e6a1733ac0d305b68d56e1379f6e138009a4e667`, with a virtual USB mouse and a virtual USB keyboard for Ctrl and Shift made with the `hid` shell command, after `links`. The pointer's icon was read from `resolvedPointerType` in `dumpsys input`: without the host asking for the mouse, it was the I-beam (1008) over the link, a hand (1002) over it with Ctrl held, and the I-beam over plain text with Ctrl held; with `mouse` on, the arrow (1000) over the link, and a hand with Ctrl held. A click on the link showed no dialog, and a Ctrl+click showed the confirmation dialog. With `mouse` on, a click on the link was reported (`\e[<0;3;3M`, `\e[<0;3;3m`); a Ctrl+click and a Ctrl+Shift+click on it showed the dialog and nothing appeared in logcat; a Ctrl+drag from it neither showed the dialog nor appeared in logcat; and a Ctrl+click on plain text was reported with the Ctrl bit (`\e[<16;4;6M`, `\e[<16;4;6m`). In one of three runs, the icon right after Ctrl was pressed was still the arrow with `mouse` on; in two more runs, and in four checks in a row, it was a hand, so the virtual keyboard's report probably had not reached the pointer's events yet. This was not investigated further.

Row 7.18, and the items of the menu of 7.17 from a long press, were run on the emulator (`vtfx-e2e`, API 37) on 2026-12-23 with touches from `adb shell input`, on the second link of `links`, as the rows expect: Copy URL and then Paste sent `https://example.org/` to the host, and Open link showed the dialog with that URL. With `mouse` on, a tap on the link was reported, and a long press on it showed the same menu and reported nothing. Rows 7.17 and 7.18 were then run as the rows expect on a Pixel Tablet (Android 16) on the same day at `42e222958fccd763afd063d85c0623ee6cb37eb1`, with a virtual USB mouse made with the `hid` shell command for the right click and touches from `adb shell input`, without the first step of 7.17, as the host had not asked for the mouse.

## 8. Images

Section 9 of [emulation.md](design/emulation.md). Images of the kitty graphics protocol were checked on the JVM, with recordings of real programs and screenshot tests, and drawn on the emulator by the rendering e2e (section 8 of [testing.md](design/testing.md)), whose `DeviceLimitsTest` also drew the largest image on a Pixel XL (Android 10). Real programs were not run on a device. The sample app has no SSH, so it can only replay recordings; checking real programs needs an app that embeds vtfx and connects over SSH to a host with `kitten icat`, timg, and yazi.

| # | Action | Expected |
|---|---|---|
| 8.1 | In the sample app, `replay timg`, `replay icat`, `replay icat-placeholder`, and `replay fastfetch` | Each image appears where the recording put it, in proportion to the cells. The recordings chose sizes for cells of 10 × 20 pixels, so an image without a size in cells looks smaller in larger cells |
| 8.2 | Over SSH, show an image with `kitten icat`, then with timg, then browse images with yazi | The images appear at the size and place the programs ask for |
| 8.3 | Print lines until the image scrolls off, then scroll back through the scrollback | The image moves with the text and comes back with it |
| 8.4 | Show an image the size of the screen, then make it scroll (print lines below it) | The frame time stays near that of text (section 5) |
| 8.5 | Show a few large images, and read the memory with `adb -s SERIAL shell dumpsys meminfo PACKAGE` | Note the memory: the display keeps bitmaps besides the decoded pixels, which `TerminalLimits.maxImageBytes` bounds |
| 8.6 | Run `scripts/e2e_render.py --serial SERIAL`, whose `DeviceLimitsTest` draws an image of 64 MiB (4096 × 4096 pixels), the largest one image may be, with `maxImageBytes` of 256 MiB | `theLargestImageIsDrawn` and `anImageLargerThanAndroidDrawsIsNotDrawn` pass in `build/reports/e2e-render.md`. If one fails, note its message and the device's largest texture size |

What to tell us: the device, the Android version, the programs, and each row's result, with the meminfo output of 8.5 and the report of 8.6.

`scripts/e2e_render.py` ran 8.6 on 2026-10-26, with `RenderConsistencyTest` and `SystemFontsTest`: all 20 tests passed on a Pixel 5 (Android 11, 12, and 13), a Pixel 8 (Android 15), a Pixel 10 (Android 16), a Pixel Tablet (Android 16), a Galaxy S24 (Android 16, Exynos 2400 with an AMD-based GPU), and a Galaxy A06 (Android 15), so the largest image was drawn, and a larger one refused, with the GPUs of Qualcomm, ARM, Imagination, and AMD.

## 9. The input history on switching IMEs

5.1 of [ime-contract.md](design/ime-contract.md). `TerminalInputConnection.closeConnection` does not reset the input history, so if the window keeps the focus while the IME changes, the new IME may get the text typed with the previous one through `EditorInfo.setInitialSurroundingText` (API 30 and later). Whether that happens depends on how the system restarts the input, which the emulator e2e does not cover. If it happens, the input history should also be reset on `closeConnection`.

Install a second IME (such as SwiftKey) besides Gboard, start the sample app, and tap the terminal.

| # | Action | Expected |
|---|---|---|
| 9.1 | Type `hello wor` with Gboard without pressing Enter, then switch to the second IME with Gboard's switch key | The second IME's suggestions do not continue `wor` (for example, it does not suggest `world`) |
| 9.2 | Repeat 9.1, switching from the system picker (the keyboard icon in the navigation bar, or the notification) | Same as 9.1 |

If the new IME suggests words that continue the text typed before switching, it got the input history. Tell us the IMEs, the device, and the Android version.

## 10. Links taken by a protected activity

Sections 5.3 and 6 of [gate-policy.md](design/gate-policy.md). `AndroidUrlOpener.open` converts `ActivityNotFoundException` from `startActivity` into `OpenUrlResult.NoApp` and `SecurityException` into `OpenUrlResult.Refused`, and lets any other exception propagate. The unit test only makes a context throw `SecurityException`; what is not known is whether the system throws that exception, or another one, when the activity that takes the link requires a permission. Robolectric does not model it.

This needs a second app with an activity that takes the link's URL (an app that verified the link's domain, so that no chooser appears) and declares `android:permission`, which the sample app does not hold.

| # | Action | Expected |
|---|---|---|
| 10.1 | In the sample app, type a URL of the second app's domain and press Enter (the fake host echoes it, and the URL becomes a link), tap it, and confirm | The sample app shows "The system did not let the app for this link open." and does not crash |

If the sample app crashes, tell us the exception in logcat.

## 11. Imported fonts

[fonts.md](design/fonts.md). Sanitized fonts have no hinting, and sanitizing a CJK font takes seconds. On the x86_64 emulator, face 0 of Noto Serif CJK (65535 glyphs, CFF) took about 10 s in a release build and about 60 s in a debuggable one, where Android's runtime optimizes much less, measured before later optimizations of the verifier and the conversion. `SystemFontsTest` (an instrumented test) logs the time of every font of the device. On the emulator (Android 17) and a Pixel XL (Android 10), it sanitized the first face of each font in `/system/fonts`, the Noto CJK collections included, within the limits on the work of a whole face (section 9 of [fonts.md](design/fonts.md)); the Pixel XL took 4.6 s for the first face of NotoSansCJK-Regular.ttc (20 MB). What remains is whether the CJK fonts that other devices ship and that users import stay within those limits, and the time and memory on a low-end phone.

Use a low-end phone and a device with a low density, and copy the font files to the device (for example to Downloads).

| # | Action | Expected |
|---|---|---|
| 11.1 | In the sample app, type `font import` and pick a Latin monospace font | The app reports the faces and `Imported face N in M ms`, and the terminal uses the font |
| 11.2 | Type `font import` and pick Noto Sans Mono CJK JP (CFF outlines, which sanitizing converts) | Same as 11.1. Note `M`. While it runs, read the memory with `adb -s SERIAL shell dumpsys meminfo com.google.vtfx.sample` |
| 11.3 | Type `unicode` and `colors`, and look at the text at small font sizes | Text without hinting looks acceptable |

What to tell us: the device, the Android version, the density, whether the build was debug or release, the reported times, and the memory.

`SystemFontsTest` (in the debug build) sanitized the first face of every font in `/system/fonts` within the limits on the devices of section 8, on 2026-10-26. The first face of NotoSerifCJK-Regular.ttc (26 MB, CFF) took 4.4 to 5.3 s on a Pixel 5, 6.8 s on a Pixel 8, 7.9 s on a Pixel 10, 9.4 s on a Pixel Tablet, 6.4 s on a Galaxy S24, and 13.7 s on a Galaxy A06; that of NotoSansCJK-Regular.ttc 2.5 to 3.0 s on a Pixel 5. Samsung's own CJK font, SECCJK-Regular.ttc (19 MB, CFF), took 2.4 s on the Galaxy S24 and 6.3 s on the Galaxy A06, and drew its own glyphs. 11.1 to 11.3, the memory, and the release build were not run.

## 12. Copying all the text

Section 4 of [compose-input.md](design/compose-input.md). Copying all the text copies at most the newest 10,000 lines, cut to 256 Ki characters (`TerminalDisplay.selectedText`), so that the system clipboard can take it. Robolectric's clipboard has no Binder limit; on the emulator and a Pixel XL (Android 10), `DeviceLimitsTest` in `vtfx-compose` checks that a copy of all the text, and a copy of a selection of a large display whose cells the host filled with combining marks, reach the system clipboard without `TransactionTooLargeException`. What is not known is how long the UI freezes on other devices.

| # | Action | Expected |
|---|---|---|
| 12.1 | In the sample app, fill the scrollback with long lines (for example, paste a long text of tens of KB and press Enter, several times; the fake host echoes it) | The scrollback holds many long lines |
| 12.2 | Long-press, choose Select all, then Copy | The system's clipboard preview shows the start of the text, and the app does not crash. Note how long the UI freezes |
| 12.3 | Paste into another app | The text is the newest part of the terminal, at most 256 Ki characters |
| 12.4 | Make the host fill the screen with characters that each carry many combining marks (for example, paste such a text of many lines), select the whole screen, and copy | The app does not crash. Note how long the UI freezes |

If the app crashes, tell us the exception in logcat.

`DeviceLimitsTest` copied all the text, and a large selection of combining marks, to the system clipboard without a crash on the devices of section 8, on 2026-10-26. How long the UI freezes was not measured.

## 13. IMEs on API 29 to 33

[decisions/0090](decisions/0090-distribution.md), sections 3 and 6.1 of [ime-contract.md](design/ime-contract.md). IMEs on Android 10 to 13 do not call `replaceText`, and on API 29 get no initial surrounding text, so they correct text through the other paths of the contract. On Android 10, rows 13.1 to 13.3 were checked with Gboard 8.0 on the emulator and Gboard 18.4 on a real device, and 13.4 could not be tried ([research/ime-gboard-api29.md](research/ime-gboard-api29.md)); Android 11 to 13 were not checked. Traces of the calls were not recorded on API 29: `tools/ime-probe/app` runs there, but `run_scenarios.py` switches keyboards by `selected_input_method_subtype`, which Gboard on API 29 does not update, and taps the key coordinates of the Pixel 7 AVD, so recording the `spec/ime` scenarios there and proposing them in `spec-proposals/` needs those adapted.

Use Gboard on devices with Android 10, 11, 12, and 13, and start the sample app with logHostInput enabled (section 1).

| # | Action | Expected |
|---|---|---|
| 13.1 | In English, misspell a word and fix it with a suggestion | `7f` for each character of the wrong word, then the corrected word |
| 13.2 | In English, type `ok` and two spaces | `6f`, `6b`, `20`, then `7f` and `2e20` (`. `) |
| 13.3 | In English, type part of a word and choose a suggestion | The rest of the word (or `7f`s and the whole word) |
| 13.4 | In Japanese, type and commit `にほんご`, then reconvert it (select it and choose a candidate, if Gboard offers it) | `7f`s for the committed text, then the new text on commit |

What to tell us: the Gboard version, the device and Android version, and each row's logcat output.

`scripts/e2e_ime.py --serial` now runs the `spec/ime` scenarios on devices, finding Gboard's keys from the keyboard's touchable region and its language from what reaches the host, on 2026-10-26:

| Device | Gboard | Result |
|---|---|---|
| Pixel XL, Android 10 | 18.4 | All 12 scenarios that run on devices passed |
| Pixel 8, Android 15 | 14.8 | 11 passed; `en-autocorrect` differs from `spec/ime/gboard.toml` because this Gboard corrects `teh`: it sent `teh`, two `7f`s, and `he `, which is right for the correction |
| Pixel 5, Android 11 | 9.4, as the system shipped it | Korean and the hardware key scenario passed. This Gboard holds English words as composing text (`en-vim-j` sent nothing before a commit, so per-key apps need direct input), commits a corrected word whole, adds no period on two spaces, and kept its Japanese keyboard at 12 keys, which the scenarios do not type |
| Pixel 5, Android 12 and 13 | 10.8 and 11.7, as the system shipped them | Not run: the keys are not where `layouts_for` puts them |

So rows 13.1 to 13.3 are checked on Android 10 and 15, and on Android 11 with an old Gboard; Android 12 and 13, a current Gboard on Android 11 to 13, and 13.4 remain. The phones' layouts of `layouts_for` do not fit Gboard 15.1 on a Pixel 10, or a tablet.

With gesture navigation, the IME draws a navigation bar under its keys, inside the keyboard's touchable region, and the language key is the IME switcher button in that bar. Until the script left the bar out of the region and tapped that button, it put the bottom row of keys in the bar and could not switch the language, on the devices of the releases of 0.7.1 and 0.8.0. Taking the bar from `dumpsys input_method`, on 2026-11-16:

| Device | Gboard | Result |
|---|---|---|
| Pixel 8a, Android 14 | 13.5, as the system shipped it | All 12 scenarios passed. A tap on the switcher button opens the system's list of the keyboards |
| Pixel 8, Android 16 | 15.9, as the system shipped it | All 12 passed. A tap on the switcher button goes back to the previous language, so the third one is chosen from the list that holding the button opens |
| A real device, Android 17 | 17.2.3, as the system shipped it | All 12 passed |
| Pixel 7, Android 13 | 12.4, as the system shipped it | Not run: the switcher button is hidden, and this Gboard kept its Japanese keyboard at 12 keys although the QWERTY layout was chosen in its settings |

## 14. Searching

Section 13 of [compose-input.md](design/compose-input.md), [decisions/0085](decisions/0085-compose-interaction.md). A search runs on the main thread: a new search lays out the text of the whole scrollback, a change of the text searches the text kept, and each redraw after output searches the new lines. These were timed only on the development machine's JVM, not on ART.

| # | Action | Expected |
|---|---|---|
| 14.1 | In the sample app, fill the scrollback (for example, paste a long text of many lines and press Enter, several times; the fake host echoes it), then open the search bar with Find on the key bar or Ctrl+Shift+F | The search field takes the focus and the keyboard |
| 14.2 | Type a word that appears many times, one letter at a time | The matches are highlighted as each letter is typed, the count follows, and the terminal does not freeze noticeably. Note any pause |
| 14.3 | Tap ↑ and ↓ several times | The terminal scrolls to each match, the current one in orange |
| 14.4 | While searching, paste more text so that output flows | The count grows, the display stays where it is, and typing in the field stays smooth |
| 14.5 | Close the search bar | The highlights go |

What to tell us: the device and Android version, and any pause or freeze, with roughly how long it lasted.

## 15. Restarts of the IME

5.1 and 5.2 of [ime-contract.md](design/ime-contract.md), [decisions/0082](decisions/0082-ime-editing-model.md), [decisions/0102](decisions/0102-resets-tell-the-ime-the-selection.md). The input history is reset when a key of a hardware keyboard commits the composing text, after Enter, when a sticky modifier is armed, and when host output moves the cursor to another line. The IME restarts only when vtfx committed composing text that it may still have, as in the first case; otherwise it is told the new selection. On the emulator (Gboard 18.4), Japanese and Korean composing text that the key bar's → committed reached the host once, and Gboard dropped its composition, as Japanese did on a Pixel XL (Android 10, Gboard 18.4). Gboard took the keys injected with `adb shell input` itself while composing, so no hardware key committed composing text there; and keys injected right after Enter were lost before `bd194b21ccce3eeab2fb8efb92b4d3db145bdbec`, when the echo of Enter restarted the input a second time.

Connect a USB or Bluetooth keyboard, set the IME to Gboard, and start the sample app with logHostInput enabled (section 1).

| # | Action | Expected |
|---|---|---|
| 15.1 | In Japanese, type `にほんご` on the software keyboard without committing, then press an arrow key of the hardware keyboard | The composing text reaches the host once, and Gboard drops its composition (no composing text is left on the keyboard) |
| 15.2 | Type `echo hi` on the hardware keyboard, press Enter, and right away type `ls` and Enter | Every key reaches the host: `echo hi`, `0d`, `ls`, `0d` |
| 15.3 | Type a word on the software keyboard, then tap Ctrl on the key bar and a letter | Ctrl and the letter are sent, and the keyboard does not restart when Ctrl is armed |
| 15.4 | Over SSH, in a program that redraws another line on every key (a status line in tmux), type quickly on the hardware keyboard | Every key reaches the host |

What to tell us: the Gboard version, the device and Android version, and each row's logcat output.

`scripts/device_checks.py` runs 15.2 with a virtual USB keyboard. On a Pixel XL (Android 10, Gboard 18.4) and a Pixel 8 (Android 15, Gboard 14.8), on 2026-10-26, every key reached the host. 15.1 needs taps on the software keyboard, which the script does not make yet.

## 16. Who runs each check

[decisions/0092](decisions/0092-device-checks-by-agents.md). Agents run every check that they can drive, and give a human only the judgment. A check moves to a human, in section 3 of [review-queue.md](review-queue.md), once the agent has the evidence for the judgment, or finds that it cannot drive the hardware. The column "Human" says what is expected to stay with a human.

| Section | Run by | Human |
|---|---|---|
| 2.1 to 2.6, 2.9: IMEs other than Gboard, voice input | Nobody for now; left for later, with no date set | — |
| 2.7, 2.8: handwriting input | Agents | — |
| 3: physical keyboards | Agents, with a virtual keyboard made through `uhid` (`scripts/device_checks.py`) | — |
| 4: TalkBack | Agents, with touches from a virtual touchscreen | Only if explore by touch cannot be driven |
| 5: rendering performance | Agents | Whether the scrolling of a large output looks smooth, judged from a recording |
| 6: Han glyphs | Agents, judging screenshots | Only if the agent cannot tell the glyphs apart |
| 7: mouse and touchpad | Agents, with a virtual mouse and touchpad | Whether the scrolling of 7.2 feels proportional |
| 8: images | Agents | The images, judged from screenshots |
| 9: the input history on switching IMEs | Agents, with an IME written for the check | — |
| 10: links taken by a protected activity | Agents, with an app written for the check | — |
| 11: imported fonts | Agents | Whether text without hinting looks acceptable (11.3), judged from screenshots |
| 12: copying all the text | Agents | — |
| 13: IMEs on API 29 to 33 | Agents (`scripts/e2e_ime.py --serial`); the keys of more Gboard versions remain to be found | — |
| 14: searching | Agents | — |
| 15: restarts of the IME | Agents, with a virtual keyboard (`scripts/device_checks.py` for 15.2) | — |
| 17: throughput | Agents | — |
| 18: colors set by the host | Agents, judging screenshots | — |
| 19: selection handles | Agents, with touches from a virtual touchscreen | Whether dragging a handle feels right (19.2, 19.3), judged from a recording |
| 20: zoom, fling, and the loupe | Agents, with touches from `adb shell input` and a multitouch screen made with `uinput` | Whether the fling and the zoom feel like other apps' (20.1, 20.4), judged from a recording |
| 21: the candidate window when the terminal moves | Agents, with keys from `adb shell input` and window moves from `adb shell input swipe` | — |
| 22: auto-repeat of hardware keys | Agents, with a virtual keyboard made through `uhid` | — |
| 23: Ctrl chords that the IME uses | Agents, with a virtual keyboard made through `uhid` | — |

## 17. Throughput

Topic 4 of [decisions/0089](decisions/0089-performance.md). The sample app's `ThroughputBenchmark` feeds the workloads of the JVM's `TerminalBenchmark` (section 1 of 0089) to a session that no display shows, in writes of 4 KiB into 120 × 40, and logs MB/s of each. The workloads are files that the JVM writes and adb pushes to the device, so that the device measures the same bytes. `scripts/benchmark.py --serial SERIAL` runs it after the rendering scenes of section 5, once after installing the app, when ART interprets it and compiles hot code with its JIT, and once after compiling the whole app ahead of time with the `speed` filter, and writes both to `build/reports/performance.md`. By hand, with the benchmark build installed as in section 5:

```bash
./gradlew :vtfx-core:benchmarkWorkloads
```

The app makes the directory of the workloads on a first run, which measures nothing: it cannot see files that adb pushes into a directory that adb made, which belongs to the shell.

```bash
adb -s SERIAL shell am start -S -W -n com.google.vtfx.sample/.MainActivity --ez throughput true --es workload none
```

```bash
adb -s SERIAL push vtfx-core/build/benchmark-workloads/. /sdcard/Android/data/com.google.vtfx.sample/files/workloads/
```

```bash
adb -s SERIAL logcat -c
```

```bash
adb -s SERIAL shell am start -S -W -n com.google.vtfx.sample/.MainActivity --ez throughput true
```

After about 20 seconds, one line of JSON per workload, and `{"done":true}` at the end, appear in the following.

```bash
adb -s SERIAL logcat -d -s VtfxThroughput:I -v raw
```

To compare with code compiled ahead of time, run `adb -s SERIAL shell cmd package compile -m speed -f com.google.vtfx.sample` and start it again; `cmd package compile --reset com.google.vtfx.sample` returns to the state after install. To profile, measure one workload for longer (`--es workload ascii --es seconds 30`) and record the app meanwhile with `adb -s SERIAL shell simpleperf record --app com.google.vtfx.sample --duration 10 -o /data/local/tmp/perf.data`, which the benchmark build allows since it is profileable by the shell; `simpleperf report -i /data/local/tmp/perf.data --comms vtfx-benchmark- --sort symbol` on the device lists the hot methods of the benchmark's thread.

| Value (after install) | Target on a Pixel 9 |
|---|---|
| ascii | ≥ 280 MB/s |
| sgr | ≥ 160 MB/s |
| cjk | ≥ 230 MB/s |
| recordings | ≥ 175 MB/s |

On other devices, and compiled with `speed`, the results are for reference.

Checked on a Pixel 9 (Android 16) on 2026-12-17 with the main sources of `f3286283b6f4f39937f45f5ead842ac8d8d352b0` and `scripts/benchmark.py`, the median of three runs: after install, ascii 316.2, sgr 177.6, cjk 256.7, and recordings 207.6 MB/s; compiled with `speed`, 311.1, 175.8, 235.8, and 206.5 MB/s. The optimizations of 2026-12 and what the profiles on ART showed are in [research/performance-art-2026-12.md](research/performance-art-2026-12.md).

## 18. Colors set by the host

Section 12 of [emulation.md](design/emulation.md), [decisions/0096](decisions/0096-host-colors.md). The display keeps the drawing of lines by content (section 3.1 of [architecture.md](design/architecture.md)), which colors that the host sets do not change, so lines drawn before must be drawn again in the new colors. The JVM checks the cache (`LineCacheTest`) and the screenshots (`TerminalScreenshotTest.hostColors`), and the rendering e2e checks the drawing with hardware acceleration (`RenderConsistencyTest.linesDrawnBeforeTheHostSetsColors`, section 8 of [testing.md](design/testing.md)).

| # | Action | Expected |
|---|---|---|
| 18.1 | In the sample app, `colors`, then `theme` (Solarized Dark, set with OSC 10 to 12 and OSC 4 as theme tools do) | The background, the padding, the text, the cursor, and the 16 colors of the lines drawn before change to the theme's; the colors 16 to 255 stay |
| 18.2 | `theme reset` | Everything returns to the app's colors |
| 18.3 | Run `scripts/e2e_render.py --serial SERIAL` | `linesDrawnBeforeTheHostSetsColors` passes |

What to tell us: the device, the Android version, screenshots of 18.1 and 18.2, and the report of 18.3.

Checked on a Pixel 9 (Android 15) on 2026-10-28: 18.1 and 18.2 as expected, judged from screenshots; `scripts/e2e_render.py` passed all 21 tests. With the cache not cleared on a change of the colors, `linesDrawnBeforeTheHostSetsColors` failed on the same device (the cell of color 1 stayed `#CD0000` instead of `#00FF00`).

## 19. Selection handles

Section 14 of [compose-input.md](design/compose-input.md), [decisions/0097](decisions/0097-selection-handles.md). The handles are popups that move with the finger. Robolectric checks what a drag selects and that each handle's popup sets system gesture exclusion (`SelectionHandlesTest`) and the look (`TerminalScreenshotTest.selectionHandles`), but its windows do not move and it does not run the system's edge gesture detector; on a device, the popup's window moves while the finger drags it, the finger's position must still follow the finger, and a drag of a handle at an edge must not trigger Back.

| # | Action | Expected |
|---|---|---|
| 19.1 | In the sample app, long-press a word and lift the finger | The word is selected, the menu shows, and a teardrop handle hangs below each end of the word |
| 19.2 | Drag the end handle slowly to the right over several cells, then back, and lift it | The end follows the handle's tip cell by cell without jumping, with a light vibration at each cell; the menu goes during the drag and comes back over the row when the handle is lifted |
| 19.3 | Drag the start handle to the previous row and lift it | The start follows to the previous row; the handle does not pass the end handle when dragged beyond it |
| 19.4 | Long-press the first column of the last row and drag the end handle | Both handles hang below the terminal, over the key bar, and the end handle can be dragged; the start handle, at the window's left edge, hangs right of its tip |
| 19.5 | With handles shown, tap the terminal, and select again with a mouse | The handles go on the tap, and a mouse selection shows none |
| 19.6 | With gesture navigation enabled, select text reaching the window's left edge (first column) and drag the start handle with a finger, then select text reaching the right edge (last column) and drag the end handle | Each drag moves the handle and changes the selection without triggering the system's Back gesture |

What to tell us: the device and Android version, a recording of 19.2 to 19.4, whether the handle stayed under the finger, and for 19.6 whether either edge drag triggered Back.

Run on a Pixel 9 (Android 14) on 2026-10-28 with touches injected with `adb shell input touchscreen motionevent`: 19.1 to 19.5 as expected, judged from screenshots, except the mouse of 19.5, which was not attached. Each finger move of three cells moved the end three cells while the popup moved with the handle. Before the menu's rectangle covered the handles, the menu of a long press on the first row went below the row, over the handles; and before handles turned at the window's edge, the start handle of a selection from the first column was outside the window. A human dragged the handles by finger on a Pixel 9 Pro Fold on 2026-10-28, and they worked.

Row 19.6 was run on a real phone (API 36) with gesture navigation on 2026-12-01, with touches injected with `adb shell input swipe` and `input touchscreen motionevent`, which the system's edge gesture detector takes as it takes a finger's: the same swipes from the window's edges, beside and just below the handles, went back. The window manager listed each handle's popup in the display's system gesture exclusion (`dumpsys window displays`), and every drag that started on a handle at either edge moved the selection, with the activity still resumed. The exclusion is the one that Compose's popups set by default (section 14 of [compose-input.md](design/compose-input.md)). Where the grid's columns leave a few pixels at the window's right edge (2 px there), a swipe that starts in those pixels, beside the end handle, still goes back.

## 20. Zoom, fling, and the loupe

Sections 2, 15, and 16 of [compose-input.md](design/compose-input.md), [decisions/0100](decisions/0100-zoom-fling-loupe-and-scrolling.md). Robolectric checks what the gestures do (`TerminalZoomTest`, `TerminalGesturesTest`, `SelectionHandlesTest`) and the zoomed drawing (`TerminalScreenshotTest.zoomed`), but its touches are injected at fixed intervals, and its loupe is a shadow without a window; how a fling feels, how sharp the magnified text is, and the loupe's window need a device.

| # | Action | Expected |
|---|---|---|
| 20.1 | In the sample app, run `colors` a few times, and flick down and up with a finger | The scrollback goes on scrolling after the finger is lifted, slowing down as other lists do, and stops at its top; a touch during the fling stops it without showing the keyboard |
| 20.2 | With `--ez logHostInput true`, run `replay less`, then flick up and down | Arrow keys (`1b4f41` / `1b4f42`, more than a slow swipe of the same distance) keep arriving in logcat after the flick (`replay less` is a static recording; checking a live pager needs SSH) |
| 20.3 | Long-press a word and move the finger along the row, then drag a selection handle | The platform's loupe shows the row under the finger, magnified, above it, with the corners of the loupe of a text field on the same device, and goes when the finger is lifted |
| 20.4 | Pinch out over text, then move one finger in every direction | The text grows about the fingers, up to 4 times, without the host being resized (`size` prints the same); one finger moves the zoomed part, and at its top or bottom edge goes on to scroll |
| 20.5 | While zoomed, type with the software keyboard at the bottom right of the screen | The zoomed part moves to the cursor, and the IME's candidates appear at the composing text |
| 20.6 | Tap "1×" | The whole terminal shows again |
| 20.7 | With a touchpad (Android 14 or later), pinch, swipe two fingers in every direction while zoomed, and flick two fingers up and down at 1× | The pinch zooms about the pointer; the swipe moves the zoomed part, then scrolls; a flick goes on scrolling after the fingers are lifted |
| 20.8 | With a mouse, Ctrl+turn the wheel up and down | The display zooms in about the pointer and back out |

What to tell us: the device and Android version, a recording of 20.1, 20.3, and 20.4, and whether the fling and the zoom feel like other apps'.

Run on the emulator (`vtfx-e2e`, API 37) on 2026-11-03, with touches from `adb shell input` and a pinch from a multitouch screen made with the `uinput` shell command: 20.1 scrolled on after a flick of 400 pixels in 60 ms and showed "Bottom"; 20.3 showed the loupe over the row while the finger was held; 20.4 zoomed about the fingers with the text sharp, and one finger moved the zoomed part to the right and up to the top edge. 20.2, 20.5, and 20.6 were not run, nor 20.7 and 20.8, which came later and need a touchpad and a mouse; no real device was reachable over adb.

Run on a real device (API 36, Gboard) on 2026-11-03 with the sample app at 7362649, and for 20.7 and 20.8 at dd09653 with a log of the pointer events added, with touches from `adb shell input` and, made with the `uinput` shell command, a multitouch screen, a touchpad, and a mouse with Ctrl: 20.1 as expected (a flick of 600 pixels in 60 ms scrolled on to the top); 20.2 as expected (a flick of 200 pixels sent 63 Down keys against 8 for a slow swipe, in `replay less`); 20.3 as expected at 1× and zoomed, with the loupe over the row, also while a handle was dragged; 20.4 as expected, the text sharp at about 3×; 20.5 as expected, the zoomed part moved to the cursor as text was typed, and Gboard showed its suggestions; 20.6 as expected; 20.7: the two-finger swipe scrolled and flung in both directions, but the virtual touchpad's pinch gave no pinch to the app (only the start of a gesture), so the pinch of a real touchpad remains to be checked; 20.8 as expected. Before dd09653, the menu of the last selection stayed over the row during a long press and covered the loupe, and stayed where it was when the display zoomed.

Run for 20.3 on a real device (API 37) in desktop windowing on 2026-12-16, with a long press from `adb shell input swipe` on the row below the output of `colors`, so that the loupe showed over the colors: with the corner radius of the text loupe, the loupe was a pill of the same size and shape as the loupe of the search field of Settings on the same device. The build before, with Compose's generic loupe, showed a rectangle with almost square corners.

## 21. The candidate window when the terminal moves

Section 7 of [ime-contract.md](design/ime-contract.md). While the IME monitors the cursor, `CursorAnchorReporter` sends `CursorAnchorInfo` again when the terminal moves on the screen without an edit, a redraw, or a zoom, as when the user drags a window in desktop windowing. Robolectric checks that a move sends it, but its windows do not move.

| # | Action | Expected |
|---|---|---|
| 21.1 | In desktop windowing, with Gboard's Japanese, type `nihongo` on a hardware keyboard so that the candidates show, then drag the window by its caption | The candidates move with the window; `dumpsys input_method` shows the matrix of the last `CursorAnchorInfo` at the window's new place |
| 21.2 | Resize the window, close the activity and open it again, and repeat 21.1 | The same, and no crash |

Run on a real desktop device (API 37, Gboard 18.0) on 2026-12-01, with keys from `adb shell input keyboard keyevent` and the window dragged with `adb shell input swipe` on its caption: in 21.1 and 21.2 the matrix moved from (100, 215) to (1000, 735) with the window, and the candidates followed under the composing text, with nothing in the crash log. The build before the view's moves were watched left the matrix at (100, 215) and the candidates at the window's old place.

## 22. Auto-repeat of hardware keys

Section 7.1 of [compose-input.md](design/compose-input.md), [decisions/0111](decisions/0111-auto-repeat-of-character-keys.md). Gboard drops the auto-repeats of the character keys whose press it commits, and with direct input of the letters whose press it passes on, so `TerminalInputView` makes the repeats follow the press. Robolectric checks the rules with an IME that takes or passes keys, not what a real IME does. Hold each key for two seconds on a hardware keyboard and watch what reaches the host.

| # | Action | Expected |
|---|---|---|
| 22.1 | With Gboard's English, hold `a`, then `Shift+A` | The character repeats at the platform's repeat rate |
| 22.2 | With Gboard's English, hold `a`, then press `s` without releasing `a` | `a` repeats, then only `s` repeats |
| 22.3 | With Gboard's English, hold `Ctrl+N`, Space, `1`, and Backspace | Each repeats, as before |
| 22.4 | Repeat 22.1 to 22.3 with the software keyboard shown, and with direct input on | The same |
| 22.5 | With Gboard's Japanese (romaji input), hold `a`, then press Enter | `あ` and whatever Gboard adds to the composing text for the repeats; no `a` reaches the host |
| 22.6 | With Gboard's Japanese, hold Space, `1`, and `.` with no composing text | Gboard's full-width characters (`U+3000`, `１`, `。`) repeat; no ASCII character reaches the host |
| 22.7 | With Gboard's Japanese, type `nihon`, Space, Enter | `日本`, as before |
| 22.8 | With a German layout for the hardware keyboard, hold the key of `z`, `AltGr+Q`, and `AltGr+E` | `z`, `@`, and `€` repeat |

Run on a real desktop device (API 37, Gboard) on 2026-12-11, with a virtual USB keyboard made through `uhid`: 22.1 to 22.8 as expected, each repeated key sending 33 characters in two seconds (13 in one). The build before 0111 sent one `a` and one `A` for 22.1 and 22.2 (22.4 was not run with it); with direct input, Gboard passed the press of `a` on and dropped its repeats. For 22.5, Gboard added `あ` to the composing text for each repeat in one run and nothing in a later one, with the build before 0111 too; the repeats went to Gboard in both. Holding `e` after the German dead acute sent one `é` with both builds: Gboard keeps the dead accent as composing text, so the press of `e` is made with composing text, and its repeats stay with Gboard, which drops them. On a Pixel Tablet (API 36, Gboard 16.2.4) on 2026-12-11, a prototype of the replay sent 22.1, 22.2, 22.3, 22.5 (with Gboard repeating `あ`), 22.6, and 22.7 as expected.

## 23. Ctrl chords that the IME uses

Section 7.1 of [compose-input.md](design/compose-input.md), [decisions/0115](decisions/0115-ctrl-chords-before-the-ime.md). Gboard takes some Ctrl chords of a physical keyboard while it has no composing text: Ctrl+Space and Ctrl+Shift+Space switch its language, and Ctrl+Shift+U starts Unicode input. `TerminalInputView` sends keys held with Ctrl to the host before the IME while it has no composing text, and leaves them to the IME while it composes.

| # | Action | Expected |
|---|---|---|
| 23.1 | With Gboard's English, press `Ctrl+Space` | `00`, and Gboard's language stays English |
| 23.2 | Press `Ctrl+Shift+Space` | `00`, and Gboard's language stays English |
| 23.3 | Press `Ctrl+Shift+U`, then type `3042` and Enter | `15 33303432 0d`: Ctrl+U, then the digits; Gboard's Unicode input does not start |
| 23.4 | With Gboard's Japanese (romaji input) and no composing text, press `Ctrl+Space` | `00`, and Gboard's language stays Japanese |
| 23.5 | With Gboard's Japanese, type `aiu` (composing `あいう`), press `Ctrl+I`, then Enter | `e382a2e382a4e382a6` (`アイウ`): Gboard converts the composing text with the Ctrl chord |
| 23.6 | With Gboard's Japanese, type `ai`, then press `Ctrl+Space` | `e38182e38184` (`あい`), and Gboard switches its language: it takes the chord while it composes |
| 23.7 | Start the sample app with `--ez passCtrlSpaceToIme true`; with Gboard's English, press `Ctrl+Space`, then `Ctrl+Shift+Space` | Nothing, and Gboard switches its language at each: the chords go to the IME |
| 23.8 | With `--ez passCtrlSpaceToIme true` and Gboard's English, press `Ctrl+Shift+U`, then `Ctrl+A` | `15 01`: the other Ctrl chords still go to the host |
| 23.9 | With `--ez passCtrlSpaceToIme true` and Gboard's Japanese, press `Ctrl+Space` | Nothing, and Gboard switches its language |

Run on a real desktop device (API 37, Gboard 18.6) on 2026-12-18, with a virtual USB keyboard made through `uhid`: 23.1 to 23.9 as expected, and with `--ez passCtrlSpaceToIme true`, 23.5 still sent `アイウ`. Gboard's language was switched in the sample app's search field, where Gboard still takes Ctrl+Shift+Space. The build before 0115 sent nothing for 23.1 to 23.4, switching Gboard's language for 23.1, 23.2, and 23.4, and with Gboard's Japanese, `Ctrl+Shift+U`, `3042`, and Enter typed `あ`. With that build, every other Ctrl and Ctrl+Shift chord of the US layout's letters, digits, and punctuation, Space, Enter, Tab, Escape, Backspace, the arrows, Insert, Delete, Home, End, Page Up, Page Down, and F1 to F12 (but the sample app's Ctrl+Shift shortcuts), and Space and the keys from Enter on, alone and with Shift, reached the host, with Gboard's English and with its Japanese without composing text; no system key gesture ran for the chords that sent nothing. With Gboard's Japanese, the keyboard has the layout Japanese 109A, where `Shift+0` and the key of `` ` `` (Hankaku/Zenkaku) produce no character, so they are not terminal keys and did not reach the host, as before. Meta+Space launched the assistant, so with the fix no key of the US keyboard switches Gboard's language while the terminal has the focus and no composing text. With composing text, Gboard's Japanese took `Ctrl+H`, which deleted the last character of the composing text, and `Ctrl+C`, which left it as it was.
