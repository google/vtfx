# Drawing of fonts whose ASCII is not monospaced

- Status: Provisional
- Date: 2026-12-14
- Related: Requirements 5.2 and 6.5 of [REQUIREMENTS.md](../REQUIREMENTS.md), section 7.3 of [emulation.md](../design/emulation.md), section 7 of [fonts.md](../design/fonts.md), [usage.md](../usage.md), [0084](0084-session-and-threads.md), [0086](0086-fonts.md), [0089](0089-performance.md), [0099](0099-private-use-and-built-in-glyphs.md), [proportional-font-performance-2026-12.md](../research/proportional-font-performance-2026-12.md)

## Background

`TerminalStyle.font` takes any font: a system family by name (`TerminalFont.System("sans-serif")`), a font in the app's resources, or a font that the user imported, which `SanitizedFont.widthClass` reports as `Proportional` without rejecting it ([0086](0086-fonts.md)). The cell width is the advance of `M`, averaged over 16 copies (`CellMetrics.measure`). `TerminalRenderer` draws a run of printable ASCII cells of one style as one string with one `Canvas.drawText` call, which places each glyph after the previous one by the glyph's own advance. Other characters are drawn one at a time from the left edge of their cells. Drawing with `Canvas.drawText` rather than laying out text, and sharing the strings of ASCII cells in runs, are among the optimizations that brought full-screen updates within the rendering targets of [0089](0089-performance.md) ([performance-2026-10.md](../research/performance-2026-10.md)).

With a monospaced font the glyphs of a run land on the grid. With a proportional one they drift: narrow letters such as `i` and `l` pull the rest of the run to the left, letters wider than `M` push it to the right, and the drift resets only where the run ends. The cursor, the selection, underlines, backgrounds, and the cells that the host addresses stay on the grid, so they no longer cover the characters they belong to. A tap or a selection then picks characters other than the ones under the finger. The documentation asks for a monospaced font, but nothing stops an app or a user from choosing another one.

Other terminals were compared. Konsole measures the cell from `M` and draws every character at its own column. ConnectBot's terminal library measures from `M`, draws each cell's text at its column, and compresses horizontally only the glyphs whose advance is wider than their cells. Termux measures from `X` and scales each glyph whose advance differs from its cells, narrower or wider, horizontally to fit them. xterm.js's DOM renderer measures from `W` and sets a `letter-spacing` per glyph that brings the next one back to its column. kitty measures the widest printable ASCII glyph. Windows Terminal's settings warn when a proportional font is selected. Of those, only Konsole's optional word mode draws runs by their natural advances, as vtfx does.

## 1. Runs are drawn as strings only for styles whose ASCII is monospaced

When `TextPaints` is made, it measures, for each of its four paints (regular, bold, italic, bold italic), the advance of every printable ASCII character (U+0020–U+007E) the way the cell width is measured. A style whose characters all have the cell width, within a tolerance small enough that a run across the widest row drifts by less than a pixel, keeps drawing runs as strings, as now. A style with any other advance draws every cell on its own, as topic 2 describes. The measurement is made once per `TextPaints`, which `Terminal` makes again only when the style, the density, or the typefaces change.

**Why.** Measuring the paints covers every source of fonts: `widthClass` exists only for sanitized fonts, while system and resource fonts can be proportional too, and a sanitized font's bold or italic face can have advances that its regular face does not. Deciding per style keeps the run drawing for every style that lands on the grid. Monospaced fonts, which the documentation asks for and the rendering targets of [0089](0089-performance.md) are measured with, are drawn as before, so their speed and their screenshots do not change, except for a face whose advances do not match the cell after all. The italic that the platform synthesizes for the system's `monospace`, by skewing the regular face, is one in Robolectric's native graphics: at a text size of 28 px, its advances are 16.8125 px, while those of the regular and bold faces, which are hinted, are rounded to 17 px. Its runs drifted by a pixel every five or six characters, and are now drawn cell by cell, which moves the glyphs of italic text in the screenshots by a fraction of a pixel onto the grid. 95 characters times four paints is a small cost, paid only on the changes that already measure the cell again.

