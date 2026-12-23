# Session, threads, resize, and lifecycle

This document describes the thread conventions of all modules, the terminal session (`TerminalSession` in `vtfx-session`) and its boundary with the display (`vtfx-compose`), resizing, and the lifetime of the session. The module structure is in [architecture.md](architecture.md), and the threads of the IME calls in section 8 of [ime-contract.md](ime-contract.md).

## 1. Thread conventions

### 1.1 Modules that do not depend on Android do not assume a thread

`vtfx-core`, `vtfx-input`, `vtfx-gate`, `vtfx-session`, `vtfx-font`, and `vtfx-font-gate` do not assume a particular thread (the main thread or the like) and have nothing equivalent to a `Looper`. They can be used from any thread, and outside Android (JVM tests, JVM programs). Only the Android modules, `vtfx-gate-android`, `vtfx-compose`, and `vtfx-font-gate-android`, deal with the main thread ([decisions/0084](../decisions/0084-session-and-threads.md)).

### 1.2 Thread categories

The KDoc of each public type says which of the following it is ([decisions/0084](../decisions/0084-session-and-threads.md)). Annotations are not used for this in the JVM modules.

| Category | Meaning |
|---|---|
| Immutable | Usable from any thread. |
| Thread-safe | May be called from multiple threads at the same time. |
| Not thread-safe | Do not call concurrently. Which thread it is called from does not matter. The caller serializes (with a lock or anything else that creates a happens-before relation between calls). |
| Main-thread-only | Call only on the main thread. Nothing checks it at run time. |

### 1.3 Calling the app's code

Rules common to calls of callbacks, listeners, and interfaces the app implements (`HostConnection` and so on) ([decisions/0084](../decisions/0084-session-and-threads.md)):

1. **Thread**: Unless stated otherwise, the app's code is called synchronously on the same thread as, and within, the call that triggered it. Anything called on another thread says so explicitly.
2. **Locks**: The app's code is not called while holding the library's internal locks. Only locks for serializing calls are an exception, and holding them is stated explicitly (`HostWriter`, the input lock and the output lock of `TerminalSession`).
3. **Reentry**: The app's code does not call the object that called it. Where it can be detected, it is detected with `check` and becomes `IllegalStateException`. Notifications called after releasing locks and finishing processing may explicitly allow calling the object that called them (`TerminalSessionListener`).
4. **Exceptions**: The app's code does not throw. If it does, the exception propagates to the caller as a programming error and is not swallowed; the state of the object after it propagates is not guaranteed. Failures that the platform documents for what the app's code does, such as no app to open a URL, are not exceptions in this sense: the interface returns them as values (`UrlOpener.open` returns an `OpenUrlResult`), and the implementation converts only the exceptions it expects for them (`ActivityNotFoundException` and `SecurityException` from `startActivity` in `AndroidUrlOpener`) and lets any other propagate. vtfx catches nothing around the call ([decisions/0083](../decisions/0083-gate.md)).

### 1.4 Application per module

