# Embedding guide

This shows how to embed vtfx in an Android app. How to use it without a UI from JVM programs and app tests is in section 8. The KDoc is the canonical source for the contract of each API (threads, when things are called, what null means). A working example is in `vtfx-sample` (`SampleViewModel` and `MainActivity`).

## 1. Dependencies

Apps depend on `vtfx-compose`. `vtfx-compose` transitively exposes the other modules (`vtfx-core`, `vtfx-gate`, `vtfx-gate-android`, `vtfx-session`, `vtfx-font`, `vtfx-font-gate`) for the types the public API uses and for the Android implementations. JVM programs without a UI depend on `vtfx-session` (section 8).

Declarations marked `@InternalVtfxApi` are not public API ([decisions/0087](decisions/0087-public-api.md)). Apps must not opt in.

minSdk is 29 (section 7 of [architecture.md](design/architecture.md)).

The public API assumes use from Kotlin. Use from Java is out of scope (requirement 4.2).

## 2. Creating a session

`TerminalSession` ties together the terminal state and the user's input, and the app owns it. Put it in a `ViewModel` or the like to keep it across configuration changes. `TerminalSession` and `TerminalSessionListener` are in the `com.google.vtfx.session` package.

```kotlin
class TerminalViewModel(application: Application) : AndroidViewModel(application) {
    val session = TerminalSession(
        // Sending to the host. vtfx passes everything it sends to the host through here.
        connection = { bytes -> channel.send(bytes) },
        clipboard = AndroidClipboard(application),
        urlOpener = AndroidUrlOpener(application),
        listener = object : TerminalSessionListener {
            override fun onResize(columns: Int, rows: Int, widthPixels: Int, heightPixels: Int) {
                // Tell the host with SSH window-change or the PTY's TIOCSWINSZ, pixels included.
                channel.resize(columns, rows, widthPixels, heightPixels)
            }
        },
    )
}
```

- `connection` is the app's connection to the host (`HostConnection`). `TerminalSession` passes it to vtfx-gate right away, and all bytes vtfx sends to the host (keys, IME input, pastes, replies to queries, mouse) are assembled by vtfx-gate and passed to `HostConnection.write` (section 2.1 of [session-and-threads.md](design/session-and-threads.md), section 2 of [gate-policy.md](design/gate-policy.md)).
- `HostConnection.write` must not block, throw, or call back into vtfx; its KDoc says on which threads it is called and why. If sending can block, queue the bytes and send them on another thread. For a host that replies locally right away, pass its output to `feed` in a separate task (`Handler.post` and so on), since calling `feed` within `write` throws `IllegalStateException` (section 1.3 of [session-and-threads.md](design/session-and-threads.md)). When implementing `ClipboardAccess` and `UrlOpener` yourself, follow their KDoc: both are called on any thread, and `UrlOpener.open` returns the failures that the platform documents as a `UrlOpenerResult` instead of throwing (section 5.3 of [gate-policy.md](design/gate-policy.md)).
- If `clipboard` and `urlOpener` are omitted, the clipboard and opening URLs are denied.
- When starting the host's session, set `TERM=xterm-256color` and `COLORTERM=truecolor` (in SSH's pty-req and environment requests, or in the PTY's environment). vtfx supports truecolor SGR and the `xterm-256color` terminfo except for a few features, which section 6 of [emulation.md](design/emulation.md) lists, and ships no terminfo of its own.
- `onResize` also passes the size of the text area in pixels (`widthPixels`, `heightPixels`), which are 0 until a `Terminal` has given the size of its cells. Pass them to the host as well if it accepts them: programs that show images (the kitty graphics protocol) choose the size of an image from them. Hosts that do not take pixels can ignore the last two arguments.
- The kitty graphics protocol is on by default, with 32 MiB for the decoded pixels of the images (`TerminalLimits.maxImageBytes`). Images are sent in the host output, so only direct data works, which is what programs send over SSH. Set `maxImageBytes` to 0 to turn the protocol off (section 9 of [emulation.md](design/emulation.md)).
- The policy for requests with external effects can be changed with `GatePolicy`. The default is the safe side (OSC 52 reads and writes are denied, writes are limited in length when allowed, and the URLs that can be opened are http and https; sections 4 and 5 of [gate-policy.md](design/gate-policy.md)). To relax it, the app specifies it explicitly: for example, `GatePolicy(allowClipboardWrite = true)` lets remote copy in tmux and vim set the clipboard.
- Match the width of East Asian Ambiguous (`ambiguousWidth`) with the host's setting (vim's `ambiwidth` and so on) (section 7 of [emulation.md](design/emulation.md)). Private use characters, such as the icons of Nerd Fonts, are one cell wide with either setting, as the hosts' `wcwidth()` counts them; vim with `ambiwidth=double` needs `setcellwidths()` to count them so.
- Pass the initial `colors` (`TerminalColorScheme`, default `TerminalColorScheme.Dark`) and `cursorStyle` (`CursorStyle`, default `CursorStyle.Default`) to the `TerminalSession` constructor so that the first frame and early host queries (such as vim or fish sending OSC 11 or DECRQSS at startup) use them right away. Update `session.colors` and `session.cursorStyle` later when the user switches themes or cursor preferences; on the main thread, set them outside composition (for example, in `SideEffect`, `LaunchedEffect`, or a `ViewModel`). In Compose, you can build a scheme from Compose `Color` values with the `TerminalColorScheme(foreground, background, cursor, palette, cursorText)` factory in `vtfx-compose` (all colors must be opaque; `cursorText` defaults to `Color.Unspecified`, which draws text under a block cursor in the effective background color).
- The other constructor arguments (`ambiguousWidth`, `limits`, `acceptsProgramStatuses`, `policy`, `clipboard`, `urlOpener`, `listener`) cannot be changed later. When the user changes the width, the number of scrollback lines, or permission for OSC 52 in a settings screen, create a new session. The screen and scrollback are not carried over, so applying it from the next connection is natural.
- The session lives longer than the `Activity`, so do not refer to the `Activity` or `View`s from `listener`. Copy notifications into the `ViewModel`'s state, and have the UI read it (e.g. `SampleViewModel` in `vtfx-sample`).

