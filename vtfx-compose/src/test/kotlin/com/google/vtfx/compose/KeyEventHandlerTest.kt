/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.vtfx.compose

import android.view.KeyCharacterMap
import android.view.KeyEvent
import com.google.vtfx.core.KeyModifiers
import com.google.vtfx.core.KeyStroke
import com.google.vtfx.core.TerminalKey
import com.google.vtfx.session.TerminalSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [SDK])
class KeyEventHandlerTest {
    private fun event(
        keyCode: Int,
        metaState: Int = 0,
        scanCode: Int = 0,
        action: Int = KeyEvent.ACTION_DOWN,
        repeatCount: Int = 0,
    ) =
        KeyEvent(
            0,
            0,
            action,
            keyCode,
            repeatCount,
            metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            scanCode,
        )

    private fun key(keyCode: Int, metaState: Int = 0, scanCode: Int = 0) =
        KeyEventHandler.toKeyStroke(event(keyCode, metaState, scanCode))

    private class Harness {
        val sent = StringBuilder()
        val session = TerminalSession({ sent.append(String(it, Charsets.UTF_8)) })
        val handler = KeyEventHandler()

        fun press(
            keyCode: Int,
            metaState: Int = 0,
            scanCode: Int = 0,
            repeatCount: Int = 0,
        ): Boolean =
            handler.handle(
                session,
                KeyEvent(
                    0,
                    0,
                    KeyEvent.ACTION_DOWN,
                    keyCode,
                    repeatCount,
                    metaState,
                    KeyCharacterMap.VIRTUAL_KEYBOARD,
                    scanCode,
                ),
            )

        fun release(keyCode: Int, metaState: Int = 0, scanCode: Int = 0): Boolean =
            handler.handle(
                session,
                KeyEvent(
                    0,
                    0,
                    KeyEvent.ACTION_UP,
                    keyCode,
                    0,
                    metaState,
                    KeyCharacterMap.VIRTUAL_KEYBOARD,
                    scanCode,
                ),
            )

        fun take(): String = sent.toString().also { sent.setLength(0) }
    }