| Module | Type | Category and conventions |
|---|---|---|
| vtfx-core | `Terminal` | Not thread-safe. `TerminalEventListener` is called on the same thread within `write`, and must not call `Terminal` (detected). |
| vtfx-core | Values such as `TerminalSnapshot`, `LineSnapshot`, `TerminalColorScheme`, `CursorStyle`, `KeyStroke`, `Hyperlink`, `LinkPattern`, `TerminalLimits` | Immutable. Unchanged `LineSnapshot`s are shared across snapshots; `Terminal` caches them on its lines under the caller's serialization, and `LineSnapshot`'s cached content hash is an atomic `Int` write of a deterministic value, so sharing them across threads is safe. |
| vtfx-input | `ImeEditor` | Not thread-safe. `Listener` is called on the same thread within the editing call. `TerminalSession` serializes the calls with its state lock (section 2.2). |
| vtfx-gate | `HostWriter` | Thread-safe. Calls `HostConnection.write` holding a lock for serialization. |
| vtfx-gate | `TerminalGate`, `GatePolicy` | `TerminalGate` has no state of its own and is thread-safe if its dependencies are. `GatePolicy` is immutable. |
| vtfx-gate | `HostConnection` | Implemented by the app. Called from any thread, one call at a time in order (never concurrently or nested). Must not block (queue and send on another thread). Must not call vtfx from within. |
| vtfx-gate | `ClipboardAccess`, `UrlOpener` | Implemented by the app or by vtfx-gate-android. May be called from any thread, so implement them thread-safely. |
| vtfx-gate-android | `AndroidClipboard`, `AndroidUrlOpener` | Thread-safe. |
| vtfx-session | `TerminalSession` | Thread-safe (section 2.2). |
| vtfx-session | `TerminalSessionListener` | Called on the thread of the triggering call, without holding the session's locks. May call the session (section 2.5). |
| vtfx-compose | `TerminalDisplay` inside `Terminal`, `TerminalState` | Main-thread-only. `TerminalDisplay` forwards notifications from the session to the main thread. |
| vtfx-compose | `TerminalStyle` | Immutable. |
| vtfx-font | `FontFile`, `FaceInfo` | `FontFile` holds no state; `sanitize` takes up to seconds and is called on a background thread. `FaceInfo` is immutable. |
| vtfx-font-gate | `SanitizedFont`, `SanitizedFamily`, `FontLimits` | Immutable. |
| vtfx-font-gate-android | `SanitizedTypefaces` | Thread-safe. |

## 2. The terminal session

### 2.1 Responsibility

`TerminalSession` ties together the terminal of `vtfx-core`, the IME editing model of `vtfx-input`, and the `TerminalGate` of `vtfx-gate`: it interprets host output, sends user input, and handles host requests (requirements 3 and 4.1). It does not depend on Android, Compose, or kotlinx-coroutines, so JVM programs can emulate a terminal without a UI, and app tests can use the same session as production, synchronously, without Robolectric or virtual time ([decisions/0084](../decisions/0084-session-and-threads.md)). There is no separate headless type.

The session takes the app's `HostConnection` as its first argument and hands it at once to the `HostWriter` it creates; it does not keep the connection ([decisions/0084](../decisions/0084-session-and-threads.md)). Likewise it hands `ClipboardAccess` and `UrlOpener` to the `TerminalGate` without calling them ([decisions/0083](../decisions/0083-gate.md)). Which modules may use the members of these types is checked by the boundary check (section 5 of [architecture.md](architecture.md)).

The session holds only the state of the terminal session. The state of a display is held by a `TerminalDisplay` per `Terminal` composable in `vtfx-compose`:

| vtfx-session (`TerminalSession`) | vtfx-compose (`TerminalDisplay` per `Terminal`) |
|---|---|
| The terminal, `TerminalGate`, `feed`, and handling requests to the gate (outside the lock) | Forwarding notifications to the main thread |
| Bells, titles, and the statuses of programs, and their notifications | Invalidating rendering |
| `ImeEditor`, and deciding to reset the input history (5.1 of [ime-contract.md](ime-contract.md)) | The connection with the IME's `View` |
| Sending keys, text, pastes, mouse reports, and focus reports; opening URLs | The scrollback position, following scrollback, the selection, and copying it |
| `stickyModifiers`, `directInput` | Batching resizes over 150 ms (section 3.2) |
| `resize` (applied immediately), `snapshot`, modes | Waiting up to 200 ms to draw during synchronized output (mode 2026) |
| `colors` (`TerminalColorScheme`), `cursorStyle` (`CursorStyle`), and answering color and cursor queries from them (with host overrides) even without a display | Drawing the snapshot's `defaultColors`, `defaultCursorStyle`, and host overrides with `TerminalStyle` (`font`, `padding`, `backgroundOpacity`, highlight colors) |

The display receives screen changes, appearance changes (a lightweight redraw that does not move scrollback or touch selection, search, or IME state), sent input, and requests to restart the IME or to tell it the selection after a reset through `SessionObserver`, an `@InternalVtfxApi` interface. Several observers may be registered (`CopyOnWriteArrayList`), so two `Terminal`s showing the same session at once are both updated. IME operations of the display, including reading the composing text for drawing, go through `TerminalSession.edit` (`@InternalVtfxApi`), which runs the operation on `ImeEditor` inside the session's lock. Color queries (OSC 4, 10, 11, and 12) are resolved inside `vtfx-core` under the state lock from the host's colors or the session's `TerminalColorScheme`, so sessions answer them even without a display (section 12 of [emulation.md](emulation.md), [decisions/0114](../decisions/0114-terminal-appearance-in-the-session.md)). The display reads the app's color scheme, cursor defaults, and host overrides from one snapshot per draw pass so that padding and grid stay consistent.

