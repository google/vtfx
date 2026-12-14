# Review queue

Items that need a human: decisions, work only humans can do, and the judgments that checks on real devices leave to a human. Agents add an item when they run into one, and remove it once it is resolved, after writing the outcome in the related decision or document. This file lists only open items; the outcomes live in [decisions/](decisions/README.md) and the design documents.

For each item, write what is needed, why the agent cannot do it, and links to the related decisions, documents, or code. Keep items short: point to commits by full SHA or range instead of retelling their changes, which their messages and the decisions explain.

## 1. Decisions

Until decided, the provisional decision is implemented. The impact of reversing is in "Impact of reversing" of each decision.

| Item | What to decide | Related |
|---|---|---|

## 2. Work only humans can do

| Item | Contents | Related |
|---|---|---|
| Publishing | Set up Maven Central (the permission for `com.google.vtfx`, and the publishing configuration, including the version alignment of the nine artifacts with dependency constraints in the Gradle module metadata and a BOM). Publishing is not a precondition of 1.0 and may come after it. Agents do not publish | [0090](decisions/0090-distribution.md), [0087](decisions/0087-public-api.md), [0093](decisions/0093-releases.md) |
| Changes to protected paths | Review the changes to the paths under `security_review` in `config/protected-paths.toml` since the last review, which covered the tree up to `54af1b960cd7b43601b3b8a2be8311912802f5ab` on 2026-12-12. Review the output of `scripts/report_protected_changes.py 54af1b960cd7b43601b3b8a2be8311912802f5ab` (the reasons are in the commit messages). Commits that change protected paths do not update this item; after a review, replace the base with the full SHA of the reviewed commit | `config/protected-paths.toml`, section 5 of [architecture.md](design/architecture.md) |
| Toward 1.0 | Before 1.0 (phase 6 of section 7.1 of [REQUIREMENTS.md](REQUIREMENTS.md)): review the whole tree. Only humans decide on 1.0 | [0110](decisions/0110-compatibility-from-1-0.md) |
| Promoting the golden of attributes | Check the provisional golden `TerminalScreenshotTest.attributes` in `vtfx-compose/src/test/screenshots/` and, if it looks right, copy it to `spec/screenshots/` with the same name, then remove it from `vtfx-compose/src/test/resources/spec-expected-failures.txt`. The italic of the system's `monospace`, which the platform synthesizes, advances by less than the cell, so its runs drifted off the grid; it is now drawn cell by cell, which moves the glyphs of "italic" by a fraction of a pixel onto the grid. Agents do not write `spec/` | section 5 of [testing.md](design/testing.md), topic 1 of [0112](decisions/0112-proportional-fonts.md) |
| Upstream bug reports for alacritty_terminal 0.26.0 | Decide whether to report upstream the bugs found in `alacritty_terminal` 0.26.0 (hang on resizing wide characters to 1 column, panic on printing wide characters in 1 column, `ED 1` on row 2 leaving row 1, `EL 0`/`ICH`/`DCH` and `LF`/`IND`/`RI` keeping pending wrap, `HT` wrapping at pending wrap, `DECAWM` off setting pending wrap, `DECALN` keeping margins and cursor, `CUU`/`CUD`/`CNL`/`CPL` ignoring `DECSTBM` margins, `DECSTBM` clamping order, `DECRST 6` not homing when `DECOM` is off, `CBT` after `CSI 3 g` stopping short of column 0, and wide-character split/wrap cell cleanup). Agents do not contact external projects | `tools/alacritty-diff/reasons.toml`, [0094](decisions/0094-differential-testing.md), `017ed5b8987cade26f48e5882ae9aceedef37cd7` |

## 3. Checks on real devices

Checks that need a human: a judgment of how something looks or feels, or hardware that an agent cannot drive. Agents run the other checks of [device-checks.md](device-checks.md) themselves, and add an item here with the evidence for the judgment (screenshots, recordings, measurements), so that the human only judges ([decisions/0092](decisions/0092-device-checks-by-agents.md)). Section 16 of device-checks.md says what each check is expected to leave to a human.

| Item | Section of [device-checks.md](device-checks.md) | Evidence |
|---|---|---|
| How the fling and the zoom feel, and a real touchpad's pinch | 20.1, 20.4, and 20.7 | Section 20 records the run on a real device (API 36) with injected touches, which do not tell how a finger feels; a virtual touchpad's pinch reached no app, so 20.7 needs a real touchpad |
