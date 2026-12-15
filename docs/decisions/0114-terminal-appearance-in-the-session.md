# Terminal appearance in the session

- Status: Provisional
- Date: 2026-12-15
- Related: Requirements 4.1, 5.1, 6.1, and 6.5 of [REQUIREMENTS.md](../REQUIREMENTS.md), sections 5, 8.3, and 12 of [emulation.md](../design/emulation.md), section 3 of [gate-policy.md](../design/gate-policy.md), section 2 of [session-and-threads.md](../design/session-and-threads.md), [0080](0080-kitty-graphics.md), [0084](0084-session-and-threads.md), [0087](0087-public-api.md), [0096](0096-host-colors.md), [0113](0113-terminal-preview.md)

## Background

App-chosen colors and default cursor style used to live in `TerminalStyle` in `vtfx-compose` and only reached `TerminalSession` when a `Terminal` composable ran its `SideEffect`. That caused five problems:

1. `TerminalPreview` could not reflect the app's cursor shape when rendering a snapshot taken from a session that no `Terminal` had displayed.
2. Headless sessions and sessions before `Terminal` composed could not answer OSC 4/10/11/12 color queries (leaving programs such as vim and fish waiting for a timeout) and answered DECRQSS ` q` with the hard-coded block default instead of the app's cursor style.
3. Displaying one session in two `Terminal` composables made them fight over the session's cursor default.
4. Color query replies read `@Volatile reportedColors` outside the session lock, creating a TOCTOU window between output and reply and requiring a callback exception under the output lock.
5. DECSET/DECRST 12 pinned the cursor shape along with blinking because both shared one host-override flag.

The root cause was an exception to the principle of [0096](0096-host-colors.md) that drawing and replies read one shared state in `vtfx-core`: host overrides lived in core while the app's defaults remained in the display.

## 1. Boundary between session and style

Terminal colors (`TerminalColorScheme`: foreground, background, cursor, cursorText, 16 ANSI palette colors) and default cursor style (`CursorStyle`: shape and blinking) live in `vtfx-core` and are owned by `TerminalSession` (constructor parameters and thread-safe properties). `TerminalStyle` in `vtfx-compose` keeps display-only settings: font, font size, locale list, padding, background opacity, selection color, and search highlight colors. See section 2.1 of [session-and-threads.md](../design/session-and-threads.md) and section 12 of [emulation.md](../design/emulation.md).

**Why.** The dividing line is whether a preference is observable (or queryable) by the host: foreground, background, cursor, and palette are queryable via OSC 10/11/12/4; cursor shape and blinking via DECRQSS ` q` and DECRQM 12; and cursor text color via kitty OSC 21 `cursor_text`. Layout-derived values (grid columns/rows and cell pixel sizes) are also observable by the host, but they come from font metrics and view layout rather than an app preference, so they continue to flow through `resize` ([0080](0080-kitty-graphics.md)). Placing color scheme and cursor style on the session lets headless sessions and newly created sessions answer queries accurately from the first byte, removes `ReportedColors` from `vtfx-gate`, eliminates the TOCTOU window, and guarantees that two `Terminal`s showing the same session agree with each other and with query replies.

**Alternatives considered.**
- **Composite colors and cursor only at draw time**: leaves headless sessions and pre-composition queries unanswered.
- **Pass `TerminalStyle` to `TerminalSession`**: impossible without breaking the module boundary (`vtfx-session` is a pure JVM module that cannot depend on Compose).
- **Keep only resolved values in `TerminalSnapshot`**: prevents a theme picker from rendering one snapshot across multiple candidate schemes or previewing a live session in another theme.

**Impact of reversing.** Move `TerminalColorScheme` and `CursorStyle` out of `vtfx-core`/`vtfx-session`, restore display-side color/cursor fields on `TerminalStyle`, reintroduce `ReportedColors` in `vtfx-gate`, and update `session-and-threads.md`, `gate-policy.md`, `emulation.md`, and `usage.md`.

