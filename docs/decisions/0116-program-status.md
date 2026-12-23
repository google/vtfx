# The status of programs (OSC 7501)

- Status: Approved
- Date: 2026-12-23
- Related: Requirements 6.1 and 6.5 of [REQUIREMENTS.md](../REQUIREMENTS.md), section 13 of [emulation.md](../design/emulation.md), section 3 of [gate-policy.md](../design/gate-policy.md), section 2 of [session-and-threads.md](../design/session-and-threads.md), [0081](0081-resource-limits.md), [0083](0083-gate.md), [0087](0087-public-api.md), the [Program Status Protocol](https://www.superlogical.com/rex/docs/build/program-status)

## Background

A user who runs coding agents or long builds in several terminals has to open each one to see which waits for an answer and which is done. The bell tells neither which of the two it is nor what is asked. The Program Status Protocol lets a program say so with OSC 7501, and leaves how to show it to the terminal. An app cannot support it by itself, since vtfx has no handlers for escape sequences (topic 8 of [0087](0087-public-api.md)).

## 1. vtfx keeps the statuses, and the app decides what to do with them

vtfx parses the reports, keeps the records, and ends them as the protocol says (section 13 of [emulation.md](../design/emulation.md)). `TerminalSession` exposes them as typed state, like `title`. Which status to show, for how long, whether to notify, and how often is up to the app, and so is dropping `working` and `blocked` when the connection ends, which vtfx does not see.

**Why.** The lifetime of the records depends on what only the emulator sees (OSC 133, RIS), and the limits have to hold before anything is stored. What to show depends on the app's UI.

**Alternatives considered.**
- **Pass the reports on as events**: every app would have to write the records, the limits, and the lifetimes.
- **Give the most urgent status only**: the order of urgency is a choice of the UI, and an app may list the statuses.
- **A method that tells the session that the host ended**: an app that knows the connection ended can leave out the two states itself.
- **Expose `progress`**: no app shows it yet; a property can be added compatibly.

**Impact of reversing.** Remove `ProgramStatus`, `ProgramStatusReport`, `ProgramStatusTable`, and their uses.

## 2. Off by default

`TerminalSession` takes `acceptsProgramStatuses`, false by default. While it is false, reports are ignored and the query for support is not answered.

**Why.** Programs send reports to a terminal that answers the query. An app that does not show the statuses would claim a support that its user does not see, and would receive text that may be confidential for nothing.

**Alternatives considered.**
- **Always on**, like the other sequences: wrong for each app that does not show the statuses, which is every app at first.
- **On when the listener overrides the callback**: cannot be told without reflection.
- **Part of `GatePolicy`**: the policy is about effects outside the terminal; a report has none.

**Impact of reversing.** Remove the parameter, and keep a table in every terminal.

## 3. Only the start of a prompt is taken from OSC 133

OSC 133 `A` removes the `working` and `blocked` records. The other marks are ignored. With a shell that does not send it, the record of a program that died stays until another report or a reset.

**Why.** The protocol requires it, and it is how the record of a program that crashed ends. Guessing the prompt from the screen could remove the record of a program that still waits.

**Impact of reversing.** Remove `Emulator.shellIntegration`.

## 4. The text of a report

1. `title` and `message` lose line separators, bidirectional controls, and other default-ignorable characters, except ZWJ, ZWNJ, and the variation selectors.
2. `ProgramStatus.toString` leaves both out.
3. Text that is not valid UTF-8 discards the report, which the protocol does not say.

**Why.** Apps show the text outside the terminal, such as in tabs and notifications, next to text of their own. The protocol advises terminals to disarm such characters there, and as for titles (topic 5 of [0081](0081-resource-limits.md)), vtfx does it once for all apps. Emoji and some scripts need the characters that stay. The text can hold arguments of commands and answers of agents, and an app may log the object without thinking of it. Replacing malformed bytes would show text that the program did not send.

**Impact of reversing.** Remove `ProgramStatusReport.cleaned`; for item 2, add the properties to `toString`.

## 5. A revision tells a new report from a repeated one

`ProgramStatus.revision` grows with each report that changes a record, and a report that repeats its record changes nothing, though it counts as an update when the oldest record is dropped.

**Why.** An app stops showing `done` once the user has seen it, while the record stays. If the same program finishes again with the same message, that has to show again; but programs also repeat the current report, for example when they redraw, and that must not. The contents alone cannot tell the two apart, since the states between two reports may be collapsed into one notification.

**Alternatives considered.**
- **A method to remove a status once seen**: a repeated report would then bring it back.

**Impact of reversing.** Remove the property, and let apps compare the contents.

## 6. Control characters in a report are dropped by the parser

The parser drops C0 controls and DEL from any OSC string (section 2 of [emulation.md](../design/emulation.md)). So a report with a raw control character is read as if it was not there, where the protocol skips the pair, and it does not count to the 4096 bytes.

**Why.** The characters cannot reach the text of a report, which is in base64, so the difference is harmless, and an exception in the parser for one command is not worth it.

**Impact of reversing.** Hand the controls to `oscDispatch`, and drop them in each other command.
