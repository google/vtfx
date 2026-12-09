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
| Changes to protected paths | Review the changes to the paths under `security_review` in `config/protected-paths.toml` since the last review, which covered the tree up to `0c4a5ddd97afa971e73c6b47090a9f5ebb8b754c` on 2026-11-03. Review the output of `scripts/report_protected_changes.py bd0175f9410d7e821b686351d32854dc083459ad` (the reasons are in the commit messages). Commits that change protected paths do not update this item; after a review, replace the base with the full SHA of the reviewed commit | `config/protected-paths.toml`, section 5 of [architecture.md](design/architecture.md) |
| Toward 1.0 | Before 1.0 (phases 5 and 6 of section 7.1 of [REQUIREMENTS.md](REQUIREMENTS.md)): judge whether vtfx has a record of use in real apps; approve or revise the Provisional decisions that 1.0 fixes ([0087](decisions/0087-public-api.md), [0089](decisions/0089-performance.md), [0090](decisions/0090-distribution.md), [0092](decisions/0092-device-checks-by-agents.md), [0093](decisions/0093-releases.md), [0098](decisions/0098-kotlin-2-0.md), [0100](decisions/0100-zoom-fling-loupe-and-scrolling.md), [0104](decisions/0104-dead-keys.md), [0105](decisions/0105-altgr.md), [0106](decisions/0106-alt-chords-before-the-ime.md), [0107](decisions/0107-word-delimiters.md), [0108](decisions/0108-alternate-scroll.md), [0109](decisions/0109-compose-versions.md), [0110](decisions/0110-compatibility-from-1-0.md)); promote or reject `spec-proposals/core/alternate-scroll.vtspec`; and review the whole tree. Only humans approve decisions, promote spec tests, and decide on 1.0 | [0110](decisions/0110-compatibility-from-1-0.md), [spec-proposals/README.md](../spec-proposals/README.md) |
| Upstream bug reports for alacritty_terminal 0.26.0 | Decide whether to report upstream the bugs found in `alacritty_terminal` 0.26.0 (hang on resizing wide characters to 1 column, panic on printing wide characters in 1 column, `ED 1` on row 2 leaving row 1, `EL 0`/`ICH`/`DCH` and `LF`/`IND`/`RI` keeping pending wrap, `HT` wrapping at pending wrap, `DECAWM` off setting pending wrap, `DECALN` keeping margins and cursor, `CUU`/`CUD`/`CNL`/`CPL` ignoring `DECSTBM` margins, `DECSTBM` clamping order, `DECRST 6` not homing when `DECOM` is off, `CBT` after `CSI 3 g` stopping short of column 0, and wide-character split/wrap cell cleanup). Agents do not contact external projects | `tools/alacritty-diff/reasons.toml`, [0094](decisions/0094-differential-testing.md), `017ed5b8987cade26f48e5882ae9aceedef37cd7` |

## 3. Checks on real devices

Checks that need a human: a judgment of how something looks or feels, or hardware that an agent cannot drive. Agents run the other checks of [device-checks.md](device-checks.md) themselves, and add an item here with the evidence for the judgment (screenshots, recordings, measurements), so that the human only judges ([decisions/0092](decisions/0092-device-checks-by-agents.md)). Section 16 of device-checks.md says what each check is expected to leave to a human.

| Item | Section of [device-checks.md](device-checks.md) | Evidence |
|---|---|---|
| How the fling and the zoom feel, and a real touchpad's pinch | 20.1, 20.4, and 20.7 | Section 20 records the run on a real device (API 36) with injected touches, which do not tell how a finger feels; a virtual touchpad's pinch reached no app, so 20.7 needs a real touchpad |