## 2. Background opacity stays in `TerminalStyle`

`TerminalColorScheme` accepts only opaque `0xRRGGBB` colors; background translucency is a separate `backgroundOpacity` property on `TerminalStyle` in `vtfx-compose`.

**Why.** Background opacity is not visible to the host: it controls compositing with whatever UI (such as a wallpaper) sits behind a particular `Terminal`, which may differ between displays of the same session (matching kitty's `background_opacity` and alacritty's `window.opacity`). Keeping every color in `TerminalColorScheme` strictly opaque `0xRRGGBB` also fails fast on mistakes: encoding alpha in `background` would let `0x000000` (forgetting `0xFF`) silently pass validation as fully transparent. Separating color from opacity also makes the rule "host OSC 11 changes the RGB while keeping the display's opacity" hold naturally.

**Alternatives considered.**
- **Allow ARGB alpha on `TerminalColorScheme.background`**: breaks fail-fast validation of `0xRRGGBB` colors and couples display compositing to session state.

**Impact of reversing.** Accept ARGB on `TerminalColorScheme.background`, remove `TerminalStyle.backgroundOpacity`, and define how OSC 11 interacts with background alpha.

## 3. Selection color stays in `TerminalStyle` for now

`selectionColor` remains a translucent overlay color in `TerminalStyle` rather than moving to `TerminalColorScheme`.

**Why.** Today vtfx draws selection as a single translucent color overlaid on text. Terminal protocols that query or set selection colors (xterm OSC 17/19, kitty OSC 21 `selection_foreground` / `selection_background`) model selection as two opaque colors, so a single translucent overlay has no meaningful value to report. Putting the current translucent overlay into `TerminalColorScheme` before 1.0 would freeze a shape that would have to be replaced once protocol support is added. Because `TerminalColorScheme` is not a data class ([0087](0087-public-api.md)), two opaque selection colors can be added when protocol support is implemented.

**Alternatives considered.**
- **Move the translucent selection color into `TerminalColorScheme` now and migrate later**: requires two breaking or deprecating API shapes instead of one.

**Impact of reversing.** Add selection color properties to `TerminalColorScheme` (and update `TerminalStyle` and the renderer).

## 4. Colors in `vtfx-core` are opaque `0xRRGGBB` `Int`s

`TerminalColorScheme` represents colors as `Int` values validated to `0x000000..0xFFFFFF` (with `cursorText: Int? = null`). `vtfx-compose` provides a convenience `TerminalColorScheme(...)` factory taking Compose `Color`s.

