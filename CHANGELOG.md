# Changelog

This file lists the notable changes of each release of vtfx, newest first.
Versions follow Semantic Versioning; before 1.0, any release may break compatibility ([topic 2 of docs/decisions/0087](docs/decisions/0087-public-api.md)).

## 1.0.0-rc.11 - Unreleased

This is the eleventh release candidate of 1.0.0. It fixes how the cursor looks while another window has the focus, and leaves the public API as it was in 1.0.0-rc.10 ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Fixed

- `vtfx-compose`: The cursor of `Terminal` is now a steady outline while its window lacks the focus, as it already was while another view in the window had the focus. Before, it stayed filled, and kept blinking if its style blinks, as if the terminal still got the keys.

## 1.0.0-rc.10 - 2026-12-24

This is the tenth release candidate of 1.0.0. It adds support for the Program Status Protocol (OSC 7501) and limits the compatibility guarantee from 1.0.0 to source compatibility: binary compatibility is not guaranteed, so updating vtfx requires compiling code that uses it again ([section 10 of docs/usage.md](docs/usage.md), [docs/decisions/0087](docs/decisions/0087-public-api.md)). Calls to `TerminalSession` that pass `policy` or a later parameter by position need changes ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Changed

- `vtfx-core`, `vtfx-gate`, `vtfx-session`: vtfx now supports the Program Status Protocol (OSC 7501), so apps can show which terminals have programs running, waiting for the user, or finished ([docs/decisions/0116](docs/decisions/0116-program-status.md)). `TerminalSession` takes `acceptsProgramStatuses`, false by default, right before `policy`, so calls that pass `policy` or a later parameter by position no longer compile. When it is true, vtfx answers the support query (`OSC 7501 ; ? ST`), keeps the latest `ProgramStatus` per id (with `ProgramStatus.State` and `ProgramStatus.Kind`), removes `working` and `blocked` statuses at a shell prompt (`OSC 133 ; A`) and all statuses on a full reset (RIS), and exposes them through `TerminalSession.programStatuses` and `TerminalSessionListener.onProgramStatusesChanged`. When it is false, reports are ignored and the query is not answered.

## 1.0.0-rc.9 - 2026-12-23

This is the ninth release candidate of 1.0.0. It changes how links work with touch: a tap no longer opens a link, and the menu of a long press or a right click on a link opens it and copies its URL. It adds a property and a function for apps that show their own menu, and leaves the rest of the public API as it was in 1.0.0-rc.8 ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Changed

- `vtfx-compose`: A tap on a link no longer calls `onLinkClick`, unless Ctrl is held on a hardware keyboard, as for a mouse click. It now acts as a tap elsewhere, which focuses the terminal and shows the software keyboard, or goes to the host while the host asks for the mouse. Touch opens links from the menu of a long press instead ([topic 7 of docs/decisions/0085](docs/decisions/0085-compose-interaction.md)).
- `vtfx-compose`: With `onLinkClick`, the menu that a long press or a right click shows on a link now has Open link, which calls `onLinkClick`, and Copy URL, which is left out when Copy copies the URL already. The menu also opens links while the host asks for the mouse. The name of Open link is the string resource `vtfx_open_link`, in English only; apps translate it by defining a string of the same name.
- `vtfx-compose`: For apps that show their own menu with `onContextClick`, `TerminalContextClick.link` is the link that the user clicked, or null, and `TerminalState.copyLink` copies its URL.
- `vtfx-compose`: With `onLinkClick`, a long press or a right click on a link now selects the whole link, including the part of a URL beyond the display. A right click keeps a selection that the user made otherwise. Before, a long press selected only the word under the finger, which could cut a URL short or take in the period after it, and a right click selected nothing.

## 1.0.0-rc.8 - 2026-12-18

This is the eighth release candidate of 1.0.0. It sends the Ctrl chords of a hardware keyboard to the host before the IME, so that Ctrl+Space reaches the host as NUL, adds a parameter to `Terminal` that leaves Ctrl+Space to the IME, and fixes a defect of 1.0.0-rc.7. Calls of `Terminal` compile as before, but code compiled against 1.0.0-rc.7 must be compiled again ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Changed

- `vtfx-compose`: A key of a hardware keyboard held with Ctrl now goes to the session before the IME while the IME has no composing text, as keys held with Alt already did, so that the IME cannot take it for a shortcut of its own ([docs/decisions/0115](docs/decisions/0115-ctrl-chords-before-the-ime.md)). Ctrl+Space now reaches the host as NUL, which Emacs uses to set the mark and many users bind as the tmux prefix, and Ctrl+Shift+U reaches it as Ctrl+U. Before, Gboard took Ctrl+Space and Ctrl+Shift+Space to switch its language and Ctrl+Shift+U to start its Unicode input, and they never reached the host. As a result, Ctrl+Space and Ctrl+Shift+Space no longer switch Gboard's language while the terminal has the focus and no composing text. While the IME composes, Ctrl chords still go to it, so Gboard's Japanese still edits the composing text with them (Ctrl+I converts it to katakana).
- `vtfx-compose`: `Terminal` takes `passCtrlSpaceToIme`, false by default. When it is true, Ctrl+Space and Ctrl+Shift+Space go through the IME, which may switch its language with them, and reach the session only if the IME passes them on; other Ctrl chords still go to the session first. The parameter comes last, so existing calls compile unchanged.

