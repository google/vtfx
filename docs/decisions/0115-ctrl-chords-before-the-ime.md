# Ctrl chords before the IME while it does not compose

- Status: Provisional
- Date: 2026-12-18
- Related: Requirement 5.3, sections 7.1 and 7.2 of [compose-input.md](../design/compose-input.md), section 23 of [device-checks.md](../device-checks.md), [0106](0106-alt-chords-before-the-ime.md), [0111](0111-auto-repeat-of-character-keys.md)

## Background

Android dispatches a hardware key to the focused view's `dispatchKeyEventPreIme`, then to the IME, and only then, for the keys that the IME did not consume, to the view (section 7.2 of [compose-input.md](../design/compose-input.md)). [0106](0106-alt-chords-before-the-ime.md) sends Alt chords to the session before the IME, and left Ctrl chords with the IME, since Gboard was not seen to take one that a terminal needs.

On a real desktop device (API 37, Gboard 18.6), Gboard takes three Ctrl chords of a physical keyboard while it has no composing text, with English and with Japanese alike: Ctrl+Space switches its language back and forth between the last two, Ctrl+Shift+Space switches it to the next one, and Ctrl+Shift+U starts Unicode input (with Japanese, `3042` and Enter then typed `あ`). So Ctrl+Space never reached the host as NUL, which Emacs takes to set the mark and many users bind as the tmux prefix, and Ctrl+Shift+U never reached it as Ctrl+U, or, with the kitty keyboard protocol, as Ctrl+Shift+U. The platform does not take them: no system key gesture ran for them. Every other Ctrl and Ctrl+Shift chord of the US layout's character keys, Space, Enter, Tab, Escape, Backspace, the arrows and the other editing keys, and F1 to F12 reached the host (section 23 of [device-checks.md](../device-checks.md)).

While it composes, Gboard's Japanese uses Ctrl chords to edit the composing text: Ctrl+I converts it to katakana, Ctrl+H deletes its last character, and Ctrl+C does nothing that reaches the host.

## 1. Keys sent with Ctrl go to the session before the IME while it does not compose

After the app's `onPreImeKeyEvent` returns false, and after the Alt chords of [0106](0106-alt-chords-before-the-ime.md), `TerminalInputView.dispatchKeyEventPreIme` hands the press of a key to `KeyEventHandler` if the session would get it with Ctrl as a modifier (a terminal key or a character key held with Ctrl, with or without Shift or Meta) and there is no composing text (`KeyEventHandler.sendsCtrlBeforeIme`). The auto-repeats and the release of such a press follow it, by its down time and key code, even when Ctrl is released first; a press made while the IME composes goes to the IME with its auto-repeats and release, even if the IME ends the composition on the press.

**Why.** Without composing text, the IME has nothing to edit with a Ctrl chord, and a terminal gives Ctrl to the host: every Ctrl chord that reaches `KeyEventHandler` is sent as a control character or with the key encoding. As with Alt, handling them before the IME is the only place where the app sees them before Gboard does, and it makes them behave the same with every IME. While the IME composes, its Ctrl chords are part of editing the composing text, which the user cannot do otherwise with a physical keyboard, so they stay with the IME, as they did before this decision. Following the press keeps the IME from seeing a release without its press, or a press without its release.

The cost is that Ctrl+Space and Ctrl+Shift+Space no longer switch Gboard's language while the terminal has the focus and no composing text, and on that device no other key of a US keyboard does: Meta+Space, which the platform takes before the app, launches the assistant. They still switch it while the IME composes, and in the app's other text fields, and the software keyboard has its own language key. An app whose users switch the language more than they send NUL can leave the two chords to the IME (topic 2).

**Alternatives considered.**
- **Only the chords that Gboard is known to take (Ctrl+Space, Ctrl+Shift+Space, Ctrl+Shift+U)**: depends on one IME and its version, as [0106](0106-alt-chords-before-the-ime.md) found for Alt.
- **Leaving Ctrl+Space and Ctrl+Shift+Space to the IME, for switching its language**: Ctrl+Space is NUL, which terminal programs need (Emacs's mark, a common tmux prefix), and a terminal that cannot send it was reported as a defect.
- **Also while the IME composes, as for Alt**: Ctrl+I, Ctrl+H, and the other Ctrl chords that edit Gboard's Japanese composing text would commit it and go to the host instead.
- **An option of `Terminal` to send Ctrl chords before the IME, off by default**: every app that embeds a terminal would have to turn it on to send Ctrl+Space. Topic 2 lets an app leave only the chords that switch the language to the IME instead.
- **Taking the keys before the platform with keyboard capture** (`WindowManager.LayoutParams.setKeyboardCaptureEnabled`, with the permission `CAPTURE_KEYBOARD`): not needed for these keys, which the platform does not take, and capturing the platform's own shortcuts is the app's choice, not the library's.

**Impact of reversing.** Remove the `sendsCtrlBeforeIme` branch from `TerminalInputView.dispatchKeyEventPreIme` and `KeyEventHandler.sendsCtrlBeforeIme`, update sections 7.1 and 7.2 of [compose-input.md](../design/compose-input.md) and section 23 of [device-checks.md](../device-checks.md), and remove the Ctrl tests in `TerminalKeyInterceptionTest` and `TerminalInputViewTest`.

## 2. An app can leave Ctrl+Space and Ctrl+Shift+Space to the IME

`Terminal` takes `passCtrlSpaceToIme: Boolean`, false by default. When it is true, the press of the Space key held with Ctrl and without Alt (Ctrl+Space and Ctrl+Shift+Space) does not go to the session before the IME: it goes through the IME as keys without Ctrl do, and reaches the session only if the IME passes it on. Every other Ctrl chord still follows topic 1 (section 7.1 of [compose-input.md](../design/compose-input.md)).

**Why.** Whether Ctrl+Space should reach the host as NUL or switch the IME's language depends on the app's users: a terminal for Emacs or tmux users needs NUL, while users who type in several languages and use the terminal for short commands may rather keep the keyboard shortcut that switches the language, for which the device has no other key. An app cannot do this with `onPreImeKeyEvent`, whose true consumes the key before the IME too. The default sends NUL, which is what a terminal program expects of Ctrl+Space. Only the language switch is left to the IME: Ctrl+Shift+U, the other chord that Gboard takes, starts its Unicode input, which a user of a terminal needs much less than the host's Ctrl+U.

**Alternatives considered.**
- **True by default**: Ctrl+Space would again not reach the host unless the app asks for it, which was reported as a defect.
- **A set of chords, or a callback, choosing any key to leave to the IME**: no need is known beyond the language switch; a more general parameter can replace this one in a major version if one appears.
- **A third result of `onPreImeKeyEvent` ("leave to the IME")**: changes the type of a public parameter for every app, for one pair of chords.

**Impact of reversing.** Remove `passCtrlSpaceToIme` from `Terminal`, `TerminalInputView`, and `KeyEventHandler.sendsCtrlBeforeIme`, the `passCtrlSpaceToIme` extra of the sample app, and the tests in `TerminalKeyInterceptionTest`, update section 7.1 of [compose-input.md](../design/compose-input.md), section 1 and section 23 of [device-checks.md](../device-checks.md), and [usage.md](../usage.md), and update the public API dumps (`./gradlew updateKotlinAbi`).
