# vtfx

A native, secure terminal emulator library for Android, with first-class IME support.

vtfx embeds a terminal into Android apps such as SSH clients. The UI is built on Jetpack Compose, and the terminal emulation can also be used from JVM programs without a UI.

No WebView, no native code, and no third-party dependencies beyond Kotlin and Jetpack Compose.

## Features

### A small, explicit security boundary

A terminal constantly processes untrusted input: bytes from the host, pasted text, and edits from the IME. vtfx treats these inputs as the adversary, and is designed so that a mistake in the code that handles them does not turn into something serious.

- **Capabilities live in a few small modules.** Only the gate modules act on the outside world: `vtfx-gate` and `vtfx-gate-android` send bytes to the host, use the clipboard, and open URLs; `vtfx-font-gate` and `vtfx-font-gate-android` hand font data to the platform. The rest of the library, including the parser, the font readers, and the UI, does not even hold the references needed to do so. The build checks this on the compiled classes, and the check holds even against changes written to get around it.
- **The gates check rather than trust.** Each gate assumes that the code in front of it can be wrong. A bug in the parser can garble the screen, but replies to the host are still built from constants and numbers, and clipboard and URL requests still go through the gate's own policy. A bug in the font readers ends in a rejected font: only bytes that a separate, small verifier accepts as the canonical form reach the platform's native code. Typed text with a line break is refused, and pasted text stays inside the gate until it is sent as one paste, bracketed when the host asks for bracketed paste mode.
- **What the gates cannot check is a contract.** Whether the user really asked for a copy or chose a link, and what the IME and accessibility services see, depend on the code that calls the gate. These are kept by types, documented contracts, and tests.
- **Review is focused, not limited.** Every change is reviewed. The gate modules and the build configuration, which decides what the checks cover, get the closest security review: they are listed in [config/protected-paths.toml](config/protected-paths.toml), and CI reports every change to them.
- **Side effects are values.** The terminal model never acts on its own: it emits typed requests ("the host asked for a reply", "the host wants to write the clipboard"), and the gate decides whether and how to carry them out.
- **Host strings are never echoed back.** Replies to host queries are built only from constants and numbers from the terminal state. Pastes are sanitized so that they cannot break out of bracketed paste mode.
- **Safe defaults.** Clipboard reads and writes through OSC 52 are denied (writes, when allowed, are size-limited), and only http and https links can be opened, on an explicit user action. Apps relax these only by configuring a `GatePolicy` explicitly.
- **Less attack surface.** vtfx does not access the network, start processes, or use reflection. Input from the host is bounded by resource limits, and the parser, input, and gate are fuzzed.
- **No third-party code to trust.** The JVM modules depend only on the Kotlin standard library, and the UI adds only Jetpack Compose. The build checks that this stays so, down to the packages of the standard library that each module may use.
- **Fonts that users choose are rebuilt, not trusted.** Font files are read in Kotlin and rewritten into a simple canonical form, and only that form, after a separate verifier checks it, reaches the platform's native font code. Font files, URIs, and downloadable fonts are never handed to the platform directly.
- **Checked mechanically.** The allowed module dependencies and the places allowed to use sensitive APIs are declared in [config/boundaries.toml](config/boundaries.toml) and checked by `scripts/check.sh`, which CI runs.

### IME support

vtfx treats input methods as a core requirement, not an afterthought.

- **Works with how IMEs actually edit text.** Composing text, conversion candidates, predictive text, and autocorrect are translated into the bytes a terminal expects, including rewrites of already committed text. The candidate window follows the terminal cursor.
- **A documented contract.** The expected behavior of every `InputConnection` call is written down in [the IME contract](docs/design/ime-contract.md), and the editing logic is plain Kotlin that is tested on the JVM, including against hostile IME calls.
- **Verified against real IMEs.** IME sessions recorded on real devices are replayed as deterministic regression tests, and end-to-end tests drive a real IME on the emulator. Gboard (English, Japanese, and Korean) is verified today.
- **Direct input.** For IMEs that hold English words as composing text, apps can switch to direct input so that every key reaches the host immediately, as needed by programs like vim.
- **Private by design.** The IME sees only the text the user typed through it, never the screen contents, and the IME's personalized learning is disabled.

Physical keyboards are supported too, and apps can build their own extra key bars on top of the public API.

### Correct, modern terminal emulation

The references (ctlseqs, DEC STD 070, and others) are stated explicitly, and the behavior is verified with recorded output of real programs (vim, less, htop, tmux) and with esctest2.

