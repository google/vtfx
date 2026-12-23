# Terminal emulation

This document describes how `vtfx-core` interprets host output, as it is now: the references it follows, the supported and unsupported control functions, the recommended `TERM`, character widths, attributes, images, and the resource limits. The reasons are in the decisions linked from each section. Where the module sits in the whole is in section 3.1 of [architecture.md](architecture.md), and how the emulation is tested is in [testing.md](testing.md).

## 1. References

The references are divided into layers. Layers with smaller numbers take precedence. When the interpretation of a reference is unclear, vtfx matches the behavior of Thomas Dickey's xterm ([decisions/0079](../decisions/0079-emulation-scope.md)).

| Layer | Target | Reference |
|---|---|---|
| 1. Syntax | Rules for splitting host output into sequences | ECMA-48, and Paul Williams's DEC ANSI parser state machine (vt100.net/emu/dec_ansi_parser), with the deviations in section 2 |
| 2. Meaning of features from DEC | Cursor movement, margins, the pending state of end-of-line wrapping, origin mode, and so on | DEC STD 070, supplemented by manuals such as the VT510's |
| 3. xterm extensions | SGR 256 colors and truecolor, the alternate screen (1049), bracketed paste (2004), SGR mouse (1006), focus events (1004), OSC 52 | xterm ctlseqs |
| 4. Individual extensions | Synchronized output (2026), OSC 8 hyperlinks, underline styles and colors, the kitty graphics protocol | Their own specifications (Contour's specification of synchronized output, Egmont Koblinger's OSC 8 specification, the kitty documentation) |

The lower bound of the supported scope is the features of the terminfo entry `xterm-256color` (section 6). Deviations from the references are in sections 2 and 5, and their reasons in the decisions linked there.

## 2. Parsing

`Parser` applies Williams's state machine to code points after UTF-8 decoding ([decisions/0079](../decisions/0079-emulation-scope.md)), with these deviations:

| Item | State machine | vtfx |
|---|---|---|
| C1 control characters (U+0080–U+009F) | Executed as control functions | Ignored (neither displayed nor executed) |
| `:` in parameters | Invalidates the sequence | Separates subparameters (SGR `38:2::R:G:B`, `4:3`) |
| OSC terminator | ST only | ST or BEL |
| Aborting strings with CAN or SUB | Dispatches OSC and DCS, then aborts | Discards the string |
| Three or more intermediate characters | Not specified | The sequence is ignored |
| A character beyond ASCII where an escape or control sequence expects its final byte (also in an ignored control sequence and in the introducer of DCS) | Not specified (the state machine reads bytes) | Ends the sequence without dispatching it; the character goes with the sequence and is not printed |

- Malformed UTF-8 is replaced with U+FFFD following section 3.9 of the Unicode Standard (maximal subpart) and the WHATWG Encoding standard. A malformed byte does not take the correct bytes after it along.
- OSC, DCS, and APC strings are collected up to `TerminalLimits.maxStringLength` UTF-16 units; a longer string is discarded whole (section 10). APC is ended only by ST, not BEL, and the control characters in it are dropped. SOS and PM strings are ignored.
- Parameters are clamped to 65535, and those after the 32nd are dropped (section 10).
- Unrecognized control functions are ignored rather than treated as errors.
- Every state handles every input in constant time, so the parser always makes progress.

## 3. Supported control functions

`Emulator` implements the following ([decisions/0079](../decisions/0079-emulation-scope.md)).

| Category | Supported | Tests |
|---|---|---|
| C0 control characters | BEL, BS, HT, LF, VT, FF, CR, SO, SI, CAN, SUB | `spec/core`, `TerminalTest`, `EmulationCoverageTest` |
| ESC | DECSC, DECRC, IND, NEL, HTS, RI, RIS, DECKPAM, DECKPNM, DECALN, DECID, character set designation (ASCII, DEC Special Graphics, UK into G0–G3; SO and SI select G1 and G0) | Same as above |
| Cursor | CUU, CUD, CUF, CUB, CNL, CPL, CHA, HPA, HPR, CUP, HVP, VPA, VPR, CHT, CBT, TBC | `spec/core` |
| Erasing and editing | ED (0–3), EL, DECSED, DECSEL (selective erase is a normal erase), ECH, ICH, DCH, IL, DL, REP | `spec/core`, `TerminalTest` |
| Scrolling | DECSTBM, SU, SD, the scrollback (main screen only, saved on scrolling from the top edge; ED 3 and `TerminalSession.clearScrollback` clear it) | `spec/core`, `TerminalTest` |
| SGR | 0–9, 21–25, 27–29, 30–49, 53, 55, 58, 59, 90–97, 100–107. 256 colors and truecolor (both the `;` and `:` forms). Underline styles (4:0–4:5) and the underline color (58, 59; section 8) | `TerminalTest` |
| ANSI modes | IRM (4), LNM (20) | `spec/core`, `TerminalTest` |
| DEC modes | 1, 5, 6, 7, 9, 12, 25, 47, 66, 1000, 1002, 1003, 1004, 1005, 1006, 1007, 1015, 1047, 1048, 1049, 2004, 2026 | `TerminalTest`, `EmulationCoverageTest`, `spec/core` |
| Resets | DECSTR, RIS. RIS keeps the scrollback, the title, and the saved titles, as xterm does | `TerminalTest`, `EmulationCoverageTest` |
| Cursor shape | DECSCUSR (0–6) | `EmulationCoverageTest`, screenshots |
| Queries | DA1, DECID, DA2, DSR 5, DSR 6, DECXCPR, DECRQM (ANSI and DEC modes), DECRQSS (`m`, `r`, ` q`), XTVERSION, the flags of the kitty keyboard protocol (`CSI ? u`), the support of the Program Status Protocol (`?` of OSC 7501, if turned on), XTWINOPS 14 (with 0 or 2) and 16 (sizes in pixels, section 9), XTWINOPS 18, `?` of OSC 4, 10, 11, and 12 | `EmulationCoverageTest`, `GraphicsTest`, the gate's `RepliesAndMouseTest`, `AttackTest` |
| OSC | 0, 2 (title), 8 (hyperlinks), 52 (clipboard; the policy is in section 4.1 of [gate-policy.md](gate-policy.md)) | `EmulationCoverageTest`, `AttackTest` |
| Colors | Setting the indexed colors (OSC 4), the default foreground and background (OSC 10, 11), and the cursor color (OSC 12), and resetting them (OSC 104, 110–112), section 12 | `EmulationCoverageTest.HostColorSettings`, `LineCacheTest`, the gate's `RepliesAndMouseTest` |
| Images | The kitty graphics protocol (APC `G`), section 9 | `GraphicsTest`, `GraphicsRecordingTest`, `ResourceExhaustionTest`, the gate's `RepliesAndMouseTest` and `AttackTest`, screenshots |
| Program status | The Program Status Protocol (OSC 7501), and `A` of OSC 133, which ends what programs were doing; section 13. Off unless the app turns it on | `ProgramStatusTest` |
| Title stack | 0 and 2 of XTWINOPS 22 (save) and 23 (restore). Only titles are pushed. The limit on the depth is in section 10 | `EmulationCoverageTest.SavedTitles` |
| Mouse | Tracking (9, 1000, 1002, 1003) and encodings (default, 1005, 1006, 1015). The gate assembles the reports (`HostWriter.sendMouse`); touch and pointer input are mapped to them as in [decisions/0085](../decisions/0085-compose-interaction.md) | `RepliesAndMouseTest` |
| Keyboard | The kitty keyboard protocol: `CSI = flags ; mode u`, `CSI > flags u`, `CSI < n u`, and `CSI ? u`, with a stack of flags for each screen. Only flags 1 (disambiguate escape codes) and 4 (report alternate keys) are kept and acted on: the stacks drop the other flags, so the query reports only what vtfx does. As in kitty, an omitted mode of `CSI =` is 1 and an omitted count of `CSI <` is 1, while 0 sets nothing and pops nothing; a full stack drops its oldest entry (section 10); RIS and DECSTR empty both stacks. The gate encodes the keys (section 2 of [gate-policy.md](gate-policy.md), [decisions/0083](../decisions/0083-gate.md)) | `EmulationCoverageTest.KeyboardFlags`, the gate's `KeyEncoderTest` |
| Synchronized output | 2026. While it is set, drawing is held back, and drawing happens when it is reset. If it is not reset within 200 ms of the first output held back, drawing happens even if output continues (`TerminalDisplay` in `vtfx-compose`) | `TerminalSessionTest`, `TerminalDisplayTest` |

