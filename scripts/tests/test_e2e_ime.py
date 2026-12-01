# Copyright 2026 Google LLC
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Tests for scripts/e2e_ime.py and the layouts of tools/ime-probe/scripts/run_scenarios.py.

Run with: python3 -m unittest discover -s scripts/tests
"""

import pathlib
import sys
import unittest
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))

import e2e_ime  # noqa: E402

# Parts of `dumpsys input_method` on real devices with gesture navigation and three languages.
# API 37, Gboard 17.2.3: views give "pos=L,T-R,B", and the switcher button shows.
DUMP_POS = """\
  mNavigationBarController={mImeDrawsImeNavBar=true mNavigationBarFrame=android.inputmethodservice.navigationbar.NavigationBarFrame{d9f07d4 V.E...... ........ 0,2125-1080,2251 aid=64} mShowImeSwitcherButton=true mImeSwitcherButtonEnabled=true}
      <NavigationBarFrame pos=0,2125-1080,2251 visibility="0" scaleX,Y=1.00,1.00 padding=0,0,0,0>
        <NavigationBarView id="@id/#0x10203b6" pos=0,0-1080,126 visibility="0" scaleX,Y=1.00,1.00 padding=0,0,0,0>
          <NavigationBarInflaterView id="@id/#0x10203b5" pos=0,0-1080,126 visibility="0" scaleX,Y=1.00,1.00 padding=0,0,0,0>
            <FrameLayout id="@id/#0x1020384" pos=70,0-1010,126 visibility="0" scaleX,Y=1.00,1.00 padding=21,0,21,0>
              <FrameLayout id="@id/#0x1020380" pos=21,0-919,126 visibility="0" scaleX,Y=1.00,1.00 padding=0,0,0,0>
                <LinearLayout id="@id/#0x1020382" pos=0,0-898,126 visibility="0" scaleX,Y=1.00,1.00 padding=0,0,0,0>
                  <ReverseRelativeLayout pos=0,0-183,126 visibility="0" scaleX,Y=1.00,1.00 padding=0,0,0,0>
                    <KeyButtonView id="@id/#0x102037f" pos=0,0-183,126 visibility="0" scaleX,Y=1.00,1.00 padding=0,0,0,0/>
                  </ReverseRelativeLayout>
                  <ReverseRelativeLayout pos=715,0-898,126 visibility="0" scaleX,Y=1.00,1.00 padding=0,0,0,0>
                    <KeyButtonView id="@id/#0x1020385" pos=0,0-183,126 visibility="0" scaleX,Y=1.00,1.00 padding=0,0,0,0/>
                  </ReverseRelativeLayout>
                </LinearLayout>
                <LinearLayout id="@id/#0x1020381" pos=354,0-543,126 visibility="0" scaleX,Y=1.00,1.00 padding=0,0,0,0>
                </LinearLayout>
              </FrameLayout>
            </FrameLayout>
          </NavigationBarInflaterView>
        </NavigationBarView>
      </NavigationBarFrame>
"""
# API 33, Gboard 12.4: views give l, t, w, and h, and the switcher button is hidden (visibility 4).
DUMP_LTWH = """\
 mNavigationBarController={mImeDrawsImeNavBar=true mNavigationBarFrame=android.inputmethodservice.navigationbar.NavigationBarFrame{efaa575 V.E...... ........ 0,2138-1080,2264 aid=155} mShouldShowImeSwitcherWhenImeIsShown=false}
   <NavigationBarFrame l="0" t="2138" w="1080" h="126" visibility="0">
      <FrameLayout id="@id/#0x1020348" l="47" t="0" w="986" h="126" visibility="0">
       <FrameLayout id="@id/#0x1020344" l="21" t="0" w="944" h="126" visibility="0">
        <LinearLayout id="@id/#0x1020346" l="0" t="0" w="944" h="126" visibility="0">
         <ReverseRelativeLayout l="0" t="0" w="183" h="126" visibility="0">
          <KeyButtonView id="@id/#0x1020343" l="0" t="0" w="183" h="126" visibility="0"/>
         <ReverseRelativeLayout/>
         <ReverseRelativeLayout l="761" t="0" w="183" h="126" visibility="0">
          <KeyButtonView id="@id/#0x1020349" l="0" t="0" w="183" h="126" visibility="4"/>
         <ReverseRelativeLayout/>
        <LinearLayout/>
        <LinearLayout id="@id/#0x1020345" l="377" t="0" w="189" h="126" visibility="0">
        <LinearLayout/>
       <FrameLayout/>
      <FrameLayout/>
   <NavigationBarFrame/>