## 3. Passing host output

```kotlin
// Can be called from any thread. Calls are serialized.
session.feed(bytes, 0, length)
```

`TerminalSession` is thread-safe, and any operation may be called from any thread. `TerminalSessionListener` is called on the thread of the triggering call, without holding the session's lock. Bells and titles come on the thread that called `feed`, and `onResize` on the main thread, where `Terminal` changes the session's size. To update the UI, the app forwards to the main thread (section 2.5 of [session-and-threads.md](design/session-and-threads.md)). Notifications of the size, title, and modifiers report the latest value, so even when changed from multiple threads, the last value delivered is the current value. In that case, it may be delivered on a different thread from the one that made the change.

## 4. Displaying

```kotlin
Terminal(
    viewModel.session,
    Modifier.fillMaxSize(),
    style = TerminalStyle(fontSize = 14.sp),
    onLinkClick = { click -> confirmOpening(click.link.url) },
)
```

- The number of columns and rows is determined by the size of the Composable, and `onResize` is called when it changes. Give `Terminal` a size with its `modifier` (`fillMaxSize()`, `weight(1f)`, and so on). Where the constraints leave the size free, it takes 80 × 24 cells, or as much of that as the constraints allow, as `Text` sizes to its content. Laid out with no width or height, it logs a warning (tag `vtfx`) and leaves the session's size as it was (section 10.1 of [compose-input.md](design/compose-input.md)). When the size changes continuously, as during the IME animation, it is called only once, after it has settled for 150 ms (section 3.2 of [session-and-threads.md](design/session-and-threads.md)).
- Until displayed, the size is the `columns` and `rows` of `TerminalSession` (80 × 24 by default). When `Terminal` is first laid out, it resizes the session at once, and `onResize` is called with the size that fits even if it is the same as the session's; after that, only when the size, or the size of a cell in pixels, changes. So the host can either start with the session's size and follow `onResize`, or wait for the first `onResize` and start with that size, so that it does not start at a size it is resized from right away.
- A tap shows the keyboard, except where the host asks for mouse reports (vim's `mouse=a`, tmux with its mouse on): there a tap is a click for the host, and the keyboard stays as it is, so that taps on the host's panes and buttons do not bring it up over the terminal; show it with `TerminalState.showKeyboard()`, from a button of the app (below). A vertical swipe scrolls back through scrollback, and a flick goes on scrolling after the finger is lifted, until a touch stops it. A pinch zooms into a part of the terminal, up to 4 times, without changing its columns and rows, so the host is not resized; one finger then moves the zoomed part, and typing brings the cursor into view. Zooming is always on; `TerminalState.zoom` tells the zoom, and `resetZoom()` shows the whole terminal again (section 16 of [compose-input.md](design/compose-input.md)). A touchpad zooms with its pinch and with Ctrl+wheel, and its two-finger swipe moves the zoomed part and flicks as a finger does. To make the text larger for good, change `TerminalStyle.fontSize`. A long press selects the link or the word under it and shows a menu with Copy, Paste, and Select all, and handles that move the ends of the selection, with the platform's loupe over the finger while it selects; the handles take the color of `LocalTextSelectionColors`, which a Material theme sets (sections 2, 4, and 14 of [compose-input.md](design/compose-input.md)).
- With a mouse (Chromebooks, DeX, tablets with a mouse): the wheel scrolls; a drag selects, a double click selects a word, a triple click a line, and Shift+click extends the selection; a right click selects the link under it, if any, unless other text is selected, and shows the same menu, or calls `onContextClick` if the app passes it, with a `TerminalContextClick` holding the position of the click (`click.position`) and the link there, if any (`click.link`, whose URL `TerminalState.copyLink` copies), for its own menu. When the host asks for mouse reports (vim's `mouse=a`, tmux, htop), clicks, the wheel, and motion go to the host instead; Ctrl+click on a link still opens it, and so does the menu of a long press; holding Shift gives the mouse back to the terminal, as in xterm, and so does scrolling back: while the display shows the scrollback, the mouse and touches are the terminal's, until the display is back at the bottom (section 3 of [compose-input.md](design/compose-input.md)).
- To move focus to the terminal from the app, add `Modifier.focusRequester(requester)` to the `modifier` of `Terminal` and call `requester.requestFocus()`. Input from a physical keyboard then reaches the terminal. To show the software keyboard from the app's own button, call `TerminalState.showKeyboard()`, which also focuses the terminal, as a tap does; `hideKeyboard()` hides it and leaves the terminal focused. vtfx does not tell whether the keyboard shows: a button that toggles it reads the IME's window insets, such as `WindowInsets.isImeVisible` (section 5 of [compose-input.md](design/compose-input.md)).
- The display appearance is changed with `TerminalStyle` (font, `fontSize`, the locale for Han glyphs, `padding`, `backgroundOpacity`, and highlight colors); colors (`TerminalColorScheme`) and default cursor style (`CursorStyle`) belong to `TerminalSession`. `padding` is space between the edges of `Terminal` and the grid, drawn in the terminal's default background color (with `backgroundOpacity`); `start` and `end` follow the layout direction, and the columns and rows fit inside it. Use it rather than `Modifier.padding`, which would leave the space in the colors behind `Terminal`. `TerminalColorScheme.cursorText` sets the color of the text under a focused block cursor; `null` (the default) uses the effective background color.
- The `vtfx-core` `TerminalColorScheme` constructor takes opaque `0xRRGGBB` `Int`s (`0x000000..0xFFFFFF`) and rejects ARGB values. Apps that store colors as Android `@ColorInt` (`0xAARRGGBB`) ints can build the scheme with the `vtfx-compose` `TerminalColorScheme(...)` factory via `Color(argb)` (which validates opacity and converts non-sRGB color spaces to sRGB).
- When settings load asynchronously (for example from DataStore), create `TerminalSession` with a fallback scheme and set `session.colors` (and `session.cursorStyle`) from the loaded settings before connecting the host (before feeding output), so early OSC 10/11/12/4 and cursor queries see the real scheme.
- To switch the session's color scheme from Compose state (or together with `TerminalStyle.backgroundOpacity` in one frame without mixing old and new states), update `session.colors` in a `SideEffect`:

```kotlin
SideEffect {
    viewModel.session.colors = if (dark) TerminalColorScheme.Dark else TerminalColorScheme.Light
}
Box {
    Image(
        painterResource(R.drawable.wallpaper),
        contentDescription = null,
        modifier = Modifier.matchParentSize(),
        contentScale = ContentScale.Crop,
    )
    Terminal(
        viewModel.session,
        Modifier.fillMaxSize(),
        style = TerminalStyle(backgroundOpacity = 0.7f),
    )
}
```

- `backgroundOpacity` (0..1, default 1) applies only to default-background areas (default cells and `padding`, including when the host sets OSC 11 or turns on reverse video DECSCNM). Text, explicit SGR cell backgrounds, inverse cells, IME composing cells, and the cursor stay opaque.
- Underline styles (SGR 4:1 to 4:5: single, double, curly, dotted, dashed), underline colors (SGR 58), and overline (SGR 53) are drawn. A program that reads the screen without the UI gets the underline color from `LineSnapshot.underlineColorAt` (section 8 of [emulation.md](design/emulation.md)).

### Selection and copying

For the app's own Copy command or shortcut (a menu item, Ctrl+Shift+C), pass a `TerminalState` to `Terminal` (section 5 of [compose-input.md](design/compose-input.md)).

```kotlin
val state = rememberTerminalState()
Terminal(viewModel.session, Modifier.fillMaxSize(), state = state)
// In the app's menu:
DropdownMenuItem(
    text = { Text("Copy") },
    enabled = state.hasSelection,
    onClick = { state.copySelection() },
)
```

- `hasSelection` is Compose state: what reads it is recomposed when the user selects or the selection goes away. The selection stays on its text as output and scrolling move it, and is dropped when that text changes, on typing, and on resizing.
- `copySelection()` copies to the session's `clipboard` and keeps the selection. It returns `false` if there is no selection or no clipboard.
- `selectAll()` selects the scrollback and the screen (only the screen on the alternate screen). Copying it copies at most the newest 10,000 lines, cut to 256 Ki characters, so that the system clipboard can take it.
- `clearSelection()` drops the selection.
- Use the state on the main thread, with one `Terminal` at a time. While it is not passed to a `Terminal` in the composition, it has no selection and its functions do nothing.
- When the `Terminal` leaves the composition, as when the user switches to another tab or screen, the state keeps the lines of the scrollback it showed and the search, and the `Terminal` shows them again when it comes back with the same state. `rememberTerminalState()` saves them with the instance state, so a `SaveableStateHolder` (Navigation's back stack, tabs) and a configuration change keep them; give each tab its own state. After resizing, which reflows the lines, or with another session, the `Terminal` shows the bottom. The selection is not kept.

### Search

The app provides the search field; the terminal finds, highlights, and scrolls to the matches through the same `TerminalState` (section 13 of [compose-input.md](design/compose-input.md)).

```kotlin
var query by rememberSaveable { mutableStateOf("") } // The state keeps its search too.
TextField(
    value = query,
    onValueChange = {
        query = it
        state.search(it, ignoreCase = true) // As the user types; empty text ends the search.
    },
)
val result = state.searchResult
if (result != null) {
    val count = if (result.isMatchCountCapped) "${result.matchCount}+" else "${result.matchCount}"
    Text("${result.currentMatchIndex?.plus(1) ?: 0} / $count")
}
IconButton(onClick = { state.findPrevious() }) { /* Up */ }
IconButton(onClick = { state.findNext() }) { /* Down */ }
```

- The search starts from the bottom and keeps the current match while the text still matches it. `findPrevious()` moves up and `findNext()` down, going round at the ends; each scrolls the terminal to the current match.
- The text is matched as it is (no regular expressions), within a line, through the rows that autowrap joins. Concealed text is not matched, and only the newest 1,000 matches are kept.
- The search follows the output and stays until `clearSearch()` or empty text. `searchResult` is Compose state.
- The highlight colors are `TerminalStyle.searchMatchColor` and `searchCurrentMatchColor` (and `selectionColor` for selected text).
- Keys such as Ctrl+Shift+F, Enter, and Shift+Enter are the app's: handle them with `onPreImeKeyEvent` and the search field.

### Scrolling

The same `TerminalState` scrolls the terminal for the app's own commands, such as a button that jumps to the bottom or Shift+Page Up (section 5 of [compose-input.md](design/compose-input.md)).

```kotlin
if (state.isScrolledBack) {
    SmallFloatingActionButton(onClick = { state.scrollToBottom() }) { /* Down */ }
}
// In onPreImeKeyEvent, for Shift+Page Up and Shift+Page Down:
state.scrollByPages(-1)
state.scrollByPages(1)
```

- `scrollBy(lines)` and `scrollByPages(pages)` scroll back with negative numbers and forward with positive ones, as `LazyListState` counts, within the scrollback. `scrollToTop()` shows the oldest line, and `scrollToBottom()` the screen, which then follows the output.
- `isScrolledBack` is Compose state: it tells whether the terminal shows lines of the scrollback instead of following the output.
- On the alternate screen (vim, less, htop), there is no scrollback: the functions do nothing, and `isScrolledBack` is false. They never send keys to the host, unlike a swipe there.
- To clear the scrollback, call `session.clearScrollback()` (section 7).

### Fonts

`TerminalStyle.font` takes system fonts (`TerminalFont.System("monospace")` and so on), fonts bundled in the app's `res/font` (`TerminalFont.Resources`), and fonts that users choose, sanitized (`TerminalFont.Sanitized`). Use a monospace font (the cell size is measured from the width of `M`). A font whose ASCII characters do not all have that width, such as a proportional one, is drawn one cell at a time, with each glyph centered in its cells or compressed to them, which keeps the text on the grid but looks uneven and draws more slowly.

```kotlin
TerminalStyle(font = TerminalFont.Resources(R.font.hackgen_regular, bold = R.font.hackgen_bold))
```

Each font of `TerminalFont.Resources` is loaded at the weight and style that it is given, so a variable font with a weight axis can be given for both the regular and the bold style, and its italic file for both italic styles:

```kotlin
TerminalStyle(
    font = TerminalFont.Resources(
        R.font.mono, bold = R.font.mono, italic = R.font.mono_italic, boldItalic = R.font.mono_italic,
    )
)
```

Fonts are parsed by native code inside the app's process, so a malicious font file can take over the app (and the keys and connections it holds). So a font file that a user chose is never drawn as it is: `vtfx-font`, which `vtfx-compose` exposes, reads it in Kotlin and writes a new font in a simple form, which `vtfx-font-gate` checks, and only that reaches native code (sections 2 and 4 to 6 of [fonts.md](design/fonts.md)). Files, URIs, and downloaded fonts are not accepted otherwise (section 1 of [fonts.md](design/fonts.md)).

```kotlin
// When the user imports a font, on a background thread: it can take seconds for a CJK font.
val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
val faces = FontFile.inspect(bytes, FontLimits())  // one per face of a collection, with names
val font = FontFile.sanitize(bytes, faces.first { it.isSupported }.index, FontLimits())
File(filesDir, "font.ttf").writeBytes(font.toByteArray())  // save the sanitized font, not the file

// Later, loading a saved font checks it again but does not convert it.
val saved = SanitizedFont.fromCanonical(File(filesDir, "font.ttf").readBytes(), FontLimits())
TerminalStyle(font = TerminalFont.Sanitized(listOf(SanitizedFamily(latin), SanitizedFamily(saved))))
```

- TrueType and OpenType fonts with TrueType or CFF outlines, and collections of them (TTC, OTC), are read; WOFF, CFF2, and bitmap fonts are not. `InvalidFontException.kind` tells why a font was rejected.
- What a terminal does not need, such as hinting and OpenType layout, is dropped; the KDoc of `SanitizedFont` lists it. CFF outlines are converted to TrueType ones.
- For CJK, choose the face of the region (for example the JP face of Noto Sans CJK), since the regional forms of the other faces come from OpenType layout, which is dropped.
- `TerminalFont.Sanitized` takes families in order, such as a Latin font and then a CJK font; characters in none of them come from the system's monospace font. `SanitizedFont.widthClass` tells whether a font is monospaced, or monospaced with double-width CJK characters.
- `SanitizedFont.fromCanonical` checks the bytes again, so the place where the app keeps them does not need to be trusted. A newer version of vtfx may reject bytes saved by an earlier one with `InvalidFontException` (for example after tightening the checks), so apps should keep a way to recover, such as asking the user to import the font again.

### Links

The user opens a link with Open link in the menu of a long press or a right click on it, or with a tap or a mouse click on it with Ctrl held (a hardware keyboard gives Ctrl to taps too). Both are passed to `onLinkClick` as `TerminalLinkClick`, which holds the `TerminalLink` (`click.link`); they neither focus the terminal nor show the keyboard. A tap or a click without Ctrl acts as one elsewhere. While the host asks for the mouse, taps and clicks go to it, links included, except those with Ctrl; a long press, and a right click with Shift held, still show the menu. vtfx decides how links open, so that links open the same way in every app (section 6.1 of [compose-input.md](design/compose-input.md)). There are two kinds of links, both shown underlined (section 6.1 of [compose-input.md](design/compose-input.md)). For both, **show the destination (`link.url`) to the user and get confirmation before** calling `session.openUrl(link.url)` (requirement 6.1).

- `TerminalLink.Explicit`: an OSC 8 hyperlink. The host decides both the link text (`link.text`) and the destination, so they do not necessarily match. Showing the text and the destination side by side makes discrepancies easier to notice.
- `TerminalLink.Matched`: text that matched `linkPatterns` (by default `LinkPattern.Urls`, the `http` and `https` URLs written in the text). The matched text can still differ from what the user sees; the KDoc of `Terminal` says how.

`openUrl` returns an `OpenUrlResult`, a closed type that apps can match exhaustively; its KDoc says what each result means (section 5.3 of [gate-policy.md](design/gate-policy.md)). Tell the user when the URL was not opened, so that a confirmed link does not seem to do nothing.

```kotlin
val failure = when (session.openUrl(url)) {
    OpenUrlResult.Opened -> null
    OpenUrlResult.NotAllowed -> "This kind of link is not allowed."
    OpenUrlResult.NoApp -> "No app can open this link."
    OpenUrlResult.Refused -> "The system did not let the app for this link open."
}
```

Whether vtfx would try to open a URL (anything but `NotAllowed`) can be known beforehand with `session.canOpenUrl(url)`, so there is no need to show a confirmation dialog for URLs that vtfx does not allow. `GatePolicy.urlSchemes` applies equally to OSC 8 links and pattern links. Which text becomes a link is decided by `linkPatterns`, so adding a scheme to `urlSchemes` does not make URLs with that scheme detected in the text. If `onLinkClick` is not passed, links cannot be clicked, and `linkPatterns` are not matched.

Apps can add their own links with a regular expression and a URL template, in which `{0}` is the whole match and `{n}` the nth group.

```kotlin
val crbug = LinkPattern(Regex("""\bcrbug/(\d+)"""), "https://crbug.com/{1}")
Terminal(viewModel.session, linkPatterns = listOf(LinkPattern.Urls, crbug), onLinkClick = ...)
```

- Values inserted into the template are percent-encoded, so that text from the host cannot change the structure of the URL. To include path separators, write a group for each part (e.g. `https://github.com/{1}/{2}`). The KDoc of `LinkPattern` has the details.
- **vtfx sets no limit on the effort of matching**: the regular expressions run on the main thread against text the host decides, every time the display changes, and the host can make a pattern with nested or overlapping repetition freeze the screen. Follow the KDoc of `LinkPattern` for patterns to use and to avoid (section 6.3 of [compose-input.md](design/compose-input.md)).
- The menu on a link also copies its URL. The name of its item that opens the link is the string resource `vtfx_open_link`, "Open link", which vtfx has in English only: define a string of the same name in the app's resources to translate it (for example in `values-ja/strings.xml`). The names of the other items come from the system.
- Where links overlap, an OSC 8 link takes precedence over the patterns, and an earlier pattern over a later one; the KDoc of `Terminal` has the rules.

### Intercepting keys

For app shortcuts (Ctrl+Shift+C and Ctrl+Shift+V for copy and paste, switching tabs, and so on), pass `onPreImeKeyEvent` to `Terminal`. It is called with each hardware key event while the terminal has the focus, before the IME and the session see it: presses, repeated presses (`nativeKeyEvent.repeatCount > 0`), and releases. Return `true` to consume the event; it then reaches neither the IME nor the session. A key consumed on press should also be consumed on release. Return `false` for the keys the app does not use, including system keys such as Back. When multiple terminals are displayed, only the focused terminal's callback is called.

```kotlin
Terminal(
    viewModel.session,
    onPreImeKeyEvent = { event ->
        val paste = event.isCtrlPressed && event.isShiftPressed && event.key == Key.V
        if (paste && event.type == KeyEventType.KeyDown) viewModel.session.pasteFromClipboard()
        paste
    },
)
```

`Modifier.onPreviewKeyEvent` on an ancestor of `Terminal` does not work for this: it sees only the keys the IME passed on, and IMEs such as Gboard take the keys of a physical keyboard and send them through the IME connection. Keys held with Alt that `onPreImeKeyEvent` does not consume go straight to the session, without the IME, so that IME shortcuts such as Gboard's Alt+V do not take them from programs that read Alt as Meta, and so do keys held with Ctrl while the IME has no composing text, so that Gboard's Ctrl+Space does not take NUL from programs such as Emacs and tmux. To keep Ctrl+Space and Ctrl+Shift+Space for switching the IME's language instead, pass `passCtrlSpaceToIme = true` to `Terminal`. Keys from a software keyboard and keys sent with `session.sendKey` do not go through `onPreImeKeyEvent` either (section 7.2 of [compose-input.md](design/compose-input.md)).

### Previews

To preview a font or color scheme (or show a thumbnail of a live session) without input or focus, render a `TerminalSnapshot` with `TerminalPreview` (section 17 of [compose-input.md](design/compose-input.md)). Build sample snapshots using `TerminalSession` without a UI (section 8):

```kotlin
val snapshot = remember {
    val session = TerminalSession(connection = {}, columns = 34, rows = 4)
    session.feed(
        ("\u001b[1;32muser@host\u001b[0m:\u001b[1;34m~/src\u001b[0m$ ls\r\n" +
            "\u001b[36m┌────────┐\u001b[0m  \u001b[31merror.log\u001b[0m\r\n" +
            "\u001b[36m│  vtfx  │\u001b[0m  README.md\r\n" +
            "\u001b[36m└────────┘\u001b[0m  $ ")
            .toByteArray()
    )
    session.snapshot()
}
TerminalPreview(
    snapshot,
    style = candidateStyle,
    colors = candidateColors,
    cursorShape = candidateCursorShape,
)
```

- `TerminalPreview` uses the same renderer as `Terminal`, takes no focus or touches (taps pass through to a clickable parent row), and never resizes a session.
- Where constraints leave the size free, it sizes itself to `snapshot.columns` × `snapshot.rows` cells plus `style.padding`; content beyond smaller bounds is clipped.
- Because `snapshot` has fixed `columns` and `rows`, choose `columns` to fit the longest (possibly localized) line, or disable autowrap (`\u001b[?7l`) in the sample so long lines are cut at the right edge rather than wrapping and scrolling the first rows away.
- `colors` defaults to `snapshot.defaultColors` and `cursorShape` defaults to `snapshot.defaultCursorStyle.shape`, so one snapshot can be drawn across every candidate in a theme or cursor picker. Both replace only the app layer: colors the host set with OSC 4/10/11/12 and a cursor shape set with DECSCUSR 1–6 still win.
- The cursor is always drawn in the focused look without blinking. Hide it in a sample snapshot by feeding `\u001b[?25l`.
- It exposes one non-sensitive semantics node with the visible text. When previewing a snapshot that may show secrets (such as one from a live session), add `Modifier.semantics { isSensitiveData = true }` to `modifier`, or replace the semantics with `Modifier.clearAndSetSemantics`.

## 5. Extra key bar

A bar for keys not on the software keyboard (Esc, Tab, arrows, Ctrl, and so on) is not included in the library. The app builds it with the following APIs (e.g. `KeyBar` in `vtfx-sample`). The key types (`KeyStroke`, `TerminalKey`, `KeyModifiers`) are in the `com.google.vtfx.core` package.

- `session.sendKey(KeyStroke.Special(TerminalKey.Escape))`: sends a key.
- `session.stickyModifiers = KeyModifiers.of(ctrl = true)`: applies modifiers to the next key or character that the user types, or to the next key sent with `sendKey`. They are cleared after one use. Text from the app (`sendText`, `paste`) does not take them, and they stay armed. Arming them sends the composing text first, without them. Changes, including clearing, are notified with `TerminalSessionListener.onStickyModifiersChanged`, so follow the key bar's display with it (e.g. `SampleViewModel` in `vtfx-sample`).
- `session.sendText(text)`, `session.paste(text)`: input of text and pastes. `sendText` types the text, with each line break as Enter; the IME does not see it afterwards, so it may be a secret, such as a saved password. A paste is bracketed if the host has enabled bracketed paste, and control characters other than line breaks and HT are removed from both, without an error: send Esc and keys with Ctrl with `sendKey` (a key bar's `\u001b:wq\r` macro sent with `sendText` would type `:wq` in vim's insert mode). Send text from elsewhere, such as the clipboard, with `paste`; text of several lines that the IME commits, such as Gboard's clipboard suggestion, is pasted too.

### Direct input

Some IMEs hold English words as composing text until a space and do not send them to the host. This is a problem for apps that act on each key, like vim's normal mode, so `session.directInput = true` asks the IME for character input without predictive text. Many IMEs do not offer Japanese or Korean in this case, so let the user switch it (e.g. "Direct" on the extra key bar of `vtfx-sample`; section 13 of [ime-contract.md](design/ime-contract.md)). Gboard's English sends one character at a time even with the default.

## 6. How far terminal content is shown

Host output can contain secrets (displayed API keys, keys, and so on). vtfx handles terminal content as follows (section 11 of [compose-input.md](design/compose-input.md)).

- **Accessibility services**: Each displayed row is exposed for screen readers. However, rows are marked as sensitive data, so they are visible only to services that declare `isAccessibilityTool` (TalkBack and so on), and not to other accessibility services. The mark works on Android 14 (API 34) and later. On API 29 to 33, the platform cannot tell a tool from another service, and the rows are visible to every accessibility service ([decisions/0090](decisions/0090-distribution.md)). Apps that show secrets can take this into account, for example by setting their own minSdk to 34.
- **Content Capture** (the mechanism by which OS intelligence features receive the text on the screen): vtfx does not stop it. Compose's Content Capture does not look at the sensitive mark, and the means of stopping it affects the whole process, so the app decides. Apps that handle secrets can set `ContentCaptureManager.isEnabled = false` (`androidx.compose.ui.contentcapture`; `@ExperimentalComposeUiApi` in Compose UI 1.12).
- **Screen sharing and screen recording**: vtfx does not hide content. Apps that want to hide it add `Modifier.sensitiveContent()` to the `modifier` of `Terminal` (Android 15 and later; the terminal part is hidden while sharing).

## 7. Others

- `session.title`: the window title set by the host. It may also go back to a title the host had saved (XTWINOPS 22, 23), such as when vim exits. It is an untrusted string, though at most 1024 UTF-16 units long and without control, line separator, and bidirectional formatting characters ([decisions/0081](decisions/0081-resource-limits.md)). Changes are notified with `TerminalSessionListener.onTitleChanged`, on the thread that called `feed`. Of the titles set in one `feed`, only the last one is notified.
- `TerminalSessionListener.onBell`: the bell. Many BELs contained in one `feed` are batched into one notification on the thread that called `feed`. An app that passes bells or titles to the main thread should keep at most one of each waiting there, so that its queue does not grow with the host's output.
- `session.programStatuses`: what programs on the host, such as coding agents and builds, report that they do with the Program Status Protocol (OSC 7501): `Idle`, `Working`, `Blocked` (with what they wait for), `Done`, or `Error`, and a line of text. Off by default; pass `acceptsProgramStatuses = true` to the constructor if the app shows them ([decisions/0116](decisions/0116-program-status.md)). Changes are notified with `TerminalSessionListener.onProgramStatusesChanged`, on the thread that called `feed`, at most once for each `feed`.
  - A terminal can have several statuses at once, one for each `id`. The app chooses which one to show, for example the most urgent.
  - `title`, `message`, and `app` are untrusted, and may hold confidential text. Show them as plain text next to the host that the app connected to, keep them out of logs, and hide them on the lock screen.
  - When the connection to the host ends, stop showing `Working` and `Blocked`: the session does not know of it. After a crash, they end at the next prompt only if the shell sends OSC 133.
  - Once the user has seen a `Done` or `Error` status, remember its `revision` to hide it: a repeated report keeps the revision, and a new one has a larger revision even if its contents are the same.
  - The host can change them as often as it likes, so limit how often they make a notification or a sound.
- `session.snapshot()`: a copy of the screen. Can be read on any thread.
- `session.clearScrollback()`: clears the scrollback for the user's action, such as a "Clear scrollback" menu item, as the host's `CSI 3 J` does: its lines and images go, and the screen stays. A `Terminal` that showed the scrollback then shows the screen, and its selection is dropped. The host is not told; to clear the screen as well, the host has to redraw it (Ctrl+L in a shell).

## 8. Using without a UI

`TerminalSession` is in the JVM library `vtfx-session` and works without Android and Compose (section 2.1 of [session-and-threads.md](design/session-and-threads.md)). JVM programs can emulate a terminal, and apps can use the same session as production in their own unit tests (JUnit without Robolectric).

```kotlin
val sent = ByteArrayOutputStream()
val session = TerminalSession(connection = { sent.write(it) })
session.feed("$ ".toByteArray())
assertEquals("$", session.snapshot().line(0).text().trim())
session.sendText("ls\r")
assertEquals("ls\r", sent.toString())
```

- There are no timers and no thread assumptions, so tests can be written synchronously. Listeners are also called within the call.
- There is no display, so change the size with `resize(columns, rows)`. `onResize` is called on the first `resize`, even if the size is unchanged, and then when the size, or the size of a cell in pixels, changes. To answer the host's queries for pixel sizes and to size images without a size in cells, also give the size of a cell in pixels (`resize(columns, rows, cellWidthPixels, cellHeightPixels)`); see the KDoc of `resize`.
- Lines that scrolled off the screen can be read with `session.snapshot(scrollOffset)`. The number of lines that can be scrolled back is `session.scrollbackSize` (0 on the alternate screen).
- Headless sessions answer color queries (OSC 4, 10, 11, and 12) and cursor style queries (DECRQSS ` q`, DECRQM 12) immediately from their `colors` and `cursorStyle` (overridden by any host OSC/DECSCUSR/mode 12 settings):

```kotlin
val sent = ByteArrayOutputStream()
val session = TerminalSession(connection = { sent.write(it) }, colors = TerminalColorScheme.Light)
session.feed("\u001b]11;?\u001b\\".toByteArray())
// sent contains "\u001b]11;rgb:ffff/ffff/ffff\u001b\\"
```
- Send keys and text with `sendKey`, `sendText`, and `paste`.

## 9. Related documents

- The contract of the interaction with the IME: [design/ime-contract.md](design/ime-contract.md)
- Terminal emulation (supported escape sequences, TERM and terminfo, character widths, images, resource limits): [design/emulation.md](design/emulation.md)
- Interaction in the Compose UI: [design/compose-input.md](design/compose-input.md)
- Threads, the session, resize, and lifecycle: [design/session-and-threads.md](design/session-and-threads.md)
- The policy of the gate: [design/gate-policy.md](design/gate-policy.md)
- Fonts: [design/fonts.md](design/fonts.md)

## 10. Compatibility

This section describes the compatibility guarantees that apply from `1.0.0` on. Before `1.0.0` (`0.x` and the release candidates of `1.0.0`), the public API may change without preserving compatibility.

- **Public API and versioning**: Versions follow Semantic Versioning. The public API consists of all `public` declarations in the library modules that are not marked `@InternalVtfxApi`. From `1.0.0`, breaking changes to the public API are made only in major versions (`X.0.0`). An API scheduled for removal is first marked `@Deprecated` at warning level with its replacement in a minor version, and removed in a later major version. Declarations marked `@InternalVtfxApi` are not part of the public API and may change without notice in any version.
- **Source compatibility**: Within a major version, code that uses the public API in ordinary ways keeps compiling. This is not absolute: in Kotlin, even adding a declaration can break some code, for example through a name clash, overload resolution, or a reference to a function that gained a parameter. Such additions, and new deprecation warnings, are not considered breaking changes.
- **Binary compatibility**: Not guaranteed in any version. When you update vtfx, compile all code that uses it again, including libraries.
- **Supported minimum versions**:
  - **Android**: `minSdk` 29 (Android 10).
  - **Jetpack Compose**: 1.12.0 (Compose BOM `2026.08.00`).
  - **Kotlin**: Sources target Kotlin language and API version 2.0. Only the Kotlin compiler configured in this repository's build is tested; compatibility with any specific older Kotlin compiler is not guaranteed.
  - **JVM target**: Java 17 bytecode.
- **Raising minimum versions**: Any of the minimum versions above may be raised in a minor version (`1.Y.0`). Each raise is stated in [CHANGELOG.md](../CHANGELOG.md); no advance notice in an earlier release is required.
- **Behavior changes**: Observable behavior changes are allowed in minor versions as long as they do not contradict the contract documented in the KDoc of the public API, and are listed under `Changed` in [CHANGELOG.md](../CHANGELOG.md). Behavior changes that contradict the documented KDoc contract are made only in major versions. What the KDoc writes after "may change in a minor version" describes the current behavior and is not part of the contract.
- **Security fixes**: Security fixes are released only for the latest `1.x` minor version, as patch releases (`1.Y.Z`). Earlier `1.x` minor versions do not receive backports.
- **Release candidates**: Before `1.0.0` and before any later major version (`X.0.0`), release candidates are tagged as `vX.0.0-rc.N`. Breaking API changes may still be made between release candidates before the final `X.0.0` release.

## 11. Building without Gradle

Apps that build vtfx from source with another build system (such as Bazel) compile the modules directly without `build-logic`. The sources are kept free of Gradle-specific build steps and compiler flags ([decisions/0088](decisions/0088-build-boundaries-and-tests.md)).

### Compilation requirements

- **Kotlin language version and compiler flags**: Sources target Kotlin language and API version 2.0 (section 10) and need no custom compiler flags. Every file that uses `@InternalVtfxApi` declares `@file:OptIn(InternalVtfxApi::class)` itself, so `-opt-in` is not required (apps must still not opt in). If you compile with a Kotlin compiler older than 2.2 and need the same JVM default-method ABI as Gradle builds (for example on `TerminalSessionListener`), pass `-Xjvm-default=all-compatibility`; a build that compiles vtfx and the app together from source is consistent with itself without it.
- **Compose compiler plugin**: Required only for `vtfx-compose` (and `vtfx-sample`).
- **Committed generated tables**: The Unicode tables generated from `third_party/unicode` (`UnicodeWidthTables.kt` and `PlaceholderDiacritics.kt` in `vtfx-core`, and `UnicodeDefaultIgnorables.kt` in `vtfx-gate`) are committed in `src/main/kotlin/`. No code-generation step is needed during the build.
- **Return-value checks**: Every call result in the main and test sources is used (intentionally discarded results are assigned to `val unused`), without using `@IgnorableReturnValue` or `val _`, so builds with `CheckReturnValue` checks (such as Error Prone or Android Lint) do not need to disable them for vtfx.

### Using vtfx without Compose

The full module graph and dependency directions are in section 2 of [architecture.md](design/architecture.md) (and `config/boundaries.toml`). Keep the module split intact so the `*-gate*` security boundaries stay separate.

- **Terminal emulation without UI or Android** (section 8): Build only the four pure JVM modules: `vtfx-core` (no vtfx dependencies), `vtfx-input` (depends on `vtfx-core`), `vtfx-gate` (depends on `vtfx-core`), and `vtfx-session` (exposes `vtfx-core` and `vtfx-gate`; uses `vtfx-input`).
- **Android without Compose** (a custom non-Compose UI): Add `vtfx-gate-android` (depends on `vtfx-gate`, no Compose dependency) to pass `AndroidClipboard` and `AndroidUrlOpener` to `TerminalSession`.
- **Font sanitization without Compose** (optional): Add the pure JVM modules `vtfx-font-gate` (no vtfx dependencies) and `vtfx-font` (exposes `vtfx-font-gate`). `vtfx-font-gate-android` has no public API and is only used by `vtfx-compose`.
- **With Compose**: Add `vtfx-compose` (with Compose `foundation`, Compose `ui`, and the Compose compiler plugin) and `vtfx-font-gate-android` (depends on `vtfx-font-gate`, plus `vtfx-core` at compile time for `@InternalVtfxApi`), exposing the modules listed in section 1.

### Running tests

- **Friend compilations**: Compile each module's test source set — and `vtfx-core/src/testFixtures/kotlin` — as a friend of its main source set so tests can access `internal` declarations (for example `associates` in Bazel's `kt_jvm_test`). The tests of `vtfx-input`, `vtfx-gate`, and `vtfx-compose` depend on `vtfx-core`'s test fixtures.
- **Test framework**: All library module tests run on JUnit 4 (with TestParameterInjector for parameterized tests and `kotlin.test` for assertions). The Android module tests (`vtfx-gate-android`, `vtfx-compose`) additionally require Robolectric (and Compose UI test / Roborazzi dependencies for `vtfx-compose`).
- **Test data and fuzz corpus properties**: Tests that load repository oracles, recordings, fixtures, or fuzz corpora read paths from JVM system properties: `vtfx.specDir` (`spec/`), `vtfx.specProposalsDir` (`spec-proposals/`), and `vtfx.recordingsDir` (`recordings/`) in `vtfx-core`; `vtfx.repoRoot` (repository root) in `vtfx-input`; `vtfx.recordingsDir`, `vtfx.officialGoldensDir` (`spec/screenshots/`), and `vtfx.provisionalGoldensDir` (`vtfx-compose/src/test/screenshots/`) in `vtfx-compose`; `vtfx.canonicalFixtures` (`vtfx-font-gate/src/fuzz/resources/com/google/vtfx/font/gate/canonical`) and `vtfx.thirdPartyFont.<filename>` in `vtfx-font`; and `vtfx.fuzzCorpusDir` (with each module's `src/fuzz/kotlin` source set on the test classpath) for the corpus replay tests of `vtfx-core`, `vtfx-input`, `vtfx-gate`, `vtfx-font`, and `vtfx-font-gate`.
