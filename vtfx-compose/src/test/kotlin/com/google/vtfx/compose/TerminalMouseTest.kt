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

import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.TrackpadInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTrackpadInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.scale
import androidx.compose.ui.test.tripleClick
import androidx.compose.ui.unit.dp
import com.google.vtfx.core.KeyModifiers
import com.google.vtfx.session.TerminalSession
import com.google.vtfx.testing.hyperlink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A mouse on the terminal (docs/decisions/0085). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SDK])
class TerminalMouseTest {
    @get:Rule val composeRule = createComposeRule()

    /** Whether the software keyboard shows, as Robolectric's input method manager records it. */
    private val keyboardShown: Boolean
        get() =
            shadowOf(
                    RuntimeEnvironment.getApplication()
                        .getSystemService(InputMethodManager::class.java)
                )
                .isSoftInputVisible

    private val sent = StringBuilder()
    private val clipboard = RecordingClipboard()
    private val copied
        get() = clipboard.copied

    private val session =
        TerminalSession({ sent.append(String(it, Charsets.UTF_8)) }, clipboard = clipboard)
    private val display = TerminalDisplay(session)
    private val toolbar = FakeTextToolbar()
    private val linkClicks = mutableListOf<TerminalLinkClick>()
    private val contextClicks = mutableListOf<TerminalContextClick>()

    /** The menus of links. */
    private lateinit var linkMenus: LinkMenus
    private val state = TerminalState()
    private var onLinkClick: ((TerminalLinkClick) -> Unit)? by
        mutableStateOf({ click -> linkClicks += click })
    private var onContextClick: ((TerminalContextClick) -> Unit)? by mutableStateOf(null)

    /** The size of a cell, from the size of the grid and the session's size. */
    private var cellWidth = 0f
    private var cellHeight = 0f

