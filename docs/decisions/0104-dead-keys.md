# Dead keys on hardware keyboards

- Status: Provisional
- Date: 2026-12-01
- Related: Requirement 5.3, section 7.1 of [compose-input.md](../design/compose-input.md), section 2.2 of [gate-policy.md](../design/gate-policy.md), section 6.3 of [ime-contract.md](../design/ime-contract.md), [0083](0083-gate.md), [research/ime-languages.md](../research/ime-languages.md)

## Background

On hardware keyboard layouts with dead keys (such as US International, German, and French), a dead key produces a combining accent (`KeyEvent.getUnicodeChar` returns `KeyCharacterMap.COMBINING_ACCENT | accent`) and reaches the focused view as key events when the IME does not consume it ([research/ime-languages.md](../research/ime-languages.md)). Previously, `KeyEventHandler` ignored combining accents, so dead `´` followed by `e` sent `e` instead of `é`.

Two choices had to be made: where the pending accent lives and how edge cases behave, and what the kitty keyboard protocol reports for a composed character.

## 1. Per-terminal pending accent in `KeyEventHandler`

Each `TerminalInputView` owns a `KeyEventHandler` that holds the pending dead-key accent for that terminal, and combines it with the next character via `KeyEvent.getDeadChar` (which delegates to `KeyCharacterMap.getDeadChar`). Section 7.1 of [compose-input.md](../design/compose-input.md) describes the full rules for composing, non-composing characters, repeated and differing dead keys, modifier keys, and dropping the pending accent.

**Why.** Dead-key composition is an Android `KeyEvent`/`KeyCharacterMap` mechanism for hardware keys, whereas `vtfx-input` and `KeyStroke` are platform-independent. Holding one `KeyEventHandler` per `TerminalInputView` isolates separate terminals on screen, shares state with the view's `TerminalInputConnection.sendKeyEvent`, and lines up naturally with the view lifecycle events that drop the pending accent (losing view or window focus, detaching from the window, an app-consumed pre-IME key press, and binding another session, where replacing the handler also isolates any stale `InputConnection` until the IME restarts). Using `KeyEvent.getDeadChar` rather than calling `KeyCharacterMap.getDeadChar` directly invokes the same platform method while staying within `vtfx-compose`'s existing allowlist in `config/boundaries.toml`. Sending the first spacing accent when a different dead key follows and ignoring key auto-repeats on the same dead key match Android's `QwertyKeyListener` and avoid losing typed accents.

**Alternatives considered.**
- **Keep the pending accent in `ImeEditor` or `TerminalSession`**: pulls Android's dead-key representation and `KeyCharacterMap` lookup into platform-independent modules, or requires adding dead-key state to `KeyStroke`.
- **Keep a single pending accent on an `object KeyEventHandler`**: leaks a dead key pressed in one terminal into another terminal when focus moves without a dropping key.
- **Display the pending accent in the IME composing overlay**: gives a visual preview, as `EditText` does with its `ACTIVE` span, but hardware dead keys do not enter the IME editing buffer; drawing them would require separate overlay state outside the IME contract.
- **Drop the first accent when a different dead key follows**: loses the first accent instead of behaving like a non-composing character.

**Impact of reversing.** Move `pendingAccent` and its reset hooks into `ImeEditor` or add a separate pending-accent overlay in `TerminalDisplay` and `TerminalRenderer`, and update section 7.1 of [compose-input.md](../design/compose-input.md).

## 2. Kitty keyboard protocol for composed characters

A composed character (as well as a spacing accent emitted on a repeated dead key or before a non-composing character) is sent through the IME editing model as plain UTF-8 text, never as a `CSI u` escape sequence under the kitty keyboard protocol flags that vtfx supports (flags 1 and 4, topic 2 of [0083](0083-gate.md)). Its `KeyStroke.Character` carries `KeyModifiers.None`, the composed character in lower case as `unshiftedCodePoint`, and `null` as `baseLayoutCodePoint` (section 7.1 of [compose-input.md](../design/compose-input.md)).

**Why.** Keys with Ctrl, Alt, or Meta drop the pending accent instead of composing, so a composed character never has hardware Ctrl, Alt, or Meta (at most Shift on the base key, as for dead `´` then Shift+E → `É`). Under kitty flags 1 and 4, character keys without Ctrl, Alt, or Meta are always sent as UTF-8 text (section 2.2 of [gate-policy.md](../design/gate-policy.md)), matching kitty's own rule that dead-key and IME composed text is sent as text rather than separate key events. Sending the composed character through `ImeEditor.onKeyDown` keeps it in the IME input history like other unaccented hardware keys (section 6.3 of [ime-contract.md](../design/ime-contract.md)). If the app armed `TerminalSession.stickyModifiers`, `TerminalSession` applies them to the composed character using its lower-case code point as the unshifted key and no base-layout key — the same as text committed by an IME, because a composed character comes from a sequence of keys rather than one physical key position.

**Alternatives considered.**
- **Copy `Shift`, `unshiftedCodePoint`, and `baseLayoutCodePoint` from the second key event**: has no observable effect under flags 1 and 4 without Ctrl, Alt, or Meta, and would misattribute the composed character (such as `é`) to the second key's physical position alone if sticky modifiers or future flags (8 or 16) inspected it.
- **Send composed characters via `TerminalSession.sendText`**: would reset the IME input history on every accented letter, unlike unaccented letters on the same keyboard.

**Impact of reversing.** Change `composedStroke` in `KeyEventHandler` (and `KeyEncoder` or `ImeEditor` if kitty flags 8 or 16 are added later), update section 7.1 of [compose-input.md](../design/compose-input.md), and update the kitty test in `KeyEventHandlerTest`.
