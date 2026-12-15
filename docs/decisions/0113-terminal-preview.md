# Non-interactive terminal preview (`TerminalPreview`)

- Status: Provisional
- Date: 2026-12-15
- Related: Requirements 4.1, 6.3, and 6.5 of [REQUIREMENTS.md](../REQUIREMENTS.md), section 17 of [compose-input.md](../design/compose-input.md), section 3.5 of [architecture.md](../design/architecture.md), section 4 of [usage.md](../usage.md), [0080](0080-kitty-graphics.md), [0084](0084-session-and-threads.md), [0085](0085-compose-interaction.md), [0087](0087-public-api.md)

## Background

Apps that embed vtfx need to preview terminal appearance in settings screens such as font and color-scheme pickers, or show thumbnails of live sessions. A preview must match what `Terminal` draws — cell metrics, glyph fallback, box-drawing and block shapes, palette, sanitized fonts, reverse video, padding, and images — without attaching an IME view, taking focus, intercepting taps in a clickable list row, or resizing a session.

## 1. A separate composable taking a `TerminalSnapshot`

Add a public composable `TerminalPreview(snapshot: TerminalSnapshot, modifier: Modifier = Modifier, style: TerminalStyle = TerminalStyle())` in `vtfx-compose` (section 17 of [compose-input.md](../design/compose-input.md), section 4 of [usage.md](../usage.md)). No new `vtfx-core` or `vtfx-session` API is added: apps build sample snapshots with `TerminalSession(connection = {})`, `feed(bytes)`, and `snapshot()` (section 8 of [usage.md](../usage.md)), or pass a live session's `snapshot()`.

**Why.** `TerminalSnapshot` is already public and immutable, and carries every piece of display state that `TerminalRenderer` draws — cells, SGR attributes, host colors, cursor, modes, scrollback offset, and images. Taking a snapshot lets apps preview both static samples and live sessions without adding another emulator entry point, and `TerminalPreview` can size itself directly to `snapshot.columns` × `snapshot.rows` cells plus `style.padding` using the same layout rule as `Terminal`'s 80 × 24 default.

**Alternatives considered.**
- **Taking `String` or `ByteArray` with a `rows` parameter**: cannot reproduce every display state (such as scrollback views or snapshots of live sessions), and would duplicate session options (`columns`, `rows`, `ambiguousWidth`, `limits`).
- **Adding `interactive = false` to `Terminal`**: still requires a live `TerminalSession` and leaves interaction parameters (`state`, `linkPatterns`, `onLinkClick`, `onContextClick`, `onPreImeKeyEvent`) meaningless.
- **Exposing a public cell-size measurement API**: not needed, because `TerminalPreview` already sizes itself to its snapshot's grid plus padding when constraints leave the size free.
- **Adding a public `ByteArray` to `TerminalSnapshot` factory**: introduces a second public emulator entry point when `TerminalSession` already works synchronously without a UI ([0084](0084-session-and-threads.md)).

**Impact of reversing.** `TerminalPreview` is public API ([0087](0087-public-api.md)). Removing it or changing its parameters after 1.0.0 requires a major version.

## 2. Cursor drawn in the focused look, without blinking

`TerminalPreview` draws the cursor according to the state carried by `snapshot` (`modes.cursorVisible`, `modes.cursorShape`, and cursor position including `scrollOffset`) in the focused look (`focused = true`, `cursorOn = true`), never blinking (section 17 of [compose-input.md](../design/compose-input.md)). `TerminalStyle.cursorShape` and `TerminalStyle.cursorBlinking` are not applied: apps change the cursor in the snapshot with escape sequences (DECSCUSR for shape, DECTCEM `\u001b[?25l` to hide it).

**Why.** Color-scheme pickers preview the filled block cursor color and `TerminalColors.cursorText`, which an unfocused hollow outline would hide. Running a blink coroutine per preview would waste work in a picker list, make previews flicker, and make screenshots depend on time. The snapshot already carries the cursor shape and visibility, and `TerminalSession.setDefaultCursorStyle` is internal API; overriding the snapshot's cursor shape from `style` would either contradict DECSCUSR or require distinguishing default shapes from host-set ones.

**Alternatives considered.**
- **Drawing the unfocused outline cursor (`focused = false`)**: hides `TerminalColors.cursor` fill and `TerminalColors.cursorText`.
- **Blinking the cursor**: adds a timer coroutine per preview and makes rendering non-deterministic.
- **Applying `TerminalStyle.cursorShape` in `TerminalPreview`**: conflicts with `snapshot.modes.cursorShape` set via DECSCUSR.
- **Adding a `showCursor` parameter**: duplicates DECTCEM (`\u001b[?25l`), which the snapshot already models.

