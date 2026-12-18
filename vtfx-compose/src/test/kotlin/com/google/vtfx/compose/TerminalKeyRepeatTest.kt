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

import android.app.Activity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.google.vtfx.session.TerminalSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Checks that the auto-repeats of hardware character keys follow their press, since Gboard drops
 * them (docs/decisions/0111, docs/design/compose-input.md section 7.1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [SDK])
class TerminalKeyRepeatTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup()
    private val view = TerminalInputView(activity.get())
    private val sent = StringBuilder()
    private val session = TerminalSession({ sent.append(String(it, Charsets.UTF_8)) })
    private val input: InputConnection

    init {
        activity.get().setContentView(view)
        view.bind(TerminalDisplay(session))
        view.requestFocus()
        view.dispatchWindowFocusChanged(true)
        input = view.onCreateInputConnection(EditorInfo())!!
    }

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
    }

    /**
     * Dispatches [event] as the window does with an IME that takes the keys of a physical keyboard,
     * as Gboard does: to the view before the IME and, unless the view consumes it, to the IME,
     * which then edits through [imeEdit].
     */
    private fun dispatchToImeThatTakesKeys(event: KeyEvent, imeEdit: (InputConnection) -> Unit) {
        if (!view.dispatchKeyEventPreIme(event)) imeEdit(input)
    }

    /**
     * Dispatches [event] as the window does with an IME that passes the keys of a physical keyboard
     * on: to the view before the IME and, unless the view consumes it, to the view after the IME.
     */
    private fun dispatchToImeThatPassesKeys(event: KeyEvent) {
        if (!view.dispatchKeyEventPreIme(event)) view.dispatchKeyEvent(event)
    }

    @Test
    fun anAutoRepeatCommitsAgainWhatTheImeCommittedForThePress() {
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_A)) { it.commitText("a", 1) }

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_A, 1)) {}

        assertEquals("aa", sent.toString())
    }

    @Test
    fun laterAutoRepeatsReplayOnlyTheTextOfThePress() {
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_A)) { it.commitText("a", 1) }
        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_A, 1)) {}

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_A, 2)) {}

        assertEquals("aaa", sent.toString())
    }

    @Test
    fun anAutoRepeatReplaysTheImesTextRatherThanTheKeysCharacter() {
        // Gboard's Japanese keyboard commits a full-width space for Space.
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_SPACE)) { it.commitText("\u3000", 1) }

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_SPACE, 1)) {}

        assertEquals("\u3000\u3000", sent.toString())
    }

    @Test
    fun anAutoRepeatWhileTheImeComposesGoesToTheIme() {
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_A)) { it.setComposingText("あ", 1) }

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_A, 1)) { it.setComposingText("ああ", 1) }

        assertEquals("ああ", input.getTextBeforeCursor(100, 0).toString())
    }

    @Test
    fun aPressMadeWithComposingTextIsNotReplayed() {
        input.setComposingText("か", 1)
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_PERIOD)) { it.commitText("か。", 1) }

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_PERIOD, 1)) {}

        assertEquals("か。", sent.toString())
    }

    @Test
    fun anAutoRepeatOfAPressThatCommittedNothingGoesToTheIme() {
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_A)) {}

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_A, 1)) { it.commitText("b", 1) }

        assertEquals("b", sent.toString())
    }

    @Test
    fun anAutoRepeatOfAPressAfterTheImeDeletedTextGoesToTheIme() {
        input.commitText("x", 1)
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_A)) {
            it.deleteSurroundingText(1, 0)
            it.commitText("a", 1)
        }

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_A, 1)) {}

        assertEquals("x\u007fa", sent.toString())
    }

    @Test
    fun theAutoRepeatOfTheLastKeyPressedReplaysItsOwnText() {
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_A)) { it.commitText("a", 1) }
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_S)) { it.commitText("s", 1) }

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_S, 1)) {}

        assertEquals("ass", sent.toString())
    }

    @Test
    fun anAutoRepeatAfterLosingTheWindowFocusGoesToTheIme() {
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_A)) { it.commitText("a", 1) }
        view.dispatchWindowFocusChanged(false)
        view.dispatchWindowFocusChanged(true)

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_A, 1)) {}

        assertEquals("a", sent.toString())
    }

    @Test
    fun aCtrlChordRepeatsBeforeTheImeInsteadOfBeingReplayed() {
        // Without composing text, the press goes to the session before the IME
        // (docs/decisions/0115),
        // and its repeats follow it, instead of replaying what an IME would commit.
        dispatchToImeThatTakesKeys(press(KeyEvent.KEYCODE_N, CTRL)) { it.commitText("n", 1) }

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_N, 1, CTRL)) {}

        assertEquals("\u000e\u000e", sent.toString())
    }

    @Test
    fun keysThatTheImePassesOnRepeatOnce() {
        dispatchToImeThatPassesKeys(press(KeyEvent.KEYCODE_A))

        dispatchToImeThatPassesKeys(repeat(KeyEvent.KEYCODE_A, 1))

        assertEquals("aa", sent.toString())
    }

    @Test
    fun aKeyWhosePressTheImePassedOnRepeatsWhenTheImeDropsTheRepeats() {
        // Gboard does so with direct input (TYPE_TEXT_VARIATION_VISIBLE_PASSWORD).
        dispatchToImeThatPassesKeys(press(KeyEvent.KEYCODE_A))

        dispatchToImeThatTakesKeys(repeat(KeyEvent.KEYCODE_A, 1)) {}

        assertEquals("aa", sent.toString())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun aKeyThatTheImePassesOnAfterADeadKeyRepeatsItsOwnCharacter() {
        dispatchToImeThatPassesKeys(press(KeyEvent.KEYCODE_EQUALS))
        dispatchToImeThatPassesKeys(press(KeyEvent.KEYCODE_E))

        dispatchToImeThatPassesKeys(repeat(KeyEvent.KEYCODE_E, 1))

        assertEquals("ée", sent.toString())
    }

    private companion object {
        const val DOWN_TIME = 1000L
        const val CTRL = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON

        /** The press of a hardware key, the first of each key at its own down time. */
        fun press(keyCode: Int, metaState: Int = 0): KeyEvent =
            KeyEvent(
                DOWN_TIME + keyCode,
                DOWN_TIME + keyCode,
                KeyEvent.ACTION_DOWN,
                keyCode,
                0,
                metaState,
            )

        /** The [count]th auto-repeat of the key that [press] pressed. */
        fun repeat(keyCode: Int, count: Int, metaState: Int = 0): KeyEvent =
            KeyEvent(
                DOWN_TIME + keyCode,
                DOWN_TIME + keyCode + 50L * count,
                KeyEvent.ACTION_DOWN,
                keyCode,
                count,
                metaState,
            )
    }
}
