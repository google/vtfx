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

@file:OptIn(InternalVtfxApi::class)

package com.google.vtfx.compose

import android.graphics.Typeface
import android.text.InputType
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LocaleSpan
import android.text.style.StyleSpan
import android.text.style.SuggestionSpan
import android.text.style.UnderlineSpan
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.input.ColoredRange
import com.google.vtfx.input.ComposingText
import com.google.vtfx.input.ImeEditor
import com.google.vtfx.session.TerminalSession
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Checks that the adapter delegates each call as docs/design/ime-contract.md section 6 specifies.
 * The editing model itself is tested in vtfx-input.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [SDK])
class TerminalInputConnectionTest {
    private val sent = StringBuilder()
    private val session = TerminalSession({ sent.append(String(it, Charsets.UTF_8)) })
    private val view = View(RuntimeEnvironment.getApplication())
    private var pastes = 0
    private var changes = 0
    private val connection =
        TerminalInputConnection(
            view = view,
            session = session,
            cursorAnchor = CursorAnchorReporter(view, session, { null }) { GridZoom.None },
            keyHandler = KeyEventHandler(),
            onPaste = { pastes++ },
            onEditorChanged = { changes++ },
        )

    @Test
    fun editorInfoFollowsTheContract() {
        session.edit { it.commitText("ab") }
        val info = EditorInfo()
        session.edit { TerminalInputConnection.configure(info, it, directInput = false) }
        assertEquals(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            info.inputType,
        )
        assertEquals(
            EditorInfo.IME_ACTION_NONE or
                EditorInfo.IME_FLAG_NO_FULLSCREEN or
                EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
            info.imeOptions,
        )
        assertEquals(2, info.initialSelStart)
        assertEquals(2, info.initialSelEnd)
        assertEquals("ab", info.getInitialTextBeforeCursor(10, 0).toString())
    }

    /**
     * An IME that connects while the edit buffer holds a selection, as after switching IMEs right
     * after Gboard selected a trailing space, is given that selection: the next commit replaces it,
     * so an IME told of a collapsed cursor would delete text it never selected.
     */
    @Test
    fun editorInfoHasTheSelection() {
        session.edit {
            it.commitText("ok ")
            assertTrue(it.setSelection(2, 3))
        }
        val info = EditorInfo()
        session.edit { TerminalInputConnection.configure(info, it, directInput = false) }
        assertEquals(2, info.initialSelStart)
        assertEquals(3, info.initialSelEnd)
        assertEquals("ok", info.getInitialTextBeforeCursor(10, 0).toString())
        assertEquals(" ", info.getInitialSelectedText(0).toString())
    }

    @Test
    @Config(sdk = [MIN_SDK])
    fun editorInfoBeforeApi30HasNoInitialSurroundingText() {
        session.edit { it.commitText("ab") }
        val info = EditorInfo()
        session.edit { TerminalInputConnection.configure(info, it, directInput = false) }
        assertEquals(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            info.inputType,
        )
        assertEquals(
            EditorInfo.IME_ACTION_NONE or
                EditorInfo.IME_FLAG_NO_FULLSCREEN or
                EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
            info.imeOptions,
        )
        assertEquals(2, info.initialSelStart)
        assertEquals(2, info.initialSelEnd)
        // The IME asks for the input history instead.
        assertEquals("ab", connection.getTextBeforeCursor(10, 0).toString())
    }

    @Test
    fun directInputAsksForPlainCharacters() {
        val info = EditorInfo()
        session.edit { TerminalInputConnection.configure(info, it, directInput = true) }
        assertEquals(
            InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            info.inputType,
        )
        assertEquals(
            EditorInfo.IME_ACTION_NONE or
                EditorInfo.IME_FLAG_NO_FULLSCREEN or
                EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
            info.imeOptions,
        )
    }

    @Test
    fun editsAreDelegated() {
        assertTrue(connection.beginBatchEdit())
        assertTrue(connection.setComposingText("にほ", 1))
        assertTrue(connection.commitText("日本", 1))
        assertFalse(connection.endBatchEdit())
        assertEquals("日本", sent.toString())
        assertTrue(connection.replaceText(0, 2, "二本", 1, null))
        assertFalse(connection.replaceText(0, 9, "x", 1, null))
        assertTrue(connection.deleteSurroundingText(1, 0))
        assertEquals("日本\u007f\u007f二本\u007f", sent.toString())
    }

    @Test fun editsWithoutReplaceTextAreDelegated() = assertEditsWithoutReplaceText()

    @Test
    @Config(sdk = [MIN_SDK])
    fun editsWithoutReplaceTextAreDelegatedOnMinSdk() = assertEditsWithoutReplaceText()