### Fixed

- `vtfx-core`: With autowrap off, a narrow character that overwrites the right half of a wide character in the last two columns, printed in the same run of output, now leaves the left half blank with the erased style, as when the two are printed separately. Before, the left half kept the style of the wide character, such as its reverse video or underline. This came with the faster printing of 1.0.0-rc.7.

## 1.0.0-rc.7 - 2026-12-17

This is the seventh release candidate of 1.0.0. It makes the terminal emulation faster and leaves the public API as it was in 1.0.0-rc.6 ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Changed

- `vtfx-core`: `Terminal` processes the host's output faster and allocates much less memory while doing so, above all when lines scroll into the scrollback, for SGR sequences, and for runs of non-ASCII text. On a Pixel 9 (Android 16), `scripts/benchmark.py` measured 3.0 times the throughput of 1.0.0-rc.6 for ASCII text, 2.4 times for output with many SGRs, 3.2 times for Japanese, and 1.7 times for recordings of terminal sessions ([docs/research/performance-art-2026-12.md](docs/research/performance-art-2026-12.md)). What the terminal shows, and the memory budget of the scrollback (section 10 of [docs/design/emulation.md](docs/design/emulation.md)), are unchanged.

## 1.0.0-rc.6 - 2026-12-16

This is the sixth release candidate of 1.0.0. It lets accessibility services scroll the scrollback, fixes two defects, and leaves the public API as it was in 1.0.0-rc.5 ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Changed

- `vtfx-compose`: Accessibility services can now scroll the scrollback. The rows of `Terminal` have a parent node with a vertical scroll range and scroll actions, so Switch Access and the scroll actions of screen readers scroll the scrollback a page at a time, and TalkBack, moving past the first or the last row on the screen, scrolls one page and moves to the line just before or after. On the alternate screen there is nothing to scroll, since a swipe there sends arrow keys to the host ([docs/decisions/0085](docs/decisions/0085-compose-interaction.md)). Before, nothing in the tree could be scrolled.

### Fixed

- `vtfx-session`: Text that the app sends with `TerminalSession.sendText` no longer takes the sticky modifiers, which stay armed, as for `paste`. Before, its first character took them as if the user had typed it, so an app that ran `ls` with `sendText` while the user had Ctrl armed sent Ctrl+L and `s`. The composing text that `sendText` commits first was typed by the user, so it still takes them.
- `vtfx-compose`: The loupe of a long press and of a dragged selection handle now has the corners of the platform's text loupe, as in `TextView` and Compose's text fields, a pill on many devices ([docs/decisions/0100](docs/decisions/0100-zoom-fling-loupe-and-scrolling.md)). Before, it was a rectangle with almost square corners.

## 1.0.0-rc.5 - 2026-12-16

This is the fifth release candidate of 1.0.0. It moves the colors and the cursor style from the style of `Terminal` to the session, adds `TerminalPreview`, and fixes three defects. Apps that set colors or the cursor style need changes ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Changed

- `vtfx-core`, `vtfx-session`, `vtfx-compose`: The colors and the cursor style now belong to the session ([docs/decisions/0114](docs/decisions/0114-terminal-appearance-in-the-session.md)). `TerminalSession` takes `colors` (a `TerminalColorScheme` of `vtfx-core`, `TerminalColorScheme.Dark` by default) and `cursorStyle` (a `CursorStyle`, `CursorStyle.Default` by default), which apps can change later through the properties of the same names, and `TerminalSnapshot` has them as `defaultColors` and `defaultCursorStyle`. `TerminalColors` and `TerminalStyle.colors`, `cursorShape`, and `cursorBlinking` are gone: set the colors and the cursor style on the session instead, build a scheme from Compose colors with the `TerminalColorScheme(foreground, background, cursor, palette, cursorText)` function of `vtfx-compose`, and set the highlight colors with `TerminalStyle.selectionColor`, `searchMatchColor`, and `searchCurrentMatchColor`. The new parameters of `TerminalSession` come right after `ambiguousWidth`, so calls that pass `policy` or a later parameter by position no longer compile.
- `vtfx-session`: Color queries (OSC 4, 10, 11, and 12) are now answered from the session's colors whenever the host has not set the color, including before `Terminal` displays the session and in sessions without a UI. Before, they were answered only for the colors that the host set until `Terminal` displayed the session.
- `vtfx-compose`: `TerminalStyle.backgroundOpacity` (from 0 to 1, 1 by default) draws the default background, in the cells and in the padding, translucent over what is behind `Terminal`, while text, explicit cell backgrounds, inverse cells, IME composing cells, and the cursor stay opaque. The colors of a `TerminalColorScheme` must be opaque.
- `vtfx-compose`: `TerminalPreview` draws a `TerminalSnapshot` with the renderer of `Terminal`, without input, focus, or resizing a session, for previews in font and color scheme pickers and thumbnails of live sessions ([docs/decisions/0113](docs/decisions/0113-terminal-preview.md)). Its `colors` and `cursorShape`, by default those of the snapshot, replace only the app's, so that one snapshot can be drawn in each candidate of a picker; the colors and the cursor shape that the host set still win.