    private fun show(output: String) {
        composeRule.setContent {
            CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                val view = LocalView.current
                remember(view) { LinkMenus(view).also { linkMenus = it } }
                Terminal(
                    display,
                    Modifier.testTag(TERMINAL).size(300.dp, 200.dp),
                    state,
                    onLinkClick = onLinkClick,
                    onContextClick = onContextClick,
                )
            }
        }
        composeRule.waitForIdle()
        session.feed(output.toByteArray())
        composeRule.waitForIdle()
        val size = composeRule.onRoot().fetchSemanticsNode().size
        val snapshot = session.snapshot()
        cellWidth = size.width.toFloat() / snapshot.columns
        cellHeight = size.height.toFloat() / snapshot.rows
        sent.setLength(0)
    }

    /** The middle of the cell at [column] and [row], 0-based, for the first few columns. */
    private fun cell(column: Int, row: Int) =
        Offset((column + 0.5f) * cellWidth, (row + 0.5f) * cellHeight)

    private fun lines(count: Int) = (1..count).joinToString("\r\n") { "line $it" }

    private fun mouse(block: androidx.compose.ui.test.MouseInjectionScope.() -> Unit) {
        // By its tag: the selection handles of a long press are popups, other roots.
        composeRule.onNodeWithTag(TERMINAL).performMouseInput(block)
        composeRule.waitForIdle()
    }

    /** Runs [block] with [key] held down. */
    private fun withKey(key: Key, block: androidx.compose.ui.test.MouseInjectionScope.() -> Unit) =
        withKeys(listOf(key), block)

    /** Runs [block] with [keys] held down. */
    private fun withKeys(
        keys: List<Key>,
        block: androidx.compose.ui.test.MouseInjectionScope.() -> Unit,
    ) {
        composeRule.onNodeWithTag(TERMINAL).performMultiModalInput {
            key { keys.forEach { keyDown(it) } }
            mouse { block() }
            key { keys.reversed().forEach { keyUp(it) } }
        }
        composeRule.waitForIdle()
    }

    private fun drag(from: Offset, to: Offset) = mouse {
        moveTo(from)
        press()
        moveTo(to)
        release()
    }

    private fun trackpad(block: TrackpadInjectionScope.() -> Unit) {
        composeRule.onNodeWithTag(TERMINAL).performTrackpadInput(block)
        composeRule.waitForIdle()
    }

    /** Runs [block] with Shift held down. */
    private fun trackpadWithShift(block: TrackpadInjectionScope.() -> Unit) {
        composeRule.onNodeWithTag(TERMINAL).performMultiModalInput {
            key { keyDown(Key.ShiftLeft) }
            trackpad { block() }
            key { keyUp(Key.ShiftLeft) }
        }
        composeRule.waitForIdle()
    }

    /**
     * Swipes two fingers by [offset] and lifts them after resting, so that the swipe does not
     * fling.
     */
    private fun TrackpadInjectionScope.panAndRest(offset: Offset) {
        panStart()
        panMoveBy(offset)
        panEnd(delayMillis = REST_MILLIS)
    }

    // --- Wheel ---

    @Test
    fun wheelScrollsTheScrollbackThreeLinesANotch() {
        show(lines(100))
        mouse { scroll(-1f) }
        assertEquals(3, display.scrollOffset)
        mouse { scroll(-2f) }
        assertEquals(9, display.scrollOffset)
        mouse { scroll(1f) }
        assertEquals(6, display.scrollOffset)
        assertEquals("", sent.toString())
    }

    @Test
    fun partsOfANotchAddUp() {
        show(lines(100))
        mouse { scroll(-0.5f) }
        assertEquals(0, display.scrollOffset)
        mouse { scroll(-0.5f) }
        assertEquals(3, display.scrollOffset)
    }

    /** A delta of more notches than three lines each can count still scrolls up, to the top. */
    @Test
    fun aHugeWheelDeltaScrollsToTheTop() {
        show(lines(100))
        mouse { scroll(-1e9f) }
        assertEquals(session.scrollbackSize, display.scrollOffset)
    }

    /**
     * A huge delta sends at most a screen of reports or arrow keys, where one a notch would keep
     * the main thread busy for ever.
     */
    @Test
    fun aHugeWheelDeltaSendsAtMostAScreenOfEvents() {
        show("\u001b[?1049h")
        val rows = session.snapshot().rows
        mouse { scroll(-1e9f) }
        assertEquals("\u001b[A".repeat(rows), sent.toString())
        sent.setLength(0)
        composeRule.runOnIdle { session.feed("\u001b[?1000h\u001b[?1006h".toByteArray()) }
        mouse {
            moveTo(cell(2, 1))
            scroll(1e9f)
        }
        assertEquals("\u001b[<65;3;2M".repeat(rows), sent.toString())
    }

    @Test
    fun wheelOnTheAlternateScreenSendsArrowKeys() {
        show("\u001b[?1049h")
        mouse { scroll(-1f) }
        assertEquals("\u001b[A".repeat(3), sent.toString())
        sent.setLength(0)
        mouse { scroll(1f) }
        assertEquals("\u001b[B".repeat(3), sent.toString())
        assertEquals(0, display.scrollOffset)
    }

    @Test
    fun wheelOnTheAlternateScreenLeavesTheStickyModifiers() {
        show("\u001b[?1049h")
        composeRule.runOnIdle { session.stickyModifiers = KeyModifiers.of(ctrl = true) }
        mouse { scroll(-1f) }
        assertEquals("\u001b[A".repeat(3), sent.toString())
        assertEquals(KeyModifiers.of(ctrl = true), session.stickyModifiers)
    }

    @Test
    fun wheelIsReportedWhenTheHostAsks() {
        show("${lines(100)}\u001b[?1000h\u001b[?1006h")
        mouse {
            moveTo(cell(2, 1))
            scroll(-1f)
        }
        assertEquals("\u001b[<64;3;2M", sent.toString())
        sent.setLength(0)
        mouse { scroll(2f) }
        assertEquals("\u001b[<65;3;2M".repeat(2), sent.toString())
        assertEquals(0, display.scrollOffset)
    }

    @Test
    fun wheelWithShiftScrollsTheScrollbackWhileTheHostAsksForTheMouse() {
        show("${lines(100)}\u001b[?1000h\u001b[?1006h")
        withKey(Key.ShiftLeft) { scroll(-1f) }
        assertEquals(3, display.scrollOffset)
        assertEquals("", sent.toString())
    }

    @Test
    fun wheelOnTheAlternateScreenSendsNothingWhenMode1007IsReset() {
        show("\u001b[?1049h\u001b[?1007l")
        mouse { scroll(-1f) }
        mouse { scroll(1f) }
        assertEquals("", sent.toString())
        assertEquals(0, display.scrollOffset)

        // Setting mode 1007 again restores arrow-key scrolling.
        composeRule.runOnIdle { session.feed("\u001b[?1007h".toByteArray()) }
        composeRule.waitForIdle()
        mouse { scroll(-1f) }
        assertEquals("\u001b[A".repeat(3), sent.toString())
    }

    @Test
    fun wheelOnTheAlternateScreenReportsMouseWithMode1007Reset() {
        show("\u001b[?1049h\u001b[?1007l\u001b[?1000h\u001b[?1006h")
        mouse {
            moveTo(cell(2, 1))
            scroll(-1f)
        }
        assertEquals("\u001b[<64;3;2M", sent.toString())
        sent.setLength(0)
        // Shift bypasses mouse reporting; with mode 1007 reset, it sends nothing.
        withKey(Key.ShiftLeft) { scroll(-1f) }
        assertEquals("", sent.toString())
    }

    @Test
    fun wheelOnTheMainScreenScrollsScrollbackWhenMode1007IsReset() {
        show("${lines(100)}\u001b[?1007l")
        mouse { scroll(-1f) }
        assertEquals(3, display.scrollOffset)
        assertEquals("", sent.toString())
    }

    // --- Two-finger swipe on a touchpad ---
    // Compose gives it as a pan of the mouse. In panMoveBy(), a positive y moves the fingers down.

    @Test
    fun twoFingerSwipeScrollsTheScrollbackALinePerCellHeight() {
        show(lines(100))
        trackpad { panAndRest(Offset(0f, cellHeight * 2.5f)) }
        assertEquals(2, display.scrollOffset)
        trackpad { panAndRest(Offset(0f, -cellHeight)) }
        assertEquals(1, display.scrollOffset)
        assertEquals("", sent.toString())
    }

    @Test
    fun partsOfACellHeightAddUpWithinATwoFingerSwipe() {
        show(lines(100))
        trackpad {
            panStart()
            panMoveBy(Offset(0f, cellHeight * 0.6f))
            panMoveBy(Offset(0f, cellHeight * 0.6f))
            panEnd(delayMillis = REST_MILLIS)
        }
        assertEquals(1, display.scrollOffset)
    }

    @Test
    fun twoFingerSwipeOnTheAlternateScreenSendsAnArrowKeyPerCellHeight() {
        show("\u001b[?1049h")
        trackpad { panAndRest(Offset(0f, cellHeight * 2)) }
        assertEquals("\u001b[A".repeat(2), sent.toString())
        sent.setLength(0)
        trackpad { panAndRest(Offset(0f, -cellHeight)) }
        assertEquals("\u001b[B", sent.toString())
        assertEquals(0, display.scrollOffset)
    }

    @Test
    fun twoFingerSwipeIsReportedAsTheWheelWhenTheHostAsks() {
        show("${lines(100)}\u001b[?1000h\u001b[?1006h")
        trackpad {
            moveTo(cell(2, 1))
            panAndRest(Offset(0f, cellHeight * 2))
        }
        assertEquals("\u001b[<64;3;2M".repeat(2), sent.toString())
        sent.setLength(0)
        trackpad { panAndRest(Offset(0f, -cellHeight)) }
        assertEquals("\u001b[<65;3;2M", sent.toString())
        assertEquals(0, display.scrollOffset)
    }

    @Test
    fun twoFingerSwipeWithShiftScrollsTheScrollbackWhileTheHostAsksForTheMouse() {
        show("${lines(100)}\u001b[?1000h\u001b[?1006h")
        trackpadWithShift { panAndRest(Offset(0f, cellHeight * 2)) }
        assertEquals(2, display.scrollOffset)
        assertEquals("", sent.toString())
    }

    @Test
    fun twoFingerSwipeAndFlingOnTheAlternateScreenSendNothingWhenMode1007IsReset() {
        show("\u001b[?1049h\u001b[?1007l")
        trackpad { panAndRest(Offset(0f, cellHeight * 2)) }
        assertEquals("", sent.toString())
        trackpad {
            panStart()
            repeat(4) { panMoveBy(Offset(0f, cellHeight / 2)) }
            panEnd()
        }
        assertEquals("", sent.toString())
        assertEquals(null, display.fling)

        // Setting mode 1007 again restores arrow-key scrolling.
        composeRule.runOnIdle { session.feed("\u001b[?1007h".toByteArray()) }
        composeRule.waitForIdle()
        trackpad { panAndRest(Offset(0f, cellHeight * 2)) }
        assertEquals("\u001b[A".repeat(2), sent.toString())
    }

    @Test
    fun twoFingerSwipeOnTheAlternateScreenReportsWheelWithMode1007Reset() {
        show("\u001b[?1049h\u001b[?1007l\u001b[?1000h\u001b[?1006h")
        trackpad {
            moveTo(cell(2, 1))
            panAndRest(Offset(0f, cellHeight * 2))
        }
        assertEquals("\u001b[<64;3;2M".repeat(2), sent.toString())
    }

    @Test
    fun twoFingerSwipeOnTheMainScreenScrollsScrollbackWhenMode1007IsReset() {
        show("${lines(100)}\u001b[?1007l")
        trackpad { panAndRest(Offset(0f, cellHeight * 2)) }
        assertEquals(2, display.scrollOffset)
        assertEquals("", sent.toString())
    }

    @Test
    fun aTwoFingerSwipeDownToTheBottomStopsThere() {
        // As a swipe on the grid: the swipe decides when it starts whether the host gets it.
        show("${lines(100)}\u001b[?1000h\u001b[?1006h")
        trackpadWithShift {
            moveTo(cell(2, 1))
            panAndRest(Offset(0f, cellHeight * 3))
        }
        assertEquals(3, display.scrollOffset)
        trackpad { panAndRest(Offset(0f, -cellHeight * 5)) }
        assertEquals(0, display.scrollOffset)
        assertEquals("", sent.toString())
        trackpad { panAndRest(Offset(0f, -cellHeight)) }
        assertEquals("\u001b[<65;3;2M", sent.toString())
    }

    @Test
    fun aQuickTwoFingerSwipeFlings() {
        show(lines(500))
        trackpad { panAndRest(Offset(0f, cellHeight * 2)) }
        assertEquals(2, display.scrollOffset)
        trackpad {
            panStart()
            repeat(4) { panMoveBy(Offset(0f, cellHeight / 2)) }
            panEnd()
        }
        assertTrue("${display.scrollOffset}", display.scrollOffset > 6)
        assertEquals(null, display.fling)
        assertEquals("", sent.toString())
    }

    @Test
    fun aTwoFingerSwipeStopsAFling() {
        show(lines(500))
        composeRule.mainClock.autoAdvance = false
        trackpad {
            panStart()
            repeat(4) { panMoveBy(Offset(0f, cellHeight / 2)) }
            panEnd()
        }
        composeRule.mainClock.advanceTimeBy(50)
        assertTrue(display.fling != null)
        trackpad { panStart() }
        composeRule.mainClock.advanceTimeBy(50)
        assertEquals(null, display.fling)
        val stopped = display.scrollOffset
        composeRule.mainClock.advanceTimeBy(1000)
        assertEquals(stopped, display.scrollOffset)
    }

    @Test
    fun aTwoFingerSwipeMovesTheZoomedDisplayFirst() {
        show(lines(100))
        composeRule.runOnIdle { display.zoomBy(2f, Offset(300f, 200f), Offset(300f, 200f)) }
        val pan = display.pan
        trackpad { panAndRest(Offset(40f, cellHeight)) }
        // The fingers moved right and down: the display shows more to the left and above.
        assertEquals(pan.x - 20f, display.pan.x, 0.5f)
        assertEquals(pan.y - cellHeight / 2, display.pan.y, 0.5f)
        assertEquals(0, display.scrollOffset)
    }

    @Test
    fun aPinchOnATouchpadZoomsAboutThePointer() {
        show(lines(5))
        val at = cell(10, 3)
        trackpad {
            moveTo(at)
            scale(2f)
        }
        assertEquals(2f, display.zoom, 0.01f)
        assertEquals(at.x, display.toGrid(at).x, 0.5f)
        assertEquals(at.y, display.toGrid(at).y, 0.5f)
        assertEquals("", sent.toString())
    }

    @Test
    fun ctrlWheelZoomsUnlessTheHostGetsTheMouse() {
        show(lines(100))
        withKey(Key.CtrlLeft) { scroll(-1f) }
        assertEquals(1.2f, display.zoom, 0.01f)
        assertEquals(0, display.scrollOffset)
        withKey(Key.CtrlLeft) { scroll(1f) }
        assertEquals(1f, display.zoom, 0.01f)
        // The host that asks for the mouse gets the wheel with Ctrl.
        session.feed("\u001b[?1000h\u001b[?1006h".toByteArray())
        composeRule.waitForIdle()
        withKey(Key.CtrlLeft) {
            moveTo(cell(2, 1))
            scroll(-1f)
        }
        assertEquals(1f, display.zoom, 0.01f)
        assertEquals("\u001b[<80;3;2M", sent.toString())
    }

    // --- Selection ---

    @Test
    fun dragSelectsWithoutAMenuOrTheHost() {
        show("hello world")
        drag(cell(1, 0), cell(7, 0))
        assertEquals(display.selectionOf(Cell(1, 0), Cell(7, 0)), display.selection)
        assertEquals(emptyList<FakeTextToolbar.Menu>(), toolbar.menus)
        assertEquals("", sent.toString())
    }

    @Test
    fun dragBackwardsSelectsFromThePress() {
        show("hello world")
        drag(cell(7, 0), cell(2, 0))
        assertEquals(display.selectionOf(Cell(7, 0), Cell(2, 0)), display.selection)
    }

    @Test
    fun aDragGoesOnAfterMovesWithinACell() {
        show("hello world")
        mouse {
            moveTo(cell(1, 0))
            press()
            moveTo(cell(3, 0))
            // A mouse reports many moves within a cell; the drag used to stop after the second.
            moveTo(cell(3, 0) + Offset(1f, 0f))
            moveTo(cell(8, 0))
            release()
        }
        assertEquals(display.selectionOf(Cell(1, 0), Cell(8, 0)), display.selection)
    }

    @Test
    fun aClickWithoutADragSelectsNothingAndDropsTheSelection() {
        show("hello world")
        display.selection = display.selectionOf(Cell(0, 0), Cell(4, 0))
        mouse { click(cell(2, 0)) }
        assertNull(display.selection)
    }

    @Test
    fun doubleClickSelectsAWord() {
        show("hello world")
        mouse { doubleClick(cell(7, 0)) }
        assertEquals(
            display.selectionOf(Cell(6, 0), Cell(10, 0), SelectionUnit.Word),
            display.selection,
        )
    }

    @Test
    fun dragAfterADoubleClickExtendsByWords() {
        show("hello big world")
        mouse {
            click(cell(7, 0))
            moveTo(cell(7, 0))
            press()
            moveTo(cell(1, 0))
        }
        // From the end of "big" to the start of the word under the pointer.
        assertEquals(
            display.selectionOf(Cell(8, 0), Cell(0, 0), SelectionUnit.Word),
            display.selection,
        )
        mouse { moveTo(cell(11, 0)) }
        assertEquals(
            display.selectionOf(Cell(6, 0), Cell(14, 0), SelectionUnit.Word),
            display.selection,
        )
        // A blank is a word of its own.
        mouse { moveTo(cell(9, 0)) }
        assertEquals(
            display.selectionOf(Cell(6, 0), Cell(9, 0), SelectionUnit.Word),
            display.selection,
        )
        // Back within the word, only the word.
        mouse {
            moveTo(cell(6, 0))
            release()
        }
        assertEquals(
            display.selectionOf(Cell(6, 0), Cell(8, 0), SelectionUnit.Word),
            display.selection,
        )
    }

    @Test
    fun dragAfterADoubleClickTakesWideCharactersWhole() {
        show("ab 日本語 cd")
        mouse {
            click(cell(0, 0))
            moveTo(cell(0, 0))
            press()
            // The right half of "本".
            moveTo(cell(6, 0))
            release()
        }
        assertEquals(
            display.selectionOf(Cell(0, 0), Cell(8, 0), SelectionUnit.Word),
            display.selection,
        )
        composeRule.runOnIdle { display.copySelection() }
        assertEquals(listOf("ab 日本語"), copied)
    }

    @Test
    fun dragAfterATripleClickExtendsByLines() {
        show("")
        val columns = session.snapshot().columns
        session.feed("first\r\n${"x".repeat(columns + 3)}\r\nlast\r\nend".toByteArray())
        composeRule.waitForIdle()
        mouse {
            click(cell(1, 3))
            click(cell(1, 3))
            moveTo(cell(1, 3))
            press()
            // The second row of the line that autowrap joins.
            moveTo(cell(1, 2))
        }
        assertEquals(
            display.selectionOf(Cell(columns - 1, 3), Cell(0, 1), SelectionUnit.Line),
            display.selection,
        )
        mouse {
            moveTo(cell(1, 4))
            release()
        }
        assertEquals(
            display.selectionOf(Cell(0, 3), Cell(columns - 1, 4), SelectionUnit.Line),
            display.selection,
        )
        composeRule.runOnIdle { display.copySelection() }
        assertEquals(listOf("last\nend"), copied)
    }

    @Test
    fun tripleClickSelectsTheLineAcrossAutowrap() {
        show("")
        val columns = session.snapshot().columns
        session.feed("first\r\n${"x".repeat(columns + 3)}\r\nlast".toByteArray())
        composeRule.waitForIdle()
        mouse { tripleClick(cell(1, 2)) }
        assertEquals(
            display.selectionOf(Cell(0, 1), Cell(columns - 1, 2), SelectionUnit.Line),
            display.selection,
        )
        composeRule.runOnIdle { display.copySelection() }
        assertEquals(listOf("x".repeat(columns + 3)), copied)
    }

    @Test
    fun shiftClickExtendsTheSelection() {
        show("hello world")
        mouse { doubleClick(cell(1, 0)) }
        assertEquals(
            display.selectionOf(Cell(0, 0), Cell(4, 0), SelectionUnit.Word),
            display.selection,
        )
        withKey(Key.ShiftLeft) { click(cell(8, 0)) }
        // To the end of the word clicked, as the double click selected by words.
        assertEquals(
            display.selectionOf(Cell(0, 0), Cell(10, 0), SelectionUnit.Word),
            display.selection,
        )
    }

    @Test
    fun shiftClickAfterADragExtendsByCells() {
        show("hello big world")
        drag(cell(7, 0), cell(8, 0))
        withKey(Key.ShiftLeft) { click(cell(1, 0)) }
        // From the far end of the selection.
        assertEquals(display.selectionOf(Cell(8, 0), Cell(1, 0)), display.selection)
    }

    @Test
    fun shiftClickBeforeAWordExtendsFromItsEndByWords() {
        show("hello big world")
        mouse { doubleClick(cell(12, 0)) }
        withKey(Key.ShiftLeft) {
            moveTo(cell(7, 0))
            press()
        }
        assertEquals(
            display.selectionOf(Cell(14, 0), Cell(6, 0), SelectionUnit.Word),
            display.selection,
        )
        // The drag that follows goes on by words.
        mouse {
            moveTo(cell(1, 0))
            release()
        }
        assertEquals(
            display.selectionOf(Cell(14, 0), Cell(0, 0), SelectionUnit.Word),
            display.selection,
        )
    }

    @Test
    fun shiftClickAfterATripleClickExtendsByLines() {
        show("first\r\nsecond\r\nthird")
        val columns = session.snapshot().columns
        mouse { tripleClick(cell(1, 0)) }
        withKey(Key.ShiftLeft) { click(cell(1, 2)) }
        assertEquals(
            display.selectionOf(Cell(0, 0), Cell(columns - 1, 2), SelectionUnit.Line),
            display.selection,
        )
        composeRule.runOnIdle { display.copySelection() }
        assertEquals(listOf("first\nsecond\nthird"), copied)
    }

    @Test
    fun shiftClickAfterALongPressExtendsByWords() {
        show("hello big world")
        composeRule.onRoot().performTouchInput { longClick(cell(7, 0)) }
        composeRule.waitForIdle()
        withKey(Key.ShiftLeft) { click(cell(11, 0)) }
        assertEquals(
            display.selectionOf(Cell(6, 0), Cell(14, 0), SelectionUnit.Word),
            display.selection,
        )
    }

    @Test
    fun overwritingTheSelectionDuringADragEndsIt() {
        show("hello world")
        mouse {
            moveTo(cell(1, 0))
            press()
            moveTo(cell(3, 0))
        }
        assertNotNull(display.selection)
        session.feed("\rhallo".toByteArray())
        composeRule.waitForIdle()
        mouse {
            moveTo(cell(8, 0))
            release()
        }
        assertNull(display.selection)
    }

    @Test
    fun outputOutsideTheSelectionDuringADragLetsItGoOn() {
        show("hello world")
        mouse {
            moveTo(cell(1, 0))
            press()
            moveTo(cell(3, 0))
        }
        session.feed("\r\nmore".toByteArray())
        composeRule.waitForIdle()

        mouse {
            moveTo(cell(8, 0))
            release()
        }

        assertEquals(display.selectionOf(Cell(1, 0), Cell(8, 0)), display.selection)
    }

    @Test
    fun aDragFollowsTheTextThatOutputScrolls() {
        show(lines(100))
        mouse {
            moveTo(cell(1, 1))
            press()
            moveTo(cell(3, 1))
        }
        // Scrolls the screen up by a line: the press is now on the first row.
        session.feed("\r\nnew".toByteArray())
        composeRule.waitForIdle()

        mouse {
            moveTo(cell(3, 2))
            release()
        }

        assertEquals(display.selectionOf(Cell(1, 0), Cell(3, 2)), display.selection)
    }

    @Test
    fun outputBeforeTheFirstMoveOfADragLetsItSelect() {
        show("hello world")
        mouse {
            moveTo(cell(1, 0))
            press()
        }
        session.feed("!".toByteArray())
        composeRule.waitForIdle()

        mouse {
            moveTo(cell(8, 0))
            moveTo(cell(9, 0))
            release()
        }

        assertEquals(display.selectionOf(Cell(1, 0), Cell(9, 0)), display.selection)
        assertEquals(emptyList<TerminalLinkClick>(), linkClicks)
    }

    @Test
    fun aDragEndedByOutputSelectsNothingOnLaterMoves() {
        show("hello world")
        mouse {
            moveTo(cell(1, 0))
            press()
            moveTo(cell(3, 0))
        }
        session.feed("\rhallo".toByteArray())
        composeRule.waitForIdle()
        mouse {
            moveTo(cell(8, 0))
            moveTo(cell(9, 0))
            release()
        }
        assertNull(display.selection)
    }

    @Test
    fun copyAfterADragAcrossAResizeDoesNotCrash() {
        show("hello world")
        mouse {
            moveTo(cell(15, 0))
            press()
        }
        composeRule.runOnIdle { session.resize(10, session.snapshot().rows) }
        composeRule.waitForIdle()
        mouse {
            moveTo(cell(18, 0))
            release()
        }
        assertNull(display.selection)
        composeRule.runOnIdle { display.copySelection() }
        assertEquals(emptyList<String>(), copied)
    }

    @Test
    fun holdingTheButtonIsNotALongPress() {
        show("hello world")
        mouse {
            moveTo(cell(1, 0))
            press()
            advanceEventTime(1000)
        }
        composeRule.mainClock.advanceTimeBy(1000)
        composeRule.waitForIdle()
        mouse { release() }
        // A click, not the word that a long press of a finger selects.
        assertNull(display.selection)
        assertEquals(emptyList<FakeTextToolbar.Menu>(), toolbar.menus)
    }

    @Test
    fun aDragDoesNotScrollAsASwipe() {
        show(lines(100))
        drag(cell(1, 1), cell(1, 5))
        assertEquals(0, display.scrollOffset)
        assertEquals(display.selectionOf(Cell(1, 1), Cell(1, 5)), display.selection)
    }

    @Test
    fun theMouseActsInThePaddingAtTheNearestCell() {
        composeRule.setContent {
            CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                Terminal(
                    display,
                    Modifier.testTag(TERMINAL).size(300.dp, 200.dp),
                    style = TerminalStyle(padding = PaddingValues(20.dp)),
                )
            }
        }
        composeRule.waitForIdle()
        session.feed("${lines(100)}\u001b[?1000h\u001b[?1006h".toByteArray())
        composeRule.waitForIdle()
        sent.setLength(0)
        // The top left corner, in the padding: the first cell.
        mouse { click(Offset(2f, 2f)) }
        assertEquals("\u001b[<0;1;1M\u001b[<0;1;1m", sent.toString())
        session.feed("\u001b[?1000l".toByteArray())
        composeRule.waitForIdle()
        mouse { scroll(-1f) }
        assertEquals(3, display.scrollOffset)
        mouse { rightClick(Offset(2f, 2f)) }
        assertEquals(1, toolbar.menus.size)
    }

    // --- Clicks ---

    @Test
    fun aClickFocusesTheTerminal() {
        show("\u001b[?1004h")
        mouse { click(cell(1, 0)) }
        assertEquals("\u001b[I", sent.toString())
    }

    @Test
    fun aClickAsksForTheKeyboard() {
        // Android does not show it while a hardware keyboard is attached (docs/decisions/0085).
        show("")
        mouse { click(cell(1, 0)) }
        assertTrue(keyboardShown)
    }

    @Test
    fun aClickThatTheHostGetsFocusesTheTerminalWithoutTheKeyboard() {
        show("\u001b[?1004h\u001b[?1000h\u001b[?1006h")
        mouse { click(cell(1, 0)) }
        assertEquals("\u001b[<0;2;1M\u001b[<0;2;1m\u001b[I", sent.toString())
        assertFalse(keyboardShown)
    }

    @Test
    fun clicksAreReportedWhenTheHostAsks() {
        show("\u001b[?1000h\u001b[?1006h")
        mouse { click(cell(2, 1)) }
        assertEquals("\u001b[<0;3;2M\u001b[<0;3;2m", sent.toString())
        sent.setLength(0)
        mouse { rightClick(cell(2, 1)) }
        assertEquals("\u001b[<2;3;2M\u001b[<2;3;2m", sent.toString())
        sent.setLength(0)
        mouse {
            moveTo(cell(2, 1))
            press(MouseButton.Tertiary)
            release(MouseButton.Tertiary)
        }
        assertEquals("\u001b[<1;3;2M\u001b[<1;3;2m", sent.toString())
        assertEquals(emptyList<FakeTextToolbar.Menu>(), toolbar.menus)
        assertNull(display.selection)
    }

    @Test
    fun clicksWithModifiersAreReportedWithThem() {
        show("\u001b[?1000h\u001b[?1006h")
        withKey(Key.CtrlLeft) { click(cell(0, 0)) }
        assertEquals("\u001b[<16;1;1M\u001b[<16;1;1m", sent.toString())
    }

    @Test
    fun aClickThatTheHostGetsDropsTheSelection() {
        show("hello world\u001b[?1000h\u001b[?1006h")
        withKey(Key.ShiftLeft) {
            moveTo(cell(1, 0))
            press()
            moveTo(cell(7, 0))
            release()
        }
        assertEquals(display.selectionOf(Cell(1, 0), Cell(7, 0)), display.selection)
        // At the press, which the host gets as input, as a tap drops it.
        mouse {
            moveTo(cell(2, 0))
            press()
        }
        assertNull(display.selection)
        mouse { release() }
        assertEquals("\u001b[<0;3;1M\u001b[<0;3;1m", sent.toString())
        assertNull(display.selection)
    }

    @Test
    fun shiftLeavesTheMouseToTheTerminalWhileTheHostAsks() {
        show("hello world\u001b[?1000h\u001b[?1006h")
        withKey(Key.ShiftLeft) {
            moveTo(cell(1, 0))
            press()
            moveTo(cell(7, 0))
            release()
        }
        assertEquals(display.selectionOf(Cell(1, 0), Cell(7, 0)), display.selection)
        assertEquals("", sent.toString())
    }

    @Test
    fun theMiddleButtonDoesNothingWhileTheHostDoesNotAsk() {
        show("hello world")
        mouse {
            moveTo(cell(1, 0))
            press(MouseButton.Tertiary)
            release(MouseButton.Tertiary)
        }
        assertEquals("", sent.toString())
        assertNull(display.selection)
        assertEquals(emptyList<FakeTextToolbar.Menu>(), toolbar.menus)
    }

    // --- Motion ---

    @Test
    fun dragsAreReportedByCellWhenTheHostAsksForButtonEvents() {
        show("\u001b[?1002h\u001b[?1006h")
        mouse {
            moveTo(cell(1, 0))
            press()
            moveBy(Offset(cellWidth * 0.2f, 0f))
            moveTo(cell(3, 0))
            moveTo(cell(3, 1))
            release()
        }
        assertEquals(
            "\u001b[<0;2;1M\u001b[<32;4;1M\u001b[<32;4;2M\u001b[<0;4;2m",
            sent.toString(),
        )
    }

    @Test
    fun hoverIsReportedByCellWhenTheHostAsksForAllMotion() {
        show("\u001b[?1003h\u001b[?1006h")
        mouse {
            moveTo(cell(1, 0))
            moveBy(Offset(cellWidth * 0.2f, 0f))
            moveTo(cell(2, 0))
        }
        assertEquals("\u001b[<35;2;1M\u001b[<35;3;1M", sent.toString())
    }

    @Test
    fun motionIsNotReportedWhenTheHostAsksOnlyForClicks() {
        show("\u001b[?1000h\u001b[?1006h")
        mouse {
            moveTo(cell(1, 0))
            press()
            moveTo(cell(3, 0))
            release()
            moveTo(cell(5, 0))
        }
        assertEquals("\u001b[<0;2;1M\u001b[<0;4;1m", sent.toString())
    }

    // --- Scrolled back ---

    @Test
    fun theMouseIsTheTerminalsWhileScrolledBack() {
        // Reports carry only a screen row, so a click on a row of the scrollback would reach the
        // host as a click on a row that the user does not see.
        show(
            "\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain\r\n" +
                "${lines(100)}\u001b[?1000h\u001b[?1006h"
        )
        // To the top of the scrollback, where the link is on the first row.
        withKey(Key.ShiftLeft) { scroll(-100f) }
        assertTrue(display.scrollOffset > 0)
        withKey(Key.CtrlLeft) { click(cell(1, 0)) }
        assertEquals(
            TerminalLink.Explicit("link", hyperlink("https://example.com/a", null)),
            linkClicks.single().link,
        )
        drag(cell(6, 1), cell(3, 2))
        assertEquals(display.selectionOf(Cell(6, 1), Cell(3, 2)), display.selection)
        mouse { rightClick(cell(2, 1)) }
        assertEquals(1, toolbar.menus.size)
        mouse {
            moveTo(cell(2, 1))
            press(MouseButton.Tertiary)
            release(MouseButton.Tertiary)
        }
        assertEquals("", sent.toString())
    }

    @Test
    fun motionIsNotReportedWhileScrolledBack() {
        show("${lines(100)}\u001b[?1003h\u001b[?1006h")
        withKey(Key.ShiftLeft) { scroll(-1f) }
        mouse {
            moveTo(cell(1, 0))
            moveTo(cell(2, 0))
            moveTo(cell(3, 1))
        }
        assertEquals("", sent.toString())
    }

    @Test
    fun wheelDownToTheBottomHandsTheMouseBackToTheHost() {
        show("${lines(100)}\u001b[?1000h\u001b[?1006h")
        withKey(Key.ShiftLeft) { scroll(-2f) }
        assertEquals(6, display.scrollOffset)
        mouse {
            moveTo(cell(2, 1))
            scroll(1f)
        }
        // Scrolled, not reported, until the display is back at the bottom.
        assertEquals(3, display.scrollOffset)
        assertEquals("", sent.toString())
        mouse { scroll(1f) }
        assertEquals(0, display.scrollOffset)
        assertEquals("", sent.toString())
        mouse { scroll(1f) }
        assertEquals("\u001b[<65;3;2M", sent.toString())
        sent.setLength(0)
        mouse { click(cell(2, 1)) }
        assertEquals("\u001b[<0;3;2M\u001b[<0;3;2m", sent.toString())
    }

    @Test
    fun aPressKeepsItsOwnerUntilItsRelease() {
        show("${lines(100)}\u001b[?1000h\u001b[?1006h")
        // Pressed at the bottom, released scrolled back: the host gets the release.
        mouse {
            moveTo(cell(2, 1))
            press()
        }
        withKey(Key.ShiftLeft) { scroll(-1f) }
        assertEquals(3, display.scrollOffset)
        mouse { release() }
        assertEquals("\u001b[<0;3;2M\u001b[<0;3;2m", sent.toString())
        sent.setLength(0)
        // Pressed scrolled back, released at the bottom: the host gets neither.
        mouse {
            moveTo(cell(4, 1))
            press()
            scroll(1f)
        }
        assertEquals(0, display.scrollOffset)
        mouse { release() }
        assertEquals("", sent.toString())
    }

    @Test
    fun theAlternateScreenGetsTheMouseAfterScrollingBackOnTheMainScreen() {
        // The alternate screen has no scrollback to show, whatever the main screen's offset.
        show(lines(100))
        mouse { scroll(-1f) }
        assertEquals(3, display.scrollOffset)
        session.feed("\u001b[?1049h\u001b[?1000h\u001b[?1006h".toByteArray())
        composeRule.waitForIdle()
        sent.setLength(0)
        mouse { click(cell(2, 1)) }
        assertEquals("\u001b[<0;3;2M\u001b[<0;3;2m", sent.toString())
    }

    // --- Right click ---

    @Test
    fun rightClickShowsTheMenuAtTheClick() {
        show("hello world")
        mouse { rightClick(cell(1, 0)) }
        val menu = toolbar.menus.single()
        assertNull(menu.onCopyRequested)
        assertNotNull(menu.onPasteRequested)
        assertNotNull(menu.onSelectAllRequested)
        assertEquals(cell(1, 0).x, menu.rect.left, 0.01f)
        assertEquals(cell(1, 0).y, menu.rect.top, 0.01f)
    }

    @Test
    fun rightClickKeepsTheSelectionToCopy() {
        show("hello world")
        mouse { doubleClick(cell(1, 0)) }
        mouse { rightClick(cell(1, 0)) }
        val menu = toolbar.menus.single()
        composeRule.runOnIdle { menu.onCopyRequested!!() }
        assertEquals(listOf("hello"), copied)
    }

    @Test
    fun rightClickOnALinkSelectsItToCopy() {
        show("see https://a.example/x. z")

        mouse { rightClick(cell(10, 0)) }

        composeRule.runOnIdle { linkMenus.click("Copy") }
        assertEquals(listOf("https://a.example/x"), copied)
        assertFalse(linkMenus.isShowing)
        assertEquals(emptyList<FakeTextToolbar.Menu>(), toolbar.menus)
    }

    @Test
    fun theMenuOfAUrlOffersItsUrlOnce() {
        show("see https://a.example/x. z")

        mouse { rightClick(cell(10, 0)) }

        // Copy copies the URL.
        assertEquals(listOf("Open link", "Copy", "Paste", "Select all"), linkMenus.titles)
    }

    @Test
    fun theMenuOfAHyperlinkCopiesItsUrl() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain")

        mouse { rightClick(cell(1, 0)) }

        assertEquals(
            listOf("Open link", "Copy", "Copy URL", "Paste", "Select all"),
            linkMenus.titles,
        )
        composeRule.runOnIdle { linkMenus.click("Copy URL") }
        assertEquals(listOf("https://example.com/a"), copied)
        assertNull(display.selection)
    }

    @Test
    fun theMenuOfALinkOpensIt() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain")
        mouse { rightClick(cell(1, 0)) }
        assertEquals(emptyList<TerminalLinkClick>(), linkClicks)

        composeRule.runOnIdle { linkMenus.click("Open link") }

        assertEquals(
            listOf(
                TerminalLinkClick(
                    TerminalLink.Explicit("link", hyperlink("https://example.com/a", null))
                )
            ),
            linkClicks,
        )
        assertNull(display.selection)
    }

    @Test
    fun selectAllOfTheMenuOfALinkShowsTheMenuToCopyAll() {
        show("see https://a.example/x")
        mouse { rightClick(cell(10, 0)) }

        composeRule.runOnIdle { linkMenus.click("Select all") }

        assertFalse(linkMenus.isShowing)
        composeRule.runOnIdle { toolbar.menus.single().onCopyRequested!!() }
        assertEquals(listOf("see https://a.example/x"), copied)
    }

    @Test
    fun aClickHidesTheMenuOfALink() {
        show("see https://a.example/x")
        mouse { rightClick(cell(10, 0)) }
        assertTrue(linkMenus.isShowing)

        mouse { click(cell(1, 1)) }

        assertFalse(linkMenus.isShowing)
    }

    @Test
    fun rightClickOnALinkKeepsTheSelectionOfOtherText() {
        show("hello https://a.example/x")
        mouse { doubleClick(cell(1, 0)) }

        mouse { rightClick(cell(10, 0)) }

        // Copy copies the other text, so the URL has an item of its own.
        composeRule.runOnIdle { linkMenus.click("Copy URL") }
        assertEquals(listOf("https://a.example/x"), copied)
        mouse { rightClick(cell(10, 0)) }
        composeRule.runOnIdle { linkMenus.click("Copy") }
        assertEquals(listOf("https://a.example/x", "hello"), copied)
    }

    @Test
    fun rightClickOnAnotherLinkSelectsThatLink() {
        show("https://a.example\r\nhttps://b.example")
        mouse { rightClick(cell(10, 0)) }

        mouse { rightClick(cell(10, 1)) }

        composeRule.runOnIdle { linkMenus.click("Copy") }
        assertEquals(listOf("https://b.example"), copied)
    }

    @Test
    fun rightClickOnALinkSelectsItForTheMenuOfTheApp() {
        onContextClick = { contextClicks += it }
        show("see https://a.example/x")

        mouse { rightClick(cell(10, 0)) }

        assertEquals(0, linkMenus.shown)
        assertTrue(display.copySelection())
        assertEquals(listOf("https://a.example/x"), copied)
    }

    @Test
    fun theMenuOfTheAppCopiesTheUrlOfTheLink() {
        onContextClick = { contextClicks += it }
        show("\u001b]8;;mailto:a@example.com\u001b\\link\u001b]8;;\u001b\\ plain")

        mouse { rightClick(cell(1, 0)) }

        // The policy does not open mailto, but the user may copy it.
        val link = contextClicks.single().link!!
        assertEquals(TerminalLink.Explicit("link", hyperlink("mailto:a@example.com", null)), link)
        assertTrue(composeRule.runOnIdle { state.copyLink(link) })
        assertEquals(listOf("mailto:a@example.com"), copied)
    }

    @Test
    fun rightClickCallsOnContextClickInsteadOfTheMenu() {
        onContextClick = { contextClicks += it }
        show("hello world")
        mouse { doubleClick(cell(1, 0)) }
        mouse { rightClick(cell(2, 1)) }
        assertEquals(listOf(TerminalContextClick(cell(2, 1), null)), contextClicks)
        assertEquals(emptyList<FakeTextToolbar.Menu>(), toolbar.menus)
        // The selection stays for the app's menu to copy.
        assertNotNull(display.selection)
    }

    @Test
    fun onContextClickGetsThePositionInTheTerminal() {
        onContextClick = { contextClicks += it }
        composeRule.setContent {
            Terminal(
                display,
                Modifier.testTag(TERMINAL).padding(start = 10.dp, top = 20.dp).size(300.dp, 200.dp),
                onContextClick = onContextClick,
            )
        }
        composeRule.waitForIdle()
        val density = composeRule.density.density
        mouse { rightClick(Offset(15.dp.value * density, 30.dp.value * density)) }
        // Relative to the top left of the terminal, inside the padding.
        val position = contextClicks.single().position
        assertEquals(5f * density, position.x, 0.5f)
        assertEquals(10f * density, position.y, 0.5f)
    }

    @Test
    fun contextClicksWithTheSameValuesAreEqual() {
        val link = TerminalLink.Explicit("link", hyperlink("https://example.com/a", null))
        val first = TerminalContextClick(Offset(1f, 2f), link)
        val second = TerminalContextClick(Offset(1f, 2f), link)
        val other = TerminalContextClick(Offset(3f, 4f), link)
        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertEquals(
            "TerminalContextClick(position=${Offset(1f, 2f)}, link=$link)",
            first.toString(),
        )
        assertNotEquals(first, other)
        assertNotEquals(first, TerminalContextClick(Offset(1f, 2f), null))
    }

    // --- Links ---

    @Test
    fun aCtrlClickOnALinkCallsBack() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain")

        withKey(Key.CtrlLeft) { click(cell(1, 0)) }

        assertEquals(
            listOf(
                TerminalLinkClick(
                    TerminalLink.Explicit("link", hyperlink("https://example.com/a", null))
                )
            ),
            linkClicks,
        )
    }

    @Test
    fun aCtrlClickOnALinkDoesNotFocusTheTerminal() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b[?1004h")

        withKey(Key.CtrlLeft) { click(cell(1, 0)) }

        assertEquals("", sent.toString())
    }

    @Test
    fun aClickWithoutCtrlOnALinkDoesNotCallBack() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain")

        mouse { click(cell(1, 0)) }

        assertEquals(emptyList<TerminalLinkClick>(), linkClicks)
    }

    @Test
    fun aClickWithoutCtrlOnALinkFocusesTheTerminal() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b[?1004h")

        mouse { click(cell(1, 0)) }

        assertEquals("\u001b[I", sent.toString())
    }

    @Test
    fun aCtrlClickOffLinksFocusesTheTerminal() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain\u001b[?1004h")

        withKey(Key.CtrlLeft) { click(cell(7, 0)) }

        assertEquals("\u001b[I", sent.toString())
    }

    @Test
    fun aDragFromALinkSelectsInsteadOfClicking() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain")
        drag(cell(1, 0), cell(7, 0))
        assertEquals(emptyList<TerminalLinkClick>(), linkClicks)
        assertNotNull(display.selection)
    }

    @Test
    fun aCtrlDragFromALinkNeitherClicksNorSelects() {
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain")

        withKey(Key.CtrlLeft) {
            moveTo(cell(1, 0))
            press()
            moveTo(cell(7, 0))
            release()
        }

        assertEquals(emptyList<TerminalLinkClick>(), linkClicks)
        assertNull(display.selection)
    }

    @Test
    fun withoutOnLinkClickACtrlClickOnALinkFocusesTheTerminal() {
        onLinkClick = null
        show("\u001b]8;;https://example.com/a\u001b\\link\u001b[?1004h")

        withKey(Key.CtrlLeft) { click(cell(1, 0)) }

        assertEquals("\u001b[I", sent.toString())
    }

    @Test
    fun aCtrlClickOnALinkCallsBackWhileTheHostAsksForTheMouse() {
        show(
            "\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\\u001b[?1000h\u001b[?1006h"
        )

        withKey(Key.CtrlLeft) { click(cell(1, 0)) }

        assertEquals(
            listOf(
                TerminalLinkClick(
                    TerminalLink.Explicit("link", hyperlink("https://example.com/a", null))
                )
            ),
            linkClicks,
        )
    }

    @Test
    fun aCtrlClickOnALinkIsNotReportedWhileTheHostAsksForTheMouse() {
        show(
            "\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\\u001b[?1000h\u001b[?1006h"
        )

        withKey(Key.CtrlLeft) { click(cell(1, 0)) }

        assertEquals("", sent.toString())
    }

    @Test
    fun aCtrlDragFromALinkIsNotReportedWhileTheHostAsksForTheMouse() {
        show(
            "\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain" +
                "\u001b[?1002h\u001b[?1006h"
        )

        withKey(Key.CtrlLeft) {
            moveTo(cell(1, 0))
            press()
            moveTo(cell(7, 0))
            release()
        }

        assertEquals("", sent.toString())
        assertEquals(emptyList<TerminalLinkClick>(), linkClicks)
    }

    @Test
    fun theHostGetsClicksWithoutCtrlOnLinks() {
        show(
            "\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\\u001b[?1000h\u001b[?1006h"
        )

        mouse { click(cell(1, 0)) }

        assertEquals("\u001b[<0;2;1M\u001b[<0;2;1m", sent.toString())
    }

    @Test
    fun theHostGetsCtrlClicksOffLinks() {
        show(
            "\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\ plain" +
                "\u001b[?1000h\u001b[?1006h"
        )

        withKey(Key.CtrlLeft) { click(cell(7, 0)) }

        assertEquals("\u001b[<16;8;1M\u001b[<16;8;1m", sent.toString())
    }

    @Test
    fun aCtrlShiftClickOnALinkCallsBackWhileTheHostAsksForTheMouse() {
        show(
            "\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\\u001b[?1000h\u001b[?1006h"
        )

        withKeys(listOf(Key.CtrlLeft, Key.ShiftLeft)) { click(cell(1, 0)) }

        assertEquals("", sent.toString())
        assertEquals(
            listOf(
                TerminalLinkClick(
                    TerminalLink.Explicit("link", hyperlink("https://example.com/a", null))
                )
            ),
            linkClicks,
        )
    }

    @Test
    fun aShiftClickOnALinkDoesNotCallBackWhileTheHostAsksForTheMouse() {
        show(
            "\u001b]8;;https://example.com/a\u001b\\link\u001b]8;;\u001b\\\u001b[?1000h\u001b[?1006h"
        )

        withKey(Key.ShiftLeft) { click(cell(1, 0)) }

        assertEquals("", sent.toString())
        assertEquals(emptyList<TerminalLinkClick>(), linkClicks)
    }

    private companion object {
        const val TERMINAL = "terminal"

        /** Longer than the fingers of a pan may rest before they are lifted and still fling. */
        const val REST_MILLIS = 100L
    }
}
