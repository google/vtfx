# Compatibility from 1.0

- Status: Approved
- Date: 2026-12-09
- Related: Requirements 6.4, 6.5, and 7.1 of [REQUIREMENTS.md](../REQUIREMENTS.md); section 7 of [architecture.md](../design/architecture.md); section 10 of [usage.md](../usage.md); [releasing.md](../releasing.md); [0087](0087-public-api.md), [0088](0088-build-boundaries-and-tests.md), [0090](0090-distribution.md), [0093](0093-releases.md), [0098](0098-kotlin-2-0.md)

## Background

[0087](0087-public-api.md) decides Semantic Versioning, binary and source compatibility of the public API, hidden overloads for added parameters, and the deprecation procedure from 1.0 on. [0090](0090-distribution.md) decides `minSdk` 29, and [0098](0098-kotlin-2-0.md) compiles the sources with Kotlin language and API version 2.0. To give apps a complete compatibility guarantee from 1.0, this area decides the supported minimum versions of Android, Compose, Kotlin, and the JVM target, when those minimums may be raised, which behavior changes are allowed in minor versions, which versions receive security fixes, and how release candidates are tagged before a major release. The user-facing summary is in section 10 of [usage.md](../usage.md).

## 1. Supported minimum versions

From 1.0, vtfx supports the following minimums:

1. **Jetpack Compose**: Compose 1.12.0 (Compose BOM `2026.08.00`) for `compose-ui` and `compose-foundation`, the Compose libraries `vtfx-compose` uses.
2. **Kotlin**: The sources are written for Kotlin language and API version 2.0 (`languageVersion` and `apiVersion` 2.0 in `vtfx.jvm-library` and `vtfx.android-library`, [0098](0098-kotlin-2-0.md)), so they use no language features or standard library APIs newer than 2.0 and emit version 2.0 Kotlin metadata. Only the Kotlin compiler configured in the repository's build (`gradle/libs.versions.toml`) is tested; vtfx does not promise compatibility with a specific older Kotlin compiler.
3. **Android**: `minSdk` 29 (Android 10; `vtfx.android-library` in `build-logic`, topic 4 of [0090](0090-distribution.md)).
4. **JVM target**: Java 17 bytecode (`JvmTarget.JVM_17` in `vtfx.jvm-library`, and Java 17 source and target compatibility in both `vtfx.jvm-library` and `vtfx.android-library` in `build-logic`).

**Why.** `minSdk` 29 keeps the single `RenderNode` rendering path and foreground-only clipboard reads while supporting Android 10 and later (topic 4 of [0090](0090-distribution.md)). Compose 1.12.0 (`2026.08.00`) is the oldest Compose release that has every Compose API `vtfx-compose` uses and under which its tests pass ([0109](0109-compose-versions.md)), so apps need not move to the newest Compose BOM. Keeping the sources at Kotlin language and API version 2.0 avoids introducing newer language features or metadata versions prematurely ([0098](0098-kotlin-2-0.md)), while refraining from promising a specific older Kotlin compiler matches what CI actually verifies: compiler-specific type-inference differences or bugs in an older compiler only appear when that compiler runs. JVM target 17 matches the toolchain baseline of modern Android and Kotlin builds.

**Alternatives considered.**
- **Require the exact Compose BOM version in `gradle/libs.versions.toml`**: Simpler to track, but unnecessarily restricts apps on slightly older Compose releases when `vtfx-compose` does not rely on newer APIs.
- **Promise compatibility with a specific older Kotlin compiler (for example 2.0.21)**: Would require running that compiler in CI and adding it to dependency verification so the promise is actually tested ([0098](0098-kotlin-2-0.md)).
- **Lower the JVM target to 8 or 11**: Helps legacy JVM environments, but modern Android builds already target 17 and JVM 17 is a long-term support baseline.

**Impact of reversing.** Update the minimum in `build-logic` or `gradle/libs.versions.toml` (and verify used APIs if lowering a minimum), update section 10 of [usage.md](../usage.md), and note the change in `CHANGELOG.md` (topic 2).

## 2. Raising minimum versions

Raising any of the supported minimum versions in topic 1 (Compose, Kotlin language and API version, `minSdk`, or JVM target) is allowed in a minor version (`1.Y.0`). The release notes (`CHANGELOG.md`) state the new minimum; no advance notice in an earlier release is required.

**Why.** Android, Compose, Kotlin, and JVM toolchains move on their own schedules, faster than vtfx's public API. Forcing a major version bump (2.0, 3.0, ...) whenever a minimum dependency or toolchain version rises — for example when a newer Kotlin compiler drops support for language version 2.0 ([0098](0098-kotlin-2-0.md)) or when a newer Compose API is needed — would create major versions with no API break and fragment consumers across major lines. Requiring advance notice would delay adopting required toolchain or platform updates by an extra release cycle. Documenting each raise in `CHANGELOG.md` makes it visible during minor upgrades.

**Alternatives considered.**
- **Require a major version to raise any minimum**: Strictest interpretation of Semantic Versioning, but ties vtfx's major version to external toolchain and dependency lifecycles.
- **Require at least one minor version of advance notice**: Gives warning to apps that read every release note, but slows down dropping obsolete versions and does not help apps that jump across several minor versions.
- **Allow raising minimums in patch versions**: Breaks the expectation that patch versions are safe bug-fix or security updates that do not require upgrading Android `minSdk`, Compose, Kotlin, or the JVM.

**Impact of reversing.** Change the rule in section 10 of [usage.md](../usage.md), and bump the major version (or announce one minor release ahead) before the next minimum version raise.

## 3. Behavior changes in minor versions