The replies to queries are built by `vtfx-gate` from the state, never from the request (section 3 of [gate-policy.md](gate-policy.md)).

## 4. Not supported

| Feature | Handling |
|---|---|
| Left and right margins (DECLRMM 69, DECSLRM) | Ignored; DECRQM reports DECLRMM as reset |
| 132-column mode (DECCOLM 3) | Ignored; DECRQM reports reset. The terminal size is determined by the display size |
| Reports of the title and icon name (XTWINOPS 20, 21) | Not answered |
| Icon name (OSC 1), a title stack index (the third parameter of XTWINOPS 22, 23), and 1 of XTWINOPS 22, 23 (icon name only) | Ignored; requests with a third parameter are ignored as a whole |
| Checksums of the screen contents (DECRQCRA) | Not answered. The esctest harness computes them in the test code (section 11 of [testing.md](testing.md)) |
| Other colors of xterm (OSC 5, 13–19, 105–119: special, mouse pointer, Tektronix, and highlight colors), X11 color names | Ignored (section 12) |
| Protection attribute for selective erase (DECSCA) | Ignored. DECSED and DECSEL are normal erases |
| Drawing blinking characters (SGR 5, 6) | The model keeps the attribute, but the display does not blink the text. The cursor blinks when the host asks for it (DECSCUSR, mode 12; [decisions/0085](../decisions/0085-compose-interaction.md)) |
| Printing (MC), sounds other than the bell, image protocols other than kitty's, such as sixel | Ignored |
| C1 control characters (8-bit) | Ignored (section 2) |
| XTGETTCAP (DCS + q) | Not answered |
| Shell integration other than the start of a prompt (OSC 133 except `A`; OSC 7, 633) | Ignored |
| Rectangle editing and column operations (DECCRA, DECERA, DECFRA, DECSERA, DECIC, DECDC, DECBI, DECFI) | Ignored |
| Reverse wraparound (DECSET 45), the more(1) workaround (DECSET 41), saving and restoring DEC modes (XTSAVE, XTRESTORE) | Ignored; BS and CUB stop at the left edge |
| Conformance level (DECSCL), DSR extensions (printer, UDK, keyboard, locator, and so on) | Ignored |
| Setting the modes KAM, SRM, DECBKM, DECHEBM, DECNRCM, DECPEX, DECPFF, DECSCLM, DECCOLM, DECLRMM | Ignored. DECRQM reports them as reset, and DECHCCM and some ANSI modes as permanently reset, as xterm does |
| The mouse pointer shape (OSC 22), the cursor shape by OSC 50 (`CursorShape=`; the font in xterm), urgency hints (DECSET 1042) | Ignored |

The reasons for each are in [decisions/0079](../decisions/0079-emulation-scope.md). The esctest2 cases that fail because of these are listed with their reasons in `tools/esctest/reasons.toml`.

## 5. Deviations from the references