    /**
     * The edits of IMEs before API 34, which correct text without `replaceText`
     * (docs/design/ime-contract.md section 6.1). They send the same on every version.
     */
    private fun assertEditsWithoutReplaceText() {
        assertTrue(connection.beginBatchEdit())
        assertTrue(connection.setComposingText("にほ", 1))
        assertTrue(connection.commitText("日本", 1))
        assertFalse(connection.endBatchEdit())
        assertEquals("日本", sent.toString())
        connection.beginBatchEdit()
        assertTrue(connection.setComposingRegion(0, 2))
        assertTrue(connection.commitText("二本", 1))
        connection.endBatchEdit()
        connection.beginBatchEdit()
        assertTrue(connection.setSelection(1, 2))
        assertTrue(connection.commitText("x", 1))
        connection.endBatchEdit()
        assertTrue(connection.deleteSurroundingText(1, 0))
        assertTrue(connection.deleteSurroundingTextInCodePoints(1, 0))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        assertEquals("日本\u007f\u007f二本\u007fx\u007f\u007f\r", sent.toString())
    }

    @Test
    fun editsDeleteOnlyTheCharactersThatTheGateSent() {
        // The editor keeps out what the gate drops; this checks that both follow the same rule.
        for (c in (0..0xff).map { it.toChar() } + '\ud800') {
            // Line breaks and HT reset the history, so there is nothing to delete.
            if (c == '\r' || c == '\n' || c == '\t') continue
            val host = StringBuilder()
            val session = TerminalSession({ host.append(String(it, Charsets.UTF_8)) })
            session.edit { it.commitText("a${c}b") }
            val received = host.toString()
            host.setLength(0)
            assertTrue(session.edit { it.replaceText(0, 0, "X") })
            val deletes = received.codePointCount(0, received.length)
            assertEquals(
                "U+%04X".format(c.code),
                "\u007f".repeat(deletes) + "X$received",
                host.toString(),
            )
        }
    }

    @Test
    fun queriesSeeOnlyTheInputHistory() {
        connection.commitText("echo", 1)
        connection.setComposingText("か", 1)
        assertEquals("oか", connection.getTextBeforeCursor(2, 0).toString())
        assertEquals("", connection.getTextAfterCursor(10, 0).toString())
        assertNull(connection.getSelectedText(0))
        val surrounding = connection.getSurroundingText(3, 3, 0)
        assertEquals("hoか", surrounding.text.toString())
        assertEquals(3, surrounding.selectionStart)
        assertEquals(2, surrounding.offset)
        assertEquals("echoか", connection.getExtractedText(null, 0).text.toString())
        assertEquals(0, connection.getCursorCapsMode(InputType.TYPE_TEXT_FLAG_CAP_SENTENCES))
    }

    @Test
    fun extractedTextIsTheWholeEditBuffer() {
        connection.commitText("ls", 1)
        val extracted = connection.getExtractedText(null, 0)
        // -1 marks the whole text rather than a change of a part of it.
        assertEquals(-1, extracted.partialStartOffset)
        assertEquals(-1, extracted.partialEndOffset)
    }

    @Test
    fun onlySelectionsEndingAtTheCursorAreAccepted() {
        connection.commitText("abc", 1)
        assertFalse(connection.setSelection(0, 1))
        assertTrue(connection.setSelection(1, 3))
        assertEquals("bc", connection.getSelectedText(0).toString())
        val surrounding = connection.getSurroundingText(10, 10, 0)
        assertEquals("abc", surrounding.text.toString())
        assertEquals(1, surrounding.selectionStart)
        assertEquals(3, surrounding.selectionEnd)
        connection.commitText("x", 1)
        assertEquals("abc\u007f\u007fx", sent.toString())
    }

    @Test
    fun keyEventsAreSent() {
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        assertEquals("\u001b[Da\r", sent.toString())
    }

    @Test
    fun editorActionIsEnter() {
        connection.commitText("ls", 1)
        assertTrue(connection.performEditorAction(EditorInfo.IME_ACTION_DONE))
        assertEquals("ls\r", sent.toString())
    }

    @Test
    fun onlyPasteIsAcceptedFromTheContextMenu() {
        assertTrue(connection.performContextMenuAction(android.R.id.paste))
        assertFalse(connection.performContextMenuAction(android.R.id.selectAll))
        assertEquals(1, pastes)
    }