### Fixed

- `vtfx-core`: A host that sets or resets DEC private mode 12 (cursor blinking) no longer pins the cursor shape, so a later change of the app's cursor shape now shows. Before, the mode kept the shape that the cursor had at that moment.
- `vtfx-compose`: A cell whose explicit SGR background has the same color as the default background now covers the images that the host placed under the text, as other cells with a background do. Before, its background was not drawn, as if it had the default background, and the image showed through.
- `vtfx-compose`: A variable font given to `TerminalFont.Resources` for several styles is now loaded at the weight and style of each, so bold drawn with the same variable font as regular is bold. Before, every style was loaded at the font's default instance, and bold looked the same as regular. Static fonts draw as before.

## 1.0.0-rc.4 - 2026-12-14

This is the fourth release candidate of 1.0.0. It fixes the drawing of fonts whose ASCII characters do not all have the width of a cell and leaves the public API as it was in 1.0.0-rc.3 ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Fixed

- `vtfx-compose`: A font whose printable ASCII characters do not all have the width of a cell, such as a proportional font, now keeps its glyphs on the grid: a style with such a font is drawn one cell at a time, with each glyph centered in its cells, or compressed horizontally to them if it is wider ([docs/decisions/0112](docs/decisions/0112-proportional-fonts.md)). Before, runs of ASCII text drifted off the grid, so the cursor, the selection, underlines, and taps no longer matched the characters they belonged to. This also applies to faces of a monospaced font whose advances do not match the cell, such as the italic that the platform synthesizes for the system's `monospace`, which now lands on the grid instead of drifting by a pixel every few characters. Monospaced faces are drawn as before; the others draw more slowly.

## 1.0.0-rc.3 - 2026-12-11

This is the third release candidate of 1.0.0. It changes what a tap on the terminal does to the software keyboard after trial use of 1.0.0-rc.2, adds a way for the app to show and hide the keyboard, and narrows what the KDoc promises, so that minor versions can still tune the behavior that apps do not build on ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Changed

- `vtfx-compose`: `TerminalState` now has `showKeyboard()`, which focuses the terminal and shows the software keyboard as a tap does, and `hideKeyboard()`, which hides it while the terminal has the focus and keeps the focus, so that a hardware keyboard still types into the terminal. Apps can now offer a button of their own for the keyboard, which neither drops the selection nor clicks in programs that ask for the mouse.
- `vtfx-compose`: A tap or a primary click that the host gets as a click, in programs that ask for the mouse such as tmux with its mouse on, now only focuses the terminal and leaves the software keyboard as it is, instead of showing it again after the user hid it. Taps that the host does not get, taps while scrolled back, and taps in the padding still show the keyboard; apps that want the keyboard shown in the other cases call `TerminalState.showKeyboard()`.
- `vtfx-core`, `vtfx-session`, `vtfx-compose`, `vtfx-font`, `vtfx-font-gate`: The KDoc no longer promises behavior that minor versions are meant to tune, or describes it as the current behavior that may change in a minor version ([section 10 of docs/usage.md](docs/usage.md)): among others the zoom limit, the selection gestures, which gestures open a link, the default palette, the limits of copying and searching, the encodings sent to the host, the length of window titles, the font formats that `FontFile` reads, and what sanitizing keeps of a font. Another version of vtfx may write different bytes when sanitizing the same font file, so fonts that two versions sanitized from one file need not be equal.

## 1.0.0-rc.2 - 2026-12-11

This is the second release candidate of 1.0.0. It fixes a defect found in trial use of 1.0.0-rc.1 and leaves the public API as it was in 1.0.0-rc.1 ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Fixed

- `vtfx-compose`: Holding a character key of a hardware keyboard now repeats it, as the platform's key repeat delay and rate say. Before, IMEs such as Gboard dropped the auto-repeats of the key, both when they committed its press and when they passed the press on with direct input, so holding a letter typed it once. A repeat types again what the IME committed for the press, such as the full-width space of Gboard's Japanese keyboard, and while the IME composes, the repeats stay with it as before.

## 1.0.0-rc.1 - 2026-12-10

This is the release candidate of 1.0.0, with the public API meant to be final. As a release candidate, it may still break compatibility before 1.0.0 if trial use finds a defect ([topic 5 of docs/decisions/0110](docs/decisions/0110-compatibility-from-1-0.md)).

### Changed

