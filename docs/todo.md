# To do

Work for agents that has been decided on but not started: improvements that no bug report or decision tracks yet. Read it at the start of work, with [review-queue.md](review-queue.md) and the open [bug reports](reviews/README.md). Take an item, do it as usual (decisions in [decisions/](decisions/README.md), the design in the design documents, measurements in reports under `build/reports/`), and remove the item in the commit that finishes it. This file lists only open items; outcomes live in the decisions, the design documents, and [research/](research/).

For each item, write why it is worth doing, what to do, and when it is done. Keep items short, and point to commits by full SHA instead of retelling their changes.

## 1. Items

### 1.3 Copy only the lines that changed for each frame

**Why.** `Terminal.snapshot()` copies every line of the screen for each frame. On a Pixel 9, one snapshot of a full 120 × 40 screen of colored text took 27 µs, against 17 µs for reading alacritty_terminal's grid of the same screen into arrays through JNI. The display reads a snapshot on every frame, also while the host floods output ([0089](decisions/0089-performance.md) topic 2), so the copy is paid at every vsync.

**What.** Give lines a version that changes whenever the line changes, and let a snapshot reuse the `LineSnapshot` of a line whose version has not changed since the previous snapshot: snapshots are immutable, so sharing them is safe. Check the thread conventions of [session-and-threads.md](design/session-and-threads.md) and how `LineCache` in vtfx-compose keys its drawings, which could use the same version. Update the design documents to match.

**Done when.** The cost of a snapshot is measured on a device before and after, for a screen that does not change, one where one line changes, and the scenes of `RenderBenchmark`, with no regression in the scenes.

### 1.4 Draw the rest of the symbols for legacy computing and Powerline Extra

**Why.** vtfx draws the shapes meant to join across cells itself (topic 2 of [0099](decisions/0099-private-use-and-built-in-glyphs.md)), but not yet all of them: the octants (U+1CD00–U+1CDE5) and the other block mosaics of Symbols for Legacy Computing Supplement (U+1CC00–U+1CEBF, Unicode 16), the rest of Symbols for Legacy Computing (U+1FBB0–U+1FBFF: the larger block fractions U+1FBCE–U+1FBEF and the segmented digits), and the Powerline Extra shapes U+E0D2, U+E0D4, U+E0D6, and U+E0D7. Android's system fonts have none of them, so they show as boxes for missing glyphs.

**What.** Add them to `BuiltinGlyphs`, in the families of section 7.3 of [emulation.md](design/emulation.md), from the code charts and the character names; the octants follow a pattern of eight cells that their names give, which `UnicodeData.txt` in `third_party/unicode` could generate. Leave pictures to fonts.

**Done when.** Each range is drawn, with a screenshot golden of every code point and tests of the joins, and section 7.3 lists it.


### 1.5 Type the characters of AltGr on hardware keyboards

**Why.** `KeyEventHandler` takes the character of a key from `KeyEvent.getUnicodeChar` with every Alt bit of the meta state removed, and sends Alt as a modifier (section 7.1 of [compose-input.md](design/compose-input.md)). On layouts that type characters with AltGr, the right Alt, such as German or French, AltGr+Q should type `@`, but sends `ESC q`. Robolectric's virtual key character map has no AltGr, so only a real device with such a layout shows it; the human owner is getting one. It matters only for keys that the IME does not consume and passes to the view.

**What.** On the device, check what AltGr+Q on a German layout and AltGr+2 on a French layout send, with Gboard and with no IME consuming the keys. If it is `ESC` and the base character, treat `META_ALT_RIGHT_ON` as AltGr: take the character with the right Alt kept in the meta state, and when it differs from the one without, send it as text without Alt, as xterm and the platform's text fields do. Left Alt stays a modifier. Update section 7.1 and record the choice in a decision.

**Done when.** A test of `KeyEventHandler` with a key character map that has AltGr covers it, the device sends `@` for AltGr+Q on a German layout, and section 7.1 says how AltGr is told from Alt.

### 1.8 Find Gboard's keys with three-button navigation on recent Android versions

**Why.** `scripts/e2e_ime.py --serial` finds the keys from the keyboard's touchable region, leaving out the navigation bar that the IME draws with gesture navigation (section 8 of [testing.md](design/testing.md)). On a real device with Android 17 and Gboard 17.2.3 switched to three-button navigation, the keyboard's touchable region (`(0, 1466, 1080, 2424)`) also covered the system's navigation bar, which the IME does not draw (`mImeDrawsImeNavBar=false`), and the language key was a globe at the right end of that bar, drawn by the launcher's taskbar window, with no language key in Gboard's bottom row. So the bottom row of keys computed there falls in the navigation bar, as it did with gesture navigation before; the cases were not run.

**What.** Take the height of the system's navigation bar (the `navigationBars` insets in `dumpsys window`, or the frame of the window that draws it) off the region when it overlaps the keyboard, and find where the IME switcher button of that bar is, from a dump that gives its views or from where the platform places it. Keep the gesture navigation path and the emulator working.