Behavior changes that apps or users can notice are allowed in minor versions (`1.Y.0`) as long as they do not contradict the contract written in the KDoc of the public API. Each noticeable behavior change is listed under `Changed` in `CHANGELOG.md` (topic 4 of [0093](0093-releases.md)). Behavior changes that contradict the documented KDoc contract are breaking changes and are made only in major versions.

The KDoc promises only what apps build on: threads, the timing and order of callbacks, security guarantees, the UI that apps must provide themselves, lifecycle, and errors. Behavior that is tuned over time, such as the details of gestures, how the terminal draws text and links, the numbers of internal limits, and what font sanitizing keeps, is left out of the KDoc or written after "may change in a minor version" (topic 7 of [0087](0087-public-api.md)). What follows that phrase describes the current behavior and is not part of the contract.

**Why.** A terminal emulator has many observable behaviors outside method signatures: adding or fixing escape sequences, updating Unicode character width tables, tuning rendering and gestures, and improving IME handling. Forbidding all user-visible behavior changes in minor versions would block emulation and usability improvements until 2.0. Conversely, allowing minor versions to break documented guarantees — such as thread safety, `GatePolicy` defaults, or callback ordering — would break apps that rely on them. Using the public API's KDoc as the boundary gives apps a single, self-contained contract (topic 7 of [0087](0087-public-api.md)), and `CHANGELOG.md` makes every noticeable change reviewable on upgrade. Since everything else in the KDoc is contract, the behavior that minor versions are meant to tune must be marked or left out; otherwise every tuning of a documented gesture or limit, and every fix to what sanitizing lets through, would wait for 2.0. Marking it in the KDoc itself keeps the contract self-contained: apps still read how the terminal behaves now, and see which parts they can rely on.

**Alternatives considered.**
- **Forbid all observable behavior changes in minor versions**: Prevents routine terminal emulation, Unicode, and IME improvements within 1.x.
- **Leave tuned behavior out of the KDoc entirely, and describe it only in usage.md**: Apps would have to look for how the terminal behaves now in a document away from the API, which IDEs do not show.
- **Treat fixes to documented behavior as non-breaking without marking them**: Any change to the contract could then be called a fix, and apps could no longer rely on the KDoc.
- **Count only ABI or signature changes (`api/` dumps) as breaking**: Would permit silently breaking documented security, threading, or semantic contracts in minor versions.
- **Maintain a separate behavioral stability specification outside KDoc**: Duplicates the contract and risks drifting from the KDoc shown in IDEs and the API reference.

**Impact of reversing.** Update the policy in section 10 of [usage.md](../usage.md) and evaluate future behavior changes against the revised rule during release preparation.

## 4. Security fixes on the latest minor version

Security fixes are released only for the latest `1.x` minor version, as patch releases (`1.Y.(Z+1)`). Earlier `1.x` minor versions do not receive backported security fixes.

**Why.** Because `1.x` minor versions preserve binary and source compatibility of the public API (topic 2 of [0087](0087-public-api.md)), apps on an earlier `1.x` minor release can upgrade to the latest `1.x` minor version to get security fixes. Maintaining separate release branches for older minor versions multiplies the cost of backporting, auditing protected paths, and running the full release checks (long fuzzing and emulator e2e; section 14 of [testing.md](../design/testing.md)).

**Alternatives considered.**
- **Backport security fixes to older minor versions (or a designated LTS minor)**: Lets apps stay on older minimums (topic 2) while taking security fixes, at the cost of maintaining and verifying multiple release branches.
- **Deliver security fixes only in the next minor version**: Forces apps taking an urgent security fix to also take unrelated behavior changes or raised minimums.

**Impact of reversing.** Create maintenance branches from the release tags to be supported, run the checks of [releasing.md](../releasing.md) on each branch when backporting, and update section 10 of [usage.md](../usage.md).

## 5. Release candidates before major versions

Before `1.0.0`, and before any later major version `X.0.0`, release candidates are tagged as `vX.0.0-rc.N` (`version=X.0.0-rc.N` in `gradle.properties`, starting with `N = 1`). Release candidates follow [releasing.md](../releasing.md) and [0093](0093-releases.md), with two specifics:

1. Breaking changes to the public API are still allowed between `X.0.0-rc.N` and `X.0.0-rc.(N+1)` (or `X.0.0`) if trial use reveals an API defect, because `X.0.0` is not final yet.
2. After tagging `vX.0.0-rc.N`, `version` in `gradle.properties` moves to `X.0.0-SNAPSHOT` (rather than `X.1.0-SNAPSHOT`) until `X.0.0` is released.

**Why.** Once `1.0.0` (or a later `X.0.0`) is tagged, its public API signatures and KDoc contracts are committed for the rest of that major version (topic 2 of [0087](0087-public-api.md)). Release candidates give apps a tagged, release-checked tree with a changelog to validate before the compatibility promise begins, while still allowing fixes to last-minute API problems without an immediate major bump. The `X.0.0-rc.N` format follows Semantic Versioning pre-release ordering (`1.0.0-rc.1 < 1.0.0-rc.2 < 1.0.0`) and works directly with `vtfx.dokka`, whose source links point at `v<version>` for any non-`-SNAPSHOT` version.

**Alternatives considered.**
- **Release `1.0.0` directly from `0.x` without release candidates**: Leaves no tagged candidate representing the final 1.0 API; an API mistake found right after tagging would either stay until 2.0 or force an immediate 2.0.
- **Use `-alpha` / `-beta` / `-rc` stages**: Adds extra pre-release stages when `0.x` releases already cover pre-1.0 development.
- **Validate only from `main` without tagging release candidates**: Gives apps no pinned tag, release-checked revision, or changelog entry to test against.

**Impact of reversing.** Stop tagging `-rc.N` releases, and remove the release-candidate notes from [releasing.md](../releasing.md), [0093](0093-releases.md), and section 10 of [usage.md](../usage.md).
