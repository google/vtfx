# To do

Work for agents that has been decided on but not started: improvements that no bug report or decision tracks yet. Read it at the start of work, with [review-queue.md](review-queue.md) and the open [bug reports](reviews/README.md). Take an item, do it as usual (decisions in [decisions/](decisions/README.md), the design in the design documents, measurements in reports under `build/reports/`), and remove the item in the commit that finishes it. This file lists only open items; outcomes live in the decisions, the design documents, and [research/](research/).

For each item, write why it is worth doing, what to do, and when it is done. Keep items short, and point to commits by full SHA instead of retelling their changes.

## 1. Items

### 1.8 Run the IME e2e with three-button navigation on a device

**Why.** With three-button navigation on recent Android versions (Android 17 with Gboard 17.2.3, and API 36 with Gboard 15.1), the IME does not draw its navigation bar (`mImeDrawsImeNavBar=false`), the keyboard's touchable region also covers the system's navigation bar, and the language key is a globe in that bar, drawn by the launcher's taskbar window. `scripts/e2e_ime.py --serial` now takes the system's bar off the region and finds its IME switcher in the launcher's dump (section 8 of [testing.md](design/testing.md)), written from the dumps of a real device (API 36), whose adb connection dropped before the script ran its cases there.

**What.** On a device with three-button navigation, run `e2e_ime.py --serial` and fix what fails; then run it with gesture navigation, and on the emulator, to check that they still work.

**Done when.** `e2e_ime.py --serial` runs its cases on a device with three-button navigation and on one with gesture navigation.

### 1.9 Move the latest Compose BOM past compileSdk 37

**Why.** The CI job on the latest Compose BOM ([decisions/0109](decisions/0109-compose-versions.md)) is there to catch what newer Compose deprecates or changes, but Compose 1.13 (BOM `2026.11.01` and later) requires `compileSdk` 37.1, so `compose-bom-latest` stays on Compose 1.12.1 (BOM `2026.09.00`) while `compileSdk` is 37.

**What.** Raise `compileSdk` to 37.1 in the convention plugins of `build-logic`, move `compose-bom-latest` to the newest stable BOM, update `gradle/verification-metadata.xml`, and fix what the CI job on the latest BOM reports. The minimum (`compose-bom`) does not change.

**Done when.** `compose-bom-latest` is the newest stable Compose BOM, and `scripts/check.sh` and the Gradle command of the CI job on the latest BOM pass.
