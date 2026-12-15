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

import android.graphics.Bitmap
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.vtfx.core.TerminalColorScheme
import com.google.vtfx.session.TerminalSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the colors that the attributes of cells give what is drawn besides the glyphs of fonts:
 * built-in glyphs and the underlines of links (section 8.2 of emulation.md).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SDK])
class TerminalAttributesDrawingTest {
    @get:Rule val composeRule = createComposeRule()

    private val session = TerminalSession({})

    /** Shows [output] in large cells, focused, with links matched, and returns its pixels. */
    private fun pixels(
        output: String,
        style: TerminalStyle = TerminalStyle(fontSize = 40.sp),
    ): IntArray {
        val requester = FocusRequester()
        composeRule.setContent {
            Terminal(
                session,
                Modifier.size(600.dp, 300.dp).focusRequester(requester),
                style = style,
                onLinkClick = {},
            )
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { requester.requestFocus() }
        session.feed(output.toByteArray())
        composeRule.waitForIdle()
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    @Test
    fun aFullBlockIsDrawnInTheTextColor() {
        // The check of the test below: the block shows the color where it is not faint.
        assertTrue(RED.toArgb() in pixels("$HIDE_CURSOR$SGR_RED\u2588"))
    }

    @Test
    fun aFaintFullBlockIsDrawnFaint() {
        // A built-in glyph is a character of the text, drawn in its color with faint applied.
        assertFalse(RED.toArgb() in pixels("$HIDE_CURSOR$SGR_RED\u001b[2m\u2588"))
    }

    @Test
    fun theUnderlineOfALinkInTheTextIsDrawnInTheTextColor() {
        assertTrue(RED.toArgb() in pixels("$HIDE_CURSOR$SGR_RED$URL"))
    }

    @Test
    fun theUnderlineOfAFaintLinkInTheTextIsDrawnFaint() {
        // The underline takes the color of the text with faint applied; the faint text has no
        // pixel of the full color either.
        assertFalse(RED.toArgb() in pixels("$HIDE_CURSOR$SGR_RED\u001b[2m$URL"))
    }

    @Test
    fun theUnderlineOfAHyperlinkIsDrawnAgainOverTheBlockCursor() {
        // A space with a hyperlink under the cursor: only its underline can have the color of the
        // text under the cursor.
        session.colors =
            TerminalColorScheme.Dark.copy(
                cursor = CURSOR.toArgb() and 0xFFFFFF,
                cursorText = CURSOR_TEXT.toArgb() and 0xFFFFFF,
            )
        val style = TerminalStyle(fontSize = 40.sp)
        val pixels =
            pixels("\u001b]8;;https://example.com/\u001b\\ \u001b]8;;\u001b\\\u001b[D", style)
        assertTrue(CURSOR.toArgb() in pixels)
        assertTrue(pixels.any { it.green() > 0x80 && it.red() < 0x40 })
    }

    @Test
    fun composingColorsCompositeBackgroundsInOrderAndTakeTheLastForeground() {
        session.colors = TerminalColorScheme.Dark.copy(cursor = CURSOR.toArgb() and 0xFFFFFF)
        val display = TerminalDisplay(session)
        val style = TerminalStyle(fontSize = 40.sp)
        composeRule.setContent { Terminal(display, Modifier.size(600.dp, 300.dp), style = style) }
        composeRule.onRoot().performClick()
        composeRule.waitForIdle()
        session.feed("X".toByteArray())
        composeRule.waitForIdle()
        val view = checkNotNull(display.inputHost as? View)
        val metrics = checkNotNull((view as TerminalInputView).metrics)
        val connection = checkNotNull(view.onCreateInputConnection(EditorInfo()))

        // Over "   " at columns 1..3: cell 1 gets two translucent backgrounds in order and two
        // foregrounds (yellow after green); cell 2 gets the first background and green; cell 3
        // has no spans; cell 0 holds the terminal's own "X"; cell 4 gets the cursor bar.
        val bgFirst = 0x80FF0000.toInt()
        val bgSecond = 0x800000FF.toInt()
        val green = 0xFF00FF00.toInt()
        val yellow = 0xFFFFFF00.toInt()
        val text =
            SpannableString("   ").apply {
                setSpan(BackgroundColorSpan(bgFirst), 0, 2, Spanned.SPAN_COMPOSING)
                setSpan(BackgroundColorSpan(bgSecond), 0, 1, Spanned.SPAN_COMPOSING)
                setSpan(ForegroundColorSpan(green), 0, 2, Spanned.SPAN_COMPOSING)
                setSpan(ForegroundColorSpan(yellow), 0, 1, Spanned.SPAN_COMPOSING)
            }
        composeRule.runOnIdle { assertTrue(connection.setComposingText(text, 1)) }
        composeRule.waitForIdle()
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()

        val defaultBg = Color(0xFF000000.toInt() or session.colors.background)
        val defaultFg = Color(0xFF000000.toInt() or session.colors.foreground)
        val expectedCell1Bg =
            Color(bgSecond).compositeOver(Color(bgFirst).compositeOver(defaultBg)).toArgb()
        val expectedCell2Bg = Color(bgFirst).compositeOver(defaultBg).toArgb()
        assertEquals(defaultBg.toArgb(), bitmap.cellBackground(0, metrics))
        assertEquals(expectedCell1Bg, bitmap.cellBackground(1, metrics))
        assertEquals(expectedCell2Bg, bitmap.cellBackground(2, metrics))
        assertEquals(defaultBg.toArgb(), bitmap.cellBackground(3, metrics))
        // Spaces have no glyph ink, so the underline at the bottom of each cell shows its
        // foreground color.
        assertEquals(yellow, bitmap.cellUnderline(1, metrics))
        assertEquals(green, bitmap.cellUnderline(2, metrics))
        assertEquals(defaultFg.toArgb(), bitmap.cellUnderline(3, metrics))
        assertTrue(CURSOR.toArgb() in bitmap.cellPixels(4, metrics))
    }

    @Test
    fun changingOnlyTheComposingColorSpansRedrawsTheDisplay() {
        val display = TerminalDisplay(session)
        val style = TerminalStyle(fontSize = 40.sp)
        composeRule.setContent { Terminal(display, Modifier.size(600.dp, 300.dp), style = style) }
        composeRule.onRoot().performClick()
        composeRule.waitForIdle()
        val view = checkNotNull(display.inputHost as? TerminalInputView)
        val metrics = checkNotNull(view.metrics)
        val connection = checkNotNull(view.onCreateInputConnection(EditorInfo()))
        val highlight = 0xFF00AA00.toInt()
        val defaultBg = 0xFF000000.toInt() or session.colors.background

        fun composeFocus(start: Int, end: Int) {
            val text =
                SpannableString("  ").apply {
                    setSpan(BackgroundColorSpan(highlight), start, end, Spanned.SPAN_COMPOSING)
                }
            composeRule.runOnIdle { assertTrue(connection.setComposingText(text, 1)) }
            composeRule.waitForIdle()
        }

        composeFocus(0, 1)
        val first = composeRule.onRoot().captureToImage().asAndroidBitmap()
        assertEquals(highlight, first.cellBackground(0, metrics))
        assertEquals(defaultBg, first.cellBackground(1, metrics))

        composeFocus(1, 2)
        val second = composeRule.onRoot().captureToImage().asAndroidBitmap()
        assertEquals(defaultBg, second.cellBackground(0, metrics))
        assertEquals(highlight, second.cellBackground(1, metrics))
    }

    private fun Bitmap.cellBackground(column: Int, metrics: CellMetrics): Int =
        getPixel(((column + 0.5f) * metrics.width).toInt(), (metrics.height * 0.25f).toInt())

    private fun Bitmap.cellUnderline(column: Int, metrics: CellMetrics): Int =
        getPixel(((column + 0.5f) * metrics.width).toInt(), metrics.height.toInt() - 2)

    private fun Bitmap.cellPixels(column: Int, metrics: CellMetrics): IntArray {
        val left = (column * metrics.width).toInt()
        val width = metrics.width.toInt()
        val height = metrics.height.toInt()
        val out = IntArray(width * height)
        getPixels(out, 0, width, left, 0, width, height)
        return out
    }

    private fun Int.red() = (this shr 16) and 0xFF

    private fun Int.green() = (this shr 8) and 0xFF

    private companion object {
        val RED = Color(0xFFFF0000)
        val CURSOR = Color(0xFF0000FF)
        val CURSOR_TEXT = Color(0xFF00FF00)
        const val HIDE_CURSOR = "\u001b[?25l"
        const val SGR_RED = "\u001b[38;2;255;0;0m"
        const val URL = "https://example.com/"
    }
}