| Item | Reference | vtfx | Reason |
|---|---|---|---|
| OSC 52 data that is not base64 | xterm clears the selection | Ignored | [decisions/0079](../decisions/0079-emulation-scope.md) |
| Control characters in an OSC 7501 report outside its base64 | Make the pair they are in malformed, and count to the 4096 bytes | Dropped by the parser, as in any OSC, before the report is read | [decisions/0116](../decisions/0116-program-status.md) |
| REP count | No limit | Up to the number of cells on the screen | [decisions/0081](../decisions/0081-resource-limits.md) |
| OSC, DCS, and APC beyond the string limit | Not specified | The whole string is dropped | [decisions/0081](../decisions/0081-resource-limits.md) |
| 1 of XTWINOPS 22, 23 (icon name only) | Pushes an entry with only the icon name. Pop takes the top entry and fills missing values from the entries below | Does nothing, as in VTE. 0 and 2 push only the title. With usage like vim's, which saves and restores the title and the icon name separately, the resulting title is the same as in xterm | [decisions/0079](../decisions/0079-emulation-scope.md) |
| DECSCUSR 0 | Blinking block (ctlseqs) | Returns to the app's default (`TerminalSession.cursorStyle`), as in VTE, kitty, and Windows Terminal. RIS does the same. Shape and blinking are tracked apart: the app's default shape applies until the host sets DECSCUSR 1–6, and the app's default blinking applies until the host sets DECSCUSR 1–6 or mode 12 | [decisions/0079](../decisions/0079-emulation-scope.md) |
| OSC 4 pairs with an index out of range or a color that does not parse | xterm stops at the pair | The pair is skipped and the rest apply | [decisions/0096](../decisions/0096-host-colors.md) |
| Window title (OSC 0, 2) | Passed as sent | Cut to 1024 UTF-16 units, without C0 and C1 controls, DEL, U+2028, U+2029, and the bidirectional formatting characters, so that an app can show it outside the terminal | [decisions/0081](../decisions/0081-resource-limits.md) |
| CBT at a pending wrap | xterm keeps the pending wrap | Cancels it and moves to the previous tab stop, as tmux does and as the other cursor movements do | [decisions/0094](../decisions/0094-differential-testing.md) |
| Alternate scroll (mode 1007) | Off by default (`alternateScroll` resource defaults to false), and unchanged by RIS in xterm | Set by default and restored to set by RIS, as in alacritty_terminal; DECSTR leaves it unchanged, as in xterm | [decisions/0108](../decisions/0108-alternate-scroll.md) |

The deviations of the syntax are in section 2.

## 6. TERM and terminfo

vtfx has no connection to the host, so the app sets `TERM` (SSH pty-req, the environment of a PTY). The recommended values are `TERM=xterm-256color` and `COLORTERM=truecolor`. vtfx does not distribute a terminfo entry of its own ([decisions/0079](../decisions/0079-emulation-scope.md)).

The support for the features of `xterm-256color` (Debian, ncurses 6.5) is as follows.

| terminfo feature | Status |
|---|---|
| Basic movement and editing (`cup`, `csr`, `ich`, `dch`, `il`, `dl`, `ech`, `ed`, `el`, `el1`, `rep`, `indn`, `rin`, `hpa`, `vpa`, `cbt`, `tbc`, `hts`) | Supported |
| `am`, `xenl`, `bce`, `mir`, `msgr` | Supported (`xenl` is the pending wrap, `bce` is erasing with the background color) |
| Character attributes (`bold`, `dim`, `sitm`, `smul`, `blink`, `rev`, `invis`, `smso`, `sgr`, `sgr0`, `setaf`, `setab`, `colors#256`) | Supported (blinking is not drawn) |
| `smacs`, `rmacs`, `acsc` | Supported (DEC Special Graphics) |
| `smcup`, `rmcup` (1049 and the title stack) | Supported (the title stack pushes only titles, section 3) |
| `civis`, `cnorm`, `cvvis`, `Ss`, `Se` | Supported |
| `smkx`, `rmkx`, key capabilities (`kcuu1` and so on, keys with modifiers, function keys) | Supported for cursor keys, editing keys, F1–F12, and the keypad (including `kent` and the like in application mode) |
| `kmous`, `XM` (SGR mouse) | Supported |
| `BE`, `BD`, `PS`, `PE` (bracketed paste) | Supported |
| `fe`, `fd` (focus events) | Supported |
| `Ms` (OSC 52) | Supported; reading and writing are denied by default, and writing has a limit when the app allows it (section 4.1 of [gate-policy.md](gate-policy.md)) |
| `RV`, `XR`, `u6`–`u9` (queries) | Supported |
| `E3` (erasing the scrollback) | Supported |
| `flash` (toggling DECSCNM) | Supported |
| `smglr`, `smglp`, `smgrp`, `mgc` (left and right margins) | Not supported (section 4) |
| `initc`, `oc` (setting and resetting the palette) | Supported (section 12) |
| `Cs`, `Cr` (setting and resetting the cursor color) | Supported (section 12) |
| `smm`, `rmm` (meta key, 1034) | Ignored. Alt is sent as an ESC prefix |
| `mc0`, `mc4`, `mc5` (printing) | Not supported; ignored |

## 7. Unicode and character width

The policy is in [decisions/0079](../decisions/0079-emulation-scope.md).

### 7.1 Width rules

- `CharWidth` gives the width of a code point from tables generated from the Unicode Character Database 16.0.0 in `third_party/unicode` by `scripts/generate_unicode_tables.py`. The generated `UnicodeWidthTables.kt` is committed, and `scripts/check.sh` fails if it is not what the script generates ([decisions/0088](../decisions/0088-build-boundaries-and-tests.md)). The rules are those of glibc's `utf8_gen.py`:
  - Width 0: general categories Mn, Me, and Cf (except U+00AD), Hangul medial vowel and final consonant jamo (U+1160–U+11FF, U+D7B0–U+D7FF), and U+200B.
  - Width 2: East_Asian_Width W or F, including unassigned code points in the CJK ranges (the `@missing` defaults).
  - East Asian Ambiguous (East_Asian_Width A): width 1 by default, 2 with `AmbiguousWidth.Wide` (an argument of `Terminal` and `TerminalSession`). Private use characters (general category Co: U+E000–U+F8FF, U+F0000–U+FFFFD, and U+100000–U+10FFFD), which are East Asian Ambiguous too, are width 1 either way ([decisions/0099](../decisions/0099-private-use-and-built-in-glyphs.md)). Among them are the icons of Nerd Fonts and Powerline, and U+10EEEE, the placeholder of the kitty graphics protocol (section 9.7).
  - Everything else has width 1.
- To move to another Unicode version, replace the UCD files as [third_party/unicode/README.md](../../third_party/unicode/README.md) describes and run the script.

### 7.2 Grapheme clusters

- Widths are counted per code point, to match the sum of `wcwidth()` on the host. A zero-width character (combining characters, ZWJ, variation selectors) is attached to the character in the preceding cell; with nothing there, it is dropped. A cell holds at most 32 UTF-16 units, the character included (section 10).
- A sequence of emoji joined with ZWJ takes the cells of each emoji.
- A pair of regional indicators (a flag) is combined into one character two cells wide, which is the width the two indicators take anyway. They are not combined across the end of a line (with a pending wrap), in insert mode, or across different hyperlinks.
- Mode 2027 (counting a grapheme cluster as one unit) is not supported.
- Editing keeps a wide character whole. An operation that splits one (printing over, erasing, or deleting one half of it, or inserting cells at its right half) erases both halves. The half that the operation does not cover is erased as erasing leaves a cell: with the background that the operation erases with (the current one when printing over the other half), and without a hyperlink or an underline color. ICH and insert mode at its left half shift it whole, as in xterm; one pushed past the right edge by half is dropped.