`title` is read from the session, and its changes are reported with `onTitleChanged`; `programStatuses` (section 13 of [emulation.md](emulation.md)) likewise with `onProgramStatusesChanged`; `stickyModifiers` likewise with `onStickyModifiersChanged`. An app that shows them in Compose copies them into its own state. `directInput` is changed only by the app, so it is not reported.

### 2.2 Locks

`TerminalSession` is thread-safe: any operation may be called from any thread, and the calls are serialized internally. It has three locks:

- **The state lock** guards the terminal, the IME editing model, and the fields. It is fair (`ReentrantLock(true)`), so that a thread waiting for it, such as the main thread taking the screen for a frame or handling a key, gets it when the holder releases it. While output floods, `feed` takes it again for each chunk at once, and an intrinsic lock may hand it back to the feeding thread for hundreds of milliseconds ([decisions/0084](../decisions/0084-session-and-threads.md)). A reader waits for at most the `feed` that holds the lock, which interprets one chunk of the app's.
- **The output lock** serializes `feed` from the interpretation of the output to the end of the gate's handling of its requests, so that the replies and OSC 52 clipboard writes of separate `feed` calls are not reordered. It guards no state. It is taken before the state lock, and held while `HostConnection.write` and `ClipboardAccess` run for the gate's requests, which is the exception for locks that serialize calls (rule 2 of section 1.3), but not while the session tells the observers or the listener. It is fair (`ReentrantLock(true)`), like the input lock ([decisions/0084](../decisions/0084-session-and-threads.md)).
- **The input lock** serializes user input up to sending, so that the host receives it in the order the IME editing model produced it, also from several threads. It is taken before the state lock and held while `HostConnection.write` runs for the input, which is the exception for locks that serialize calls (rule 2 of section 1.3). It is fair (`ReentrantLock(true)`): while one thread is inside `HostConnection.write`, the threads with input take it in the order they came.

An input operation (keys, text, pastes, sticky modifiers, direct input, mouse and focus reports, and IME operations through `edit`) takes the input lock, then runs on the editing model inside the state lock, collecting what to send; it sends after releasing the state lock, holding only the input lock; then, without either lock, it notifies the observers and the listener.

`feed` takes the output lock, interprets the output inside the state lock, and collects there what it has to report and the requests to the gate (replies to queries and OSC 52), in the order they arose. After releasing the state lock, still holding the output lock, it hands the requests to the gate. Then, without any lock, it applies a reset of the input history if the output moved the cursor to another line (as an input operation, which tells the observers and the listener, unless an input operation on another thread already applied it before its edit), and notifies the observers, the bell, and the title. So the replies and clipboard writes of each `feed` reach the app in the order the output was interpreted, also when several threads feed, and before a listener or observer that calls the session (feeding more output or sending input) can add its own. The values of queries (the cursor position and so on) are fixed by the state when the requests were collected, so handling them after the state lock does not change the replies. If the app's code behind the gate throws, the exception propagates before the reset is applied and before the observers and the listener are told of the output (rule 4 of section 1.3): the terminal has interpreted the output, and the next input operation applies the reset, but a display may not draw the output until the next `feed`, the bell of that `feed` is not told, and its title is told by the next `feed`. Handling the requests after the notifications would keep them on such an exception, but would let a listener's calls reach the host before the replies.

### 2.3 Calling the app's code

The session calls the app's `HostConnection`, `ClipboardAccess`, and `UrlOpener` on the thread that called the operation for user operations, and on the thread that called `feed` for host requests. None is called holding the state lock. `HostConnection.write` for user input is called holding the input lock, `HostConnection.write` and `ClipboardAccess` for host requests holding the output lock, and every call of it holds the lock of `HostWriter`, which serializes the calls. `ClipboardAccess.read` for `pasteFromClipboard` is called before taking any lock.

