# Compose versions

- Status: Provisional
- Date: 2026-12-09
- Related: Section 7 of [architecture.md](../design/architecture.md), section 9 of [testing.md](../design/testing.md), [0088](0088-build-boundaries-and-tests.md), [0090](0090-distribution.md), [0098](0098-kotlin-2-0.md), [0100](0100-zoom-fling-loupe-and-scrolling.md), `gradle/libs.versions.toml`, `build-logic`, `vtfx-compose/build.gradle.kts`, `vtfx-sample/build.gradle.kts`, `.github/workflows/check.yml`

## Background

Apps that depend on `vtfx-compose` choose their own Jetpack Compose version: some stay on an older Compose release, while others track the newest stable BOM. Compiling and testing `vtfx-compose` only against the newest BOM risks silently calling Compose APIs that older releases lack; compiling and testing only against an older minimum BOM risks missing deprecations that newer Compose turns into warnings (errors under `allWarningsAsErrors`) or runtime behavior changes in newer releases.

`vtfx-compose` uses Compose's touchpad pointer APIs (`PointerEventType.PanStart`, `PanMove`, `PanEnd`, `ScaleStart`, `ScaleChange`, `PointerInputChange.panOffset`, `PointerInputChange.scaleFactor`, and `HistoricalChange.panOffset` in `TerminalMouse.kt`, plus `TrackpadInjectionScope`, `performTrackpadInput`, and `androidx.compose.ui.test.junit4.v2.createComposeRule` in its tests) for two-finger touchpad pan, fling, and pinch-zoom ([0100](0100-zoom-fling-loupe-and-scrolling.md)).

## Decision

1. **`vtfx-compose` compiles and runs its tests against the minimum supported Compose BOM**, pinned as `compose-bom` in `gradle/libs.versions.toml`: **Compose 1.12.0 (BOM `2026.08.00`)** (section 7 of [architecture.md](../design/architecture.md)).
   - Compose 1.12.0 is the lowest stable release that provides the touchpad pan and pinch pointer APIs listed above and passes the full `vtfx-compose` test suite.
   - Compose 1.10.x (BOM `2025.12.00` through `2026.03.00`) lacks all of those pointer and test APIs; dropping them would lose touchpad pan, fling, and pinch-zoom, and reading raw `MotionEvent` would violate `config/boundaries.toml`.
   - Compose 1.11.0 through 1.11.4 (BOM `2026.04.01` through `2026.06.01`) defines those APIs and compiles cleanly, but `MotionEventAdapter` does not yet reinterpret `MotionEvent.CLASSIFICATION_PINCH` into `ScaleStart`/`ScaleChange` (so touchpad pinch zoom does not work at runtime and `TerminalMouseTest.aPinchOnATouchpadZoomsAboutThePointer` fails), and `WindowCapture`'s `captureToImage()` waits on `FrameCommitCallback` even on Robolectric and times out in 58 tests. Both were fixed in Compose 1.12.0.
2. **`vtfx-sample` uses the newest stable Compose BOM compatible with the repository's `compileSdk`**, pinned separately as `compose-bom-latest` in `gradle/libs.versions.toml`: **Compose 1.12.1 (BOM `2026.09.00`)** for `compileSdk = 37`. Moving `compose-bom-latest` to Compose 1.13+ (BOM `2026.11.01` and later), whose AAR metadata requires `compileSdk` 37.1 (`minCompileMinorSdk=1`), is a separate update that raises `compileSdk`.
3. **A CI job builds and tests `vtfx-compose` and builds `vtfx-sample` with `vtfx-compose` switched to `compose-bom-latest`** (section 9 of [testing.md](../design/testing.md)). The convention plugins in `build-logic` select `compose-bom-latest` when `-Pvtfx.composeBom=latest` is passed (defaulting to `compose-bom`, and failing fast on unknown values); both BOM versions remain pinned in `gradle/libs.versions.toml` and verified by `gradle/verification-metadata.xml` ([0088](0088-build-boundaries-and-tests.md)). The same command runs locally (`./gradlew -Pvtfx.composeBom=latest :vtfx-compose:build :vtfx-sample:build`), preserving the rule that CI runs only commands that also run locally (section 7 of [architecture.md](../design/architecture.md)).
4. **Screenshot tests on the latest BOM.** Compose 1.12.0 and 1.12.1 render identically, so the latest-BOM job runs the full `vtfx-compose` test suite including Roborazzi screenshot tests. If a future latest BOM changes rendering relative to the minimum BOM's goldens, the latest-BOM job may exclude the screenshot tests rather than weaken the minimum-BOM goldens, recording the reason in this decision.

## Alternatives considered

- **One BOM, always the newest**: Simpler catalog and one CI job, but using a Compose API newer than the minimum goes unnoticed until a consumer on an older Compose version builds against `vtfx-compose`.
- **One BOM, always the minimum**: Simpler, but deprecations turned into warnings or errors and runtime behavior changes in newer Compose releases go unnoticed until the minimum is raised.
- **Lower the minimum to Compose 1.10.0 or 1.11.x**: 1.10.0 lacks the touchpad pan and pinch APIs (and `config/boundaries.toml` forbids `MotionEvent`); 1.11.0 through 1.11.4 have broken touchpad pinch reinterpretation in `MotionEventAdapter` and broken `captureToImage()` on Robolectric.
- **Raise `compileSdk` to 37.1 now to put `compose-bom-latest` on Compose 1.13.1 (BOM `2026.12.00`)**: Couples the minimum/latest BOM split with an Android SDK upgrade; keeping `compileSdk = 37` separates the two changes.
- **Run both BOMs inside `scripts/check.sh`**: Doubles `vtfx-compose`'s build and test time on every local check; running the minimum BOM in `scripts/check.sh` and the latest BOM in a separate CI job (and locally on demand) keeps local checks fast while still gating pushes and pull requests on both.

## Impact of reversing

To return to a single Compose BOM: remove `compose-bom-latest` from `gradle/libs.versions.toml`, delete `ComposeBom.kt` from `build-logic` and restore direct `compose-bom` references in `build-logic`, `vtfx-compose/build.gradle.kts`, and `vtfx-sample/build.gradle.kts`, remove the `compose-latest` job from `.github/workflows/check.yml`, regenerate `gradle/verification-metadata.xml`, and update section 7 of [architecture.md](../design/architecture.md) and section 9 of [testing.md](../design/testing.md).

To raise `compose-bom-latest` when a newer BOM is adopted (or when `compileSdk` is raised to 37.1 for Compose 1.13+): update `compose-bom-latest` in `gradle/libs.versions.toml` and update `gradle/verification-metadata.xml` for both the default and `-Pvtfx.composeBom=latest` builds.
