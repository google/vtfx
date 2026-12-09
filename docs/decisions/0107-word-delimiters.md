# Word delimiters in selection

- Status: Provisional
- Date: 2026-12-09
- Related: section 4 of [compose-input.md](../design/compose-input.md), topic 8 of [0079](0079-emulation-scope.md), [0085](0085-compose-interaction.md), [terminal-comparison-2026-10.md](../research/terminal-comparison-2026-10.md)

## Background

Topic 8 of [0079](0079-emulation-scope.md) decided that word selection should stop at punctuation delimiters instead of taking every run of non-blank characters, so that a double click or long press on `"foo/bar.txt"` or `(https://example.com)` does not take the surrounding quotes or parentheses. The delimiter set, whether apps can change it, and how pressing on a delimiter behaves were left to a decision of their own.

## Decision

Word selection in `vtfx-compose` (`TerminalSelection.word`, also used by dragging and Shift+click extension by words) uses a fixed built-in set of word delimiters, with no public API or app setting. The resulting behavior and full character list are in section 4 of [compose-input.md](../design/compose-input.md).

**Why a fixed built-in set.** Most apps do not need per-app delimiter configuration, and users expect double click and long press to select paths, URLs, and quoted text consistently across apps. Keeping the set internal avoids committing to public API surface and configuration syntax before concrete demand exists.

**Why each group is in the set.**
- **ASCII quotes, brackets, and clause separators** (`"` `'` `` ` `` `(` `)` `[` `]` `{` `}` `<` `>` `|` `,` `;`): the characters that wrap or separate tokens in shell commands, logs, code, JSON, and Markdown (`"foo/bar.txt"`, `(https://example.com)`, `[key]`, `cmd1|cmd2`, `cmd1;cmd2`). Characters that routinely appear inside paths, URLs, flags, identifiers, and addresses (`/` `.` `-` `_` `~` `:` `?` `&` `=` `%` `+` `#` `@` `!` `\` `$` `*` `^`) stay inside words so those tokens stay whole.
- **Vertical box-drawing dividers** (`│` U+2502, `┃` U+2503, `║` U+2551): tmux (`pane-border-lines` single, heavy, and double), vim vertical splits, and TUI tables draw vertical rules directly against text without spaces; treating them as delimiters stops a word in one pane or column from running into the next.
- **Common CJK punctuation and paired brackets** (`、` U+3001, `。` U+3002, `〈〉《》「」『』【】` U+3008–U+3011, `（）` U+FF08/U+FF09, `，` U+FF0C, `：` U+FF1A, `；` U+FF1B): CJK prose does not separate punctuation or brackets with spaces, so without these delimiters selecting a token inside `「...」`, `《...》`, or `（...）` or adjacent to `、` or `。` would select the surrounding text as well. Unlike ASCII `:`, which occurs inside URLs, `host:port`, `file:line`, and IPv6 addresses, fullwidth `：` (U+FF1A) never occurs in those tokens and routinely precedes them with no space (`URL：https://example.com`), so `：` is a delimiter.
- **Blanks and concealed cells** remain word boundaries as before, and both halves of a wide character share the same boundary status so a wide delimiter or blank ends a word on both sides.

**Pressing on a delimiter.** A double click or long press on a delimiter selects that single character alone (both halves if it is wide), consistent with how pressing on a blank cell selects that single cell (both halves if wide). Extending a word selection by dragging or Shift+click calls the same `TerminalSelection.word` definition, so moving across adjacent delimiters (such as `((foo))`) steps one delimiter at a time.

## Alternatives considered

- **A configurable set** (an option on `Terminal` or `TerminalStyle`): adds public API whose semantics must be kept stable, for a knob most apps do not expose. Can still be added later without breaking callers if demand appears.
- **Alacritty's `semantic_escape_chars`** (`,│`|:"' ()[]{}<>\t`): uses a delimiter denylist, as vtfx does, but includes `:` (splitting URLs, `host:port`, `file:line`, and IPv6 addresses), omits `;`, omits CJK punctuation and brackets, and omits heavy and double vertical box-drawing dividers (`┃`, `║`).
- **kitty's `select_by_word_characters`** (Unicode alphanumerics plus `@-./_~?&=%+#`): uses an allowlist on top of Unicode alphanumerics rather than a denylist. It excludes `:`, `!`, `\`, `$`, `*`, and `^` (splitting URLs, Windows paths, shell variables, and globs), and breaks on any other non-alphanumeric symbol not listed.
- **GNOME Terminal / VTE's `word-char-exceptions`** (Unicode alphanumerics plus a configurable exception list, with VTE's built-in default such as `-./?%&#_=+@~` when unset): also an allowlist, with the same trade-off of splitting tokens on characters like `:` or `\` and requiring every non-alphanumeric word character to be enumerated rather than only structural boundaries.
- **Selecting a run of consecutive delimiters on press**: breaks consistency with pressing on a blank cell (which selects one cell), and causes dragging from a word across adjacent brackets or quotes (`((foo))`, `"(foo)"`) to jump over the whole run instead of stepping one delimiter at a time.

## Impact of reversing

- To adjust the fixed set or return to blanks-only words: update `isWordBoundary` and `isWordDelimiter` in `TerminalSelection` (`vtfx-compose`), `TerminalSelectionTest`, and section 4 of [compose-input.md](../design/compose-input.md). No public API changes are involved.
- To make the set configurable: add a parameter to `Terminal` or `TerminalStyle`, thread it through `TerminalSelection.word` and `extendedTo`, and update [compose-input.md](../design/compose-input.md) and [usage.md](../usage.md).
