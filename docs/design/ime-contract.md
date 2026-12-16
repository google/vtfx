# IME contract

Status: Living document. It describes the current design and is kept in sync with the implementation; design choices and their reasons are recorded in [decisions/](../decisions/README.md).

This document defines, for each `InputConnection` call from the IME, what vtfx sends to the host, what it displays, and what it returns (requirement 5.3). It is based on the structure in [architecture.md](architecture.md) and the measurements in [ime-gboard-emulator.md](../research/ime-gboard-emulator.md) and [ime-gboard-device.md](../research/ime-gboard-device.md).

`ImeEditor` in `vtfx-input` implements the editing model of this document. Points not settled by the tables of section 6 alone (the handling of keys arriving during composition, of committed newlines, and so on) are in section 11.

## 1. Terms

| Term | Meaning |
|---|---|
| Host | What the terminal is connected to. It receives bytes. |
| Send | Sending bytes to the host through `HostWriter` in `vtfx-gate`. |
| Editing buffer | The text shown to the IME. It is the **input history** followed by the **composing text**. |
| Input history | Text committed through the IME and sent since the last reset. It has already been sent to the host. Text that the app sends with `TerminalSession.sendText` is sent and then reset, so it never enters the input history ([decisions/0082](../decisions/0082-ime-editing-model.md)). |
| Composing text | Text in the IME's composing region. It has not been sent yet. |
| Reset | Emptying the input history and telling the IME: with `updateSelection`, or by restarting its input (`restartInput`) when it may still have composing text (5.2). |

## 2. Invariants

1. The editing buffer is "input history + composing text", and the cursor is always at the end. There is no text after the cursor. Selections are limited to ranges that end at the cursor (`setSelection` in 6.1).
2. Composing text is not sent. It is sent only when committed.
3. The input history matches what was sent to the host. Whether the host holds it in its line-editing buffer is not guaranteed (see 4.3).
4. The terminal's screen contents (the host's output) do not enter the editing buffer. All the IME can see is the text the user typed with the IME.
5. The length of the input history has a limit. When it exceeds the limit, it is sent and reset at once, even during a batch edit and even with composing text, which is then committed first (the limit is 1024 code points; [decisions/0082](../decisions/0082-ime-editing-model.md)). The IME is not trusted, so the edit buffer must not grow without bound while it holds a batch edit open or moves composing text into the history bit by bit.

## 3. EditorInfo

| Field | Value | Reason |
|---|---|---|
| `inputType` (default) | `TYPE_CLASS_TEXT` \| `TYPE_TEXT_FLAG_NO_SUGGESTIONS` | Japanese and Korean cannot be entered with `VISIBLE_PASSWORD` or `TYPE_NULL`. With `MULTI_LINE`, Enter commits a newline character. With `CAP_SENTENCES`, the start of a command is capitalized. `AUTO_CORRECT` is not set (autocorrect is often harmful in a terminal), but Gboard autocorrects according to its own settings even without it: on Enter or Space it rewrites the word just typed, which has already reached the host (`unicode` Enter sent `unicode`, seven DELs, `Unicode`, and CR). `NO_SUGGESTIONS` stops that, while Gboard keeps its Japanese conversion candidates and its double-space period (measured, [research/ime-gboard-autocorrect.md](../research/ime-gboard-autocorrect.md)). Rewrites that other IMEs, or Gboard with other settings, still make are sent as differences (4.1). The only thing the app can change is switching to direct input in the next row. |
| `inputType` (direct input) | `TYPE_CLASS_TEXT` \| `TYPE_TEXT_VARIATION_VISIBLE_PASSWORD` \| `TYPE_TEXT_FLAG_NO_SUGGESTIONS` | When the app enables `TerminalSession.directInput`. Makes even IMEs that hold English words as composing text commit one character at a time (requirement 5.3, [decisions/0082](../decisions/0082-ime-editing-model.md)). Switching commits the composing text, resets, and restarts the input rather than telling the IME the new selection, since the IME reads `inputType` only when its input starts (5.2). |
| `imeOptions` | `IME_ACTION_NONE` \| `IME_FLAG_NO_FULLSCREEN` \| `IME_FLAG_NO_EXTRACT_UI` \| `IME_FLAG_NO_PERSONALIZED_LEARNING` | Personalized learning is always disabled, because input to a terminal can contain secrets such as passwords (requirement 6.1). The app cannot change it. |
| `initialSelStart`, `initialSelEnd` | The selection, which ends at the end of the editing buffer: its length, unless the IME selected text that the next commit replaces (`setSelection` in 6.1), when the start of that text | Invariant 1. An IME that connects anew, as after switching IMEs, must see the selection that its next commit replaces. |
| Initial surrounding text | The input history | Passed with `setInitialSurroundingText` on API 30 and later. On API 29, which lacks it, the IME gets the input history with the queries in 6.2 ([decisions/0090](../decisions/0090-distribution.md)). |