### 7.3 Drawing of characters

- Some characters are drawn as shapes by `BuiltinGlyphs` in `vtfx-compose`, not with font glyphs, so that they join across cells and show without a font that has them. They take precedence over every font, the user's included, and bold does not change them; they are drawn in the color of the text, faint (SGR 2) included, as glyphs are ([decisions/0099](../decisions/0099-private-use-and-built-in-glyphs.md)). The character under a block cursor is drawn by the same code.
  - Box-drawing (U+2500–U+257F) and block elements (U+2580–U+259F), by `BoxDrawing`. Light, heavy, double, rounded-corner, diagonal, and dashed lines (drawn as solid) are drawn. Most of them are East Asian Ambiguous: when they are two cells wide (`AmbiguousWidth.Wide`), the shape fills both cells, so that lines join and run through the middle of the character.
  - Braille patterns (U+2800–U+28FF), by `Braille`: round dots on a grid of two columns and four rows that spans the cell, so that graphs keep an even spacing across cells.
  - The separators of Powerline (U+E0B0–U+E0B7) and Powerline Extra (U+E0B8–U+E0BF, U+E0D2, U+E0D4, U+E0D6, U+E0D7), by `Powerline`: triangles, inverse hard dividers, top-and-bottom trapezoids, half ellipses, and diagonals over the whole cell. Their sides on the cell's edges reach a pixel past the cell and are clipped to it, so that they fall on the pixels that the backgrounds fill wherever the row lands, and meet the backgrounds of the neighboring segments. The other icons of these fonts (U+E0A0–U+E0A3, U+E0C0–U+E0D1, U+E0D3, and U+E0D5) are pictures, and are left to fonts.
  - Symbols for legacy computing (U+1FB00–U+1FBAF except U+1FB93, and U+1FBCE–U+1FBF9), by `LegacyComputing`: sextants on a grid of two columns and three rows; smooth mosaic wedges and triangular blocks as polygons on that grid and the center of the cell; one-eighth blocks, one-third and two-thirds blocks, centered one-quarter blocks, and their combinations; medium shades, the inverse ones too, as the foreground at half alpha, as U+2592 is drawn; checker boards, a heavy horizontal fill, and diagonal fills, in patterns anchored to the cell that run on across cells; light diagonals between the corners, the middles of the edges, and the center, which join the box-drawing lines; justified half and quarter circles clipped to the cell so that adjacent halves or quarters join across rows and columns; and seven-segment digits (U+1FBF0–U+1FBF9). Rectangles are filled as box drawing fills them, and other shapes are antialiased paths that reach past the cell and are clipped to it, so that their edges on the cell boundary fall on whole pixels wherever the row lands. The unassigned U+1FB93 and U+1FBFA–U+1FBFF (in Unicode 16.0) and the pictures and miscellaneous symbols U+1FBB0–U+1FBCD are left to fonts.
  - Symbols for legacy computing supplement (U+1CC1B–U+1CC47, U+1CD00–U+1CDE5, U+1CE09–U+1CE0A, U+1CE16–U+1CE19, and U+1CE51–U+1CEAF), by `LegacyComputingSupplement`: edge-junction and double-diagonal box drawings (U+1CC1B–U+1CC20, U+1CE09–U+1CE0A, U+1CE16–U+1CE19); separated block quadrants (U+1CC21–U+1CC2F) and separated block sextants (U+1CE51–U+1CE8F), with each sub-cell inset uniformly so internal and cross-cell gaps match; twelfth and quarter circle segments (U+1CC30–U+1CC3F), drawn as stroked 4×4 and 2×2 ellipses clipped to each cell so arcs join smoothly across cells; sparse, dense, crosshatch, and speckle fill patterns (U+1CC40–U+1CC47) anchored to the cell grid; block octants (U+1CD00–U+1CDE5) on a 2×4 grid; one-sixteenth blocks (U+1CE90–U+1CE9F) on a 4×4 grid; and edge quarter blocks (U+1CEA0–U+1CEAF), which include the four single-octant blocks omitted from U+1CD00–U+1CDE5. The rest of U+1CC00–U+1CEBF is left to fonts: game sprites, ruler segments, and schematics (U+1CC00–U+1CC1A); sprites, faces, icons, chess pieces, and outlined letters and digits (U+1CC48–U+1CCF9); sprites, miscellaneous symbols, dashed and ticked lines, and large type pieces (U+1CDE6–U+1CE08, U+1CE0B–U+1CE15, U+1CE1A–U+1CE50); Smalltalk symbols (U+1CEB0–U+1CEB3); and code points unassigned in Unicode 16.0 (U+1CCFA–U+1CCFF, U+1CEB4–U+1CEBF).
  - The progress bar and spinner characters of Fira Code (U+EE00–U+EE0B, private use, adopted by Nerd Fonts), by `ProgressGlyphs`. The left end, middle, and right end segments, empty or filled, are axis-aligned rectangles on whole pixels: their outline runs unbroken across cells into one bar of square corners, the ends stand off the cell edge by a line width, and the fill is inset inside the outline by a line width. The six spinner frames are antialiased arcs of a circle as wide as the cell, clipped to the cell.
  - The branch drawing characters of the flog-symbols set (U+F5D0–U+F60D, private use), which git graph tools such as vim-flog print, by `GitBranchGlyphs`. Lines, arcs, and the branches that leave or join a line are drawn by `BoxDrawing` as the light lines and rounded corners they are made of, so that a graph joins box drawing characters. The fading lines are dashes that shorten away from the edge where the line comes in. Commits are circles, filled or hollow, centered on the lines, as wide as the cell less a line width a side, with light lines to the middles of the edges they connect to.