**Why.** `vtfx-core` is a pure JVM module with no Compose dependency, and `HostColors` and `CellStyle` already represent RGB colors as `0xRRGGBB` `Int`s. A value class for RGB would collide with binary-compatible evolution of default arguments (`DefaultConstructorMarker`, topic 6 of [0087](0087-public-api.md)). Validating `0..0xFFFFFF` fails fast when an ARGB color (such as Android's `0xFF112233`) is passed by mistake instead of silently masking off alpha.

**Alternatives considered.**
- **Value class wrapping `Int`**: complicates future binary-compatible constructor/copy additions under [0087](0087-public-api.md).
- **Mask with `and 0xFFFFFF`**: hides bugs where callers pass Android ARGB values or expect alpha to take effect.

**Impact of reversing.** Replace the `Int` properties and factory signatures across `vtfx-core`, `vtfx-session`, and `vtfx-compose`.

## 5. Colors and cursor style are separate types and properties

`TerminalColorScheme` and `CursorStyle` are separate immutable classes, exposed as separate constructor parameters and properties on `TerminalSession` (`colors` and `cursorStyle`) and on `TerminalSnapshot` (`defaultColors` and `defaultCursorStyle`).

**Why.** Apps commonly change theme colors and cursor preferences independently. Separate properties avoid read-modify-write races when one setting changes without touching the other, and avoid coupling unrelated concepts in one bag.

**Alternatives considered.**
- **A single `TerminalAppearance` bundle**: updating colors requires reading and copying the cursor style, reintroducing read-modify-write races across threads.

**Impact of reversing.** Merge the two types and properties in `vtfx-core` and `vtfx-session`.

## 6. Two layers in core and in `TerminalSnapshot`

`Emulator` keeps the app's defaults (`defaultColors`, `defaultCursorStyle`) and the host's overrides (`hostColors`, `hostCursorShape`, `hostCursorBlinking`, with shape and blinking tracked separately) as two distinct layers. `TerminalSnapshot` exposes `defaultColors` and `defaultCursorStyle` publicly, keeps effective `modes.cursorShape` / `modes.cursorBlinking` as before, and exposes the host override layers as `@InternalVtfxApi`. Color queries resolve `hostColors ?: defaultColors` inside `vtfx-core` under the session lock, so `TerminalQuery.Color` carries the final `rgb: Int`.

**Why.** `Emulator` already separates app defaults from host overrides to implement OSC 104/110–112, DECSCUSR 0, and RIS, so exposing both layers on `TerminalSnapshot` adds no extra state. Including `defaultColors` and `defaultCursorStyle` in the snapshot makes every snapshot self-contained for `TerminalPreview`, ensures `Terminal` draws each frame from a single consistent lock acquisition (never mixing new output with old colors or vice versa), and lets `TerminalPreview` default its override arguments to `snapshot.defaultColors` and `snapshot.defaultCursorStyle.shape` without using `null` to mean "no override". Naming the public properties `defaultColors` and `defaultCursorStyle` distinguishes them from snapshot properties like `cursor` and `modes`, which reflect host overrides. Resolving color queries inside core under the lock removes `ReportedColors` from `vtfx-gate`, removes the TOCTOU window, and removes the last app callback from `Replies`.

**Alternatives considered.**
- **Keep `defaultColors` / `defaultCursorStyle` internal on `TerminalSnapshot` and make `TerminalPreview`'s override parameters nullable**: uses `null` as a sentinel for "no override" instead of explicit defaults.
- **Read `session.colors` separately from `snapshot()` in `Terminal`**: two lock acquisitions allow tearing between output and color updates within a single frame.

**Impact of reversing.** Change `TerminalSnapshot`, `TerminalRenderer`, `TerminalPreview`, and `TerminalQuery.Color`.

## 7. No color or cursor override on `Terminal`

`Terminal` always draws the colors and cursor of its `TerminalSession` (with host overrides applied); it has no parameter to override colors or cursor style per composable. Only `TerminalPreview` allows overriding `colors` and `cursorShape`.

**Why.** Every `Terminal` displaying a live session must agree with the colors and cursor style reported to the host ([0096](0096-host-colors.md)). `TerminalPreview` draws an immutable snapshot and never replies to a host, so overriding the app layer in a preview cannot contradict host queries.

**Alternatives considered.**
- **Allow `colors` override on `Terminal`**: two `Terminal`s of one session could disagree with each other and with OSC 4/10/11/12 replies.

**Impact of reversing.** Add override parameters to `Terminal` and define which display's colors answer host queries.

## 8. Explicitly out of scope

The following are intentionally omitted and can be added later without breaking compatibility:

- **Exposing effective post-OSC colors** (for example, to tint a toolbar with the host's OSC 11 background): no requirement yet; can be added later.
- **Two-color selection and OSC 17/19 / kitty OSC 21**: deferred until protocol support is implemented (topic 3).
- **Host-set `cursorText`**: deferred to kitty OSC 21 support, when `HostColors` and topic 2 of [0096](0096-host-colors.md) will be extended together.
- **Built-in background image loading**: apps draw background images behind `Terminal` in Compose using `TerminalStyle.backgroundOpacity`; keeping image decoding out of vtfx avoids adding an unnecessary attack surface and duplicating Compose.
