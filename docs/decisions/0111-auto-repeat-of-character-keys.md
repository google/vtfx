# Auto-repeats of character keys follow their press

- Status: Provisional
- Date: 2026-12-11
- Related: Requirement 5.3, section 7.1 of [compose-input.md](../design/compose-input.md), section 7 of [ime-contract.md](../design/ime-contract.md), [0082](0082-ime-editing-model.md), [0104](0104-dead-keys.md), [0106](0106-alt-chords-before-the-ime.md)

## Background

Holding a key of a physical keyboard sends the window auto-repeats: key presses with a repeat count above 0, at the platform's repeat rate. Gboard takes the press of a character key (without Ctrl, Alt, or Meta) with Latin input and commits its character through the `InputConnection`, but drops its auto-repeats: it neither commits them nor passes them on, so holding `a` typed one `a`. With direct input (`TYPE_TEXT_VARIATION_VISIBLE_PASSWORD`), it passes the press of a letter on to the view, but still drops the repeats. A stock `EditText` with a text input type behaves the same, so the IME, not vtfx, drops them. Keys that Gboard passes on with their repeats (Ctrl chords, the arrows, Backspace, Enter, Tab, and digits and Space with direct input) and Alt chords, which vtfx takes before the IME ([0106](0106-alt-chords-before-the-ime.md)), repeat, and so does Gboard's composing text: while it composes, it adds to the composing text itself for each repeat. Gboard sometimes changes the character it commits, such as a full-width space (U+3000) for Space with its Japanese keyboard.

## 1. The repeats follow where the press went

`TerminalInputView.dispatchKeyEventPreIme` hands every key event to `KeyEventHandler.handleRepeatBeforeIme` after the app's `onPreImeKeyEvent` and before the Alt chords. The press of a character key without Ctrl, Alt, or Meta, made while there is no composing text, goes to the IME as before, and the handler remembers the key and the edit buffer. If the IME passes the press on to `KeyEventHandler.handle`, the key's repeats go to `handle` before the IME. If the IME takes the press, then at the first repeat, if there is still no composing text and the edit buffer is the remembered one with text added after it, that text is what the IME committed for the press: the repeat, and every later repeat of the key, commits it again, and does not reach the IME. In every other case the repeats go to the IME as before. Section 7.1 of [compose-input.md](../design/compose-input.md) gives the details.

**Why.** A repeat then types what the press typed, whatever the IME made of the key: the full-width space of Gboard's Japanese keyboard, an AltGr character, or the IME's own layout; and a key that the IME left to vtfx stays with vtfx, so a repeat after a dead key types the key's own character, as on desktop systems. While the IME composes, or when the press committed nothing (an IME shortcut), the repeats stay with the IME, which already repeats its composing text; replaying there would commit the composing text and send the key raw. Requiring an empty composing text at the press keeps a commit of earlier composing text out of the replay. The repeats that the platform sends are used as they are, so the user's repeat delay and rate settings hold. The repeats are handled before the IME, so an IME that does repeat such keys cannot type them twice.

**Alternatives considered.**
- **Send the key's own character for repeats while there is no composing text**: simpler and stateless, but the repeats differ from the press when the IME changes the character: with Gboard's Japanese keyboard, holding Space sent one full-width space and then ASCII spaces.
- **Send every repeat of a character key before the IME**: breaks composition: a repeat commits the composing text and sends the key raw, and a later Enter reaches the host.
- **Send every character key before the IME**: repeats work, but a physical keyboard can no longer type through the IME (romaji input of Japanese).
- **`TYPE_NULL` while direct input is on**: Gboard, given an `InputConnection` with `TYPE_NULL`, still dropped the repeats with Latin input, and the default input mode stays broken. A stock `EditText` repeats with `TYPE_NULL` only because it then makes no `InputConnection`, which would take the IME away.
- **Repeat with a timer of vtfx's own**: the platform already sends the repeats; a timer would ignore the user's repeat settings.

**Impact of reversing.** Remove `KeyEventHandler.handleRepeatBeforeIme` and its call in `TerminalInputView.dispatchKeyEventPreIme`, the bullet in section 7.1 of [compose-input.md](../design/compose-input.md) and the mention in section 7 of [ime-contract.md](../design/ime-contract.md), and `TerminalKeyRepeatTest`.