- CJK characters are drawn with Android's system font fallback. The glyphs of Han characters follow `TerminalStyle.localeList`, which defaults to the system locale.
- A glyph may reach beyond its cell: combining marks stacked on a character, or a glyph wider than its cell (U+FDFD, cuneiform). Within the `Terminal`, this is left as fonts draw it, except in a style whose ASCII is not monospaced (below); the `Terminal` clips its drawing to its bounds, padding included, so that what the host writes never draws over the app's UI around it.
- Runs of printable ASCII characters (U+0020–U+007E) of one cell and one style are drawn as one string, which a monospaced font places on the grid; other characters are drawn one cell at a time, from the left edge of their cells. A run is drawn as a string only in a style (regular, bold, italic, bold italic) whose printable ASCII characters all advance by the cell width, within a tolerance by which a run across the widest row (`TerminalLimits.MAX_DIMENSION` columns) drifts by less than a pixel. `TextPaints` measures each style when it is made, as the cell width is measured (over 16 copies of a character), so that this covers system, resource, and sanitized fonts, and faces of one style that differ from the regular one ([decisions/0112](../decisions/0112-proportional-fonts.md)).
- In a style whose printable ASCII is not monospaced, as in a proportional font, every character is drawn on its own, and its glyph is placed in the cells that the character takes by its advance: centered if it is not wider than them, else scaled horizontally, and not vertically, about their left edge to their width. This holds for the text of the grid, the character under a block cursor, and the composing text. Strikethrough, which is drawn with the glyph, covers the advance of each glyph rather than whole cells. Characters drawn as shapes, and the glyphs of private use characters (below), are drawn as with a monospaced font. With a monospaced font, the glyphs that come from fallback fonts are not placed this way.
- The glyphs of private use characters that are not drawn as shapes, such as the icons of Nerd Fonts, are fitted into their cells by `PrivateUseGlyphs` ([decisions/0099](../decisions/0099-private-use-and-built-in-glyphs.md)). A glyph whose ink fits its cell is drawn as the font draws it. One that does not may also take the next cell, if that cell is blank (no character or a space) and is not past the last column, and is scaled down, keeping its aspect ratio, to the width of the cells it may take and to the height of the cell. The ink is measured once per glyph and style, for the 1024 most recently drawn glyphs of each style. The glyph under a block cursor is fitted the same way.

## 8. Character attributes and decorations

The underline color, the drawing of underlines and overlines, and the cursor's text color are explained in [decisions/0079](../decisions/0079-emulation-scope.md).

### 8.1 The rendition and the cells

- The current rendition is a `Rendition`: a `CellStyle` (64 bits: two colors, the underline style, and the flags) and the underline color.
- SGR 58 takes the same forms as 38 and 48 (`58;5;N`, `58;2;R;G;B`, `58:5:N`, `58:2::R:G:B`, `58:2:R:G:B`). SGR 59 and SGR 0 reset it, and so do DECSTR and RIS. DECSC and DECRC save and restore it with the rest of the rendition.
- A line keeps the underline colors of its cells in a side array (`IntArray` of `TerminalColor` bits, 0 for none), allocated when the first color is written. A line without underline colors has no array, and a scrollback line keeps one only if a cell has a color. The array follows the cells through every edit, reflow, and the scrollback. The scrollback's memory budget counts it (section 10).
- A cell gets the underline color only while the rendition underlines, so a color left set after the underline ends takes no memory. Erased cells have no underline color. The exception is the placeholder of an image, which keeps the underline color without an underline, since it gives the placement id (section 9.7).
- `LineSnapshot.underlineColorAt(column)` exposes it; `TerminalColor.Default` means the color of the text, and placeholder cells return `TerminalColor.Default` so their internal placement-id encoding is not exposed. `contentEquals` (`@InternalVtfxApi`) compares the underlying underline color.
- DECRQSS for SGR reports it as `58;5;N` or `58;2;R;G;B`, and reports the rendition's color even if the rendition does not underline.

### 8.2 Drawing

- `TerminalRenderer` draws underlines and overlines as shapes over whole cells (`drawDecorations`). Spaces written with an underline are underlined too, as in xterm. Invisible cells (SGR 8) are not decorated. Under a focused block cursor, the decorations are drawn again over the block, in the color of the text under the cursor.
- Position and thickness come from the font (`Paint.underlinePosition` and `underlineThickness`, at least 1 px). Single is one line; double is two lines, two thicknesses apart; curly is a wave with one period per cell; dotted is dots one thickness long; dashed is one dash per cell. The patterns are anchored to the cell grid, so that runs drawn separately join. Decorations that would leave the cell are moved up.
- The underline is drawn in the cell's underline color if it has one, else in the color of the text (with faint and inverse applied). Overline and strikethrough use the color of the text.
- OSC 8 hyperlinks are underlined with a single line if the cell has no underline of its own.

### 8.3 The cursor's text color

- `TerminalColorScheme.cursorText` is the color of the text, and its decorations, under a focused block cursor. The default `null` (or `Color.Unspecified` in the Compose factory) takes the effective background color (opaque).
- In reverse video (DECSCNM) it is ignored: the cursor takes the default foreground and the text the default background.
- The host cannot set it (section 12); OSC 12 sets `cursor`, and its queries report it.

## 9. Images: the kitty graphics protocol

vtfx implements the kitty graphics protocol (kitty 0.48) with direct transmission. It is on by default, and `TerminalLimits.maxImageBytes = 0` turns it off: APC strings are then ignored and queries are not answered. The reasons are in [decisions/0080](../decisions/0080-kitty-graphics.md). The code is in the `graphics` package of `vtfx-core`, and the images that the display draws are in `TerminalSnapshot` as internal API (`@InternalVtfxApi`).

### 9.1 Scope

| Supported | Not supported |
|---|---|
| Transmission of direct data (`t=d`), in chunks (`m`) | Files, temporary files, and shared memory (`t=f`, `t`, `s`): refused with `EBADF` |
| Formats RGB, RGBA, and PNG (`f=24`, `32`, `100`), with or without zlib (`o=z`) | Animation (`a=f`, `a`, `c`): refused with `EINVAL` |
| Actions transmit, transmit and display, put, query, delete (`a=t`, `T`, `p`, `q`, `d`) | Relative placements (`P`, `Q`, `H`, `V`): the keys are ignored and the placement is placed at the cursor |
| Image ids and numbers (`i`, `I`), placement ids (`p`), source rectangles (`x`, `y`, `w`, `h`), cell offsets (`X`, `Y`), sizes in cells (`c`, `r`), z-index (`z`), cursor policy (`C`), quiet (`q`) | Usage hints (`N`): ignored |
| Every kind of deletion (`d=a` to `Z`), except of animation frames (`d=f`, `F`, which do nothing) | |
| Unicode placeholders (`U=1` and U+10EEEE) | |
| Pixel sizes: XTWINOPS 14 (the text area; also for 14;2) and 16 (a cell), and the pixel size given to the app for the host's window size | XTWINOPS 15 (the screen) and 14;1 are not answered |