**Done when.** `e2e_ime.py --serial` runs its cases on a device with three-button navigation on Android 17, and section 8 of testing.md says how the keys are found there.

### 1.9 Keep the system's back gesture off the selection handles

**Why.** The selection handles hang in popups over the edges of the window (section 14 of [compose-input.md](design/compose-input.md)): the start handle at the window's left edge hangs right of its tip, within about 25 dp of the edge (row 19.4 of [device-checks.md](device-checks.md)), where gesture navigation takes a drag from the edge as Back. vtfx sets no system gesture exclusion, so dragging a handle there may go back instead of moving the selection. Section 19 of device-checks.md was run with injected touches, and whether a finger's drag of a handle at an edge is taken by the back gesture has not been checked.

**What.** Exclude each handle's touch area from system gestures with `Modifier.systemGestureExclusion()` on the handle inside its popup, which is a window of its own, and check that the exclusion reaches the system from a popup. Add a row to section 19 of device-checks.md, and say it in section 14 of compose-input.md.

**Done when.** On a real device with gesture navigation, a finger drags the start handle at the window's left edge and the end handle at its right edge without going back, and section 14 says so.

### 1.10 Hide the platform's default focus highlight on `TerminalInputView`

**Why.** `TerminalInputView` is a plain `View` without a background, drawn over the terminal's background and under the grid (`Terminal` in `Terminal.kt`), and the grid paints only backgrounds other than the default. When the window leaves touch mode, as on a hardware key press, the platform draws its default focus highlight over a focused view that has no focused state, so it would show over the terminal's default background. It has not been checked on a device.

**What.** On a real device with a light terminal background, type on a hardware keyboard and look for a tint over the terminal. If it shows, set `defaultFocusHighlightEnabled = false` in `TerminalInputView`; the terminal's cursor already shows where the focus is.

**Done when.** No highlight shows over the terminal in non-touch mode, with a test that `TerminalInputView` disables it, or the device shows that the platform draws none and the item is dropped.

### 1.11 Give haptic feedback when a long press starts a selection

**Why.** A long press selects the word under it (section 2 of [compose-input.md](design/compose-input.md)) without haptic feedback; only moving a selection handle gives it (`TextHandleMove` in `SelectionHandles.kt`). The platform's text views confirm a long press with `LONG_PRESS` feedback, so the terminal feels different from the app's other text.

**What.** Perform `HapticFeedbackType.LongPress` from `LocalHapticFeedback` when a long press selects a word, and not when the long press selects nothing (section 2). Say it in section 2 of compose-input.md.

**Done when.** A test with a fake `HapticFeedback` sees one `LongPress` for a long press that selects, and none for a tap or a swipe.

### 1.12 Compose dead keys on hardware keyboards

**Why.** `KeyEventHandler.toKeyStroke` returns null for a key whose character is a combining accent, so on layouts with dead keys, such as US International, German, or French, the accent is lost: dead ´ then e sends `e`, not `é`. Dead keys reach the view as key events without going through the IME, so vtfx has to compose them itself with `KeyCharacterMap` ([ime-languages.md](research/ime-languages.md)). As for AltGr (item 1.5), it matters only for keys that the IME does not consume.

**What.** Keep a pending accent in the key handling of each terminal: a dead key sets it; a following character composed with `KeyCharacterMap.getDeadChar` is sent as text; a character that does not compose sends the accent and then the character; the same dead key twice sends the spacing accent. Modifier keys alone keep it; a key with Ctrl, Alt, or Meta, a terminal key (section 7.1 of [compose-input.md](design/compose-input.md)), losing the focus, and binding another session drop it. Decide what the kitty keyboard protocol reports for a composed character, and record the choices in a decision. Do it together with item 1.5, on the same device.

**Done when.** Tests with a key character map that has dead keys cover composing, not composing, a repeated dead key, and dropping, a real device with a German or French layout types `é` with dead ´ and e, and section 7.1 describes dead keys.

### 1.13 Tell the IME when the terminal moves on the screen

**Why.** `CursorAnchorReporter` maps the cursor and the composing text to the screen with the view's location at the time it sends, and it sends on the IME's request, on edits, on redraws after output, and on zooming and panning (section 7 of [ime-contract.md](design/ime-contract.md)). When the view moves on the screen without any of these, as when the user drags a window in desktop windowing, or the app's layout moves the terminal without resizing it, the IME keeps placing its candidates at the old place until the host writes something.

**What.** While the IME monitors (`CURSOR_UPDATE_MONITOR`), watch the view's location on the screen (for example with a `ViewTreeObserver.OnPreDrawListener`) and send `CursorAnchorInfo` again when it changes, and not when it stays. Stop watching when the IME stops monitoring or the view is detached. Update section 7 of ime-contract.md.

**Done when.** A test moves the view while the IME monitors and sees `CursorAnchorInfo` sent again with the new location, and none without a move; and on a real device with desktop windowing, Gboard's candidates follow a window dragged during Japanese composition.