- `vtfx-core`: `TerminalKey` is now a value class with companion constants instead of an enum, so that new keys can be added in minor versions without breaking apps: the constant names (`TerminalKey.Up` and so on) and `toString()` stay the same, but `Enum` members (`entries`, `values()`, `valueOf`, `name`, `ordinal`) are gone and `when` expressions over `TerminalKey` without an `else` branch no longer compile; add an `else` branch and recompile callers.
- `vtfx-compose`: `TerminalFont` is now an abstract class (with an internal constructor) instead of a sealed interface, so that new kinds of fonts can be added in minor versions without breaking apps: `System`, `Resources`, and `Sanitized` keep their constructors, properties, and value equality, but `when` expressions over `TerminalFont` without an `else` branch no longer compile; add an `else` branch and recompile callers.
- `vtfx-session`: `TerminalSessionListener` no longer has the two-argument `onResize(columns, rows)` overload; only `onResize(columns, rows, widthPixels, heightPixels)` remains, with an empty default body, called whenever the size in cells or the size of a cell in pixels changes. Listeners that override the two-argument `onResize` no longer compile; override the four-argument `onResize` instead.
- `vtfx-font-gate`: `SanitizedFont.size` is renamed `sizeBytes`, matching `FontLimits.maxInputBytes` and `maxOutputBytes`; code that reads `size` no longer compiles.
- `vtfx-core`, `vtfx-gate`: `AmbiguousWidth`, `KeyStroke`, `CursorShape`, `UnderlineStyle`, and `OpenUrlResult` (with `UrlOpenerResult`) are closed: from 1.0.0, a new entry or subtype comes only in a major version, so a `when` over them without an `else` branch keeps compiling and working in minor versions. Before, `AmbiguousWidth` and `KeyStroke` were documented to take new entries and subtypes in minor versions.
- `vtfx-core`: `LineSnapshot.underlineColorAt` now returns `TerminalColor.Default` for kitty graphics Unicode placeholder cells (U+10EEEE), hiding the internal placement-id encoding as `textAt` hides the placeholder character. Before, it returned the raw SGR 58 color carrying the placement id.
- `vtfx-compose`: `TerminalFont.System` now throws `IllegalArgumentException` when `family` is empty. Before, an empty name succeeded in the constructor and crashed later during composition.
- `vtfx-compose`: `TerminalFont.System`, `TerminalFont.Resources`, `TerminalFont.Sanitized`, `TerminalLink`, `TerminalLink.Explicit`, `TerminalLink.Matched`, `TerminalLinkClick`, and `TerminalContextClick` are now annotated with `@Immutable`, so the Compose compiler treats them as stable instead of inferring types holding lists or cross-module values as unstable.

### Fixed

- `vtfx-font-gate`: `SanitizedFont.fromCanonical` now throws `InvalidFontException` with `InvalidFontException.Kind.TooComplex` when a glyph exceeds `FontLimits.maxGlyphPoints` or a face exceeds the total point limit, as documented. Before, it threw `InvalidFontException.Kind.Malformed`, so an app loading a saved font under stricter limits could not tell a too-complex font from damaged bytes.
- `vtfx-session`: `TerminalSession.pasteFromClipboard` now checks for re-entrant calls (from `HostConnection.write` or from `ClipboardAccess` during an OSC 52 request) before reading the clipboard, so it always throws `IllegalStateException` without calling `ClipboardAccess.read()`. Before, it read the clipboard first and returned without throwing when the clipboard was empty or absent.
- `vtfx-compose`: The `regular`, `bold`, `italic`, and `boldItalic` property getters of `TerminalFont.Resources` now carry `@FontRes` alongside the constructor parameters, so passing their values to Android APIs that expect `@FontRes` no longer triggers Android Lint's `ResourceType` warning.

## 0.11.0 - 2026-12-09

### Changed

- `vtfx-compose`: A double click or a long press now selects a word up to the punctuation around it instead of up to the blanks: quotes, brackets, `|`, `,`, `;`, the vertical lines that tmux and other programs draw between panes (│, ┃, and ║), and CJK punctuation and brackets (such as 、。「」『』（）) end a word, so pressing on `"foo/bar.txt"` or `(https://example.com)` selects the path or the URL alone. Characters common in paths and URLs, such as `/`, `.`, `-`, `_`, `~`, `:`, `?`, `&`, `=`, and `@`, stay inside words. Pressing on such a delimiter selects it alone, and dragging or Shift+click after the press extends the selection by the same words.
- `vtfx-core`, `vtfx-compose`: The host can now turn off alternate scroll (DEC private mode 1007, `CSI ? 1007 l`), so that swipes, flings, and the wheel on the alternate screen send nothing instead of Up and Down arrow keys, and turn it on again with `CSI ? 1007 h`. It is on by default, as vtfx behaved before, DECRQM reports it, and RIS turns it back on. While the host asks for the mouse, the wheel still goes to it as mouse reports.
- `vtfx-core`: `KeyStroke.Character` and `KeyStroke.Special` are no longer data classes, so that properties can be added to them later without breaking apps: they keep their constructors and compare by value, but `copy` and destructuring (`component1()` and so on) no longer compile; build a new stroke with the constructor instead.
- `vtfx-compose`: `onContextClick` of `Terminal` now takes a `TerminalContextClick`, whose `position` is the `Offset` it took before; callbacks that take an `Offset` no longer compile.
- `vtfx-compose`: `TerminalStyle.locale` is renamed `localeList`, matching its type and Compose's `TextStyle.localeList`; the parameter of the constructor and of `copy` is renamed too.
- `vtfx-session`: The parameters `cellWidth` and `cellHeight` of `TerminalSession.resize` are renamed `cellWidthPixels` and `cellHeightPixels`, matching `TerminalSessionListener.onResize`; calls that name them no longer compile.
- `vtfx-core`: `LineSnapshot.contentEquals` and `contentHashCode` are no longer part of the public API: they compare hyperlinks by ids that mean something only within one terminal.
- `vtfx-core`: `CharWidth.of` now throws `IllegalArgumentException` for a value that is not a Unicode code point. Before, a negative value threw `ArrayIndexOutOfBoundsException`, and one above U+10FFFF counted as one cell.
- `vtfx-core`, `vtfx-gate`: `TerminalLimits` and `GatePolicy` now compare by value and have a readable `toString`.
- `vtfx-compose`: Compose 1.12.0 (Compose BOM 2026.08.00) is now the oldest version that vtfx-compose works with, and the version it is built and tested against; before, it was built against Compose 1.12.1.