### 2.4 Reentry

Calls back into the session that would break its state are detected with `check` and throw `IllegalStateException` (rule 3 of section 1.3):

- `feed` from within `HostConnection.write` is detected at the entry of `feed`. It fails as soon as `feed` is called, not only when a reply arises, so it is found regardless of host output. A host that answers at once, such as a local loopback, hands its output to another task.
- Sending input (`sendKey` and so on) from within `HostConnection.write` is detected at the entry of the input operation, before the IME editing model changes. The input lock is reentrant, so the check in `HostWriter` alone would come after the model had taken the input for sent.
- Sending input or calling `feed` from within an operation that `edit` runs, which holds the session's lock, is detected the same way.
- Sending input or calling `feed` from within the app's code that the gate calls for host requests (`ClipboardAccess` for OSC 52), which runs holding the output lock, is detected at the entry of the input operation or of `feed`. The output lock is reentrant, so a nested `feed` would otherwise send its replies before the rest of the outer one's.

### 2.5 Notifications

`TerminalSessionListener` is called on the thread of the triggering call, after the locks are released and the processing is finished, so a listener may call the session (the exception in rule 3 of section 1.3). Bells, titles, and the statuses of programs come on the thread that called `feed`, once per `feed` (with the last title the output set, and the statuses at its end if they differ from those before it); resizes on the thread that called `resize`; sticky modifiers on the thread that changed them. Nothing is forwarded to the main thread: `vtfx-compose` does that for the display itself.

