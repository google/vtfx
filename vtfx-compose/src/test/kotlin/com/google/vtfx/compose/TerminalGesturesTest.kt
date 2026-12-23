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

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Magnifier
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.google.vtfx.core.KeyModifiers
import com.google.vtfx.core.LinkPattern
import com.google.vtfx.session.TerminalSession
import com.google.vtfx.testing.hyperlink
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SDK])
class TerminalGesturesTest {
    @get:Rule val composeRule = createComposeRule()

    private val sent = StringBuilder()
    private val clipboard = RecordingClipboard()
    private val copied
        get() = clipboard.copied

    private val session =
        TerminalSession(
            { sent.append(String(it, Charsets.UTF_8)) },
            clipboard = clipboard,
        )
    private val display = TerminalDisplay(session)
    private val haptics = FakeHapticFeedback()

    private val linkClicks = mutableListOf<TerminalLinkClick>()
    private val clickedLinks
        get() = linkClicks.map { it.link }

    private var onLinkClick: ((TerminalLinkClick) -> Unit)? by
        mutableStateOf({ click -> linkClicks += click })
    private var linkPatterns: List<LinkPattern> by mutableStateOf(listOf(LinkPattern.Urls))

    /** The view that holds the terminal, for events that Compose's injection cannot make. */
    private lateinit var view: View

    /** Whether the software keyboard shows, as Robolectric's input method manager records it. */
    private val keyboardShown: Boolean
        get() =
            shadowOf(
                    RuntimeEnvironment.getApplication()
                        .getSystemService(InputMethodManager::class.java)
                )
                .isSoftInputVisible