## 0.10.1 - 2026-12-03

No changes that apps or their users can notice: the release carries a change to the tests only.

## 0.10.0 - 2026-12-03

### Changed

- `vtfx-compose`: Keys typed with Alt on a hardware keyboard now go to the host before the IME, so IME shortcuts such as Gboard's Alt+V (its clipboard) and Alt+. (its emoji picker) no longer take them from programs that read Alt as Meta, such as Emacs, readline, and shells: Alt+V now sends ESC v. The app's `onPreImeKeyEvent` still sees these keys first. AltGr characters, dead keys, and keys without Alt still go through the IME.

## 0.9.1 - 2026-12-01

### Fixed

- `vtfx-compose`: The app no longer crashes with `IllegalStateException` ("This ViewTreeObserver is not alive") when the IME asks for cursor updates while the terminal's input view is out of the window and the view then comes back, as when Compose moves it. Before, the request also left a listener on the window that kept the view and its session.

## 0.9.0 - 2026-12-01

### Changed

- `vtfx-compose`: The terminal now also draws these characters itself, as shapes that join across cells, in place of the glyphs of any font: the trapezoids and inverse hard dividers of Powerline Extra (U+E0D2, U+E0D4, U+E0D6, and U+E0D7), the rest of the symbols for legacy computing (U+1FBCE–U+1FBF9: third and centered quarter blocks, character cell diagonals, half and quarter circles, and seven-segment digits), and the block mosaics of the symbols for legacy computing supplement (block octants U+1CD00–U+1CDE5, and U+1CC1B–U+1CC47, U+1CE09–U+1CE0A, U+1CE16–U+1CE19, and U+1CE51–U+1CEAF). Before, Android's system fonts had no glyphs for them, so they showed as boxes for missing glyphs.
- `vtfx-compose`: A long press that selects a word now gives haptic feedback, as Android's text views do.
- `vtfx-core`: Taking a snapshot of the screen is now much faster when few lines changed since the last one, as on most frames: lines that did not change are no longer copied.

### Fixed

- `vtfx-compose`: Dead keys on hardware keyboards, such as those of US International, German, and French layouts, now compose with the next character when the IME passes the keys on: dead ´ then e types é. Before, the accent was dropped.
- `vtfx-compose`: Right Alt (AltGr) on hardware keyboards now types the layout's third- and fourth-level characters when the IME passes the keys on, such as @ for AltGr+Q on a German layout. Before, it sent ESC and the base key, as Alt does.
- `vtfx-compose`: The IME's candidate window now follows the terminal when the view moves on the screen without the terminal changing, as when a window is dragged in desktop windowing. Before, it stayed at the old place until the host wrote output.

## 0.8.1 - 2026-11-16

No changes that apps or their users can notice: the release carries changes to the tests and the fuzz targets only.

## 0.8.0 - 2026-11-16

### Changed

- `vtfx-compose`: The IME's composing text is now drawn in the colors that the IME gives it, as `EditText` draws them: its background colors composited over the terminal's default background, and its text color for the characters and their underline. Japanese IMEs such as Gboard and Simeji show the clause being converted, and their cursor within the composing text, only by these colors, which vtfx dropped before.

## 0.7.1 - 2026-11-13

### Fixed

- `vtfx-input`: Keys typed on a hardware keyboard through Gboard while the host redraws another line, such as a status line in tmux, are no longer lost. A reset of the input history now tells the IME the new selection instead of restarting its input, which dropped what the IME committed while it reconnected. The input is still restarted when the IME may hold composing text that vtfx committed on its own, and when Direct input is switched.

## 0.7.0 - 2026-11-05

### Changed