**Impact of reversing.** Change the arguments passed to `TerminalRenderer.draw` in `TerminalPreview.kt`, the KDoc of `TerminalPreview`, section 17 of [compose-input.md](../design/compose-input.md), and the cursor test in `TerminalPreviewTest`.

## 3. No interaction overlays

`TerminalPreview` passes no pattern-matched links, selection, search matches, or IME composing text to `TerminalRenderer.draw` (section 17 of [compose-input.md](../design/compose-input.md)). OSC 8 hyperlinks keep the underline that the renderer draws with their cells.

**Why.** Selection, search matches, pattern-matched links, and composing text are display and interaction state, not terminal state; `TerminalSnapshot` does not hold them, and a non-interactive preview has no gestures or IME to act on them. Running `LinkFinder` on the main thread for links that cannot be clicked would be wasted work.

**Alternatives considered.**
- **Matching `LinkPattern.Urls` in previews**: adds main-thread pattern matching for unclickable underlines.

**Impact of reversing.** Add overlay parameters to `TerminalPreview` and pass them to `TerminalRenderer.draw`.

## 4. Single non-sensitive semantics node

`TerminalPreview` exposes a single semantics node on its own layout node (without `mergeDescendants`) whose `text` is each row's `visibleText().trimEnd(' ')`, with trailing blank rows dropped, joined by `\n`, and without setting `isSensitiveData` (section 17 of [compose-input.md](../design/compose-input.md)). Apps showing a snapshot that may contain secrets (such as from a live session) add `Modifier.semantics { isSensitiveData = true }` to `modifier`, or replace the semantics with `Modifier.clearAndSetSemantics`.

**Why.** Unlike an interactive `Terminal`, where a screen reader moves row by row ([0085](0085-compose-interaction.md)), a preview in a font or color picker is a single item inside a clickable row: one node without `mergeDescendants` merges cleanly into the parent row, and sample text in a picker is not secret. Leaving `isSensitiveData` unset by default keeps sample previews accessible while letting apps opt into `isSensitiveData = true` via standard Compose `Modifier.semantics` on `modifier` whenever a snapshot comes from a live session.

**Alternatives considered.**
- **One sensitive semantics node per row, as `Terminal` does**: splits a picker item into many screen-reader stops and hides non-secret picker text from non-tool accessibility services on API 34+.
- **Exposing no semantics**: leaves screen readers with nothing to announce unless every app sets a custom description.
- **Adding an `isSensitiveData: Boolean` parameter**: duplicates Compose's `Modifier.semantics { isSensitiveData = true }`, which composes directly on `modifier`.

**Impact of reversing.** Change the semantics modifier in `TerminalPreview.kt`, its KDoc, section 17 of [compose-input.md](../design/compose-input.md), and the semantics tests in `TerminalPreviewTest`.

## 5. Image bitmap cache per snapshot

`TerminalPreview` remembers one `ImageBitmaps` cache per `snapshot` instance (`remember(snapshot) { ImageBitmaps() }`) (section 17 of [compose-input.md](../design/compose-input.md)).

**Why.** `ImageBitmaps` caches decoded `Bitmap`s by `TerminalImage.key`, which is unique only within a single `TerminalSession` ([0080](0080-kitty-graphics.md)). `TerminalPreview` receives only `TerminalSnapshot`s and may be recomposed with snapshots from different sessions; sharing one `ImageBitmaps` across snapshots would risk displaying one session's bitmap for another session's colliding key.

**Cost tradeoff.** Keeping the same `snapshot` while changing `style` (such as browsing fonts or color schemes) reuses the cached bitmaps without re-creating them. Passing a new `TerminalSnapshot` discards the previous cache and creates fresh bitmaps for any images in the new snapshot; snapshots without kitty graphics images pay no bitmap allocation cost at all.

**Alternatives considered.**
- **One `ImageBitmaps` per `TerminalPreview` composable**: risks showing the wrong image when snapshots from different sessions collide on image keys.
- **Carrying a session identity in `TerminalSnapshot`**: adds plumbing to `vtfx-core` for a narrow case (rapidly changing live previews with kitty graphics images).

**Impact of reversing.** Change the `remember` key in `TerminalPreview.kt` (and add a session identifier to `TerminalSnapshot` if caching across snapshots of the same session is needed).