"""


# Parts of `dumpsys window windows` and `dumpsys activity service` on a real device (API 36) with
# three-button navigation and three languages: `mImeDrawsImeNavBar=false`, the InputMethod touchable
# region covers the launcher's Taskbar window, and the Taskbar draws the IME switcher button.
WINDOWS_THREE_BUTTON = """\
  Window #0 Window{6e42834 u0 ScreenDecorOverlayBottom}:
    mDisplayId=0 mOwnerUid=10246 package=com.android.systemui
    mAttrs={(0,0)(fillxwrap) gr=BOTTOM ty=NAVIGATION_BAR_PANEL fmt=TRANSLUCENT}
    Frames: parent=[0,0][1080,2424] display=[0,0][1080,2424] frame=[0,2361][1080,2424]
    isVisible=true
  Window #3 Window{404499d u0 Taskbar}:
    mDisplayId=0 mSession=Session{bcbd4db 5558:u0a10235}
    mOwnerUid=10235 showForAllUsers=true package=com.google.android.apps.nexuslauncher appop=NONE
    mAttrs={(0,0)(fillx126) gr=BOTTOM CENTER_VERTICAL ty=NAVIGATION_BAR fmt=TRANSLUCENT}
    Frames: parent=[0,0][1080,2424] display=[0,0][1080,2424] frame=[0,2298][1080,2424] last=[0,2298][1080,2424]
    isVisible=true
  Window #7 Window{d4099bb u0 InputMethod}:
    mDisplayId=0
    touchable region=SkRegion((0,1466,1080,2424))
    Frames: parent=[0,173][1080,2424] display=[0,173][1080,2424] frame=[0,173][1080,2424]
    isVisible=true
