# AltGr on hardware keyboards

- Status: Provisional
- Date: 2026-12-01
- Related: Requirement 5.3, section 7.1 of [compose-input.md](../design/compose-input.md), section 2.2 of [gate-policy.md](../design/gate-policy.md), section 6.3 of [ime-contract.md](../design/ime-contract.md), section 3.2 of [device-checks.md](../device-checks.md), [0083](0083-gate.md), [0104](0104-dead-keys.md)

## Background

On hardware keyboard layouts with AltGr (such as German and French), the right Alt key (`KeyEvent.META_ALT_RIGHT_ON`) types third- and fourth-level characters (such as `@`, `{`, `€`) and dead keys (such as dead tilde on French `AltGr+2`). Previously, `KeyEventHandler` removed every Alt bit before calling `KeyEvent.getUnicodeChar` and sent Alt as a modifier, so when the IME did not consume the key, German `AltGr+Q` sent `ESC q` instead of `@` and French `AltGr+2` sent `ESC é` instead of a dead tilde.

Two choices had to be made: when right Alt is treated as AltGr (including combinations with Ctrl, Meta, left Alt, and dead keys), and what the kitty keyboard protocol reports for an AltGr character.

## 1. Right Alt as AltGr without Ctrl, Meta, or left Alt

When `KeyEvent.META_ALT_RIGHT_ON` is set without `KeyEvent.META_ALT_LEFT_ON`, Ctrl, or Meta, `KeyEventHandler` queries `KeyEvent.getUnicodeChar` with right Alt kept alongside Shift and Caps Lock (`META_ALT_ON | META_ALT_RIGHT_ON`). If that produces a non-zero character or combining accent that differs from the lookup with Alt removed, that result is taken without the `Alt` modifier (and if it is a combining accent, it enters dead-key composition, [0104](0104-dead-keys.md)). Otherwise — when the key has no distinct AltGr character, or when left Alt, Ctrl, or Meta is held — right Alt stays a regular `Alt` modifier. Left Alt is always a modifier, and `Ctrl+Alt` is never treated as AltGr (section 7.1 of [compose-input.md](../design/compose-input.md)).

**Why.** Android's physical keyboard character maps define third- and fourth-level characters on `ralt` / `ralt+shift` (`META_ALT_RIGHT_ON`), not on Windows-style `ctrl+alt`. Comparing against the character without Alt lets AltGr type `@`, `{`, `€`, and AltGr dead keys on European layouts — matching xterm and Android's text fields — while keeping right-Alt shortcuts working on US layouts and on keys with no AltGr mapping. Restricting AltGr to presses without Ctrl, Meta, or left Alt keeps `Ctrl+Alt`, `Meta+Alt`, and `LeftAlt+RightAlt` unambiguous and avoids reconciling AltGr characters with hardware Ctrl encoding; users can still combine `TerminalSession.stickyModifiers` with AltGr keys.

**Alternatives considered.**
- **Apply AltGr even when Ctrl or Meta is held**: would allow hardware `Ctrl+AltGr` chords (such as `Ctrl+[` on a German layout), but would shadow `Ctrl+Alt` shortcuts on AltGr keys and make the kitty protocol's unshifted key ambiguous between the base key and the AltGr character.
- **Treat Windows-style `Ctrl+Alt` as AltGr**: Android's key character maps do not map `ctrl+alt` to AltGr characters, and doing so would break `Ctrl+Alt` shortcuts on every layout.
- **Always consume right Alt as AltGr even when the character does not change**: breaks right-Alt shortcuts (`ESC q`, etc.) on US keyboards and on keys without an AltGr entry.

**Impact of reversing.** Change `resolveCharacter` in `KeyEventHandler`, update section 7.1 of [compose-input.md](../design/compose-input.md), and update the AltGr tests in `KeyEventHandlerTest`.

## 2. Kitty keyboard protocol for AltGr characters

An AltGr-produced character is sent through the IME editing model as plain UTF-8 text, never as a `CSI u` escape sequence under the kitty keyboard protocol flags that vtfx supports (flags 1 and 4, topic 2 of [0083](0083-gate.md)). Its `KeyStroke.Character` carries `KeyModifiers.None`, the character in lower case as `unshiftedCodePoint`, and `null` as `baseLayoutCodePoint` (section 7.1 of [compose-input.md](../design/compose-input.md)), matching dead-key composed characters ([0104](0104-dead-keys.md)) and text committed by an IME.

**Why.** Under topic 1, an AltGr character never has hardware Ctrl, Alt, or Meta, and under kitty flags 1 and 4 character keys without Ctrl, Alt, or Meta are always sent as plain UTF-8 text (section 2.2 of [gate-policy.md](../design/gate-policy.md)). Sending it through `ImeEditor.onKeyDown` keeps it in the IME input history like other unaccented hardware keys (section 6.3 of [ime-contract.md](../design/ime-contract.md)). If the app armed `TerminalSession.stickyModifiers` (such as sticky Ctrl followed by German `AltGr+Q`), using the AltGr character's lower-case code point as `unshiftedCodePoint` and no `baseLayoutCodePoint` encodes `Ctrl+@` (`CSI 64 ; 5 u`) rather than `Ctrl+q`, matching both the legacy encoding and what Gboard produces when it commits `@` through `InputConnection.commitText`.

**Alternatives considered.**
- **Copy `Shift`, `unshiftedCodePoint`, and `baseLayoutCodePoint` from the physical key event**: has no observable effect under flags 1 and 4 without sticky modifiers, but with sticky modifiers would report the unshifted base keycap (`q`) instead of the AltGr character (`@`).

**Impact of reversing.** Change `strokeFor` in `KeyEventHandler`, update section 7.1 of [compose-input.md](../design/compose-input.md), and update the kitty test in `KeyEventHandlerTest`.