- `vtfx-compose`: vtfx now decides which clicks open links, the same in every app: a tap on a link, or a click of the mouse's primary button on it with Ctrl held (whatever else is held), calls `onLinkClick`, without focusing the terminal or showing the keyboard. Ctrl+click opens the link also while the host asks for the mouse, and the host then gets neither the press nor its release. A mouse click without Ctrl acts as a click off links, and the pointer shows a hand over a link only while Ctrl is held. `TerminalLinkClick` no longer has `pointerType` and `keyboardModifiers`, and `onLinkClick` returns `Unit`; callbacks that return `Boolean` no longer compile.
- `vtfx-compose`: A pinch now zooms into the display, from 1 to 4 times, without resizing the terminal, so the host is told nothing. One finger moves the zoomed display, and the user's input moves it to the cursor. A pinch on a touchpad (Android 14 and later) and Ctrl+wheel zoom about the pointer; while the host asks for the mouse, Ctrl+wheel still goes to the host unless Shift is held. `TerminalState.zoom` and `TerminalState.resetZoom()` read and reset the zoom, which `TerminalState` keeps with the view.
- `vtfx-compose`: A swipe of a finger or a two-finger swipe on a touchpad now goes on as a fling after the fingers are lifted, scrolling as the swipe did. It stops at the end of the scrollback, at a touch, at the user's input, and when the app or the search scrolls.
- `vtfx-compose`: The platform's text loupe now shows over the row under the finger while a long press selects and while a selection handle is dragged.
- `vtfx-compose`: `TerminalState.scrollBy`, `scrollByPages`, `scrollToTop`, and `scrollToBottom` scroll the display from the app, and `isScrolledBack` tells whether it shows the scrollback. On the alternate screen they do nothing.
- `vtfx-compose`: `TerminalStyle` now throws `IllegalArgumentException` for a `fontSize` that is not finite, positive, and in sp. Before, a size of 0 made cells of no size, and the host was told as many columns and rows as the session allows.
- `vtfx-session`: `TerminalSession.clearScrollback()` clears the scrollback from the app, as ED 3 from the host does, without telling the host.

### Fixed

- `vtfx-gate`: Ctrl+` now sends NUL, and Ctrl+{, Ctrl+|, Ctrl+}, and Ctrl+~ send ESC, FS, GS, and RS, as in xterm. Before, they sent the plain character, so Ctrl+` as a tmux prefix typed a backtick.
- `vtfx-input`: `deleteSurroundingText` and `deleteSurroundingTextInCodePoints` now delete before the composing text, as `BaseInputConnection` does, instead of deleting the end of the composing text. An IME that deletes a space before the word it composes now has the space deleted on the host.
- `vtfx-compose`: The IME is now told the new selection after a hardware key that the IME did not consume and after `TerminalSession.sendKey`, so its next edits no longer go to the old cursor position.
- `vtfx-compose`: An IME that connects while the edit buffer holds a selection, as after switching IMEs, is now given that selection instead of a collapsed cursor, so its next character no longer replaces text it did not know was selected.
- `vtfx-core`: When the terminal gets shorter while more rows than the new height are below the cursor, as when the keyboard shows, the screen now starts at the cursor's row and the rows below it are dropped. Before, the cursor landed on another line, which the next output overwrote.
- `vtfx-core`: With autowrap (DECAWM) off, a combining character or regional indicator printed after a character in the last column now joins that character, instead of the one in the column before it.
- `vtfx-core`: A kitty graphics image transmitted without an id or number, which the host can never place or delete, is no longer stored, so it no longer evicts older images that the host can still place.
- `vtfx-compose`: One scroll event now sends at most as many wheel reports or arrow keys as the screen has rows. Before, a device that reported a huge delta made the app send one per notch or line and hang.
- `vtfx-compose`: Turning the mouse wheel by a huge delta no longer overflows and scrolls the other way.
- `vtfx-compose`: A swipe or fling that sends arrow keys or scrolls the scrollback now stops when the host switches between the main and alternate screens, instead of sending arrow keys to a program that just started or scrolling the scrollback after it exited.
- `vtfx-compose`: A `Terminal` recreated after a rotation now shows the bottom when its new size reflows the lines, as promised, instead of some lines of the reflowed scrollback.
- `vtfx-compose`: Copying and the rows exposed to accessibility now drop only trailing spaces, keeping characters such as U+3000 (ideographic space) and U+00A0 that the host wrote at the end of a line.
- `vtfx-compose`: The built-in glyphs (box drawing, block elements, braille, Powerline, and the others drawn by the terminal) and the underlines of links found by patterns are now drawn faint in faint text (SGR 2), like the text next to them.
- `vtfx-compose`: The underline of an OSC 8 hyperlink is now drawn again over a focused block cursor, like the cell's other decorations.
- `vtfx-compose`: The selection menu now hides while a long press makes a new selection, and while the display zooms, moves, or scrolls, instead of staying over the row and pointing at other text.

### Security