"""

TASKBAR_SERVICE = """\
    TaskbarManager:
      Taskbar at display 0:
        TaskbarActivityContext:
          mNavMode=THREE_BUTTONS
          mImeDrawsImeNavBar=false
          NavbarButtonsViewController:
            mState=FLAG_IME_SWITCHER_BUTTON_VISIBLE|FLAG_IME_VISIBLE|FLAG_BACK_DISMISS_IME
            NearestTouchFrame:
              mWindowOffset=[0, 0]
              mIsVertical=false
              mTouchableRegions={android.widget.ImageView{407f7f7 V.ED..CL. ........ 1,5-180,121 #7f0a00b9 app:id/back}=Rect(181, 5 - 396, 121), android.widget.ImageView{e9960cd V.ED..CL. ........ 538,5-717,121 #7f0a02ee app:id/recent_apps}=Rect(681, 5 - 898, 121), android.widget.ImageView{4fc0664 V.ED..CL. ........ 254,5-464,121 #7f0a01de app:id/home}=Rect(397, 5 - 680, 121), android.widget.ImageView{e5add82 V.ED..CL. ........ 0,0-89,126 #7f0a0204 app:id/ime_switcher}=Rect(899, 0 - 945, 126), android.widget.ImageView{ba1c93 IFED..C.. ......I. 0,0-89,126 #7f0a001c app:id/accessibility_button}=Rect(944, 0 - 1080, 126)}
"""


def navigation_bar(dump):
    with mock.patch.object(e2e_ime, "adb", return_value=dump):
        return e2e_ime.ime_navigation_bar("SERIAL")


class ImeNavigationBarTest(unittest.TestCase):
    def test_switcher_is_found_from_positions_in_parents(self):
        # 70 + 21 + 0 + 715 + 0 + 183 / 2: the button at the right, as a screenshot shows it.
        self.assertEqual(navigation_bar(DUMP_POS), (126, 897))

    def test_hidden_switcher_is_none_in_the_older_format(self):
        self.assertEqual(navigation_bar(DUMP_LTWH), (126, None))

    def test_no_bar_when_the_ime_does_not_draw_one(self):
        self.assertIsNone(navigation_bar(DUMP_POS.replace("mImeDrawsImeNavBar=true", "mImeDrawsImeNavBar=false")))

    def test_bar_without_its_two_buttons_is_rejected(self):
        with self.assertRaises(RuntimeError):
            navigation_bar(DUMP_POS.replace("KeyButtonView", "View", 1))


class SystemNavigationBarTest(unittest.TestCase):
    def test_overlapping_taskbar_window_is_subtracted_from_bottom(self):
        self.assertEqual(
            e2e_ime.system_navigation_bar_window(WINDOWS_THREE_BUTTON, (0, 1466, 1080, 2424)),
            (126, (0, 2298, 1080, 2424), "com.google.android.apps.nexuslauncher"),
        )

    def test_non_overlapping_navigation_bar_returns_none(self):
        # Older Android releases place the InputMethod touchable region above the navigation bar.
        self.assertIsNone(
            e2e_ime.system_navigation_bar_window(WINDOWS_THREE_BUTTON, (0, 1466, 1080, 2298)),
        )

    def test_navigation_bar_panel_and_hidden_or_other_display_bars_are_ignored(self):
        hidden = WINDOWS_THREE_BUTTON.replace(
            "frame=[0,2298][1080,2424] last=[0,2298][1080,2424]\n    isVisible=true",
            "frame=[0,2298][1080,2424] last=[0,2298][1080,2424]\n    isVisible=false",
        )
        self.assertIsNone(e2e_ime.system_navigation_bar_window(hidden, (0, 1466, 1080, 2424)))
        other_display = WINDOWS_THREE_BUTTON.replace("mDisplayId=0 mSession", "mDisplayId=1 mSession")
        self.assertIsNone(e2e_ime.system_navigation_bar_window(other_display, (0, 1466, 1080, 2424)))

    def test_system_ime_switcher_center_is_mapped_to_screen(self):
        with mock.patch.object(e2e_ime, "adb", return_value=TASKBAR_SERVICE):
            self.assertEqual(
                e2e_ime.system_ime_switcher("SERIAL", "com.google.android.apps.nexuslauncher", (0, 2298, 1080, 2424)),
                (922, 2361),
            )

    def test_system_ime_switcher_adds_window_offset(self):
        shifted = TASKBAR_SERVICE.replace("mWindowOffset=[0, 0]", "mWindowOffset=[10, 4]")
        with mock.patch.object(e2e_ime, "adb", return_value=shifted):
            self.assertEqual(
                e2e_ime.system_ime_switcher("SERIAL", "com.google.android.apps.nexuslauncher", (0, 2298, 1080, 2424)),
                (932, 2365),
            )

    def test_hidden_or_missing_system_ime_switcher_is_none(self):
        invisible = TASKBAR_SERVICE.replace("e5add82 V.ED..CL.", "e5add82 IFED..CL.")
        with mock.patch.object(e2e_ime, "adb", return_value=invisible):
            self.assertIsNone(
                e2e_ime.system_ime_switcher("SERIAL", "com.google.android.apps.nexuslauncher", (0, 2298, 1080, 2424)),
            )
        with mock.patch.object(e2e_ime, "adb", return_value=""):
            self.assertIsNone(
                e2e_ime.system_ime_switcher("SERIAL", "com.android.systemui", (0, 2298, 1080, 2424)),
            )


class KeyboardRegionTest(unittest.TestCase):
    def test_three_button_navigation_waits_for_keys_above_system_bar(self):
        bar_only = WINDOWS_THREE_BUTTON.replace("SkRegion((0,1466,1080,2424))", "SkRegion((0,2298,1080,2424))")
        no_ime_bar = DUMP_POS.replace("mImeDrawsImeNavBar=true", "mImeDrawsImeNavBar=false")
        windows_seq = iter([bar_only, bar_only, WINDOWS_THREE_BUTTON, WINDOWS_THREE_BUTTON])

        def fake_adb(serial, *args, **kwargs):
            if args == ("shell", "dumpsys", "window", "windows"):
                return next(windows_seq)
            if args == ("shell", "dumpsys", "input_method"):
                return no_ime_bar
            if args == ("shell", "dumpsys", "activity", "service", "com.google.android.apps.nexuslauncher"):
                return TASKBAR_SERVICE
            raise AssertionError(f"unexpected adb call: {args}")

        with mock.patch.object(e2e_ime, "adb", side_effect=fake_adb), mock.patch.object(e2e_ime.time, "sleep"):
            self.assertEqual(
                e2e_ime.keyboard_region("SERIAL"),
                ((0, 1466, 1080, 2424), 126, (922, 2361)),
            )

    def test_gesture_navigation_uses_ime_bar_without_querying_service(self):
        calls = []

        def fake_adb(serial, *args, **kwargs):
            calls.append(args)
            if args == ("shell", "dumpsys", "window", "windows"):
                return WINDOWS_THREE_BUTTON
            if args == ("shell", "dumpsys", "input_method"):
                return DUMP_POS
            raise AssertionError(f"unexpected adb call: {args}")

        with mock.patch.object(e2e_ime, "adb", side_effect=fake_adb), mock.patch.object(e2e_ime.time, "sleep"):
            self.assertEqual(
                e2e_ime.keyboard_region("SERIAL"),
                ((0, 1466, 1080, 2424), 126, (897, 2361)),
            )
        self.assertFalse(any("service" in c for c in calls))

    def test_older_three_button_navigation_keeps_full_region_when_no_overlap(self):
        no_overlap = WINDOWS_THREE_BUTTON.replace("SkRegion((0,1466,1080,2424))", "SkRegion((0,1466,1080,2298))")
        no_ime_bar = DUMP_POS.replace("mImeDrawsImeNavBar=true", "mImeDrawsImeNavBar=false")

        def fake_adb(serial, *args, **kwargs):
            if args == ("shell", "dumpsys", "window", "windows"):
                return no_overlap
            if args == ("shell", "dumpsys", "input_method"):
                return no_ime_bar
            raise AssertionError(f"unexpected adb call: {args}")

        with mock.patch.object(e2e_ime, "adb", side_effect=fake_adb), mock.patch.object(e2e_ime.time, "sleep"):
            self.assertEqual(
                e2e_ime.keyboard_region("SERIAL"),
                ((0, 1466, 1080, 2298), 0, None),
            )


class LayoutsForTest(unittest.TestCase):
    scenarios = e2e_ime.load_scenarios()

    def test_switcher_is_the_language_key_of_every_layout(self):
        layouts = self.scenarios.layouts_for(0, 1466, 1080, 2298, (897, 2361))
        self.assertEqual({lang: keys["GLOBE"] for lang, keys in layouts.items()},
                         {"en": (897, 2361), "ja": (897, 2361), "ko": (897, 2361)})

    def test_bottom_row_is_half_a_row_above_the_bottom_of_the_keys(self):
        # The region of the API 37 device without its navigation bar: rows of (2298 - 1466) / 4.733.
        enter = self.scenarios.layouts_for(0, 1466, 1080, 2298, None)["ja"]["ENTER"]
        self.assertEqual(enter, (994, 2210))

    def test_language_key_is_in_the_bottom_row_without_a_switcher(self):
        layouts = self.scenarios.layouts_for(0, 1466, 1080, 2298, None)
        self.assertEqual(layouts["ja"]["GLOBE"], layouts["ja"]["?"])


if __name__ == "__main__":
    unittest.main()
