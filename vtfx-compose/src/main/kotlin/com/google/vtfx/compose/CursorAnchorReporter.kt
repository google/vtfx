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

import android.graphics.Matrix
import android.view.View
import android.view.ViewTreeObserver
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.geometry.Offset
import com.google.vtfx.core.AmbiguousWidth
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.input.ImeEditor
import com.google.vtfx.session.TerminalSession

/**
 * The position of the terminal's grid in the view: the offset of the grid's top left corner, in
 * view coordinates, and the cell size.
 */
internal class GridGeometry(
    val left: Float,
    val top: Float,
    val metrics: CellMetrics,
    val columns: Int,
    val rows: Int,
)

/**
 * Sends `CursorAnchorInfo` to the IME, so that it can place its candidate window at the composing
 * text (docs/design/ime-contract.md section 7).
 *
 * Called on the main thread.
 */
internal class CursorAnchorReporter(
    private val view: View,
    private val session: TerminalSession,
    /** Returns the size of the cells of [view], or null if not laid out. */
    private val metrics: () -> CellMetrics?,
    /** Returns how the display magnifies the grid of [view] (docs/decisions/0100). */
    private val zoom: () -> GridZoom,
) {
    private val inputMethodManager = view.context.getSystemService(InputMethodManager::class.java)
    private val location = IntArray(2)
    private var monitoring = false
    private var observedTree: ViewTreeObserver? = null
    private var lastScreenX = 0
    private var lastScreenY = 0

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        view.getLocationOnScreen(location)
        if (location[0] != lastScreenX || location[1] != lastScreenY) send()
        true
    }

    fun request(mode: Int) {
        monitoring = mode and InputConnection.CURSOR_UPDATE_MONITOR != 0
        if (monitoring) startWatching() else stopWatching()
        if (mode and InputConnection.CURSOR_UPDATE_IMMEDIATE != 0) send()
    }

    /** Stops monitoring and removes the pre-draw listener. */
    fun stop() {
        monitoring = false
        stopWatching()
    }

    /** Called when the composing text or the terminal cursor changed. */
    fun onEditorChanged() {
        if (monitoring) send()
    }

    private fun startWatching() {
        // Detached, the view has a floating observer, which dies when the view attaches and merges
        // it into the window's, so the listener could no longer be removed. The request arrived
        // before the input method manager closed the connection; the IME asks the next one again.
        // Watching only while attached keeps observedTree alive: onDetachedFromWindow() stops.
        if (observedTree != null || !view.isAttachedToWindow) return
        view.getLocationOnScreen(location)
        lastScreenX = location[0]
        lastScreenY = location[1]
        val tree = view.viewTreeObserver
        tree.addOnPreDrawListener(preDrawListener)
        observedTree = tree
    }

    private fun stopWatching() {
        val tree = observedTree ?: return
        observedTree = null
        tree.removeOnPreDrawListener(preDrawListener)
    }

    private fun send() {
        val info = build() ?: return
        lastScreenX = location[0]
        lastScreenY = location[1]
        inputMethodManager.updateCursorAnchorInfo(view, info)
    }

    private fun build(): CursorAnchorInfo? {
        val cellMetrics = metrics() ?: return null
        val grid =
            GridGeometry(
                0f,
                0f,
                cellMetrics,
                (view.width / cellMetrics.width).toInt(),
                (view.height / cellMetrics.height).toInt(),
            )
        val cursor = session.cursorPosition()
        // Character bounds are in view coordinates; the matrix maps them to the screen.
        view.getLocationOnScreen(location)
        return session.edit { editor ->
            cursorAnchorInfo(
                editor,
                session.ambiguousWidth,
                grid,
                cursor,
                location[0].toFloat(),
                location[1].toFloat(),
                zoom(),
            )
        }
    }
}

/** How the display magnifies the grid: [zoom] times, from the point [pan] of the grid. */
internal class GridZoom(val zoom: Float, val pan: Offset) {
    /** Whether the display shows any of the rectangle from [left], [top] to [right], [bottom]. */
    fun shows(left: Float, top: Float, right: Float, bottom: Float, grid: GridGeometry): Boolean {
        val width = grid.columns * grid.metrics.width / zoom
        val height = grid.rows * grid.metrics.height / zoom
        val x = pan.x + grid.left
        val y = pan.y + grid.top
        return right > x && left < x + width && bottom > y && top < y + height
    }

    companion object {
        val None = GridZoom(1f, Offset.Zero)
    }
}

/**
 * Returns where the composing text and the insertion point of [editor] are drawn: on [grid], from
 * the terminal [cursor] (column, row), wrapped as the display wraps it. The bounds are in view
 * coordinates of the grid, and the matrix maps them through the display's [zoom] and translates
 * them by the view's position on the screen, ([screenLeft], [screenTop]). Bounds that the zoomed
 * display does not show are flagged as invisible.
 */
internal fun cursorAnchorInfo(
    editor: ImeEditor,
    ambiguousWidth: AmbiguousWidth,
    grid: GridGeometry,
    cursor: Pair<Int, Int>,
    screenLeft: Float,
    screenTop: Float,
    zoom: GridZoom,
): CursorAnchorInfo {
    val metrics = grid.metrics
    fun flags(left: Float, top: Float, right: Float, bottom: Float): Int =
        if (zoom.shows(left, top, right, bottom, grid)) CursorAnchorInfo.FLAG_HAS_VISIBLE_REGION
        else CursorAnchorInfo.FLAG_HAS_INVISIBLE_REGION
    val composing = editor.composing.text
    val layout =
        ComposingLayout(
            composing,
            cursor.first,
            cursor.second,
            grid.columns,
            grid.rows,
            ambiguousWidth,
        )
    val builder = CursorAnchorInfo.Builder().setSelectionRange(editor.cursor, editor.cursor)
    if (composing.isNotEmpty()) {
        val start = editor.composingStart
        builder.setComposingText(start, composing)
        for (cell in layout.cells) {
            val left = grid.left + cell.column * metrics.width
            val top = grid.top + cell.row * metrics.height
            val right = left + cell.width * metrics.width
            for (index in cell.start until cell.end) {
                builder.addCharacterBounds(
                    start + index,
                    left,
                    top,
                    right,
                    top + metrics.height,
                    flags(left, top, right, top + metrics.height),
                )
            }
        }
    }
    val x = grid.left + layout.endColumn * metrics.width
    val top = grid.top + layout.endRow * metrics.height
    builder.setInsertionMarkerLocation(
        x,
        top,
        top + metrics.baseline,
        top + metrics.height,
        flags(x, top, x + 1, top + metrics.height),
    )
    builder.setMatrix(
        Matrix().apply {
            // Magnified about the grid's top left corner, from the point pan of the grid.
            setTranslate(screenLeft + grid.left, screenTop + grid.top)
            preScale(zoom.zoom, zoom.zoom)
            preTranslate(-grid.left - zoom.pan.x, -grid.top - zoom.pan.y)
        }
    )
    return builder.build()
}