    @Test
    fun pasteFromTheContextMenuDuringABatchEditFollowsTheComposingText() {
        val pasting =
            TerminalInputConnection(
                view = view,
                session = session,
                cursorAnchor = CursorAnchorReporter(view, session, { null }) { GridZoom.None },
                keyHandler = KeyEventHandler(),
                onPaste = { session.paste("x") },
                onEditorChanged = {},
            )
        pasting.setComposingText("か", 1)
        pasting.beginBatchEdit()
        assertTrue(pasting.performContextMenuAction(android.R.id.paste))
        pasting.endBatchEdit()
        assertEquals("かx", sent.toString())
    }

    @Test
    fun richContentAndPrivateCommandsAreRefused() {
        assertFalse(connection.performPrivateCommand("x", null))
        assertTrue(connection.requestCursorUpdates(InputConnection.CURSOR_UPDATE_IMMEDIATE))
    }

    @Test
    fun closingCommitsTheComposition() {
        connection.setComposingText("か", 1)
        connection.closeConnection()
        assertEquals("か", sent.toString())
    }

    @Test
    fun changesAreReportedOutsideBatchEdits() {
        connection.beginBatchEdit()
        connection.setComposingText("a", 1)
        assertEquals(0, changes)
        connection.endBatchEdit()
        assertEquals(1, changes)
        connection.setComposingText("ab", 1)
        assertEquals(2, changes)
    }

    @Test
    fun callsWithoutAnEffectAreNotReportedAsChanges() {
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT))
        connection.finishComposingText()
        connection.beginBatchEdit()
        connection.endBatchEdit()
        connection.setComposingText("a", 1)
        connection.setComposingText("a", 1)
        assertEquals(1, changes)
    }

    @Test
    fun coloredSpansOfComposingTextAreExtractedInOrderAndOtherSpansIgnored() {
        val text =
            SpannableString("今日はいい天気").apply {
                setSpan(UnderlineSpan(), 0, length, Spanned.SPAN_COMPOSING)
                setSpan(LocaleSpan(Locale.JAPANESE), 0, length, Spanned.SPAN_COMPOSING)
                setSpan(BackgroundColorSpan(0x66ef3566), 0, 3, Spanned.SPAN_COMPOSING)
                setSpan(StyleSpan(Typeface.BOLD), 0, 3, Spanned.SPAN_COMPOSING)
                setSpan(BackgroundColorSpan(0x19ef3566), 3, length, Spanned.SPAN_COMPOSING)
                setSpan(
                    SuggestionSpan(Locale.JAPANESE, arrayOf("きょう"), 0),
                    0,
                    3,
                    Spanned.SPAN_COMPOSING,
                )
                setSpan(ForegroundColorSpan(0xff000000.toInt()), 0, length, Spanned.SPAN_COMPOSING)
            }

        assertTrue(connection.setComposingText(text, 1, null))

        assertEquals(
            ComposingText(
                "今日はいい天気",
                listOf(
                    ColoredRange.Background(0, 3, 0x66ef3566),
                    ColoredRange.Background(3, 7, 0x19ef3566),
                    ColoredRange.Foreground(0, 7, 0xff000000.toInt()),
                ),
            ),
            session.edit { it.composing },
        )
    }

    @Test
    fun changingOnlyTheColoredSpansReportsAnEditorChange() {
        fun clause(start: Int, end: Int) =
            SpannableString("今日は天気").apply {
                setSpan(BackgroundColorSpan(0x66ef3566), start, end, Spanned.SPAN_COMPOSING)
            }

        connection.setComposingText(clause(0, 3), 1)
        assertEquals(1, changes)

        // Moving the focus to the next clause keeps the text and changes only the spans.
        connection.setComposingText(clause(3, 5), 1)
        assertEquals(2, changes)

        // Equal text and spans are not reported again.
        connection.setComposingText(clause(3, 5), 1)
        assertEquals(2, changes)

        // Dropping the spans while keeping the text is a change too.
        connection.setComposingText("今日は天気", 1)
        assertEquals(3, changes)
        assertEquals(ComposingText("今日は天気"), session.edit { it.composing })
    }

    @Test
    fun coloredSpansAreBoundedAndDroppedWhenControlsChangeTheLength() {
        val many =
            SpannableStringBuilder("かき").apply {
                setSpan(BackgroundColorSpan(99), 1, 1, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
                repeat(20) {
                    setSpan(BackgroundColorSpan(it), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        connection.setComposingText(many, 1)
        assertEquals(
            List(ImeEditor.MAX_COLORED_RANGES) { ColoredRange.Background(0, 2, it) },
            session.edit { it.composing.colors },
        )

        val withControl =
            SpannableString("か\u0007き").apply {
                setSpan(BackgroundColorSpan(1), 0, 3, Spanned.SPAN_COMPOSING)
            }
        connection.setComposingText(withControl, 1)
        assertEquals(ComposingText("かき"), session.edit { it.composing })
    }
}