## 4. Rules for sending

### 4.1 Differences in committed text

When an IME operation changes the input history, compare the input history before and after the change, and send the following.

1. Find the common prefix. Surrogate pairs are not split.
2. Send as many DELs (0x7f) as there are code points after the prefix in the history before the change.
3. Send the text after the prefix in the history after the change, with the conversion in 4.2.

Examples:

- When `Dont` is replaced with `Don't ` (measured with Gboard's autocorrect): send `DEL` + `'t `.
- When `ok ` is replaced with `ok. `: send `DEL` + `. `.

The difference is computed all at once **when the outermost batch edit ends**, not per edit. For an operation called outside a batch edit, it is computed when that operation ends. The exceptions are an edit that takes the input history over its limit, after which the difference is sent at once (invariant 5), and an edit that commits a line feed alone, which is Enter (4.2), or HT, which resets (5.1) and so sends the difference at once, as in 5.2: a later edit in the batch must not take back the line break or the HT before it reaches the host, or delete across it.

### 4.2 Text conversion

When sending committed text, `sendText` in `vtfx-gate` performs the following conversion.

| Character | What is sent |
|---|---|
| `\n`, `\r\n`, `\r` | Never sent as text: a line feed alone that the IME commits is Enter, sent at once, and committed text with another line break is a paste (below). Reset after Enter (5.1). `sendText` refuses a line break as a programming error ([decisions/0091](../decisions/0091-security-review-and-process.md)), so that a mistake in deciding what is a paste fails, rather than run the lines one by one. |
| `\t` | As is. Reset after sending, as for the Tab key (5.1). |
| Other C0 control characters, DEL, C1 control characters | Not sent. |
| Anything else | Sent as UTF-8. |

Committed text with a line break (CR, LF, or CR LF) is a paste, unless it is a line feed alone, which is how an IME commits Enter. This applies to `commitText`, `replaceText`, and `commitCompletion`, also with a single trailing line break, and to the composing text, which may have line breaks too, whatever call commits it (`finishComposingText`, `setComposingRegion`, `replaceText`, a key, `closeConnection`, the app's `sendText`, `paste`, and sticky modifiers, and the limit of the input history). What `replaceText` commits is the text from the start of its range, or from the start of the composing text if the range starts after it, to the end of the editing buffer: the replacement and the text after the range, which must not run on the next line either. The text is then not sent with the conversion above: the edits not sent yet are sent first, even during a batch edit, then the text is sent with `sendPaste` in `vtfx-gate` (bracketed if the host enabled bracketed paste; section 2 of [gate-policy.md](gate-policy.md)), and the input history is reset, as for `performContextMenuAction(paste)` (6.4). An IME commits a clipboard suggestion as text, and its lines must not run one by one ([decisions/0082](../decisions/0082-ime-editing-model.md)). Gboard commits the trailing line feed of a clipboard suggestion on its own, after the rest, in the same batch edit; so a line feed alone that the IME commits after a paste in the same batch edit, with any of these calls, is pasted too, and the pasted lines do not run. A clipboard suggestion of one line and a line feed is not a paste in this way: its line is committed as typed and its line feed is Enter ([decisions/0082](../decisions/0082-ime-editing-model.md)). `TerminalSession.sendText` from the app is typed, not committed: each of its line breaks is sent as Enter.

`ImeEditor` also does not put control characters that are not sent into the editing buffer (the input history and the composing text). This keeps the input history matching what was sent (invariant 3), so that later edits do not send DELs for characters that never reached the host ([decisions/0082](../decisions/0082-ime-editing-model.md)).

So the rule for dropping control characters has two copies, in `ImeEditor` and in the gate's `OutboundText`. They are kept apart rather than shared, since the gate must not depend on code outside security review ([decisions/0091](../decisions/0091-security-review-and-process.md)) and `vtfx-input` does not depend on the gate. `DroppedControlsAgreementTest` in `vtfx-session` checks that they agree for every UTF-16 code unit. An unpaired surrogate stays in the editing buffer and is sent as U+FFFD; both are one code point, so a later edit sends one DEL for it. Halves of a pair that arrive in separate calls pair up in the editing buffer, as the IME sees it, also when one is in the input history and the other in the composing text: the IME's edits do not split the pair (6.1), and the difference (4.1) deletes the U+FFFD sent for the committed half and sends the pair whole once both are committed.

This removal of control characters is not a defense against a malicious IME, because the IME can send Esc and the like with `sendKeyEvent`. Its purpose is to prevent unintended control sequences and to keep the rules for sending text in one place.

### 4.3 Assumptions and constraints

- **It is assumed that one DEL makes the host erase one code point.** This assumption roughly holds for shell line editing (readline, zle, and so on). It may break for combining characters and emoji containing ZWJ.
- Edits to the input history are reflected correctly only while the host is in a line-editing state. In vim's normal mode and the like, DELs and resending become unintended operations. However, such edits happen right after input (choosing a candidate, autocorrect, double-space period), so in practice they are expected to be limited to line editing.

## 5. Resetting the input history

### 5.1 Triggers for a reset

| Trigger | Reason |
|---|---|
| Enter (a key event, a committed newline character, `performEditorAction`) | The line is finished, and later edits are for a new line. |
| Non-character keys (arrows, Esc, Tab, Home, End, combinations with Ctrl or Alt, Forward Delete), and a committed HT (`\t`), which the shell takes as Tab | The content of the line on the host and the cursor position can no longer be predicted from the input history. |
| Host output moved the cursor to another line | The prompt has likely changed. Lines are counted as logical lines joined by autowrap. No reset for moves within the same line (echo and so on), moves where the echo of long input merely advanced to the next row by autowrap, or moves between rows joined by autowrap. Reset when the screen scrolls and the cursor's row number does not change, as with a newline on the bottom row, or when the cursor moves to another line and back within one receive (`Terminal.lineChanges`). |
| Switching the alternate screen, resetting the terminal (RIS) | Same as above. Also reset when the cursor's row does not change, or when switching to the alternate screen and back within one receive (`Terminal.lineChanges`). |
| A mouse button press reported to the host (`TerminalSession.sendMouse`) | A click can move the host's cursor, as in vim's insert mode. The composing text is committed and sent before the report. A press that the host does not get, because it did not ask for mouse reports or the encoding cannot express the position, does neither. Releases and motion do not reset ([decisions/0082](../decisions/0082-ime-editing-model.md)). |
| Focus was lost | Input was interrupted. A session receives input only while it is connected to the focused View and the window also has focus. Whether the View or the window loses focus, and also when the View reconnects to another session or leaves the screen, the previous session loses focus. Focus notifications to the host (mode 1004) follow the same judgment. |
| The input history exceeded its limit | Invariant 5. |
| A character key or BS committed the composing text (6.3) | The IME still has the composing text, which the host received, and would commit it again; `updateSelection` does not make IMEs drop their composition ([decisions/0082](../decisions/0082-ime-editing-model.md)). |

BS (`KEYCODE_DEL`) does not reset. BS is treated as an edit that erases the last code point of the input history (6.3).

A reset that host output triggers applies to every edit made after the output was received, also to an edit on another thread that runs before the receive (`TerminalSession.feed`) returns.

### 5.2 Reset procedure

1. Send the edits not sent yet, even during a batch edit: they were made before the reset.
2. Empty the input history at once, even during a batch edit and while there is composing text, so that the IME's later edits apply to the empty history: a replacement of the old text is rejected as outside the editing buffer, and a deletion of it is sent as BS (6.1). The composing text stays, since the IME still has it. At the limit of the input history (invariant 5), the composing text is committed and sent first, as `restartInput` would commit it.
3. Once the batch edit has ended and there is no composing text (`restartInput` forcibly commits the composition), drop what was committed since the reset from the input history, and tell the IME the new selection with `InputMethodManager.updateSelection`. The IME then reads the editing buffer again (Gboard calls `getSurroundingText` at once and gets the empty buffer) while its connection stays open, so that what it commits meanwhile still arrives: the commit of a key typed as host output that moves the cursor to another line arrives, as every echo does with a program that redraws another line on every key ([decisions/0102](../decisions/0102-resets-tell-the-ime-the-selection.md)). The IME's input is restarted with `InputMethodManager.restartInput` instead only when the IME may still have composing text that vtfx committed on its own (a key, a paste, the app's text, sticky modifiers, or the limit of the input history, while composing; 5.1 and 6.3), since only a restart makes the IME drop its composition, and when switching direct input, since the IME must read the new `inputType` (section 3). A restart closes the IME's connection, and Android drops what the IME commits to it afterwards, so a restart is never made for the other resets. The selection is reported only when it differs from the last one reported, so host output that moves the cursor to another line tells the IME nothing while the user types nothing. A display posts at most one restart and one report of the selection to the main thread at a time.

## 6. Contract for each call

### 6.1 Editing

| Call | Effect on the editing buffer | Sent | Return value |
|---|---|---|---|
| `setComposingText(text, pos)` | Replaces the composing text with `text`, and keeps the `BackgroundColorSpan`s and `ForegroundColorSpan`s of `text` with it in span order (at most 16 non-empty ranges, clipped to the composing text, or none if removing control characters changed the length of `text`; other spans are ignored). Every other change of the composing text drops the colored ranges ([decisions/0103](../decisions/0103-ime-colors-of-composing-text.md)). If there is no composing text, creates it at the end. | Nothing | `true` |
| `commitText(text, pos)` | Replaces the composing text with `text`, commits it, and adds it to the input history. If there is no composing text, adds it at the end. Text with a line break, other than a line feed alone, is a paste instead, and so is a line feed alone after a paste in the same batch edit (4.2). | The difference (4.1), or the difference and a paste | `true` |
| `finishComposingText()` | Commits the composing text as is and adds it to the input history. Composing text with a line break, other than a line feed alone, is a paste instead (4.2). | The difference, or the difference and a paste | `true` |
| `setComposingRegion(start, end)` | If the range is within the editing buffer and ends at the cursor, makes that range the composing text (reconversion); composing text before the range is committed, as by `finishComposingText`. An empty range is the same as `finishComposingText`. Any other range does nothing ([decisions/0082](../decisions/0082-ime-editing-model.md)). | If the range includes input history, that part goes back to uncommitted, so DELs are sent | `true` if accepted, `false` otherwise |
| `deleteSurroundingText(before, after)` | Erases `before` characters before the composing text, which stays, or before the cursor if there is none, as `BaseInputConnection` does ([decisions/0082](../decisions/0082-ime-editing-model.md)). A character whose halves are split between the input history and the composing text is erased whole. The part reaching before the start of the input history is treated as BS. `after` is ignored (there is no text after the cursor). | The difference, and DELs for the part outside | `true` |
| `deleteSurroundingTextInCodePoints(before, after)` | Same as above (in code points). | Same as above | `true` |
| `replaceText(start, end, text, pos, attr)` | If the range is within the editing buffer, commits the composing text, then replaces the range; the result is the input history. If it is outside, does nothing. If what it commits, from the start of the range (or of the composing text, if the range starts after it) to the end of the editing buffer, has a line break other than a line feed alone, deletes from that start and pastes it (4.2). | The difference if within the range, or the difference and a paste | `true` if within the range, `false` if outside |
| `setSelection(start, end)` | Accepts only selections that end at the end (the cursor). When there is composing text, accepts only collapsed selections. The next `commitText` or `setComposingText` replaces the selected text, and other edits clear the selection first ([decisions/0082](../decisions/0082-ime-editing-model.md)). | Nothing (the difference when replaced) | `true` if accepted, `false` otherwise |
| `commitCompletion(info)` | Same as `commitText(info.text, 1)`. | The difference | `true` |
| `commitCorrection(info)` | Does nothing. The content of the correction has arrived through the preceding `replaceText` or the like. | Nothing | `true` |
| `beginBatchEdit()` | Increments the batch depth by 1. | Nothing | `true` |
| `endBatchEdit()` | Decrements the batch depth by 1, and sends the difference when it reaches 0. | The difference | `true` if still in a batch |

Notes:

- Even if `newCursorPosition` (`pos`) is not 1, the cursor is placed at the end (invariant 1).
- Only IMEs on API 34 and later call `replaceText`, which was added in API 34. IMEs on API 29 to 33 correct text with `setComposingRegion`, `setSelection`, or `deleteSurroundingText` followed by `commitText`, as the rows above specify. On API 29, Gboard's corrections reached the host correctly, checked by the bytes sent; no calls were traced on those versions yet ([decisions/0090](../decisions/0090-distribution.md), [research/ime-gboard-api29.md](../research/ime-gboard-api29.md)).
- Why edits outside the range are rejected: rejecting makes nothing happen, while accepting produces wrong output (`Dont` + `Don't ` with the measured "none" policy, and so on).
- Why only `deleteSurroundingText` allows the outside: a deletion outside can be interpreted as the user's intent of pressing BS, and sending DELs does what was intended. A replacement cannot be reproduced correctly because the content outside is unknown.
- DELs for a deletion outside the range are limited to the limit of the input history (invariant 5, section 11). The IME cannot see text before the input history, so deleting more than that is not the user's intent. Without a limit, an untrusted IME could make the host receive any number of DELs.
- Text committed in the same batch edit after a deletion outside the range is sent again after erasing all of the sent input history with DELs. DELs outside the range reach the text before it only after erasing the sent input history (keeping the common prefix would erase the text that was supposed to be resent).
- Reconverting the input history with `setComposingRegion` means erasing it with DELs once and resending it on commit. It increases traffic, but the result is correct.

### 6.2 Queries

| Call | Returns |
|---|---|
| `getTextBeforeCursor(n, flags)` | The `n` characters before the start of the selection (if the selection is empty, the last `n` characters of the editing buffer) |
| `getTextAfterCursor(n, flags)` | The empty string |
| `getSelectedText(flags)` | The selected text. `null` if the selection is empty |
| `getSurroundingText(before, after, flags)` | The last `before` characters of the editing buffer, and the cursor position at the end. Only IMEs on API 31 and later call it, since it was added in API 31 |
| `getExtractedText(request, flags)` | The whole editing buffer (the fullscreen input UI is disabled), with `partialStartOffset` and `partialEndOffset` -1, which mark the whole text. `GET_EXTRACTED_TEXT_MONITOR` is ignored: `updateExtractedText` is never called |
| `getCursorCapsMode(reqModes)` | 0 (no automatic capitalization) |

### 6.3 Key events

Keys arriving from the IME through `sendKeyEvent` and physical keys the IME did not consume are handled by the same rules.

| Key | Effect |
|---|---|
| Any key up | Ignored: keys act on down ([decisions/0082](../decisions/0082-ime-editing-model.md)). |
| `KEYCODE_DEL` | Sends DEL. If the input history is not empty, erases its last code point. If it committed composing text, resets (5.1). |
| `KEYCODE_ENTER`, `KEYCODE_NUMPAD_ENTER` | Sends CR, or CR LF with LNM, and resets. With the application keypad, Keypad Enter is sent as SS3 M (section 7.1 of [compose-input.md](compose-input.md)), and while the host set flag 1 of the kitty keyboard protocol, as `CSI 57414 u` (section 2.2 of [gate-policy.md](gate-policy.md)). |
| A key that produces HT, LF, or CR, also from the app's `sendKey` | The Tab or Enter key, with its modifiers, as below: the key encoding drops a control character with modifiers. |
| Keys that produce a character (`getUnicodeChar` is not 0, and the only modifier is Shift) | Commits the composing text, if any, and adds the character after it, like `commitText` of the character. If there was composing text, resets (5.1). |
| Anything else | Sends it with `vtfx-gate`'s key encoding and resets. |

When `KEYCODE_DEL` or another non-character key arrives while there is composing text, from the IME, a physical keyboard, or the app's API (an extra key bar and so on), the composing text is committed and sent first, and then the key is sent ([decisions/0082](../decisions/0082-ime-editing-model.md)).

When the app arms sticky modifiers (`TerminalSession.stickyModifiers`), the composing text, if any, is committed and sent first, without the modifiers, and the input history is reset, so that the modifiers apply only to what is typed after them, and not to text typed before that the IME corrects or reconverts later ([decisions/0082](../decisions/0082-ime-editing-model.md)).

### 6.4 Others

| Call | Effect | Return value |
|---|---|---|
| `performEditorAction(action)` | Same as Enter. | `true` |
| `performContextMenuAction(android.R.id.paste)` | Sends the clipboard content as a paste (`sendPaste` in `vtfx-gate`). The editing model sends `HostInput.ClipboardPaste`, which has no text: the text goes from the gate to `sendPaste` without passing through it ([decisions/0091](../decisions/0091-security-review-and-process.md)). Commits the composing text, and sends it and any difference not yet sent before the paste, even in the middle of a batch edit, so that the order of sending matches the order of input. Resets after the paste. Pastes through the app's API (`TerminalSession.paste`) are the same. | `true` |
| `performContextMenuAction(other)` | Does nothing. | `false` |
| `requestCursorUpdates(mode)` | Sends `CursorAnchorInfo` immediately for `CURSOR_UPDATE_IMMEDIATE`, and on each later change for `CURSOR_UPDATE_MONITOR` (section 7). | `true` |
| `clearMetaKeyStates(states)` | Does nothing (there is no meta key state). | `true` |
| `commitContent(...)` | Not accepted. | `false` |
| `performPrivateCommand(...)` | Does nothing. | `false` |
| `setImeConsumesInput(value)` | Does nothing. | `true` |
| Handwriting gestures | Not accepted (open). | Failure |
| `closeConnection()` | Commits the composing text if any, and sends it with the edits not sent yet, even during a batch edit, which the closing ends. Discarding it would lose the user's input, so it commits, like `EditText`. | None |

## 7. Display and notifications to the IME

- **Composing text**: Overlaid with an underline, starting at the terminal's cursor cell, and the terminal's cursor bar is drawn after the composing text. The terminal model is not changed. For each cell covered by the composing text, the colors of the IME's `BackgroundColorSpan`s covering that character are composited in span order over the terminal's default background, and the color of the last `ForegroundColorSpan` covering that character replaces the terminal's default foreground for both the character and its underline; characters without spans keep the terminal's default colors, other spans are ignored, and no contrast adjustment is applied ([decisions/0103](../decisions/0103-ime-colors-of-composing-text.md)). Only cells covered by the composing text are drawn, and a change of the colored ranges alone redraws the display without calling `updateSelection`. Text beyond the right edge of the line wraps to the next row. The part beyond the bottom edge of the screen and the part exceeding the limit of combining characters per cell are not shown (the IME is not trusted, so the work per frame is bounded by the screen size).
- **Input history**: vtfx shows nothing. Display is left to the host's echo (nothing is shown for password input without echo and the like).
- **`updateSelection`**: When the selection or the composing range of the editing buffer changes, the IME is notified with `InputMethodManager.updateSelection`. `BaseInputConnection` does not notify automatically, so vtfx calls it, also for changes that come without a call of the IME: a hardware key that the IME did not consume, an auto-repeat that replays what the IME committed for a key's press (section 7.1 of [compose-input.md](compose-input.md)), or a key of the app's API, types into the input history without a reset (6.3), and a reset empties the input history (5.2).
- **`CursorAnchorInfo`**: Sends the rectangle of the cursor cell as the insertion point, together with the rectangle of each character of the composing text. It is used to position the candidate window. The rectangles are in the grid's pixels, and the matrix maps them through the zoom of the display to the screen; those that the zoomed display does not show are flagged `FLAG_HAS_INVISIBLE_REGION` (section 16 of [compose-input.md](compose-input.md)). While the IME monitors (`CURSOR_UPDATE_MONITOR`), it is sent them again on edits, cursor moves, zoom changes, and whenever the view's location on the screen changes (watched before each draw until monitoring stops or the view is detached; a request that arrives while the view is detached, before the connection closes, does not start watching).

## 8. Threads

IME calls arrive on the UI thread. `vtfx-compose` operates the editing model of `vtfx-input` through the lock of `TerminalSession` in `vtfx-session`. Sends from an extra key bar and resets caused by host output may come from other threads (section 2.2 of [session-and-threads.md](session-and-threads.md), [decisions/0084](../decisions/0084-session-and-threads.md)). The editing model itself does not assume a particular thread and only requires being called from one thread at a time (section 1.4 of [session-and-threads.md](session-and-threads.md), [decisions/0084](../decisions/0084-session-and-threads.md)). Sending is handed to `HostWriter`, and writing to the host may be done across threads.

## 9. Verification

- Replay the `ic` events of traces recorded with `tools/ime-probe` into the editing model of `vtfx-input` in order.
- The expected sent content is kept, separately from the traces, as a table owned by humans. The recording tool does not send exactly what this document does (it sends a committed `\n` as is, where this document sends CR), so the `send` events recorded in traces are not used as expected values.
- The replay tests are gates. The emulator e2e with a real IME is for reports (requirement 7.2).
- The IME is not trusted, so the invariants and what the host receives are checked against sequences of calls with arbitrary arguments (`HostileImeTest` and the fuzzing `ImeFuzzer`; section 12 of [testing.md](testing.md)).

## 10. Open questions and unverified items

| Item | Contents |
|---|---|
| Autocorrect of misspellings, and undoing it | Observed only on API 29, with Gboard 18.4 on a real device (`helo` corrected to `hello`, and back by choosing the suggestion), where the bytes sent were correct ([research/ime-gboard-api29.md](../research/ime-gboard-api29.md)). No trace has it: `teh` is not corrected in the recordings. |

What remains to be checked on real devices, IMEs other than Gboard and voice and handwriting input among them, is in [device-checks.md](../device-checks.md) (sections 2, 9, 13, and 15).

## 11. Details of the editing model

What `ImeEditor` does in the cases that the tables of section 6 leave open ([decisions/0082](../decisions/0082-ime-editing-model.md)).

| Case | Behavior |
|---|---|
| `setComposingRegion` with a range that does not end at the cursor | Rejected (`false`). Making it composing text would leave committed text after the composing text, against invariant 1. An empty range finishes the composition, as in `BaseInputConnection`. |
| `replaceText` while there is composing text | The composing text is committed first, then the range is replaced, and the whole result becomes the input history. |
| A character key while there is composing text | The composing text is committed, and the character is added after it. The composing text is not replaced by the character. Then the input history is reset, so that the IME, which still has the composing text, restarts ([decisions/0082](../decisions/0082-ime-editing-model.md)). |
| BS or a non-character key while there is composing text | The composing text is committed and sent, then the key is sent, so that the host receives them in the order typed, and the input history is reset. This applies to keys from the IME, from physical keyboards, and from the app's API alike. |
| Key up | Ignored, whatever key it is. No state tracks which downs have had their ups. |
| The part of `deleteSurroundingText` before the input history | One DEL per UTF-16 code unit, since the content of that text is unknown and cannot be counted in code points (`deleteSurroundingTextInCodePoints` counts code points). At most the limit of the input history in total (section 6.1). |
| Text from the app (`TerminalSession.sendText`, `ImeEditor.typeText`) | The composing text is committed and sent, then the text, each line break as Enter, at once even during a batch edit, since the app's call is not part of the IME's edit. The app's text, and its Enter keys, do not take the sticky modifiers, which stay armed; the composing text, which the user typed, takes them if they were armed before it (section 8 of [compose-input.md](compose-input.md)). The input history is then reset, so that the IME never sees the app's text, which may be a secret such as a saved password. The reset restarts the IME if it had composing text, and otherwise tells it the new selection (5.2) ([decisions/0082](../decisions/0082-ime-editing-model.md)). |
| Control characters that are not sent (4.2) | Removed from committed, composing, replacement, and character key text before it enters the editing buffer. |
| A committed newline | A line feed alone is the Enter key, unless it follows a paste in the same batch edit, when it is a paste too (4.2; [decisions/0082](../decisions/0082-ime-editing-model.md)). Not part of `HostInput.Text`: it is sent as the Enter key (`HostInput.Key`), so that what Enter sends (CR, or CR LF with LNM) is decided by the key encoding alone. The editing buffer is then reset (5.1). Committed text with any other line break is a paste (`HostInput.Paste`, 4.2; [decisions/0082](../decisions/0082-ime-editing-model.md)). Text from the app's `sendText`, and a character key of a line break, are typed: each `\n`, `\r`, or `\r\n` is sent as the Enter key, CR LF as one. |

The limit of the input history is an argument of `ImeEditor` (`maxHistoryLength`, by default 1024 code points).

## 12. The view the IME connects to

The IME connects to `TerminalInputView` in `vtfx-compose`, a `View` that the `Terminal` composable lays out behind the grid with the same bounds ([decisions/0082](../decisions/0082-ime-editing-model.md)).

- `onCreateInputConnection` fills `EditorInfo` (section 3) and returns `TerminalInputConnection` itself. No wrapper of Compose's text input sits between them, so every call of section 6, `replaceText` included, reaches the editing model as the IME made it.
- The view draws nothing and is not exposed to accessibility services (the rows over it are). A tap on the grid moves the focus to the view and shows the software keyboard; a tap that the host gets as a click only moves the focus (section 2 of [compose-input.md](compose-input.md)), and `TerminalState.showKeyboard()` and `hideKeyboard()` let the app show and hide the keyboard (section 5 of compose-input.md).
- Its coordinates are the grid's, which is what `CursorAnchorInfo` (section 7) is computed in.
- Physical keys reach it while it has the focus: first the app's handler before the IME (`dispatchKeyEventPreIme`), then the IME, then `onKeyDown` and `onKeyUp` for the keys the IME did not consume (6.3).

## 13. Target IMEs and direct input

The IMEs that vtfx is checked with ([decisions/0082](../decisions/0082-ime-editing-model.md)):

| IME | Languages | Position | How it is checked |
|---|---|---|---|
| Gboard | Japanese (QWERTY), English | Required | Replay of the traces in `spec/ime` (gate), emulator e2e (report) |
| Gboard | Korean (두벌식) | For reports | Replay of the Korean traces in `spec/ime` (gate), emulator e2e (report) |
| Gboard | Handwriting input | Unverified. Handwriting gestures are not accepted (6.4) | Checks on real devices ([device-checks.md](../device-checks.md), section 2) |
| Gboard | Voice input | Unverified | Checks on real devices, left for later ([decisions/0092](../decisions/0092-device-checks-by-agents.md)) |
| Samsung Keyboard, SwiftKey, Simeji | Japanese, English | Unverified. Working is the goal but not guaranteed | Checks on real devices, left for later ([device-checks.md](../device-checks.md), [decisions/0092](../decisions/0092-device-checks-by-agents.md)) |

The IME sees only the input history and the composing text (invariant 4, at most the limit of the input history), and personalized learning is always off (section 3). Rewrites of committed text within the input history are accepted and sent as differences (4.1), and take effect as intended only while the host edits a line (4.3).

**Direct input.** By default the IME gets `TYPE_CLASS_TEXT` with `NO_SUGGESTIONS` (section 3). Gboard's English keyboard then commits each letter as it is typed, so each key reaches the host, and Japanese and Korean conversion work. Some IMEs keep a whole English word as composing text until a space, so an app that acts on each key (vim in normal mode, and so on) gets nothing until then. For these, the app can switch `TerminalSession.directInput` on, for example from a key on its extra key bar. The IME then gets `VISIBLE_PASSWORD` with `NO_SUGGESTIONS` and commits one character at a time without composition; most IMEs then offer no Japanese or Korean input, so the user switches between the two. Switching commits and sends the composing text, resets the input history, and restarts the input. Keys from a physical keyboard that the IME does not consume, and `sendKey` and `sendText` from the app, are sent at once in either mode (6.3).