- **Modern features.** Truecolor, underline styles and colors, hyperlinks (OSC 8), synchronized output, the kitty keyboard protocol, images by the kitty graphics protocol, reflow on resize, and search in the scrollback.
- **CJK done right.** Character widths come from tables generated from the Unicode Character Database and match `wcwidth()` on the host, with East Asian Ambiguous width configurable. Wide characters stay whole when edited, box-drawing characters join across cells at either width, and Han glyphs follow the locale.

### Native and lightweight

- **No WebView.** Rendering and input are plain Compose and Android views, so there is no browser engine to start or to keep in sync with the IME.
- **Measured performance.** Throughput, scrollback memory, and rendering time have explicit targets ([decisions/0089](docs/decisions/0089-performance.md)), and `scripts/benchmark.py` measures them, including a comparison with xterm.js on the same loads.
- **Any screen.** Rotation, multi-window, and foldables are handled as size changes: the screen reflows, and the host is notified once, not on every frame of the keyboard animation. Mice and touchpads work too.
- **Accessible.** TalkBack reads the terminal row by row, and the rows are marked as sensitive data so that, on Android 14 and later, only accessibility tools see them.

### Headless on the JVM

`vtfx-session` runs the same `TerminalSession` on a plain JVM, without Android. Use it to test terminal apps, or to drive programs through a terminal, with the exact emulation that users see.

## Getting started

> [!NOTE]
> vtfx is not published to Maven Central yet, and the public API may change before 1.0.

Apps depend on `vtfx-compose`, which brings in the other modules. minSdk is 29.

```kotlin
val session = TerminalSession(
    // Everything vtfx sends to the host goes through here.
    connection = { bytes -> channel.send(bytes) },
    clipboard = AndroidClipboard(context),
    urlOpener = AndroidUrlOpener(context),
)

// Pass output from the host. Can be called from any thread.
session.feed(bytes)

// Show the terminal.
Terminal(session, Modifier.fillMaxSize())
```

JVM programs without a UI, and app tests, can depend on `vtfx-session` alone and use the same `TerminalSession`.

See the [embedding guide](docs/usage.md) for the details, and `vtfx-sample` for a working app. The [API reference](https://google.github.io/vtfx/) of the default branch is published on GitHub Pages, and can be generated into `build/dokka/html` with `./gradlew :dokkaGenerate`. The changes of each release are in [CHANGELOG.md](CHANGELOG.md), and the API reference of a tagged release can be generated from its tree with `./gradlew -Pvtfx.sourceRef=vX.Y.Z :dokkaGenerate`.

## Modules

| Module | Responsibility |
|---|---|
| `vtfx-core` | Interprets host output and updates the terminal state (JVM) |
| `vtfx-input` | Converts key input and IME edits into input to the host (JVM) |
| `vtfx-gate` | **Security boundary.** Assembles the bytes sent to the host, and decides on requests with external effects (JVM) |
| `vtfx-gate-android` | **Security boundary.** Executes permitted requests with Android APIs |
| `vtfx-session` | The terminal session. Ties together the terminal, input, and requests to the host. Usable without a UI (JVM) |
| `vtfx-compose` | The Compose UI. Rendering, input, and accessibility |
| `vtfx-font` | Reads fonts that users choose and writes them again in one canonical form (JVM) |
| `vtfx-font-gate` | **Security boundary.** Checks the canonical form, which is all that reaches the platform's native font code (JVM) |
| `vtfx-font-gate-android` | **Security boundary.** Makes typefaces from checked fonts |
| `vtfx-sample` | A sample app with a fake host, for manual checks and the emulator e2e |

Each module's kind and review status, the direction of dependencies, and how the boundary is checked are described in [docs/design/architecture.md](docs/design/architecture.md) (the modules in section 2). Design decisions are recorded in [docs/decisions/](docs/decisions/README.md).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). This project follows the [Code of Conduct](CODE_OF_CONDUCT.md).

Building requires JDK 21 and the Android SDK. Run `scripts/check.sh` (which also needs Go) before sending changes; CI runs the same script. The test strategy is in [docs/design/testing.md](docs/design/testing.md).

## Security

To report a security issue, see [SECURITY.md](SECURITY.md).

Eligibility for the [Google Open Source Software Vulnerability Rewards Program](https://bughunters.google.com/open-source-security) is determined by the [Google Open Source Software Vulnerability Reward Program Rules](https://bughunters.google.com/about/rules/open-source/google-open-source-software-vulnerability-reward-program-rules).

## License

[Apache License 2.0](LICENSE). The character width tables are generated from the Unicode Character Database, which is under the Unicode License v3 ([third_party/unicode/LICENSE](third_party/unicode/LICENSE)).