- `vtfx-core`: Kitty graphics commands with little or no data no longer allocate far more memory than their size (a 64 KiB buffer for each transmission, and a decompressor for each compressed command), so a host that floods short commands can no longer make the terminal allocate hundreds of times its output.

## 0.6.0 - 2026-11-02

### Changed

- `vtfx-core`: With `AmbiguousWidth.Wide`, private use characters now take one cell instead of two, as `wcwidth()` of glibc counts them in every locale, so shell prompts and tmux status lines with Powerline separators or Nerd Font icons stay in line. vim with `ambiwidth=double` still counts them as two cells unless `setcellwidths()` says otherwise.
- `vtfx-compose`: The terminal now draws these characters itself, as shapes that join across cells, in place of the glyphs of any font, the app's or user's included: braille patterns (U+2800–U+28FF), the separators of Powerline and Powerline Extra (U+E0B0–U+E0BF), the symbols for legacy computing (U+1FB00–U+1FBAF), the progress bar and spinner glyphs of Fira Code (U+EE00–U+EE0B), and the git branch glyphs of flog-symbols (U+F5D0–U+F60D). Before, Android's system fonts had no glyphs for them, so they showed as boxes for missing glyphs.

### Fixed

- `vtfx-compose`: The glyph of a private use character that is wider than its cell, such as an icon of a Nerd Font that is not "Mono", is now scaled down to fit the cell, or the cell and the next one when that one is blank. Before, it covered the next character, and the terminal's bounds cut it in the last column.

## 0.5.0 - 2026-10-29

### Changed

- `vtfx-compose`: `onLinkClick` of `Terminal` now returns whether it took the click. A click that it does not take (`false`) acts as a click off links, which focuses the terminal and shows the keyboard, so that an app can, for example, open links only on Ctrl+click with a mouse and leave other clicks on links to the terminal. Callbacks that return `Unit` no longer compile; return `true` to keep taking every click.

### Fixed

- `vtfx-compose`: A two-finger swipe on a touchpad (Android 14 and later) now scrolls as a swipe of a finger does: it scrolls the scrollback, sends arrow keys on the alternate screen, and is reported as the wheel when the host asks for the mouse. Before, it did nothing.

## 0.4.0 - 2026-10-28

### Changed

- `vtfx-compose`: `TerminalState` now keeps the view of a terminal (the lines scrolled to, the search query, and the current match) while the `Terminal` is out of the composition, as with tabs or Navigation, and the terminal shows the same lines and match when it comes back with the same session, and the bottom otherwise. `rememberTerminalState()` saves the view with the instance state, so that it also survives configuration changes. The selection is not kept.
- `vtfx-compose`: The colors that the host sets with OSC 4, 10, 11, and 12 (the palette, the default foreground and background, and the cursor color) are now drawn in place of the style's colors, in the cells and the padding, until the host resets them with OSC 104 and 110 to 112. Before, the settings were ignored. Colors are read in the `rgb:` and `#` forms; X11 color names are ignored. DECSTR and RIS reset only the palette, as in xterm.
- `vtfx-gate`: Replies to color queries (OSC 4, 10, 11, and 12) report the colors that the host set, and the display's colors only for the others.
- `vtfx-compose`: A selection made by touch now shows a handle at each end, which can be dragged to move that end by cells.

### Fixed

- `vtfx-compose`: The terminal now asks the IME for no suggestions (`TYPE_TEXT_FLAG_NO_SUGGESTIONS`) also outside direct input, so Gboard no longer autocorrects a word that has already reached the host, as when typing "unicode" and Enter ran "Unicode". Japanese conversion keeps its candidates.

## 0.3.0 - 2026-10-27

### Changed

- `vtfx-core`: Faster interpretation of host output on Android's runtime (plain-text runs, scrollback line compaction, UTF-8 decoding, SGR, and CSI and C0 parsing).
- `vtfx-compose`: The selection now stays on its text across host output and scrolling into or through the scrollback, instead of being dropped whenever the display changes. It is dropped when the selected text itself changes, when lines are renumbered (resizing, clearing the scrollback, switching screens), when all of its lines leave the scrollback (cutting off only the leading lines that left otherwise), on user input, or on a tap or click.
- `vtfx-compose`: Dragging after a double click or a long press now extends the selection by words, dragging after a triple click extends it by lines, and Shift+click (and dragging after it) extends by the unit that created the selection, instead of always extending cell by cell.

### Fixed

- `vtfx-core`: ED (0, 1, 2), EL (0, 1, 2), DECSED (0, 1, 2), and DECSEL (0, 1, 2) now cancel a pending wrap, so a character printed right after erasing at the right margin is written into the last column instead of wrapping to the next row.
- `vtfx-core`: With autowrap (DECAWM) off, printing or repeating (`REP` in insert mode) a wide character at the last column now drops it instead of moving left and overwriting the preceding column.
- `vtfx-compose`: A mouse drag or a drag after a long press no longer stops selecting after pointer moves within the same cell.
- `vtfx-input`: Pressing a key that types no characters (such as an arrow key on a physical keyboard) when nothing has been typed since the last reset no longer restarts the IME, so Gboard's toolbar for physical keyboards no longer flickers on each press.

