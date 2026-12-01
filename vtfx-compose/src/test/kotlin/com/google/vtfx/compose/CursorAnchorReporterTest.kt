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

import android.app.Activity
import android.graphics.Matrix
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.session.TerminalSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Checks that `CursorAnchorReporter` sends `CursorAnchorInfo` when the view moves on the screen
 * while the IME monitors, and stops when monitoring stops or the view is detached
 * (docs/design/ime-contract.md section 7).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [SDK], shadows = [RecordingInputMethodManager::class])
class CursorAnchorReporterTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup()
    private val container = FrameLayout(activity.get())
    private val view = TerminalInputView(activity.get())
    private val session = TerminalSession({})
    private val display = TerminalDisplay(session)

    @Before
    fun setUp() {
        RecordingInputMethodManager.cursorAnchors.clear()
        RecordingInputMethodManager.selections.clear()
        RecordingInputMethodManager.restarts = 0
        view.metrics = CellMetrics(width = 10f, height = 20f, baseline = 15f)
        container.addView(view, FrameLayout.LayoutParams(100, 100))
        activity.get().setContentView(container)
        view.layout(0, 0, 100, 100)
        view.bind(display)
        assertTrue(view.isAttachedToWindow)
    }

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
    }

    private fun screenLocation(): Pair<Int, Int> {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return location[0] to location[1]
    }

    private fun moveBy(dx: Int, dy: Int) {
        view.offsetLeftAndRight(dx)
        view.offsetTopAndBottom(dy)
    }

    private fun connect(): InputConnection =
        checkNotNull(view.onCreateInputConnection(EditorInfo()))

    @Test
    fun movingTheViewWhileMonitoringSendsCursorAnchorInfoWithTheNewLocation() {
        val (x0, y0) = screenLocation()
        val input = connect()
        input.requestCursorUpdates(
            InputConnection.CURSOR_UPDATE_IMMEDIATE or InputConnection.CURSOR_UPDATE_MONITOR
        )
        assertEquals(1, RecordingInputMethodManager.cursorAnchors.size)
        assertEquals(
            Matrix().apply { setTranslate(x0.toFloat(), y0.toFloat()) },
            RecordingInputMethodManager.cursorAnchors.single().matrix,
        )
        RecordingInputMethodManager.cursorAnchors.clear()

        moveBy(40, 25)
        assertEquals(x0 + 40 to y0 + 25, screenLocation())
        view.viewTreeObserver.dispatchOnPreDraw()

        assertEquals(1, RecordingInputMethodManager.cursorAnchors.size)
        assertEquals(
            Matrix().apply { setTranslate((x0 + 40).toFloat(), (y0 + 25).toFloat()) },
            RecordingInputMethodManager.cursorAnchors.single().matrix,
        )
        RecordingInputMethodManager.cursorAnchors.clear()

        moveBy(15, -10)
        view.viewTreeObserver.dispatchOnPreDraw()

        assertEquals(1, RecordingInputMethodManager.cursorAnchors.size)
        assertEquals(
            Matrix().apply { setTranslate((x0 + 55).toFloat(), (y0 + 15).toFloat()) },
            RecordingInputMethodManager.cursorAnchors.single().matrix,
        )
    }

    @Test
    fun noMoveWhileMonitoringSendsNoCursorAnchorInfo() {
        val input = connect()
        input.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)

        view.viewTreeObserver.dispatchOnPreDraw()
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)

        // After reporting a move, staying at the new location sends nothing.
        moveBy(20, 30)
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(1, RecordingInputMethodManager.cursorAnchors.size)
        RecordingInputMethodManager.cursorAnchors.clear()

        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)
    }

    @Test
    fun movingTheViewAfterMonitoringStopsSendsNothing() {
        val input = connect()
        input.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)
        moveBy(10, 10)
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(1, RecordingInputMethodManager.cursorAnchors.size)
        RecordingInputMethodManager.cursorAnchors.clear()

        // Stopping with mode 0.
        input.requestCursorUpdates(0)
        moveBy(20, 20)
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)

        // Re-enabling monitoring, then stopping via IMMEDIATE without MONITOR.
        input.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)
        input.requestCursorUpdates(InputConnection.CURSOR_UPDATE_IMMEDIATE)
        assertEquals(1, RecordingInputMethodManager.cursorAnchors.size)
        RecordingInputMethodManager.cursorAnchors.clear()

        moveBy(30, 30)
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)

        // Re-enabling monitoring, then stopping via closeConnection.
        input.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)
        input.closeConnection()
        moveBy(40, 40)
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)
    }

    @Test
    fun movingTheViewAfterDetachSendsNothing() {
        val input = connect()
        input.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)
        val tree = view.viewTreeObserver
        moveBy(10, 10)
        tree.dispatchOnPreDraw()
        assertEquals(1, RecordingInputMethodManager.cursorAnchors.size)
        RecordingInputMethodManager.cursorAnchors.clear()

        (view.parent as ViewGroup).removeView(view)
        moveBy(30, 40)
        if (tree.isAlive) tree.dispatchOnPreDraw()
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)

        // Reattaching without a new monitor request does not resume watching.
        container.addView(view)
        view.layout(0, 0, 100, 100)
        moveBy(50, 60)
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)
    }

    @Test
    fun monitorRequestWhileDetachedDoesNotWatchAfterReattach() {
        // The IME's request can arrive after the view left the window and before the input
        // method manager closes the connection.
        val input = connect()
        (view.parent as ViewGroup).removeView(view)
        input.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)

        container.addView(view)
        view.layout(0, 0, 100, 100)
        moveBy(10, 20)
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)

        input.closeConnection()
        moveBy(30, 40)
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)
    }

    @Test
    fun recreatingTheInputConnectionStopsThePreviousReporter() {
        val first = connect()
        first.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)
        val second = connect()
        second.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)
        RecordingInputMethodManager.cursorAnchors.clear()

        moveBy(25, 35)
        view.viewTreeObserver.dispatchOnPreDraw()

        assertEquals(1, RecordingInputMethodManager.cursorAnchors.size)
    }

    @Test
    fun editorChangeAfterMoveDoesNotSendADuplicateOnPreDraw() {
        val (x0, y0) = screenLocation()
        val input = connect()
        input.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)

        moveBy(30, 15)
        input.setComposingText("か", 1)
        assertEquals(1, RecordingInputMethodManager.cursorAnchors.size)
        assertEquals(
            Matrix().apply { setTranslate((x0 + 30).toFloat(), (y0 + 15).toFloat()) },
            RecordingInputMethodManager.cursorAnchors.single().matrix,
        )
        RecordingInputMethodManager.cursorAnchors.clear()

        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)
    }

    @Test
    fun unbindingTheViewStopsWatching() {
        val input = connect()
        input.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)
        view.bind(null)

        moveBy(20, 20)
        view.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(0, RecordingInputMethodManager.cursorAnchors.size)
    }
}