`onResize`, `onTitleChanged`, `onProgramStatusesChanged`, and `onStickyModifiersChanged` report the latest value, without holding a lock (`LatestValueNotifier`). Each change is recorded inside the state lock, in order. If another thread changes the same value while one thread is reporting, the reporting thread reports the change as the latest value after its listener returns, and intermediate values are collapsed. So even when the value is changed from several threads, the last notification is the current value. A listener that changes the value is told again after it returns, not inside its own call. Used from a single thread (as Compose's `Terminal` does for the size and the modifiers), notifications arrive on the thread that made the change, within that call.

`SessionObserver` is called the same way: on the thread that made the change, without the session's locks held.

### 2.6 Lifetime

The session holds no resources besides memory and schedules no timers, so there is no `close()`; dropping it lets GC collect it. The app owns the session, and it may outlive any `Terminal` that displays it (section 4).

## 3. Resize

### 3.1 The session

`TerminalSession.resize(columns, rows, cellWidthPixels, cellHeightPixels)` resizes the terminal at once, and calls `TerminalSessionListener.onResize` if the size changed, if the size of a cell in pixels changed, or if it is the first `resize` of the session, even when the size is the one the session was created with ([decisions/0084](../decisions/0084-session-and-threads.md)). The app can therefore wait for the first `onResize` before starting the host (for example, before requesting the PTY), instead of starting it with the constructor's size and resizing it right away. The first report is per session, not per `Terminal`: a `Terminal` recreated after a configuration change does not report the same size again. A `resize` that fails its argument checks does not count as the first.

`onResize(columns, rows, widthPixels, heightPixels)` reports the size in cells and in pixels, where the pixels are the size of a cell that a display gave times the number of cells, or 0 by 0 if none was given ([decisions/0080](../decisions/0080-kitty-graphics.md)). Notifying the host (an SSH window-change request, TIOCSWINSZ on a PTY) depends on the connection, so the app does it from `onResize`.

The size is from 1 to `TerminalLimits.MAX_DIMENSION` in each direction, and a cell from 0 to 1000 pixels on each side, both 0 or neither. Before any `resize`, the session has the size given to its constructor, 80 × 24 by default (`DEFAULT_COLUMNS`, `DEFAULT_ROWS`).

### 3.2 The display

`Terminal` computes the number of columns and rows from its size inside the padding of `TerminalStyle`, and gives them, with the size of a cell in pixels, to its `TerminalDisplay` on every layout ([decisions/0084](../decisions/0084-session-and-threads.md)):

- The first size of a `TerminalDisplay` is applied to the session at once, also for a `Terminal` recreated after a configuration change.
- Later sizes are applied only after the size has stayed the same for 150 ms (`RESIZE_DELAY_MILLIS` in `TerminalDisplay`), so that during the animation of showing the keyboard or rotating, the reflow and the notification to the host (SIGWINCH) happen once. The same mechanism covers rotation, multi-window, and foldables; the state of the IME animation (`WindowInsetsAnimation`) is not used.
- During the animation, drawing keeps the grid of the old size, clipped to the composable.
- Where its constraints leave the size free, `Terminal` takes 80 × 24 cells, or as much of that as the constraints allow. Laid out with no width or height, it logs a warning and does not resize the session ([decisions/0085](../decisions/0085-compose-interaction.md)).

### 3.3 Reflow

`vtfx-core` (`Emulator.resize`, `Reflow`) handles a size change as follows ([decisions/0084](../decisions/0084-session-and-threads.md)):

- When the width changes, the main screen and the scrollback are reflowed. The cells of a run of rows joined by autowrap (a logical line) are laid out again at the new width, and a wide character that does not fit at the end of a row goes to the next row. The blank that autowrap left at the end of a row before such a character is not a character, so it is not laid out again, unless the cursor is on it. A space the host wrote there remains as a character; a cell the host erased cannot be told from an empty one and is treated as empty. Link detection and copying a selection use the same judgment (`Line.endsWithWidePadding`). Trailing blanks of a logical line are dropped, except up to the cursor.
- The cursor moves along with the character it was on. It is reflowed as an insertion point: a cursor waiting to wrap (right after writing in the last column) is treated as the position where the next character will be written, so it stays right after the character just written; if that position is exactly the end of a new row, it stays waiting to wrap.
- The screen shows the last rows, ending at the last row with content or the cursor, and the rows above it are the scrollback. When the height decreases, upper rows move to the scrollback so that the cursor stays on the screen, and when it increases, they come back from the scrollback. If the rows below the cursor do not fit, the screen starts at the cursor's row and the rows below the screen are dropped, as alacritty drops them, so that the cursor stays on its line and the next output does not overwrite another line.
- The alternate screen is not reflowed: it is cut or padded with blanks, because apps on it (vim, htop, and so on) learn the new size and redraw. While it is shown, the saved cursor of the main screen (mode 1049) is reflowed with the main screen.
- The other saved cursors (DECSC) are not reflowed. DECRC clamps them to the screen, and restores a cursor waiting to wrap only if it lands in the last column, since a cursor waits to wrap nowhere else.
- A wide character cannot be shown at width 1, so it is dropped when the width becomes 1. A cursor on it stays at the insertion point where it was, on the same row, waiting to wrap if that row is full.
- A resize does not count as the cursor moving to another line, so it does not reset the IME input history (5.1 of [ime-contract.md](ime-contract.md)).

## 4. Lifecycle

The app owns the `TerminalSession` and keeps it outside the composable, for example in a `ViewModel` as the sample app does. When the composable goes away and is recreated, for example after a configuration change, the content and the modes are kept in the session, and the input `View` reconnects to the session when focus returns to the recreated composable ([decisions/0084](../decisions/0084-session-and-threads.md)). The IME input history is not kept: the session loses focus when the `View` leaves the screen or the window loses focus, which resets it (section 5.1 of [ime-contract.md](ime-contract.md)).

The display state goes away with the composable. The `TerminalState` passed to it keeps the scrollback position, the search, and the zoom and pan for the recreated `Terminal`, also through the instance state with `rememberTerminalState()`; a rotation resizes and reflows the screen, which numbers the lines again, so the recreated `Terminal` then shows the bottom while keeping the zoom and pan (sections 5 and 16 of [compose-input.md](compose-input.md), [decisions/0095](../decisions/0095-keeping-the-view.md), [decisions/0100](../decisions/0100-zoom-fling-loupe-and-scrolling.md)).

Rotation, multi-window, and foldables are all treated as combinations of "the display size changes" and "the Activity is recreated", with no handling specific to each. They are tested through reflow and height changes (`TerminalTest` in vtfx-core), batching sizes (`TerminalDisplayTest`), the first report (`TerminalSessionTest`), and recreating the composable (`TerminalSemanticsTest.sessionOutlivesTheComposable`).