## 0.2.0 - 2026-10-26

### Changed

- `vtfx-core`: The window titles saved with XTWINOPS 22 are now limited only to 10 entries. Before, their total length was also limited to `TerminalLimits.maxStringLength`, so an app that set that limit below 10240 lost titles that programs such as vim restore at exit.

### Fixed

- `vtfx-core`: A non-ASCII character in a malformed control sequence or in a DCS introducer now ends the sequence. Before, CJK text after such a sequence was swallowed up to the next ASCII letter, or all output up to the string terminator.
- `vtfx-core`: Overwriting, erasing, deleting, or inserting at one half of a wide character now erases the other half fully, with the background of the operation, instead of leaving its hyperlink, underline color, and old style.
- `vtfx-core`: Blank cells erased with a background other than the line end's (by ECH, EL 1, ED 1, ICH, or DCH, for example) keep that background when the line moves into the scrollback.
- `vtfx-core`: Search no longer loses matches in the scrollback when the screen holds many matches, and finds them again when the screen changes, with `TerminalSearchResult.isMatchCountCapped` staying correct.
- `vtfx-core`: Search finds the right matches when the first rows of a wrapped line leave the scrollback, instead of missing matches that overlapped the dropped rows' matches.
- `vtfx-core`: Replacing a kitty graphics image by its id when the images are at the memory or count limit no longer evicts an unrelated older image.
- `vtfx-core`: Placing a kitty graphics image taller than the scrolling region now scrolls by all of its rows, so the image no longer reaches below the bottom and the cursor ends on its last row.
- `vtfx-core`: SU, SD, IL, and DL that scroll the cursor's row now reset the IME's input as a scrolling line feed does, so the IME no longer keeps the text of a line that is gone.
- `vtfx-core`: On a screen one column wide, a wide character, which cannot fit, is now dropped without first wrapping and pushing a line into the scrollback.
- `vtfx-compose`: A display that is detached and attached again while output from another thread is waiting no longer stops redrawing; the timeout of synchronized output (mode 2026) had the same problem.
- `vtfx-compose`: Clicking an OSC 8 hyperlink that autowrap split before a wide character now reports the whole link text instead of only the clicked row's part.
- `vtfx-compose`: Word selection by double click or long press now treats both halves of a blank wide character (U+3000 IDEOGRAPHIC SPACE, or concealed text) as blank, so it no longer takes that character into the word next to it.
- `vtfx-compose`: The focused block cursor over a box-drawing character or block element now draws it as geometry filling its cells, as the grid does, instead of with the font's glyph.
- `vtfx-compose`: The terminal's input view stays bound to its session when it leaves the window and comes back, as when Compose moves it within the window, instead of losing the session and ignoring the IME and keys.
- `vtfx-compose`: A primary-button mouse click that the host receives now drops the selection, as a tap does.
- `vtfx-compose`: Only taps in the inner padding focus the terminal, and they drop the selection; a drag or long press in the padding no longer hides the selection menu or shows the keyboard.
- `vtfx-compose`: `TerminalFont.Sanitized` keeps a copy of its list of families, so changing the list passed to it afterwards has no effect.
- `vtfx-font`: CFF fonts whose `FontMatrix` values together do not scale by 1/`unitsPerEm` (for example, no `FontMatrix` with a `unitsPerEm` other than 1000) are now rejected as unsupported instead of being drawn at the wrong size.
- `vtfx-input`: Setting `TerminalSession.directInput` now always restarts the IME, so it takes effect also on a fresh session and right after Enter or Esc.
- `vtfx-session`: `TerminalSession.feed` now throws `IllegalArgumentException` for an out-of-bounds range whose offset plus length overflows `Int`, instead of silently ignoring the call.
- `vtfx-session`: On a focus loss, input that the IME had not finished sending reaches the host before the focus-out report (mode 1004), not after it.
- `vtfx-session`: A mouse press that is not reported to the host, because the host did not ask for it or the encoding cannot express its position, no longer commits the composing text and sends it to the host.
- `vtfx-session`: When a mouse press, a focus loss, or host output that moves the cursor to another line sends the composing text to the host, displays now treat it as user input (they stop drawing the composing text, drop the selection, and leave the scrollback) instead of waiting for the next edit. Switching `directInput` alone no longer counts as user input.
- `vtfx-session`: `TerminalSessionListener` is told of changes to the sticky modifiers and the title only on the thread that made the change, and only when something changed.

### Security

- `vtfx-gate`: Copying the user's selection to the clipboard now drops control characters other than tab, line feed, and carriage return, and bidirectional formatting characters, which OSC 52 writes from the host already may not contain.
- `vtfx-gate`: Line breaks now reach the host only as Enter or inside a paste: the gate keeps the clipboard text of the user's paste to itself and sends it as one paste, and refuses typed text that contains a line break. The bytes sent for typing and pasting do not change.

## 0.1.0 - 2026-10-23

The first release.