**Alternatives considered.**
- **Draw every cell on its own with every font**: one rule for every font, but it gives up the run drawing that keeps full-screen updates within the targets, for fonts that do not need it.
- **Decide from `SanitizedFont.widthClass`**: covers only sanitized fonts, and only their regular face.
- **Reject fonts that are not monospaced**: a system family is resolved by name at drawing time, and its advances are known only then; a user who imports a font that is almost monospaced (a few wider glyphs) would get nothing. The compared terminals warn at most, and `widthClass` already lets an app warn.

**Impact of reversing.** Remove the measurement from `TextPaints` and its use in `TerminalRenderer.isGridAligned`, and the tests of the measurement.

## 2. Glyphs drawn on their own in such a style are fitted to their cells by their advance

In a style of topic 1 that draws every cell on its own, the glyph of a cell is placed in the cells that the character takes (one, or two if wide) by its advance. A glyph whose advance is not wider than its cells is centered in them. A wider one is scaled horizontally, and not vertically, about the left edge of its cells to their width. This holds for the text of the grid, the character under a block cursor, and the cells of the composing text of the IME. Characters drawn as shapes ([0099](0099-private-use-and-built-in-glyphs.md)) are drawn as now, and the glyphs of private use characters keep being fitted by `PrivateUseGlyphs`, which keeps their aspect ratio.

**Why.** Centering spaces narrow letters evenly, rather than leaving the gap of a narrow letter after it, and keeps every glyph inside its cells. The cell is the width of `M`, so few letters are wider (`W`, `m`, `@`); compressing them horizontally keeps their baseline and height the same as their neighbors', which scaling both ways, as `PrivateUseGlyphs` does for icons, would not. The advance, rather than the ink, is what the font spaces its letters by, so an italic glyph's overhang and stacked combining marks do not shrink a glyph. Stretching narrow glyphs, as Termux does, would distort most of the letters of a proportional font, `i` and `l` the most.

**Alternatives considered.**
- **Leave glyphs at the left edge of their cells**, as Konsole does: simpler, but leaves the space of every narrow letter after it, so a word looks broken where a narrow letter is.
- **Scale every glyph to its cells, narrower and wider**, as Termux does: every glyph fills its cells, but most glyphs are distorted.
- **Clip glyphs to their cells**: cuts off part of every wider letter.
- **Keep the run drawing and position each glyph at its column** with `TextRunShaper` and `Canvas.drawGlyphs`, as ConnectBot's library does: keeps the speed of runs, but needs API 31 while vtfx supports API 29, so it would be a second path beside the per-cell one, for fonts that the documentation advises against. It remains an option if the per-cell drawing turns out too slow.
- **Fit the glyphs that monospaced fonts leave to fallback fonts in the same way**: would also center CJK glyphs from a fallback font of another width. It changes the drawing of the fonts that vtfx is meant for, the glyphs that section 7.3 of [emulation.md](../design/emulation.md) leaves to reach beyond their cells (U+FDFD), and many screenshots, so it is a decision of its own.

**Impact of reversing.** Remove the placement from `TerminalRenderer.drawCell` and from the drawing of the composing text, and the screenshot test of a proportional font.

## 3. The cost with a proportional font is measured, not targeted

The rendering targets of [0089](0089-performance.md) stay as they are, measured with the default font. When this is implemented, the drawing time of the rendering benchmark with a proportional system font is measured once on a device and recorded in [research/](../research/).

**Why.** Drawing every cell on its own costs more `drawText` calls per changed row; the line cache still keeps rows that did not change from being drawn again. Proportional fonts are a fallback for a choice that the documentation advises against, and a target for them would ask for optimizing a path that apps are not meant to take. A measurement shows whether that path is too slow to use, which would call for the alternative of `drawGlyphs` in topic 2. The measurement on a device at 120 Hz ([proportional-font-performance-2026-12.md](../research/proportional-font-performance-2026-12.md)) dropped no frames, though most frames of a flood of output took longer than the refresh interval; the user decided on 2026-12-14 to keep the per-cell drawing.

**Impact of reversing.** None in the code; a target would add a scene to the rendering benchmark and to section 5 of [device-checks.md](../device-checks.md).