    @Test
    fun specialKeys() {
        assertEquals(KeyStroke.Special(TerminalKey.Left), key(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(KeyStroke.Special(TerminalKey.Backspace), key(KeyEvent.KEYCODE_DEL))
        assertEquals(KeyStroke.Special(TerminalKey.Delete), key(KeyEvent.KEYCODE_FORWARD_DEL))
        assertEquals(KeyStroke.Special(TerminalKey.F5), key(KeyEvent.KEYCODE_F5))
        assertEquals(
            KeyStroke.Special(TerminalKey.Tab, KeyModifiers.of(shift = true)),
            key(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON),
        )
    }

    @Test
    fun keypadDigitsWithoutNumLockAreTheNavigationKeys() {
        assertEquals(
            KeyStroke.Special(TerminalKey.Keypad4),
            key(KeyEvent.KEYCODE_NUMPAD_4, KeyEvent.META_NUM_LOCK_ON),
        )
        assertEquals(KeyStroke.Special(TerminalKey.KeypadLeft), key(KeyEvent.KEYCODE_NUMPAD_4))
        assertEquals(KeyStroke.Special(TerminalKey.KeypadDelete), key(KeyEvent.KEYCODE_NUMPAD_DOT))
        // The operators and Enter do not change with NumLock.
        assertEquals(KeyStroke.Special(TerminalKey.KeypadPlus), key(KeyEvent.KEYCODE_NUMPAD_ADD))
    }

    @Test
    fun charactersApplyShiftOnly() {
        assertEquals(KeyStroke.Character('a'.code, none, 'a'.code, null), key(KeyEvent.KEYCODE_A))
        assertEquals(
            KeyStroke.Character('A'.code, shift, 'a'.code, null),
            key(KeyEvent.KEYCODE_A, SHIFT),
        )
        assertEquals(
            KeyStroke.Character('c'.code, KeyModifiers.of(ctrl = true), 'c'.code, null),
            key(KeyEvent.KEYCODE_C, CTRL),
        )
        assertEquals(
            KeyStroke.Character('x'.code, KeyModifiers.of(alt = true), 'x'.code, null),
            key(KeyEvent.KEYCODE_X, KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON),
        )
    }

    @Test
    fun charactersCarryTheKeyWithoutShift() {
        assertEquals(
            KeyStroke.Character(
                '!'.code,
                KeyModifiers.of(shift = true, ctrl = true),
                '1'.code,
                null,
            ),
            key(KeyEvent.KEYCODE_1, SHIFT or CTRL),
        )
    }

    @Test
    fun charactersCarryTheKeyOfTheBaseLayoutFromTheScanCode() {
        // Linux scan codes: 16 is the place of Q, 2 of 1, and 43 of the backslash.
        assertEquals(
            KeyStroke.Character('a'.code, none, 'a'.code, 'q'.code),
            key(KeyEvent.KEYCODE_A, scanCode = 16),
        )
        assertEquals(
            KeyStroke.Character('!'.code, shift, '1'.code, '1'.code),
            key(KeyEvent.KEYCODE_1, SHIFT, scanCode = 2),
        )
        assertEquals(
            KeyStroke.Character('\\'.code, none, '\\'.code, '\\'.code),
            key(KeyEvent.KEYCODE_BACKSLASH, scanCode = 43),
        )
        // A scan code that is not on a US PC-101 keyboard, such as that of the ISO key 102nd.
        assertEquals(
            KeyStroke.Character('a'.code, none, 'a'.code, null),
            key(KeyEvent.KEYCODE_A, scanCode = 86),
        )
    }

    @Test
    fun nonTerminalKeysAreNotHandled() {
        assertNull(key(KeyEvent.KEYCODE_BACK))
        assertNull(key(KeyEvent.KEYCODE_VOLUME_UP))
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun deadKeyComposesWithFollowingCharacter() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.release(KeyEvent.KEYCODE_EQUALS))
        assertEquals("", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertTrue(harness.release(KeyEvent.KEYCODE_E))
        assertEquals("é", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun deadKeyComposesWithShiftedCharacterAndShiftedDeadKey() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.release(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_E, SHIFT))
        assertEquals("É", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS, SHIFT))
        assertTrue(harness.release(KeyEvent.KEYCODE_EQUALS, SHIFT))
        assertTrue(harness.press(KeyEvent.KEYCODE_A))
        assertEquals("à", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun deadKeyFollowedByNonComposingCharacterSendsAccentThenCharacter() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.release(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_B))

        assertEquals("´b", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun deadKeyFollowedBySpaceSendsSpacingAccent() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.release(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_SPACE))

        assertEquals("´", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun sameDeadKeyTwiceSendsSpacingAccentAndClearsPending() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.release(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.release(KeyEvent.KEYCODE_EQUALS))
        assertEquals("´", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("e", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun holdingDeadKeyAutoRepeatKeepsPendingAccent() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS, repeatCount = 1))
        assertEquals("", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("é", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun differentDeadKeySendsFirstSpacingAccentAndKeepsSecondPending() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.release(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_GRAVE))
        assertTrue(harness.release(KeyEvent.KEYCODE_GRAVE))
        assertEquals("´", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_O))
        assertEquals("ô", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun modifierKeysAloneKeepPendingAccent() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.release(KeyEvent.KEYCODE_EQUALS))
        assertFalse(harness.press(KeyEvent.KEYCODE_SHIFT_LEFT, SHIFT))
        assertFalse(harness.release(KeyEvent.KEYCODE_SHIFT_LEFT))
        assertFalse(harness.press(KeyEvent.KEYCODE_CTRL_LEFT, CTRL))
        assertFalse(harness.release(KeyEvent.KEYCODE_CTRL_LEFT))
        assertFalse(harness.press(KeyEvent.KEYCODE_ALT_LEFT, ALT))
        assertFalse(harness.release(KeyEvent.KEYCODE_ALT_LEFT))
        assertFalse(harness.press(KeyEvent.KEYCODE_META_LEFT, META))
        assertFalse(harness.release(KeyEvent.KEYCODE_META_LEFT))
        assertFalse(harness.press(KeyEvent.KEYCODE_CAPS_LOCK, KeyEvent.META_CAPS_LOCK_ON))
        assertFalse(harness.release(KeyEvent.KEYCODE_CAPS_LOCK))
        assertEquals("", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("é", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun ctrlAltAndMetaKeysDropPendingAccent() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_E, CTRL))
        assertEquals("\u0005", harness.take())
        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("e", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_E, ALT))
        assertEquals("\u001be", harness.take())
        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("e", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_E, META))
        assertEquals("\u001be", harness.take())
        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("e", harness.take())

        // A dead key with Ctrl is not consumed and drops any pending accent.
        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertFalse(harness.press(KeyEvent.KEYCODE_EQUALS, CTRL))
        assertEquals("", harness.take())
        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("e", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun terminalKeysDropPendingAccent() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals("\u001b[D", harness.take())
        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("e", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_ENTER))
        assertEquals("\r", harness.take())
        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("e", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_DEL))
        assertEquals("\u007f", harness.take())
        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("e", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_ESCAPE))
        assertEquals("\u001b", harness.take())
        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("e", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun kittyKeyboardProtocolSendsComposedCharacterAsText() {
        val harness = Harness()
        // Enable kitty keyboard protocol flags 1 (disambiguate) and 4 (report alternate keys).
        harness.session.feed("\u001b[>5u".toByteArray())

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_E, scanCode = 18))
        assertEquals("é", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_E, SHIFT, scanCode = 18))
        assertEquals("É", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_B, scanCode = 48))
        assertEquals("´b", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertEquals("´", harness.take())

        // Ctrl+E drops the accent and encodes with the kitty protocol.
        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_E, CTRL, scanCode = 18))
        assertEquals("\u001b[101;5u", harness.take())

        // With sticky Alt armed, the composed character takes it without a base layout key.
        harness.session.stickyModifiers = KeyModifiers.of(alt = true)
        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_E, scanCode = 18))
        assertEquals("\u001b[233;3u", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun altGrSendsLayoutCharacterWithoutAlt() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_Q, ALT_GR, scanCode = 16))
        assertTrue(harness.release(KeyEvent.KEYCODE_Q, ALT_GR, scanCode = 16))
        assertEquals("@", harness.take())
        assertEquals(
            KeyStroke.Character('@'.code, none, '@'.code, null),
            key(KeyEvent.KEYCODE_Q, ALT_GR, scanCode = 16),
        )

        assertTrue(harness.press(KeyEvent.KEYCODE_7, ALT_GR, scanCode = 8))
        assertEquals("{", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_E, ALT_GR, scanCode = 18))
        assertEquals("€", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_Q, SHIFT or ALT_GR, scanCode = 16))
        assertEquals("Ω", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun altGrDeadKeyComposesWithFollowingCharacter() {
        val harness = Harness()

        assertNull(key(KeyEvent.KEYCODE_2, ALT_GR))
        assertTrue(harness.press(KeyEvent.KEYCODE_2, ALT_GR))
        assertTrue(harness.release(KeyEvent.KEYCODE_2, ALT_GR))
        assertEquals("", harness.take())
        assertTrue(harness.press(KeyEvent.KEYCODE_N))
        assertEquals("ñ", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_2, ALT_GR))
        assertTrue(harness.release(KeyEvent.KEYCODE_2, ALT_GR))
        assertTrue(harness.press(KeyEvent.KEYCODE_2, ALT_GR))
        assertEquals("˜", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_2, ALT_GR))
        assertTrue(harness.release(KeyEvent.KEYCODE_2, ALT_GR))
        assertTrue(harness.press(KeyEvent.KEYCODE_X))
        assertEquals("˜x", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun leftAltStaysModifierOnAltGrKeys() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_Q, ALT, scanCode = 16))
        assertEquals("\u001bq", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_7, ALT, scanCode = 8))
        assertEquals("\u001b7", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun altGrOnKeyWithoutAltGrCharacterKeepsAltModifier() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_EQUALS))
        assertTrue(harness.press(KeyEvent.KEYCODE_A, ALT_GR, scanCode = 30))
        assertEquals("\u001ba", harness.take())

        // The pending dead-key accent was dropped because AltGr+A acted as Alt+A.
        assertTrue(harness.press(KeyEvent.KEYCODE_E))
        assertEquals("e", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun ctrlMetaAndLeftAltWithAltGrKeepModifiers() {
        val harness = Harness()

        assertTrue(harness.press(KeyEvent.KEYCODE_Q, CTRL or ALT_GR, scanCode = 16))
        assertEquals("\u001b\u0011", harness.take())

        // Windows-style Ctrl+LeftAlt is not AltGr on Android.
        assertTrue(harness.press(KeyEvent.KEYCODE_Q, CTRL or ALT, scanCode = 16))
        assertEquals("\u001b\u0011", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_Q, META or ALT_GR, scanCode = 16))
        assertEquals("\u001bq", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_Q, ALT or ALT_GR, scanCode = 16))
        assertEquals("\u001bq", harness.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun kittyKeyboardProtocolSendsAltGrCharacterAsText() {
        val harness = Harness()
        harness.session.feed("\u001b[>5u".toByteArray())

        assertTrue(harness.press(KeyEvent.KEYCODE_Q, ALT_GR, scanCode = 16))
        assertEquals("@", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_Q, SHIFT or ALT_GR, scanCode = 16))
        assertEquals("Ω", harness.take())

        assertTrue(harness.press(KeyEvent.KEYCODE_2, ALT_GR))
        assertTrue(harness.press(KeyEvent.KEYCODE_N, scanCode = 49))
        assertEquals("ñ", harness.take())

        // Ctrl+AltGr keeps Ctrl+Alt and reports the base key.
        assertTrue(harness.press(KeyEvent.KEYCODE_Q, CTRL or ALT_GR, scanCode = 16))
        assertEquals("\u001b[113;7u", harness.take())

        // Sticky Ctrl applies to the AltGr character itself, matching IME commits.
        harness.session.stickyModifiers = KeyModifiers.of(ctrl = true)
        assertTrue(harness.press(KeyEvent.KEYCODE_Q, ALT_GR, scanCode = 16))
        assertEquals("\u001b[64;5u", harness.take())
    }

    private companion object {
        const val SHIFT = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        const val CTRL = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        const val ALT = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        const val ALT_GR = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON
        const val META = KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON
        val none = KeyModifiers.None
        val shift = KeyModifiers.of(shift = true)
    }
}