### 9.2 Commands and replies

- APC strings that start with `G` are graphics commands; other APC strings are ignored.
- The control data follows kitty's parser: a key that kitty does not know, a value that is not a number where one is expected, a number beyond 32 bits, or an unknown action makes the whole command ignored without a reply.
- The payload is base64 with or without padding. Each chunk is decoded on its own, up to its first character that is not base64.
- A command other than a continuation ends a transmission that did not finish. RIS abandons it.
- A reply is sent only when the command has an image id (`i`) or number (`I`); `q=1` suppresses `OK`, and `q=2` every reply. Chunks before the last are not answered.
- A reply carries the numbers of the command (for an image number, also the id vtfx gave the new image) and one of a fixed set of statuses: `OK`, `EINVAL`, `ENOENT`, `ENODATA`, `EBADPNG`, `EFBIG`, `EBADF`, each with a constant message. No reply contains text from the host. `vtfx-gate` encodes them like the other replies (`TerminalQuery.GraphicsReply`).

### 9.3 Decoding

- PNG is decoded by `PngDecoder` in `vtfx-core`, in Kotlin. It decodes every color type, bit depth, and interlacing, and checks the size in the header against the limits before it allocates anything. Colors are taken as sRGB, ignoring color profiles and gamma.
- zlib data (`o=z`, and the image data of PNG) is inflated with `java.util.zip.Inflater`, up to the size the image needs.
- Pixels are kept decoded, 4 bytes each. The display makes a bitmap of an image when it first draws it, and keeps it for a while after the image is no longer drawn (section 9.6).

### 9.4 Storage and eviction

- Each screen has its own images and placements, so the images of the main screen stay while a program runs on the alternate screen. The memory limit counts both screens together (section 10).
- When a new image does not fit, the oldest images go first, those without placements before those with them. An image larger than the limit by itself, or larger than 64 MiB of decoded pixels whatever the limit ([decisions/0080](../decisions/0080-kitty-graphics.md)), is refused with `EFBIG`. Beyond 1024 images on a screen, the oldest goes; beyond 1024 placements, the oldest placement goes.
- An image with the id of an image of the screen replaces it, with its placements. The image replaced goes before the others are evicted for room, so that it does not make them go; an image refused with `EFBIG` replaces nothing.
- An image without an id or number goes with its last placement. Since nothing could place it, it is not kept at all when it is only transmitted (`a=t`) or its placement is refused, as kitty drops it, so that it does not make images that can still be placed go for room.
- A transmission that is still in chunks when the screen changes (entering or leaving the alternate screen) is refused with `EINVAL` when it ends.

### 9.5 Placements and the text

- A placement is anchored to the cell at the cursor, also when a wrap is pending: to the line object, so that it moves with its line when the screen scrolls, in a scrolling region too, when lines are inserted or deleted, and into the scrollback. When its line leaves the scrollback, or scrolls off the top of the screen without going to the scrollback (the alternate screen, or no scrollback), the placement moves down to the line that takes its place, as long as rows of the image are left on that line or below; the rows above are cut when it is drawn ([decisions/0080](../decisions/0080-kitty-graphics.md)). When a line is deleted without going to the scrollback otherwise (scrolling a region below the top, deleted lines), the placement goes with it. A placement deleted while its line is in the scrollback is also removed from that line, so that deleted placements do not take memory beyond the limit on placements. The rows of the image below its anchor are drawn over whatever is there.
- When the size changes, an anchor moves with the cell it is on, and a line that has only an anchor is kept as if it had content. The image is not rewrapped: it is drawn from its anchor and cut at the right edge. Placements on lines that leave the scrollback when the size changes, or the screen without a scrollback, move down as when scrolling. On the alternate screen, anchors beyond the new width go.
- Clearing the screen (ED 2) and RIS delete the placements visible on the screen; leaving the alternate screen deletes the alternate screen's images and placements. Other erasing (ED 0 and 1, EL, ECH, DCH) leaves images alone. ED 3 deletes the placements in the scrollback with it.
- The size in cells of a placement without `c` and `r` is its size in pixels (plus the cell offset) divided by the size of a cell, rounded up, taken when it is placed. The display gives the size of a cell to the session (`TerminalSession.resize`); until it does, placements take 10 × 20 pixels, and XTWINOPS 14 and 16 are not answered. Once placed, a placement keeps its size in cells, and the image is scaled with the cells if the font changes.
- Unless `C=1`, the cursor moves after a placement as in kitty: to the column after the image, on the image's last row; to the start of the next row if that column is past the right edge; scrolling the region by every row that the row is below the bottom margin, also when the image is taller than the region, so that its last row ends on the margin.

### 9.6 Drawing

- Images with a negative z-index are drawn under the text and under the backgrounds of cells, the others over the text, before the selection and the cursor.
- An image is drawn from its anchor, scaled to its size in cells, and cut at the edges of the grid.
- Each display (a session shown by a `Terminal`) keeps its own bitmaps, since each session numbers its images from 1.
- A display keeps the bitmap of an image that it no longer draws, scrolled out of view or deleted, for 60 frames, so that an image scrolled back into view is not made again; of these, it keeps at most 32 MiB, dropping the least recently drawn first (`ImageBitmaps.MAX_UNDRAWN_BYTES`), so that a host that replaces an image on every frame does not build up bitmaps beyond the limit of the core ([decisions/0080](../decisions/0080-kitty-graphics.md)). The bitmaps of the images drawn in a frame are bounded by `maxImageBytes`.

### 9.7 Unicode placeholders

