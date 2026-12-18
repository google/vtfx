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
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.LinearLayout
import com.google.vtfx.core.KeyModifiers
import com.google.vtfx.core.KeyStroke
import com.google.vtfx.session.TerminalSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Checks which session is told that it has the focus: the one bound to the focused view, while its
 * window has the focus (docs/design/ime-contract.md section 5.1, mode 1004).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [SDK])
class TerminalInputViewTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup()
    private val view = TerminalInputView(activity.get())

    /** Another view that can take the focus. */
    private val other =
        View(activity.get()).apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }

    init {
        activity
            .get()
            .setContentView(
                LinearLayout(activity.get()).apply {
                    addView(view)
                    addView(other)
                }
            )
    }

    private class Host {
        val sent = StringBuilder()
        val session =
            TerminalSession({ sent.append(String(it, Charsets.UTF_8)) }).also {
                it.feed("\u001b[?1004h".toByteArray())
            }
        val display = TerminalDisplay(session)

        fun take(): String = sent.toString().also { sent.setLength(0) }
    }

    private val first = Host()
    private val second = Host()

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
    }

    /** Binds [host], focuses the view in a focused window, and commits "old" through the IME. */
    private fun focusAndType(host: Host): InputConnection {
        view.bind(host.display)
        assertTrue(view.requestFocus())
        view.dispatchWindowFocusChanged(true)
        val input = view.onCreateInputConnection(EditorInfo())!!
        input.commitText("old", 1)
        assertEquals("\u001b[Iold", host.take())
        return input
    }

    @Test
    fun thePlatformDrawsNoDefaultFocusHighlight() {
        assertFalse(view.defaultFocusHighlightEnabled)
    }

    @Test
    fun losingTheWindowFocusReportsFocusOutAndResetsTheIme() {
        val input = focusAndType(first)
        view.dispatchWindowFocusChanged(false)
        assertEquals("\u001b[O", first.take())
        assertEquals("", input.getTextBeforeCursor(100, 0).toString())
        assertFalse(input.replaceText(0, 3, "new", 1, null))
        assertEquals("", first.take())
        view.dispatchWindowFocusChanged(true)
        assertEquals("\u001b[I", first.take())
    }

    @Test
    fun theSessionIsFocusedOnlyWithBothTheViewAndTheWindowFocused() {
        val unused = focusAndType(first)
        view.dispatchWindowFocusChanged(false)
        assertTrue(other.requestFocus())
        assertEquals("\u001b[O", first.take())
        view.dispatchWindowFocusChanged(true)
        assertEquals("", first.take())
        assertTrue(view.requestFocus())
        assertEquals("\u001b[I", first.take())
    }

    @Test
    fun losingTheWindowFocusWaitsForTheComposition() {
        val input = focusAndType(first)
        input.setComposingText("か", 1)
        view.dispatchWindowFocusChanged(false)
        // The history is reset at once; only the restart waits for the composition.
        assertEquals("か", input.getTextBeforeCursor(100, 0).toString())
        input.finishComposingText()
        assertEquals("\u001b[Oか", first.take())
        assertEquals("", input.getTextBeforeCursor(100, 0).toString())
    }

    @Test
    fun bindingAnotherSessionMovesTheFocus() {
        val input = focusAndType(first)
        view.bind(second.display)
        assertEquals("\u001b[O", first.take())
        assertEquals("\u001b[I", second.take())
        assertEquals("", input.getTextBeforeCursor(100, 0).toString())
    }

    @Test
    fun detachingReportsFocusOut() {
        val unused = focusAndType(first)
        activity.get().setContentView(View(activity.get()))
        assertEquals("\u001b[O", first.take())
    }

    @Test
    fun aViewAttachedAgainKeepsItsSession() {
        val unused = focusAndType(first)
        // Moved within the window, as Compose may move the view, without binding it again.
        val parent = view.parent as LinearLayout
        parent.removeView(view)
        assertEquals("\u001b[O", first.take())
        parent.addView(view, 0)
        assertTrue(view.requestFocus())
        view.dispatchWindowFocusChanged(true)
        assertEquals("\u001b[I", first.take())
        val input = view.onCreateInputConnection(EditorInfo())!!
        input.commitText("new", 1)
        assertEquals("new", first.take())
    }

    /** Selects text on [host]'s display, as a drag would. */
    private fun select(host: Host) {
        host.display.selection = host.display.selectionOf(Cell(0, 0), Cell(2, 0))
    }

    @Test
    fun modifierKeysAloneKeepTheSelection() {
        first.display.attach()
        val input = focusAndType(first)
        select(first)
        val selection = first.display.selection
        // Ctrl+Shift, as before the C of Ctrl+Shift+C: from the IME, which passes modifier keys on
        // with sendKeyEvent, and from a hardware keyboard.
        val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        val ctrlShift = ctrl or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        val keys =
            listOf(
                key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CTRL_LEFT, ctrl),
                key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, ctrlShift),
                key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, ctrl),
                key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT, 0),
            )
        for (event in keys) assertTrue(input.sendKeyEvent(event))
        for (event in keys) view.dispatchKeyEvent(event)
        // Calls that an IME may make around a key without changing anything.
        input.beginBatchEdit()
        input.finishComposingText()
        input.endBatchEdit()
        input.clearMetaKeyStates(KeyEvent.META_SHIFT_ON)
        assertEquals(selection, first.display.selection)
        assertEquals("", first.take())
    }

    @Test
    fun inputDropsTheSelection() {
        first.display.attach()
        val input = focusAndType(first)
        select(first)
        input.setComposingText("か", 1)
        assertNull(first.display.selection)
        input.finishComposingText()
        assertEquals("か", first.take())

        // A key that leaves the edit buffer as it was.
        select(first)
        input.sendKeyEvent(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, 0))
        assertEquals("\u001b[D", first.take())
        assertNull(first.display.selection)

        // A Backspace with an empty edit buffer, which leaves it empty.
        select(first)
        assertEquals("", input.getTextBeforeCursor(100, 0).toString())
        input.deleteSurroundingText(1, 0)
        assertEquals("\u007f", first.take())
        assertNull(first.display.selection)
    }

    private fun key(action: Int, keyCode: Int, metaState: Int) =
        KeyEvent(0, 0, action, keyCode, 0, metaState)

    /**
     * Keys that change the edit buffer without a call of the IME tell it the new selection, as
     * every change does (docs/design/ime-contract.md section 7): a hardware key that the IME did
     * not consume, and a key of the app's key bar. Otherwise the IME keeps the old cursor.
     */
    @Test
    @Config(shadows = [RecordingInputMethodManager::class])
    fun keysOutsideTheImeReportTheSelection() {
        first.display.attach()
        val input = focusAndType(first)
        val selections = RecordingInputMethodManager.selections
        // The IME's own commit is reported by the connection.
        assertEquals(RecordingInputMethodManager.ReportedSelection(3, 3, -1, -1), selections.last())
        selections.clear()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            view.dispatchKeyEvent(key(action, KeyEvent.KEYCODE_A, 0))
        }
        assertEquals("a", first.take())
        assertEquals("olda", input.getTextBeforeCursor(100, 0).toString())
        assertEquals(RecordingInputMethodManager.ReportedSelection(4, 4, -1, -1), selections.last())
        view.dispatchKeyEvent(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0))
        assertEquals("\u007f", first.take())
        assertEquals(RecordingInputMethodManager.ReportedSelection(3, 3, -1, -1), selections.last())
        first.session.sendKey(KeyStroke.Character('b'.code, KeyModifiers.None, 'b'.code, null))
        assertEquals("b", first.take())
        assertEquals(RecordingInputMethodManager.ReportedSelection(4, 4, -1, -1), selections.last())
    }

    /**
     * Host output that moves the cursor to another line, as a program that redraws a status line on
     * every key makes, tells the IME the empty edit buffer's selection and keeps its connection
     * open: a restart would close it, and Android would drop the commit of a key that the IME was
     * handling (docs/decisions/0102).
     */
    @Test
    @Config(shadows = [RecordingInputMethodManager::class])
    fun hostOutputOnAnotherLineTellsTheImeTheSelectionWithoutRestartingIt() {
        first.display.attach()
        val input = focusAndType(first)
        RecordingInputMethodManager.selections.clear()
        RecordingInputMethodManager.restarts = 0

        first.session.feed("\u001b7\u001b[24;1Hstatus\u001b8".toByteArray())

        assertEquals(0, RecordingInputMethodManager.restarts)
        assertEquals(
            listOf(RecordingInputMethodManager.ReportedSelection(0, 0, -1, -1)),
            RecordingInputMethodManager.selections,
        )
        assertEquals("", input.getTextBeforeCursor(100, 0).toString())
    }

    private fun tapKey(target: TerminalInputView, keyCode: Int, metaState: Int = 0) {
        target.dispatchKeyEvent(key(KeyEvent.ACTION_DOWN, keyCode, metaState))
        target.dispatchKeyEvent(key(KeyEvent.ACTION_UP, keyCode, metaState))
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun deadKeyComposesThroughTerminalInputView() {
        val unused = focusAndType(first)

        tapKey(view, KeyEvent.KEYCODE_EQUALS)
        assertEquals("", first.take())
        tapKey(view, KeyEvent.KEYCODE_E)

        assertEquals("é", first.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun losingViewFocusDropsPendingDeadKeyAccent() {
        val unused = focusAndType(first)
        tapKey(view, KeyEvent.KEYCODE_EQUALS)

        assertTrue(other.requestFocus())
        assertTrue(view.requestFocus())
        assertEquals("\u001b[O\u001b[I", first.take())

        tapKey(view, KeyEvent.KEYCODE_E)
        assertEquals("e", first.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun losingWindowFocusDropsPendingDeadKeyAccent() {
        val unused = focusAndType(first)
        tapKey(view, KeyEvent.KEYCODE_EQUALS)

        view.dispatchWindowFocusChanged(false)
        view.dispatchWindowFocusChanged(true)
        assertEquals("\u001b[O\u001b[I", first.take())

        tapKey(view, KeyEvent.KEYCODE_E)
        assertEquals("e", first.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun detachingFromWindowDropsPendingDeadKeyAccent() {
        val unused = focusAndType(first)
        tapKey(view, KeyEvent.KEYCODE_EQUALS)

        val parent = view.parent as LinearLayout
        parent.removeView(view)
        parent.addView(view, 0)
        assertTrue(view.requestFocus())
        view.dispatchWindowFocusChanged(true)
        assertEquals("\u001b[O\u001b[I", first.take())

        tapKey(view, KeyEvent.KEYCODE_E)
        assertEquals("e", first.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun bindingAnotherSessionDropsPendingDeadKeyAccent() {
        val unused = focusAndType(first)
        tapKey(view, KeyEvent.KEYCODE_EQUALS)

        view.bind(second.display)
        assertEquals("\u001b[O", first.take())
        assertEquals("\u001b[I", second.take())

        tapKey(view, KeyEvent.KEYCODE_E)
        assertEquals("", first.take())
        assertEquals("e", second.take())
    }

    /**
     * While the IME composes, a Ctrl chord goes to the IME, which edits the composing text with it,
     * as Gboard's Japanese converts it to katakana with Ctrl+I (docs/decisions/0115).
     */
    @Test
    fun aCtrlChordGoesToTheImeWhileItComposes() {
        val input = focusAndType(first)
        input.setComposingText("か", 1)
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            assertFalse(view.dispatchKeyEventPreIme(key(action, KeyEvent.KEYCODE_I, CTRL)))
        }
        assertEquals("", first.take())
    }

    /**
     * The auto-repeats and the release of a Ctrl chord sent before the IME follow its press there,
     * also when Ctrl is released first, so that the IME does not see a release without its press
     * (docs/decisions/0115).
     */
    @Test
    fun theRepeatsAndTheReleaseOfACtrlChordFollowItsPress() {
        val unused = focusAndType(first)
        val down =
            KeyEvent(DOWN_TIME, DOWN_TIME, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE, 0, CTRL)
        assertTrue(view.dispatchKeyEventPreIme(down))
        assertTrue(view.dispatchKeyEventPreIme(KeyEvent.changeTimeRepeat(down, DOWN_TIME, 1)))
        assertEquals("\u0000\u0000", first.take())
        val upWithoutCtrl =
            KeyEvent(DOWN_TIME, DOWN_TIME, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE, 0, 0)
        assertTrue(view.dispatchKeyEventPreIme(upWithoutCtrl))
        assertEquals("", first.take())
    }

    /**
     * A Ctrl chord pressed while the IME composes stays with the IME up to its release, even if the
     * IME ends the composition on the press (docs/decisions/0115).
     */
    @Test
    fun theReleaseOfACtrlChordPressedWhileComposingGoesToTheIme() {
        val input = focusAndType(first)
        input.setComposingText("か", 1)
        val down =
            KeyEvent(DOWN_TIME, DOWN_TIME, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE, 0, CTRL)
        assertFalse(view.dispatchKeyEventPreIme(down))
        // Gboard commits the composing text when Ctrl+Space switches its language.
        input.finishComposingText()
        assertEquals("か", first.take())
        assertFalse(view.dispatchKeyEventPreIme(KeyEvent.changeAction(down, KeyEvent.ACTION_UP)))
        assertEquals("", first.take())
    }

    /**
     * An AltGr character is sent without Alt, so it goes to the IME, which types it, instead of
     * reaching the session before the IME as Alt chords do (docs/decisions/0106).
     */
    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun anAltGrCharacterGoesToTheIme() {
        val unused = focusAndType(first)
        val altGr = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON
        // German AltGr+Q is '@' (docs/decisions/0105).
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            assertFalse(view.dispatchKeyEventPreIme(key(action, KeyEvent.KEYCODE_Q, altGr)))
        }
        assertEquals("", first.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun appConsumedPreImeKeyDropsPendingDeadKeyAccent() {
        val unused = focusAndType(first)
        val ctrlShift =
            KeyEvent.META_CTRL_ON or
                KeyEvent.META_CTRL_LEFT_ON or
                KeyEvent.META_SHIFT_ON or
                KeyEvent.META_SHIFT_LEFT_ON
        view.onPreImeKeyEvent = { it.keyCode == KeyEvent.KEYCODE_K && it.isCtrlPressed }
        tapKey(view, KeyEvent.KEYCODE_EQUALS)

        assertTrue(
            view.dispatchKeyEventPreIme(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_K, ctrlShift))
        )
        assertTrue(
            view.dispatchKeyEventPreIme(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_K, ctrlShift))
        )

        tapKey(view, KeyEvent.KEYCODE_E)
        assertEquals("e", first.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun separateTerminalViewsKeepIndependentPendingDeadKeyAccents() {
        val secondView = TerminalInputView(activity.get())
        (view.parent as LinearLayout).addView(secondView)
        view.bind(first.display)
        secondView.bind(second.display)

        tapKey(view, KeyEvent.KEYCODE_EQUALS)
        tapKey(secondView, KeyEvent.KEYCODE_E)

        assertEquals("", first.take())
        assertEquals("e", second.take())
    }

    @Test
    @Config(shadows = [DeadKeyCharacterMap::class])
    fun staleInputConnectionAfterRebindDoesNotAffectNewSessionPendingAccent() {
        val oldInput = focusAndType(first)
        view.bind(second.display)
        assertEquals("\u001b[O", first.take())
        assertEquals("\u001b[I", second.take())

        // A dead key on the old connection before the IME restarts must not leak into second.
        oldInput.sendKeyEvent(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_EQUALS, 0))
        oldInput.sendKeyEvent(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_EQUALS, 0))

        tapKey(view, KeyEvent.KEYCODE_E)
        assertEquals("e", second.take())
    }

    private companion object {
        const val CTRL = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON

        /** The down time of a key press that a test follows to its repeats and release. */
        const val DOWN_TIME = 1000L
    }
}
