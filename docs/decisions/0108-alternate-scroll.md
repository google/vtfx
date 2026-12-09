# Alternate scroll mode (DEC private mode 1007)

- Status: Provisional
- Date: 2026-12-09
- Related: Requirement 5.1, sections 3 and 5 of [emulation.md](../design/emulation.md), sections 2 and 3 of [compose-input.md](../design/compose-input.md), topic 8 of [0079](0079-emulation-scope.md), topic 3 of [0087](0087-public-api.md), [0100](0100-zoom-fling-loupe-and-scrolling.md)

## Background

Topic 8 item 4 of [0079](0079-emulation-scope.md) decided to support alternate scroll (DEC private mode 1007) so that programs on the alternate screen can disable converting swipes and mouse wheel turns into Up and Down arrow keys. What remained to decide was its visibility on `TerminalModes`, how resets (`DECSTR`, `RIS`) and mode saving (`XTSAVE`/`XTRESTORE`) treat it, and how an in-progress fling behaves when the host resets it.

## Decision

1. **Default state and reporting** (sections 3 and 5 of [emulation.md](../design/emulation.md), sections 2 and 3 of [compose-input.md](../design/compose-input.md)):
   - Mode 1007 is set (`true`) by default, keeping the existing behavior of turning vertical swipes, flings, two-finger touchpad swipes, and the wheel on the alternate screen into Up and Down arrow keys when the host does not ask for mouse reports.
   - `DECSET ?1007` (`CSI ? 1007 h`) sets it, `DECRST ?1007` (`CSI ? 1007 l`) resets it, and `DECRQM ?1007` (`CSI ? 1007 $ p`) reports `1` (set) or `2` (reset).
   - While it is reset, swipes, flings, two-finger touchpad swipes, and wheel turns on the alternate screen send nothing (moving a zoomed display still works); when the host asks for mouse reports, mouse reporting still takes precedence, and main-screen scrolling is unchanged.
   - An in-progress fling of arrow keys stops if the host resets mode 1007, just as it stops when the host leaves the alternate screen.
2. **Resets and mode saving** (section 5 of [emulation.md](../design/emulation.md)):
   - `DECSTR` (`CSI ! p`) leaves mode 1007 unchanged.
   - `RIS` (`ESC c`) restores mode 1007 to its default (set).
   - `XTSAVE` and `XTRESTORE` are not supported by vtfx (topic 3 of [0079](0079-emulation-scope.md), section 4 of [emulation.md](../design/emulation.md)), so mode 1007 is not saved or restored by them.
3. **API visibility**:
   - `TerminalModes.alternateScroll` is marked `@InternalVtfxApi` (and `@suppress`), following topic 3 of [0087](0087-public-api.md) like `mouseTracking` and `mouseEncoding`.

**Why.**
- Leaving mode 1007 unchanged on `DECSTR` matches xterm and the other xterm extension modes in `Emulator.softReset` (`mouseTracking`, `focusEvents`, `bracketedPaste`, `synchronizedOutput`).
- Restoring mode 1007 to set on `RIS` matches `alacritty_terminal`'s `reset_state` and every other flag in `TerminalModes`. Although xterm leaves `alternateScroll` unchanged across `RIS`, leaving it reset across a full reset would prevent `reset` from recovering a session after a program resets mode 1007 and crashes before restoring it.
- Keeping `TerminalModes.alternateScroll` `@InternalVtfxApi` keeps the public API minimal: only `vtfx-compose` reads it, and no use case for embedding apps is known.
- Stopping a running fling of arrow keys when the host resets mode 1007 avoids sending arrow keys after a program explicitly turned the conversion off.

## Alternatives considered

- **Off by default, as in xterm's `alternateScroll` resource**: breaks wheel and touch scrolling in pagers (`less`, `man`) that use the alternate screen without enabling mouse reporting or mode 1007. Topic 8 of [0079](0079-emulation-scope.md) already chose set by default, matching `alacritty_terminal`.
- **Leave mode 1007 unchanged across `RIS`, as xterm does**: prevents `RIS` (`reset`) from restoring default scrolling after a crashed program, and makes mode 1007 the only mode in `TerminalModes` that `RIS` does not reset.
- **Reset mode 1007 on `DECSTR`**: departs from xterm (`DECSTR` leaves mode 1007 and other xterm extension modes unchanged) and would undo a program's `DECRST ?1007` on a soft reset.
- **Expose `TerminalModes.alternateScroll` in the public API**: widens the public API without a known app use case; removing `@InternalVtfxApi` later is backwards-compatible.
- **Let an in-progress fling finish sending arrow keys after `DECRST ?1007`**: sends arrow keys that the host already asked not to receive.

## Impact of reversing

- To change `RIS` or `DECSTR` handling: update `Emulator.reset` or `Emulator.softReset`, the core tests, `spec-proposals/core/alternate-scroll.vtspec`, and section 5 of [emulation.md](../design/emulation.md).
- To make `TerminalModes.alternateScroll` public: remove `@InternalVtfxApi` and `@suppress` in `TerminalModes.kt` and run `./gradlew updateKotlinAbi`.
- To drop mode 1007 support: see topic 8 of [0079](0079-emulation-scope.md).