- U+10EEEE is one cell wide even when East Asian Ambiguous characters are wide. The diacritics that encode its row, column, and the high byte of the image id are combining characters, kept in the cell's cluster like others.
- The table of diacritics (`PlaceholderDiacritics.kt`) is generated from `third_party/unicode` by `scripts/generate_unicode_tables.py`, by kitty's rule (general category Mn, combining class 230, without decomposition, without 19 characters that normalization can join), limited to characters of Unicode 6.0 or earlier with `DerivedAge.txt`. This gives the same 297 characters in the same order as kitty's `rowcolumn-diacritics.txt`.
- The foreground color gives the image id (8 bits for an indexed color, 24 for a direct color, and the high byte from the third diacritic); the underline color gives the placement id. Missing diacritics are inferred from the cell to the left, by the rules of the protocol.
- The display draws a placeholder cell as the part of the image that its row and column select, with the image fitted into the virtual placement's columns and rows keeping its aspect ratio, and centered in them.
- Placeholder cells are not text: `LineSnapshot.textAt` and `text()` report them as blank, so that copying, accessibility, and searching do not see private use characters, and `LineSnapshot.underlineColorAt` returns `TerminalColor.Default` rather than exposing the placement id.

### 9.8 API

- `TerminalLimits.maxImageBytes` sets the memory of the images (section 10).
- `TerminalSession.resize` takes the size of a cell in pixels, which a Compose `Terminal` passes, and `TerminalSessionListener.onResize` reports both the size in cells and the size of the text area in pixels. The app passes the pixels on to the host (SSH window-change, TIOCSWINSZ).

## 10. Resource limits

Host output is untrusted (requirement 6.1). The policy and the reasons for each limit are in [decisions/0081](../decisions/0081-resource-limits.md); the limits of images are explained in [decisions/0080](../decisions/0080-kitty-graphics.md).

### 10.1 Policy

- Memory used because of host output is bounded by the configured limits. Input beyond a limit is silently truncated or dropped, never an exception or a crash.
- Processing time is linear, with a small constant factor, in the number of input bytes. A few bytes of input do no work beyond the size of the screen.
- For notifications to the main thread caused by host output (redraws, following the scrollback, restarts of the IME's input, reports of the selection to the IME after a reset), at most one of each kind waits for the main thread. The session reports bells and titles to the app at most once per `feed`, on the thread that called it; an app that passes them to the main thread coalesces them itself ([usage.md](../usage.md)).
- Values given by the app (the screen size, `TerminalLimits`) out of range are programming errors, and `IllegalArgumentException` is thrown.

### 10.2 Limits

| Target | Limit | Setting | When exceeded |
|---|---|---|---|
| Columns, rows | 2048 | Not configurable (`TerminalLimits.MAX_DIMENSION`) | `resize` and the like throw (an error of the app) |
| Scrollback lines | 10,000 by default (at most 1,000,000) | `TerminalLimits.scrollbackLines` | The oldest lines are dropped |
| Scrollback memory | 96 bytes per line and 13 bytes per cell, for `scrollbackLines` lines of the current width, by the estimate of `Scrollback` (15.8 MiB for 10,000 lines of 120 columns) | Follows `scrollbackLines` and the width (`Scrollback.BYTES_PER_LINE`, `BYTES_PER_CELL`) | The oldest lines are dropped, even before there are `scrollbackLines` of them. The newest line is kept even if it alone is over the budget |
| Length of OSC, DCS, and APC strings | 256 Ki UTF-16 units by default (at most 16 Mi) | `TerminalLimits.maxStringLength` | The whole string is dropped (not truncated and executed) |
| Number of parameters | 32 | Not configurable (`Params.MAX_COUNT`) | The 33rd and later are dropped |
| Parameter values | 65535 | Not configurable (`ProtocolLimits.MAX_PARAMETER`) | Set to 65535 |
| Text of a cell (a character and its combining characters) | 32 UTF-16 units | Not configurable (`Line.MAX_CLUSTER_LENGTH`) | Later combining characters are dropped |
| REP (`CSI Ps b`) count | The number of cells on the screen (columns × rows). In insert mode, the cells for the characters on each row are inserted at once, so the work stays within the screen | Not configurable | The count is truncated |
| Length of OSC 8 URIs | 2083 characters (the recommendation of the OSC 8 specification) | Not configurable (`Emulator.MAX_URI_LENGTH`) | Not made a link |
| Length of OSC 8 ids | 250 UTF-16 units (as VTE limits it) | Not configurable (`Emulator.MAX_LINK_ID_LENGTH`) | Not made a link |
| Length of the window title | 1024 UTF-16 units, after removing the characters of section 5 | Not configurable (`Emulator.MAX_TITLE_LENGTH`) | Cut, without splitting a surrogate pair |
| Entries of a stack of the kitty keyboard protocol's flags | 8 per screen, as in kitty | Not configurable (`KeyboardFlagStack.MAX_DEPTH`) | The oldest entry is dropped |
| Saved titles (XTWINOPS 22) | 10, as in xterm, each no longer than the window title | Not configurable (`Emulator.MAX_SAVED_TITLES`) | The oldest are dropped |
| Statuses of programs (OSC 7501) | 256, each with up to 2048 bytes of message and 192 of title, as the protocol says; the limits of a report are in section 13 | Not configurable (`ProgramStatusTable.MAX_RECORDS`, `ProgramStatusReport`) | The status updated least recently is dropped; a report over a limit is discarded whole |
| Hyperlinks held at once | 4096 | Not configurable (`Emulator.MAX_HYPERLINKS`) | Links not referenced by any cell are dropped, and if that is still not enough, the new link is not attached. The search for referenced links (every cell of the screens and the scrollback) happens at most once per 2048 requests for new links; if the table is full in between, new links are not attached |
| Pixels of the images of the kitty graphics protocol | 32 MiB of decoded pixels (4 bytes each) by default, for both screens together (at most 1 GiB; 0 turns the protocol off) | `TerminalLimits.maxImageBytes` | The oldest images are dropped, those without placements first. An image larger than the limit by itself is refused with `EFBIG` |
| Data of a transmission in progress | `maxImageBytes` of decoded base64 | Follows `maxImageBytes` | Refused with `EFBIG` when it ends |
| Width and height of an image | 10000 pixels each (as kitty) | Not configurable (`Graphics.MAX_SIDE`) | Refused with `EFBIG` before anything is allocated |
| Pixels of one image | 64 MiB of decoded pixels (16,777,216 pixels), or `maxImageBytes` if smaller, below the size of a bitmap that Android refuses to draw ([decisions/0080](../decisions/0080-kitty-graphics.md)) | Not configurable (`Graphics.MAX_BYTES_PER_IMAGE`) | Refused with `EFBIG` before the pixels are allocated |
| Images, placements | 1024 of each per screen | Not configurable (`Graphics.MAX_IMAGES`, `MAX_PLACEMENTS`) | The oldest are dropped |
| Columns and rows of a placement, and the width and height of the area it is drawn in | `TerminalLimits.MAX_DIMENSION` cells | Not configurable | Clamped, also a side computed from the image's aspect ratio when only `c` or `r` is given |
| Bitmaps of images that a display no longer draws | 32 MiB per display, each for 60 frames | Not configurable (`ImageBitmaps.MAX_UNDRAWN_BYTES`, `KEEP_FRAMES` in `vtfx-compose`) | The least recently drawn are dropped (section 9.6) |

- String lengths are counted in UTF-16 units, which bound the memory of the held strings directly.
- Commands of the graphics protocol that look at every placement (deletions by position, clearing the screen) do work up to 1024 placements for a few bytes of output.
- Placing an image taller than the scrolling region scrolls it by every row of the image past the bottom margin (section 9.5), up to 2048 rows (`TerminalLimits.MAX_DIMENSION`, the most rows of a placement) for a few bytes of output, each of which can push a line into the scrollback.
- Decoding an image takes memory beyond its pixels until the command ends: the data of the transmission (up to `maxImageBytes`), the data inflated from `o=z` (up to the same), and for PNG the inflated image data, up to 8 bytes per pixel (16-bit RGBA) and a byte per row, about twice the pixels of the image and so at most about 128 MiB (`Graphics.MAX_BYTES_PER_IMAGE`). The images already kept stay meanwhile.
- Resolving the Unicode placeholders of a snapshot looks up the virtual placement of each cell in a table made once per image, so the work is linear in the cells and the placements, not their product.
- The tests of the limits are listed in section 12 of [testing.md](testing.md).

## 11. Verification

- The spec tests in `spec/core` (section 3 of [testing.md](testing.md)), the proposed specs in `spec-proposals/core` (`ProposedSpecTest`, section 2 of [testing.md](testing.md)), and the unit tests named in section 3 check the behavior. `EmulationCoverageTest` groups tests by the features of section 3.
- esctest2 runs against vtfx for reports, not as a gate (section 11 of [testing.md](testing.md)). The reasons for failing cases are in `tools/esctest/reasons.toml`.
- Differential testing against `alacritty_terminal` runs for reports, not as a gate (section 15 of [testing.md](testing.md)). The reasons for differing cases are in `tools/alacritty-diff/reasons.toml`.
- The output of real programs is recorded and replayed (section 10 of [testing.md](testing.md)).

## 12. Colors set by the host

The host may set colors that win over the app's `TerminalColorScheme` on `TerminalSession` ([decisions/0096](../decisions/0096-host-colors.md), [decisions/0114](../decisions/0114-terminal-appearance-in-the-session.md)).

- OSC 4 takes pairs of an index (0 to 255) and a color or `?`. OSC 10, 11, and 12 take colors or `?` separated by `;`, for the default foreground, background, and cursor color from their own on, as in xterm: `OSC 10 ; fg ; bg ST` sets both. An empty field skips a color, and colors past the cursor's are ignored.
- A color is `rgb:R/G/B`, with 1 to 4 hexadecimal digits for each component, scaled to its range (`rgb:f/80/abc` is `#ff80ab`), or `#RGB`, `#RRGGBB`, `#RRRGGGBBB`, or `#RRRRGGGGBBBB`, whose digits are the high bits of each component (`#abc` is `#a0b0c0`), as XParseColor reads them. The prefix `rgb:` and the digits are read in either case. Colors are kept with 8 bits per component. Any other color, including X11 color names, is ignored, and a pair of OSC 4 with one is skipped.
- A query (`?`) reports the color the host set before it, in the same OSC too, or else the session's `TerminalColorScheme` (resolved in `vtfx-core` under the session lock, including xterm's fixed colors 16 to 255; section 3 of [gate-policy.md](gate-policy.md)). Headless sessions therefore answer color queries without a display.
- OSC 104 resets the indexed colors listed, separated by `;`, up to the first item that is not a number; without a list, every indexed color. OSC 110, 111, and 112 reset the default foreground, background, and cursor color, ignoring their arguments.
- DECSTR and RIS reset the indexed colors, but not the default and cursor colors, as xterm's reset does.
- The core keeps both layers: `TerminalColorScheme` (`TerminalSnapshot.defaultColors`) and `HostColors` (`@InternalVtfxApi`, exposed by `TerminalSnapshot.hostColors`). The display draws the cells and the padding with them (`DisplayColors` in `vtfx-compose`): the indexed colors, the default colors, which reverse video (DECSCNM) swaps, and the cursor. The selection, the search matches, and the text under the cursor (section 8.3) are not set by the host.
- The state is a fixed 259 colors. A change makes the display draw every line again, as a change of the size or of reverse video does.

