# To do

Work for agents that has been decided on but not started: improvements that no bug report or decision tracks yet. Read it at the start of work, with [review-queue.md](review-queue.md) and the open [bug reports](reviews/README.md). Take an item, do it as usual (decisions in [decisions/](decisions/README.md), the design in the design documents, measurements in reports under `build/reports/`), and remove the item in the commit that finishes it. This file lists only open items; outcomes live in the decisions, the design documents, and [research/](research/).

For each item, write why it is worth doing, what to do, and when it is done. Keep items short, and point to commits by full SHA instead of retelling their changes.

## 1. Items

### 1.8 Run the IME e2e with three-button navigation on a device

**Why.** With three-button navigation on recent Android versions (Android 17 with Gboard 17.2.3, and API 36 with Gboard 15.1), the IME does not draw its navigation bar (`mImeDrawsImeNavBar=false`), the keyboard's touchable region also covers the system's navigation bar, and the language key is a globe in that bar, drawn by the launcher's taskbar window. `scripts/e2e_ime.py --serial` now takes the system's bar off the region and finds its IME switcher in the launcher's dump (section 8 of [testing.md](design/testing.md)), written from the dumps of a real device (API 36), whose adb connection dropped before the script ran its cases there.

**What.** On a device with three-button navigation, run `e2e_ime.py --serial` and fix what fails; then run it with gesture navigation, and on the emulator, to check that they still work.

**Done when.** `e2e_ime.py --serial` runs its cases on a device with three-button navigation and on one with gesture navigation.

### 1.9 Measure the drawing of a proportional font on a device

**Why.** A style whose ASCII is not monospaced draws every cell on its own (section 7.3 of [emulation.md](design/emulation.md)), with more `drawText` calls per changed row than the runs of a monospaced font. Topic 3 of [decisions/0112](decisions/0112-proportional-fonts.md) measures its cost once instead of giving it a target.

**What.** Run the rendering benchmark (section 5 of [device-checks.md](device-checks.md)) on a real device with the default font and with a proportional system font, such as `sans-serif`, and record both in [research/](research/).

**Done when.** The measurement is recorded in [research/](research/).