    private fun show(output: String) {
        composeRule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                Terminal(
                    display,
                    Modifier.size(300.dp, 200.dp),
                    linkPatterns = linkPatterns,
                    onLinkClick = onLinkClick,
                )
            }
        }
        composeRule.waitForIdle()
        session.feed(output.toByteArray())
        composeRule.waitForIdle()
        sent.setLength(0)
    }

    private fun lines(count: Int) = (1..count).joinToString("\r\n") { "line $it" }

    /**
     * Taps at [position] with Ctrl held, as a finger does with a hardware keyboard. Compose's
     * injected touches carry no modifier keys, so the events go to the view.
     */
    private fun tapWithCtrl(position: Offset) {
        val properties =
            arrayOf(
                MotionEvent.PointerProperties().apply {
                    id = 0
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            )
        val coords =
            arrayOf(
                MotionEvent.PointerCoords().apply {
                    x = position.x
                    y = position.y
                }
            )
        val time = SystemClock.uptimeMillis()
        val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        val down =
            MotionEvent.obtain(
                time,
                time,
                MotionEvent.ACTION_DOWN,
                1,
                properties,
                coords,
                ctrl,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
        val up =
            MotionEvent.obtain(
                time,
                time,
                MotionEvent.ACTION_UP,
                1,
                properties,
                coords,
                ctrl,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
        composeRule.runOnIdle {
            view.dispatchTouchEvent(down)
            view.dispatchTouchEvent(up)
        }
        composeRule.waitForIdle()
    }

    /** Presses at [position] until the long press selects, and keeps the finger down. */
    private fun pressAndHold(position: Offset) {
        composeRule.onRoot().performTouchInput {
            down(position)
            advanceEventTime(LONG_PRESS_MILLIS)
        }
        composeRule.mainClock.advanceTimeBy(LONG_PRESS_MILLIS)
        composeRule.waitForIdle()
    }

    private fun moveAndLift(position: Offset) {
        composeRule.onRoot().performTouchInput {
            moveTo(position)
            up()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun swipeDownShowsTheScrollback() {
        show(lines(100))
        composeRule.onRoot().performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertTrue(display.scrollOffset > 0)
        composeRule.onNode(hasText("line 1\n", substring = true)).assertDoesNotExist()
        val first = display.displaySnapshot().line(0).text().trim()
        assertTrue(first, first.startsWith("line "))
        assertEquals("", sent.toString())
        composeRule.onRoot().performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertEquals(0, display.scrollOffset)
    }

    @Test
    fun longPressSelectsTheWordAndCopies() {
        show("hello world")
        composeRule.onRoot().performTouchInput {
            longClick(androidx.compose.ui.geometry.Offset(1f, 5f))
        }
        composeRule.waitForIdle()
        assertEquals(
            display.selectionOf(Cell(0, 0), Cell(4, 0), SelectionUnit.Word),
            display.selection,
        )
        assertTrue(display.copySelection())
        assertEquals(listOf("hello"), copied)
        assertEquals(null, display.selection)
        assertEquals("", sent.toString())
    }

    /** The middle of the cell at [column] and [row] of the display, 0-based. */
    private fun cell(column: Int, row: Int): Offset {
        val size = composeRule.onRoot().fetchSemanticsNode().size
        val snapshot = session.snapshot()
        return Offset(
            (column + 0.5f) * size.width / snapshot.columns,
            (row + 0.5f) * size.height / snapshot.rows,
        )
    }

    private fun longPress(position: Offset) {
        composeRule.onRoot().performTouchInput { longClick(position) }
        composeRule.waitForIdle()
    }

    @Test
    fun aLongPressOnAUrlSelectsTheUrlAlone() {
        // As a word, it would take in "url=" and the period, and stop at the comma.
        show("url=https://a.example/x,y. z")

        longPress(cell(10, 0))

        assertTrue(display.copySelection())
        assertEquals(listOf("https://a.example/x,y"), copied)
    }

    @Test
    fun aLongPressOnAWrappedUrlSelectsAllOfIt() {
        show("")
        val url = "https://a.example/" + "x".repeat(session.snapshot().columns)
        session.feed("go $url end".toByteArray())
        composeRule.waitForIdle()

        longPress(cell(1, 1))

        assertTrue(display.copySelection())
        assertEquals(listOf(url), copied)
    }

    @Test
    fun aLongPressOnAUrlCutByTheDisplaySelectsAllOfIt() {
        show("")
        val snapshot = session.snapshot()
        val url = "https://a.example/" + "x".repeat(snapshot.columns)
        // The first row of the URL scrolls into the scrollback.
        session.feed((url + "\r\n".repeat(snapshot.rows - 1)).toByteArray())
        composeRule.waitForIdle()

        longPress(cell(1, 0))

        assertTrue(display.copySelection())
        assertEquals(listOf(url), copied)
    }

    @Test
    fun aLongPressOnAHyperlinkSelectsItsText() {
        show("a \u001b]8;;https://example.com/a\u001b\\the link\u001b]8;;\u001b\\ b")

        longPress(cell(3, 0))

        assertTrue(display.copySelection())
        assertEquals(listOf("the link"), copied)
    }

    @Test
    fun aLongPressOnALinkShowsTheMenuOfTheLink() {
        // Also while the host asks for the mouse, when taps on links go to the host.
        show(
            "\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ b\u001b[?1000h\u001b[?1006h"
        )
        val menus = composeRule.runOnIdle { LinkMenus(view) }

        longPress(cell(1, 0))

        assertEquals(
            listOf("Open link", "Copy", "Copy URL", "Paste", "Select all"),
            menus.titles,
        )
        composeRule.runOnIdle { menus.click("Open link") }
        assertEquals(
            listOf<TerminalLink>(
                TerminalLink.Explicit("link", hyperlink("https://example.com/a", null))
            ),
            clickedLinks,
        )
        assertEquals("", sent.toString())
    }

    @Test
    fun aLongPressExtendedBeyondALinkShowsTheMenuOfTheText() {
        val toolbar = FakeTextToolbar()
        val terminal = showWithToolbar("see https://a.example/x now", toolbar)
        terminal.performTouchInput {
            down(cell(10, 0))
            advanceEventTime(LONG_PRESS_MILLIS)
        }
        composeRule.mainClock.advanceTimeBy(LONG_PRESS_MILLIS)

        terminal.performTouchInput {
            moveTo(cell(1, 0))
            up()
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle { toolbar.menus.single().onCopyRequested!!() }
        assertEquals(listOf("see https://a.example/x"), copied)
    }

    @Test
    fun aLongPressOnAUrlSelectsTheWordWithoutOnLinkClick() {
        // Without the callback there are no links.
        onLinkClick = null
        show("https://a.example/x. z")

        longPress(cell(10, 0))

        assertTrue(display.copySelection())
        assertEquals(listOf("https://a.example/x."), copied)
    }

    @Test
    fun aFingerThatMovesWithinALinkKeepsTheLinkSelected() {
        // Extended by words, the selection would take in the period at the smallest move.
        show("https://a.example/x. z")
        pressAndHold(cell(10, 0))

        moveAndLift(cell(12, 0))

        assertTrue(display.copySelection())
        assertEquals(listOf("https://a.example/x"), copied)
    }

    @Test
    fun aFingerThatLeavesALinkExtendsTheSelectionByWords() {
        show("see https://a.example/x now")
        pressAndHold(cell(10, 0))

        moveAndLift(cell(1, 0))

        assertTrue(display.copySelection())
        assertEquals(listOf("see https://a.example/x"), copied)
    }

    @Test
    fun aLongPressThatSelectsGivesOneLongPressHapticFeedback() {
        show("hello big world")
        pressAndHold(Offset(1f, 5f))
        assertEquals(
            display.selectionOf(Cell(0, 0), Cell(4, 0), SelectionUnit.Word),
            display.selection,
        )
        assertEquals(listOf(HapticFeedbackType.LongPress), haptics.performed)
        // Extending the selection across words and lifting the finger does not vibrate again.
        moveAndLift(Offset(299f, 5f))
        assertEquals(listOf(HapticFeedbackType.LongPress), haptics.performed)
    }

    @Test
    fun aLongPressThatStopsAFlingSelectsNothingAndGivesNoHapticFeedback() {
        show(lines(500))
        composeRule.mainClock.autoAdvance = false
        drag(moveMillis = 20)
        composeRule.mainClock.advanceTimeBy(50)
        assertTrue(display.fling != null)
        composeRule.onRoot().performTouchInput {
            down(Offset(1f, 5f))
            advanceEventTime(LONG_PRESS_MILLIS)
        }
        composeRule.mainClock.advanceTimeBy(LONG_PRESS_MILLIS)
        composeRule.onRoot().performTouchInput { up() }
        composeRule.mainClock.advanceTimeBy(1000)
        assertEquals(null, display.fling)
        assertEquals(null, display.selection)
        assertEquals(emptyList<HapticFeedbackType>(), haptics.performed)
    }

    @Test
    fun aLongPressInThePaddingSelectsNothingAndGivesNoHapticFeedback() {
        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                Terminal(
                    display,
                    Modifier.size(300.dp, 200.dp),
                    style = TerminalStyle(padding = PaddingValues(30.dp)),
                )
            }
        }
        composeRule.waitForIdle()
        session.feed("hello world".toByteArray())
        composeRule.waitForIdle()
        val padding = with(composeRule.density) { 30.dp.toPx() }
        composeRule.onRoot().performTouchInput { longClick(Offset(padding / 4, padding / 4)) }
        composeRule.waitForIdle()
        assertEquals(null, display.selection)
        assertEquals(emptyList<HapticFeedbackType>(), haptics.performed)
    }

    @Test
    fun tapsAndSwipesGiveNoHapticFeedback() {
        show(lines(100))
        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertEquals(emptyList<HapticFeedbackType>(), haptics.performed)
    }

    @Test
    fun movingAfterALongPressExtendsTheSelection() {
        show("hello world")
        pressAndHold(Offset(1f, 5f))
        moveAndLift(Offset(299f, 5f))
        val selection = display.selection!!
        assertEquals(TextPosition(0, 0), selection.start)
        assertTrue("${selection.end}", selection.end.column > 4)
    }

    @Test
    fun movingAfterALongPressExtendsByWords() {
        show("hello big world")
        val cellWidth =
            composeRule.onRoot().fetchSemanticsNode().size.width.toFloat() /
                session.snapshot().columns
        fun at(column: Int) = Offset((column + 0.5f) * cellWidth, 5f)
        pressAndHold(at(7))
        composeRule.onRoot().performTouchInput { moveTo(at(1)) }
        composeRule.waitForIdle()
        // From the end of "big" to the start of the word under the finger.
        assertEquals(
            display.selectionOf(Cell(8, 0), Cell(0, 0), SelectionUnit.Word),
            display.selection,
        )
        // Back within the word, only the word.
        composeRule.onRoot().performTouchInput { moveTo(at(6)) }
        composeRule.waitForIdle()
        assertEquals(
            display.selectionOf(Cell(6, 0), Cell(8, 0), SelectionUnit.Word),
            display.selection,
        )
        moveAndLift(at(11))
        assertEquals(
            display.selectionOf(Cell(6, 0), Cell(14, 0), SelectionUnit.Word),
            display.selection,
        )
        composeRule.runOnIdle { display.copySelection() }
        assertEquals(listOf("big world"), copied)
    }

    @Test
    fun theLoupeFollowsTheFingerOfALongPressUntilItIsLifted() {
        show("hello world\r\nsecond line")
        val snapshot = session.snapshot()
        val size = composeRule.onRoot().fetchSemanticsNode().size
        val cellWidth = size.width.toFloat() / snapshot.columns
        // About the height of a row: the grid may leave a part of a row below the last.
        val rowHeight = size.height.toFloat() / snapshot.rows
        pressAndHold(Offset(2.5f * cellWidth, 0.2f * rowHeight))
        // Over the middle of the row, at the finger.
        val first = display.loupeCenter!!
        assertEquals(2.5f * cellWidth, first.x, 0.01f)
        assertEquals(0.5f * rowHeight, first.y, 0.1f * rowHeight)
        // The platform's loupe, at the same place of the root, which the grid fills.
        assertEquals(first, ShadowMagnifier.shownAt)
        composeRule.onRoot().performTouchInput {
            moveTo(Offset(4.5f * cellWidth, 1.9f * rowHeight))
        }
        composeRule.waitForIdle()
        val second = display.loupeCenter!!
        assertEquals(4.5f * cellWidth, second.x, 0.01f)
        assertEquals(1.5f * rowHeight, second.y, 0.1f * rowHeight)
        composeRule.onRoot().performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(null, display.loupeCenter)
        assertEquals(null, ShadowMagnifier.shownAt)
    }

    @Test
    fun theLoupeLooksLikeTheLoupeOfTextFields() {
        show("hello world")
        pressAndHold(Offset(10f, 10f))
        val loupe = ShadowMagnifier.shown!!
        // The only public way to the platform's text loupe, which Compose's text fields use too
        // (useTextDefault): its corners come from the device's default theme. Its overlay is not
        // reachable through Compose's public magnifier (docs/decisions/0100).
        @Suppress("DEPRECATION") val textLoupe = Magnifier(view)
        assertEquals(textLoupe.width, loupe.width)
        assertEquals(textLoupe.height, loupe.height)
        assertEquals(textLoupe.zoom, loupe.zoom, 0f)
        assertEquals(textLoupe.elevation, loupe.elevation, 0f)
        assertEquals(textLoupe.cornerRadius, loupe.cornerRadius, 0f)
        assertEquals(
            textLoupe.defaultVerticalSourceToMagnifierOffset,
            loupe.defaultVerticalSourceToMagnifierOffset,
        )
        assertEquals(textLoupe.isClippingEnabled, loupe.isClippingEnabled)
        composeRule.onRoot().performTouchInput { up() }
    }

    @Test
    fun liftingTheFingerAfterALongPressShowsTheMenu() {
        val toolbar = FakeTextToolbar()
        composeRule.setContent {
            CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                Terminal(display, Modifier.size(300.dp, 200.dp))
            }
        }
        composeRule.waitForIdle()
        session.feed("hello world".toByteArray())
        composeRule.waitForIdle()
        pressAndHold(Offset(1f, 5f))
        assertEquals(emptyList<FakeTextToolbar.Menu>(), toolbar.menus)
        // The lift used to be missed, and the menu shown only on the next touch.
        moveAndLift(Offset(1f, 5f))
        val menu = toolbar.menus.single()
        assertEquals(TextToolbarStatus.Shown, toolbar.status)
        composeRule.runOnIdle { menu.onCopyRequested!!() }
        assertEquals(listOf("hello"), copied)
    }

    /**
     * Shows [output] with [toolbar] as the text toolbar, and returns the terminal's node: the
     * selection handles of a long press are popups, other roots.
     */
    private fun showWithToolbar(
        output: String,
        toolbar: FakeTextToolbar,
    ): androidx.compose.ui.test.SemanticsNodeInteraction {
        composeRule.setContent {
            CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                Terminal(
                    display,
                    Modifier.size(300.dp, 200.dp).testTag("terminal"),
                    onLinkClick = onLinkClick,
                )
            }
        }
        composeRule.waitForIdle()
        session.feed(output.toByteArray())
        composeRule.waitForIdle()
        return composeRule.onNodeWithTag("terminal")
    }

    @Test
    fun aLongPressHidesTheMenuOfTheLastOneUntilItsFingerIsLifted() {
        // The menu would cover the loupe, and point at the last selection.
        val toolbar = FakeTextToolbar()
        val terminal = showWithToolbar("hello world", toolbar)
        terminal.performTouchInput { longClick(Offset(1f, 5f)) }
        composeRule.waitForIdle()
        assertEquals(TextToolbarStatus.Shown, toolbar.status)

        terminal.performTouchInput {
            down(Offset(80f, 5f))
            advanceEventTime(LONG_PRESS_MILLIS)
        }
        composeRule.mainClock.advanceTimeBy(LONG_PRESS_MILLIS)
        composeRule.waitForIdle()

        assertEquals(TextToolbarStatus.Hidden, toolbar.status)
        terminal.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(TextToolbarStatus.Shown, toolbar.status)
    }

    @Test
    fun movingTheDisplayHidesTheMenu() {
        // The menu points at the text it was shown for, which the display moves away.
        val toolbar = FakeTextToolbar()
        val terminal = showWithToolbar(lines(100), toolbar)
        val moves =
            listOf<() -> Unit>(
                { display.zoomBy(2f, Offset.Zero, Offset.Zero) },
                {
                    val unused = display.panBy(Offset(-20f, -20f))
                },
                { display.scrollBy(3) },
            )
        for (move in moves) {
            terminal.performTouchInput { longClick(Offset(1f, 5f)) }
            composeRule.waitForIdle()
            assertEquals(TextToolbarStatus.Shown, toolbar.status)
            composeRule.runOnIdle { move() }
            composeRule.waitForIdle()
            assertEquals(TextToolbarStatus.Hidden, toolbar.status)
        }
    }

    @Test
    fun movesWithinACellLetTheFingerGoOnExtending() {
        val toolbar = FakeTextToolbar()
        composeRule.setContent {
            CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                Terminal(display, Modifier.size(300.dp, 200.dp))
            }
        }
        composeRule.waitForIdle()
        session.feed("ab cd ef gh".toByteArray())
        composeRule.waitForIdle()
        val cellWidth =
            composeRule.onRoot().fetchSemanticsNode().size.width.toFloat() /
                session.snapshot().columns
        pressAndHold(Offset(1f, 5f))
        composeRule.onRoot().performTouchInput {
            moveTo(Offset(3.5f * cellWidth, 5f))
            // A finger moves many times within a cell; the selection used to stop after the
            // second.
            moveTo(Offset(3.5f * cellWidth + 1f, 5f))
            moveTo(Offset(6.5f * cellWidth, 5f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(
            display.selectionOf(Cell(0, 0), Cell(7, 0), SelectionUnit.Word),
            display.selection,
        )
        assertEquals(TextToolbarStatus.Shown, toolbar.status)
    }

    @Test
    fun onlyATapInThePaddingActsAndItDropsTheSelection() {
        val toolbar = FakeTextToolbar()
        composeRule.setContent {
            CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                Terminal(
                    display,
                    Modifier.size(300.dp, 200.dp).testTag(TERMINAL),
                    style = TerminalStyle(padding = PaddingValues(30.dp)),
                )
            }
        }
        composeRule.waitForIdle()
        session.feed("hello world".toByteArray())
        composeRule.waitForIdle()
        val padding = with(composeRule.density) { 30.dp.toPx() }
        val inPadding = Offset(padding / 4, padding / 4)
        pressAndHold(Offset(padding + 1f, padding + 5f))
        moveAndLift(Offset(padding + 1f, padding + 5f))
        val selection = display.selectionOf(Cell(0, 0), Cell(4, 0), SelectionUnit.Word)
        assertEquals(selection, display.selection)
        assertEquals(TextToolbarStatus.Shown, toolbar.status)
        // A drag and a long press in the padding do nothing. The selection handles are popups,
        // other roots, so the touches go to the terminal by its tag.
        composeRule.onNodeWithTag(TERMINAL).performTouchInput {
            down(inPadding)
            moveTo(inPadding + Offset(3 * padding, 0f))
            up()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TERMINAL).performTouchInput { longClick(inPadding) }
        composeRule.waitForIdle()
        assertEquals(selection, display.selection)
        assertEquals(TextToolbarStatus.Shown, toolbar.status)
        // A tap there drops the selection, as a tap on the grid does.
        composeRule.onNodeWithTag(TERMINAL).performTouchInput { click(inPadding) }
        composeRule.waitForIdle()
        assertEquals(null, display.selection)
        assertEquals(TextToolbarStatus.Hidden, toolbar.status)
    }

    @Test
    fun overwritingTheWordDuringALongPressEndsTheSelection() {
        show("hello world")
        pressAndHold(Offset(1f, 5f))
        assertEquals(
            display.selectionOf(Cell(0, 0), Cell(4, 0), SelectionUnit.Word),
            display.selection,
        )
        session.feed("\rjello".toByteArray())
        composeRule.waitForIdle()
        moveAndLift(Offset(299f, 5f))
        assertEquals(null, display.selection)
    }

    @Test
    fun outputOutsideTheWordDuringALongPressLetsTheFingerExtendIt() {
        show("hello world")
        pressAndHold(Offset(1f, 5f))
        session.feed("\r\nmore".toByteArray())
        composeRule.waitForIdle()

        moveAndLift(Offset(299f, 5f))

        val selection = display.selection!!
        assertEquals(TextPosition(0, 0), selection.start)
        assertTrue("${selection.end}", selection.end.column > 4)
    }

    @Test
    fun resizingDuringALongPressEndsTheSelection() {
        var width by mutableStateOf(300.dp)
        composeRule.setContent { Terminal(display, Modifier.size(width, 200.dp)) }
        composeRule.waitForIdle()
        session.feed("a b c d e f g h i j k l m n o p q r".toByteArray())
        composeRule.waitForIdle()
        pressAndHold(Offset(220f, 5f))
        assertTrue(display.selection != null)
        val columns = session.snapshot().columns
        width = 80.dp
        composeRule.waitForIdle()
        // Past the delay that groups resizes.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        composeRule.waitForIdle()
        assertTrue(session.snapshot().columns < columns)
        // A move beyond the new columns used to select cells that no longer exist.
        moveAndLift(Offset(240f, 5f))
        assertEquals(null, display.selection)
        assertFalse(display.copySelection())
        assertEquals(emptyList<String>(), copied)
    }

    @Test
    fun aTapDropsTheSelection() {
        show("hello world")
        display.selection = display.selectionOf(Cell(0, 0), Cell(4, 0))
        composeRule.onRoot().performTouchInput {
            click(androidx.compose.ui.geometry.Offset(1f, 5f))
        }
        composeRule.waitForIdle()
        assertEquals(null, display.selection)
    }

    @Test
    fun typingReturnsToTheBottom() {
        show(lines(100))
        display.scrollBy(10)
        session.sendText("x")
        assertEquals(0, display.scrollOffset)
    }

    @Test
    fun newOutputKeepsTheScrolledBackLines() {
        show(lines(100))
        display.scrollBy(10)
        val before = display.displaySnapshot().line(0).text()
        session.feed("\r\n${lines(5)}".toByteArray())
        composeRule.waitForIdle()
        assertEquals(before, display.displaySnapshot().line(0).text())
    }

    @Test
    fun swipeOnTheAlternateScreenSendsArrowKeys() {
        show("\u001b[?1049h")
        composeRule.onRoot().performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertTrue(
            sent.toString(),
            sent.isNotEmpty() && sent.toString().replace("\u001b[A", "").isEmpty(),
        )
        assertEquals(0, display.scrollOffset)
    }

    /**
     * Moves a finger 150 pixels down from y = 20, in 5 moves [moveMillis] apart, and lifts it
     * [restMillis] after the last.
     */
    private fun drag(moveMillis: Long, restMillis: Long = 0) {
        composeRule.onRoot().performTouchInput {
            down(Offset(150f, 20f))
            for (step in 1..5) {
                advanceEventTime(moveMillis)
                moveTo(Offset(150f, 20f + step * 30f))
            }
            advanceEventTime(restMillis)
            up()
        }
    }

    @Test
    fun aQuickSwipeGoesOnScrollingAfterTheFingerIsLifted() {
        show(lines(500))
        drag(moveMillis = 100, restMillis = 100)
        composeRule.waitForIdle()
        val dragged = display.scrollOffset
        assertTrue("$dragged", dragged > 0)
        composeRule.runOnIdle { display.scrollToBottom() }
        drag(moveMillis = 20)
        composeRule.waitForIdle()
        // The same distance, flung.
        assertTrue(
            "${display.scrollOffset} after a fling, $dragged after a drag",
            display.scrollOffset > dragged * 3 / 2,
        )
        assertEquals(null, display.fling)
        assertEquals("", sent.toString())
    }

    @Test
    fun aFlingStopsAtTheTopOfTheScrollback() {
        // 12 lines in the scrollback, which the swipe alone does not reach the top of.
        show(lines(24))
        drag(moveMillis = 20)
        composeRule.waitForIdle()
        assertEquals(session.scrollbackSize, display.scrollOffset)
        assertEquals(null, display.fling)
    }

    @Test
    fun aTouchStopsAFlingAndIsNotATap() {
        show(lines(500))
        composeRule.runOnIdle {
            display.scrollToTop()
            // A tap would drop it.
            display.selection = display.selectionOf(Cell(0, 0), Cell(3, 0))
        }
        composeRule.mainClock.autoAdvance = false
        composeRule.onRoot().performTouchInput { swipeUp(durationMillis = 40) }
        composeRule.mainClock.advanceTimeBy(100)
        assertTrue(display.fling != null)
        val flung = display.scrollOffset
        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.mainClock.advanceTimeBy(1000)
        assertEquals(null, display.fling)
        val stopped = display.scrollOffset
        assertTrue("$stopped after $flung", stopped > 0)
        composeRule.mainClock.advanceTimeBy(1000)
        assertEquals(stopped, display.scrollOffset)
        assertTrue(display.selection != null)
        // The next tap is a tap.
        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.mainClock.advanceTimeBy(1000)
        assertEquals(null, display.selection)
    }

    @Test
    fun typingStopsAFling() {
        show(lines(500))
        composeRule.mainClock.autoAdvance = false
        drag(moveMillis = 20)
        composeRule.mainClock.advanceTimeBy(50)
        assertTrue(display.fling != null)
        composeRule.runOnIdle { session.sendText("x") }
        composeRule.mainClock.advanceTimeBy(1000)
        assertEquals(null, display.fling)
        assertEquals(0, display.scrollOffset)
    }

    @Test
    fun aFlingThroughTheScrollbackSendsNothingWhenTheHostSwitchesToTheAlternateScreen() {
        show(lines(500))
        composeRule.mainClock.autoAdvance = false
        drag(moveMillis = 20)
        composeRule.mainClock.advanceTimeBy(50)
        assertTrue(display.fling != null)
        // Output, not the user's input, which would stop the fling.
        composeRule.runOnIdle { session.feed("\u001b[?1049h".toByteArray()) }
        composeRule.mainClock.advanceTimeBy(1000)
        // Arrow keys would be input that the user did not give to the program that took the
        // screen.
        assertEquals("", sent.toString())
        assertEquals(null, display.fling)
    }

    @Test
    fun aFlingOfArrowKeysStopsWhenTheHostLeavesTheAlternateScreen() {
        show("${lines(500)}\u001b[?1049h")
        composeRule.mainClock.autoAdvance = false
        drag(moveMillis = 20)
        composeRule.mainClock.advanceTimeBy(50)
        assertTrue(display.fling != null)
        composeRule.runOnIdle {
            session.feed("\u001b[?1049l".toByteArray())
            sent.setLength(0)
        }
        composeRule.mainClock.advanceTimeBy(1000)
        // The arrow keys would reach the shell on the main screen, which takes them as its
        // history, and the scrollback, which the swipe did not scroll, stays at the bottom.
        assertEquals("", sent.toString())
        assertEquals(null, display.fling)
        assertEquals(0, display.scrollOffset)
    }

    @Test
    fun aFlingOnTheAlternateScreenSendsMoreArrowKeys() {
        show("\u001b[?1049h")
        drag(moveMillis = 100, restMillis = 100)
        composeRule.waitForIdle()
        val dragged = sent.toString()
        assertTrue(dragged, dragged.isNotEmpty() && dragged.replace("\u001b[A", "").isEmpty())
        sent.setLength(0)
        drag(moveMillis = 20)
        composeRule.waitForIdle()
        val flung = sent.toString()
        assertTrue(flung, flung.replace("\u001b[A", "").isEmpty())
        assertTrue(
            "$flung after a fling, $dragged after a drag",
            flung.length > dragged.length * 3 / 2,
        )
    }

    @Test
    fun swipeOnTheAlternateScreenLeavesTheStickyModifiers() {
        show("\u001b[?1049h")
        composeRule.runOnIdle { session.stickyModifiers = KeyModifiers.of(ctrl = true) }
        composeRule.onRoot().performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertTrue(
            sent.toString(),
            sent.isNotEmpty() && sent.toString().replace("\u001b[A", "").isEmpty(),
        )
        assertEquals(KeyModifiers.of(ctrl = true), session.stickyModifiers)
    }

    @Test
    fun swipeAndFlingOnTheAlternateScreenSendNothingWhenMode1007IsReset() {
        show("\u001b[?1049h\u001b[?1007l")
        drag(moveMillis = 100, restMillis = 100)
        composeRule.waitForIdle()
        assertEquals("", sent.toString())
        assertEquals(0, display.scrollOffset)

        // A quick swipe (fling) also sends nothing and stops.
        drag(moveMillis = 20)
        composeRule.waitForIdle()
        assertEquals("", sent.toString())
        assertEquals(null, display.fling)

        // Setting mode 1007 again restores arrow-key scrolling.
        composeRule.runOnIdle { session.feed("\u001b[?1007h".toByteArray()) }
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertTrue(
            sent.toString(),
            sent.isNotEmpty() && sent.toString().replace("\u001b[A", "").isEmpty(),
        )
    }

    @Test
    fun aFlingOfArrowKeysStopsWhenTheHostResetsMode1007() {
        show("\u001b[?1049h")
        composeRule.mainClock.autoAdvance = false
        drag(moveMillis = 20)
        composeRule.mainClock.advanceTimeBy(50)
        assertTrue(display.fling != null)
        composeRule.runOnIdle {
            session.feed("\u001b[?1007l".toByteArray())
            sent.setLength(0)
        }
        composeRule.mainClock.advanceTimeBy(1000)
        assertEquals("", sent.toString())
        assertEquals(null, display.fling)
    }

    @Test
    fun swipeOnTheAlternateScreenReportsWheelWhenMouseTrackingIsOnWithMode1007Reset() {
        show("\u001b[?1049h\u001b[?1007l\u001b[?1000h\u001b[?1006h")
        composeRule.onRoot().performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertTrue(sent.toString(), sent.toString().contains("\u001b[<64;"))
    }

    @Test
    fun swipeOnTheMainScreenScrollsScrollbackWhenMode1007IsReset() {
        show("${lines(100)}\u001b[?1007l")
        drag(moveMillis = 100, restMillis = 100)
        composeRule.waitForIdle()
        assertTrue("${display.scrollOffset}", display.scrollOffset > 0)
        assertEquals("", sent.toString())
    }

    @Test
    fun mouseModeReportsTapsAndWheel() {
        show("\u001b[?1000h\u001b[?1006h")
        composeRule.onRoot().performTouchInput {
            click(androidx.compose.ui.geometry.Offset(1f, 1f))
        }
        composeRule.waitForIdle()
        assertEquals("\u001b[<0;1;1M\u001b[<0;1;1m", sent.toString())
        sent.setLength(0)
        composeRule.onRoot().performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertTrue(sent.toString(), sent.startsWith("\u001b[<65;"))
    }

    @Test
    fun mouseModeLeavesTouchesToTheTerminalWhileScrolledBack() {
        // Reports carry only a screen row, so a tap on a row of the scrollback would reach the
        // host as a click on a row that the user does not see.
        show("${lines(100)}\u001b[?1000h\u001b[?1006h")
        composeRule.runOnIdle { display.scrollBy(3) }
        composeRule.onRoot().performTouchInput { click(Offset(1f, 1f)) }
        composeRule.waitForIdle()
        assertEquals("", sent.toString())
        // A swipe that starts scrolled back scrolls the scrollback, and stops at the bottom.
        composeRule.onRoot().performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertEquals(0, display.scrollOffset)
        assertEquals("", sent.toString())
        // Back at the bottom, the host gets the touches again.
        composeRule.onRoot().performTouchInput { click(Offset(1f, 1f)) }
        composeRule.waitForIdle()
        assertEquals("\u001b[<0;1;1M\u001b[<0;1;1m", sent.toString())
    }

    @Test
    fun aTapFocusesTheTerminalAndShowsTheKeyboard() {
        // Focus reports (mode 1004) tell when the terminal gains the focus.
        show("\u001b[?1004h")

        composeRule.onRoot().performTouchInput { click(Offset(1f, 1f)) }
        composeRule.waitForIdle()

        assertEquals("\u001b[I", sent.toString())
        assertTrue(keyboardShown)
    }

    @Test
    fun aTapThatTheHostGetsFocusesTheTerminalWithoutTheKeyboard() {
        // In a program that asks for the mouse, such as tmux with its mouse on, taps go to its
        // panes and buttons: the keyboard would come up over the screen at each of them.
        show("\u001b[?1004h\u001b[?1000h\u001b[?1006h")

        composeRule.onRoot().performTouchInput { click(Offset(1f, 1f)) }
        composeRule.waitForIdle()

        assertEquals("\u001b[<0;1;1M\u001b[<0;1;1m\u001b[I", sent.toString())
        assertFalse(keyboardShown)
    }

    @Test
    fun aTapThatTheHostGetsLeavesAShownKeyboard() {
        show("")
        composeRule.onRoot().performTouchInput { click(Offset(1f, 1f)) }
        composeRule.waitForIdle()
        assertTrue(keyboardShown)
        session.feed("\u001b[?1000h\u001b[?1006h".toByteArray())
        composeRule.waitForIdle()

        composeRule.onRoot().performTouchInput { click(Offset(1f, 1f)) }
        composeRule.waitForIdle()

        assertEquals("\u001b[<0;1;1M\u001b[<0;1;1m", sent.toString())
        assertTrue(keyboardShown)
    }

    @Test
    fun aTapWhileScrolledBackInMouseModeShowsTheKeyboard() {
        // The host does not get the tap, so it is the terminal's, as without mouse reports.
        show("${lines(100)}\u001b[?1000h\u001b[?1006h")
        composeRule.runOnIdle { display.scrollBy(3) }

        composeRule.onRoot().performTouchInput { click(Offset(1f, 1f)) }
        composeRule.waitForIdle()

        assertEquals("", sent.toString())
        assertTrue(keyboardShown)
    }

    @Test
    fun tapOnAHyperlinkCallsBack() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain")
        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.onRoot().performTouchInput { click(Offset(1f, height - 1f)) }
        composeRule.waitForIdle()
        assertEquals(
            listOf<TerminalLink>(
                TerminalLink.Explicit("link", hyperlink("https://example.com/a", null))
            ),
            clickedLinks,
        )
        assertEquals("", sent.toString())
    }

    @Test
    fun aTapOnALinkDoesNotFocusTheTerminal() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b[?1004h")

        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.waitForIdle()

        assertEquals("", sent.toString())
    }

    @Test
    fun aFocusRequesterOnTheModifierFocusesTheTerminal() {
        // An app can focus the terminal itself, for example after connecting, as usage.md says.
        val requester = FocusRequester()
        composeRule.setContent {
            Terminal(
                display,
                Modifier.size(300.dp, 200.dp).focusRequester(requester),
            )
        }
        composeRule.waitForIdle()
        session.feed("\u001b[?1004h".toByteArray())
        composeRule.runOnIdle { requester.requestFocus() }
        composeRule.waitForIdle()
        assertEquals("\u001b[I", sent.toString())
    }

    @Test
    fun aHyperlinkThatWrapsIsReportedWithAllOfItsText() {
        show("")
        val columns = session.snapshot().columns
        val text = "x".repeat(columns - 2) + "あいう"
        session.feed(
            "ab\u001b]8;id=1;https://example.com/b\u001b\\$text\u001b]8;;\u001b\\ c".toByteArray()
        )
        composeRule.waitForIdle()
        val rows = session.snapshot().rows
        composeRule.onRoot().performTouchInput { click(Offset(1f, height / rows * 1.5f)) }
        composeRule.waitForIdle()
        assertEquals(
            listOf<TerminalLink>(
                TerminalLink.Explicit(text, hyperlink("https://example.com/b", "1"))
            ),
            clickedLinks,
        )
    }

    @Test
    fun aHyperlinkThatWrapsBeforeAWideCharacterIsReportedWithAllOfItsText() {
        show("")
        val columns = session.snapshot().columns
        // "あ" does not fit in the last column, which autowrap leaves blank, without the link.
        val text = "x".repeat(columns - 3) + "あい"
        session.feed(
            "ab\u001b]8;id=1;https://example.com/b\u001b\\$text\u001b]8;;\u001b\\ c".toByteArray()
        )
        composeRule.waitForIdle()
        val rows = session.snapshot().rows
        // On the first row of the link, and on the second.
        composeRule.onRoot().performTouchInput {
            click(Offset(width / columns * 2.5f, height / rows * 0.5f))
        }
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { click(Offset(1f, height / rows * 1.5f)) }
        composeRule.waitForIdle()
        val link = TerminalLink.Explicit(text, hyperlink("https://example.com/b", "1"))
        assertEquals(listOf<TerminalLink>(link, link), clickedLinks)
    }

    @Test
    fun tapOnAHyperlinkCallsTheLatestCallback() {
        show("\u001b]8;;https://example.com/a\u001b\\link")
        val latest = mutableListOf<String>()
        onLinkClick = { latest += it.link.url }
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.waitForIdle()
        assertEquals(emptyList<TerminalLink>(), clickedLinks)
        assertEquals(listOf("https://example.com/a"), latest)
        onLinkClick = null
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.waitForIdle()
        assertEquals(listOf("https://example.com/a"), latest)
    }

    @Test
    fun tapOnAUrlInTheTextCallsBack() {
        show("https://example.com/a. plain")
        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.onRoot().performTouchInput { click(Offset(1f, height - 1f)) }
        composeRule.waitForIdle()
        assertEquals(
            listOf<TerminalLink>(
                TerminalLink.Matched(
                    "https://example.com/a",
                    "https://example.com/a",
                    LinkPattern.Urls,
                )
            ),
            clickedLinks,
        )
        assertEquals("", sent.toString())
    }

    @Test
    fun tapOnTextMatchingTheAppsPatternCallsBackWithItsUrl() {
        val crbug = LinkPattern(Regex("""\bcrbug/(\d+)"""), "https://crbug.com/{1}")
        linkPatterns = listOf(LinkPattern.Urls, crbug)
        show("crbug/123")
        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.waitForIdle()
        assertEquals(
            listOf<TerminalLink>(TerminalLink.Matched("crbug/123", "https://crbug.com/123", crbug)),
            clickedLinks,
        )
    }

    @Test
    fun tapUsesTheLatestPatterns() {
        show("crbug/123")
        val crbug = LinkPattern(Regex("""\bcrbug/(\d+)"""), "https://crbug.com/{1}")
        linkPatterns = listOf(crbug)
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.waitForIdle()
        assertEquals(listOf("https://crbug.com/123"), clickedLinks.map { it.url })
        linkPatterns = emptyList()
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { click(Offset(1f, 5f)) }
        composeRule.waitForIdle()
        assertEquals(1, clickedLinks.size)
    }

    @Test
    fun mouseModeGetsTapsOnHyperlinks() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b[?1000h\u001b[?1006h")
        composeRule.onRoot().performTouchInput { click(Offset(1f, 1f)) }
        composeRule.waitForIdle()
        assertEquals(emptyList<TerminalLink>(), clickedLinks)
        assertEquals("\u001b[<0;1;1M\u001b[<0;1;1m", sent.toString())
    }

    @Test
    fun aCtrlTapOnALinkCallsBackInsteadOfReportingWhileTheHostAsksForTheMouse() {
        // A hardware keyboard's Ctrl with a touch, as with a mouse.
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b[?1000h\u001b[?1006h")

        tapWithCtrl(Offset(1f, 1f))

        assertEquals(
            listOf<TerminalLink>(
                TerminalLink.Explicit("link", hyperlink("https://example.com/a", null))
            ),
            clickedLinks,
        )
        assertEquals("", sent.toString())
    }

    private companion object {
        /** Longer than the long press timeout. */
        const val LONG_PRESS_MILLIS = 700L

        const val TERMINAL = "terminal"
    }
}