## 13. The status of programs

With `acceptsProgramStatuses`, the core keeps what programs report with the [Program Status Protocol](https://www.superlogical.com/rex/docs/build/program-status) (OSC 7501, revision 0.4), such as that they wait for the user ([decisions/0116](../decisions/0116-program-status.md)). Without it, OSC 7501 and OSC 133 are ignored.

- `ProgramStatusReport` checks a report against the grammar and the limits of the protocol before anything is stored: 4096 bytes for the whole sequence, 16 for a key, 32 for `app`, 128 in 8 levels of 32 for `id`, 2732 of base64 and 2048 decoded for `msg`, and 256 and 192 for `title`. The lengths of keys and of values as sent are checked for every pair, even one that a later pair with its key replaces; only the last value of `msg` and `title` is decoded and checked further. The length of the sequence counts ESC `\` as its end even if BEL ended it.
- Text that is not base64 of valid UTF-8, or that has a control character, discards the report. From the rest, line separators, bidirectional controls, and other invisible characters are removed, except ZWJ, ZWNJ, and the variation selectors.
- `ProgramStatusTable` keeps one record per id. A report replaces its record completely; `clear` removes a record and those beneath it. A report that repeats the record is not a change, and keeps its `revision`.
- OSC 133 `A`, the start of a shell prompt, removes the `working` and `blocked` records, and RIS removes all of them. DECSTR and the alternate screen do not touch them. vtfx does not know when the process on the host ends: the app stops showing `working` and `blocked` then.
- `progress` is not kept.
- `OSC 7501 ; ? ST` is answered with the same sequence (section 3 of [gate-policy.md](gate-policy.md)), which claims the states and kinds of the first revision of the protocol.
