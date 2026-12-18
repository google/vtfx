# Alt chords before the IME

- Status: Approved
- Date: 2026-12-03
- Related: Requirement 5.3, sections 7.1 and 7.2 of [compose-input.md](../design/compose-input.md), section 3.4 of [device-checks.md](../device-checks.md), [0085](0085-compose-interaction.md), [0105](0105-altgr.md)

## Background

Android dispatches a hardware key to the focused view's `dispatchKeyEventPreIme`, then to the IME, and only then, for the keys that the IME did not consume, to the view (section 7.2 of [compose-input.md](../design/compose-input.md)). Gboard consumes the keys of a physical keyboard and resends most of them through the `InputConnection`, but keeps some Alt chords for shortcuts of its own: Alt+V opens its clipboard, Alt+1 to Alt+3 pick suggestions, and Alt+. opens the emoji picker. Those keys never reached the session, so a terminal could not send Meta+V, Meta+1, or Meta+. to programs that read Alt as Meta (`ESC` prefix), such as Emacs, readline, and shells. Users cannot turn the shortcuts off: the platform's keyboard shortcut settings list them as the IME's, without a way to change them.

## 1. Keys sent with Alt go to the session before the IME

After the app's `onPreImeKeyEvent` returns false, `TerminalInputView.dispatchKeyEventPreIme` hands a key to `KeyEventHandler` if the session would get it with Alt as a modifier (`KeyEventHandler.sendsAlt`): a terminal key or a character key held with Alt, with or without Shift, Ctrl, or Meta. Such a key, its press and its release alike, does not reach the IME. An AltGr character ([0105](0105-altgr.md)), which is sent without Alt, a dead key, a key that produces no character, and the modifier keys themselves still go through the IME, as do keys without Alt, except the Ctrl chords of [0115](0115-ctrl-chords-before-the-ime.md) (sections 7.1 and 7.2 of [compose-input.md](../design/compose-input.md)).

**Why.** A terminal gives Alt to the host: every Alt chord that reaches `KeyEventHandler` is sent as `ESC` and the key, and an IME has nothing to edit in such a key. Handling the chords before the IME is the only place where the app sees them before Gboard does, and it makes Alt behave the same with every IME instead of depending on which shortcuts an IME version keeps. The IME's composing text is not lost: `ImeEditor.onKeyDown` sends it before the key and resets the IME (section 6.3 of [ime-contract.md](../design/ime-contract.md)), as when an IME passes such a key on. `onPreImeKeyEvent` still runs first, so an app's own Alt shortcuts keep working.

**Alternatives considered.**
- **Only the chords that Gboard is known to take (Alt+V, Alt+1 to Alt+3, Alt+.)**: depends on one IME and its version; other IMEs and later versions take other chords.
- **Ctrl chords in the same way**: Gboard's Japanese edits its composing text with Ctrl chords (Ctrl+I converts it to katakana), so Ctrl chords go before the IME only while it does not compose ([0115](0115-ctrl-chords-before-the-ime.md)).
- **An option of `Terminal`, off by default**: every app that embeds a terminal for such programs would have to turn it on to get Alt working. The cost of the default is that an app cannot leave an Alt chord to the IME's shortcut; no such need is known, and an option can be added if one appears.

**Impact of reversing.** Remove the `sendsAlt` branch from `TerminalInputView.dispatchKeyEventPreIme`, update sections 7.1 and 7.2 of [compose-input.md](../design/compose-input.md) and section 3.4 of [device-checks.md](../device-checks.md), and remove the Alt tests in `TerminalKeyInterceptionTest`.
