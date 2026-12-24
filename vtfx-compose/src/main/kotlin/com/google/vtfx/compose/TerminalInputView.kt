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

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.session.TerminalSession

/**
 * The view that the IME connects to. It draws nothing; the [Terminal] composable lays it out behind
 * the grid with the same bounds, so that its coordinates are the grid's.
 *
 * A view is used instead of Compose's `PlatformTextInputModifierNode`, because Compose wraps the
 * `InputConnection` in a wrapper that does not forward `replaceText`. Its default implementation
 * selects the range and commits, which cannot reject a range outside the edit buffer as
 * docs/design/ime-contract.md section 6.1 requires (docs/decisions/0082).
 */
@SuppressLint("ViewConstructor")
internal class TerminalInputView(context: Context) : View(context), InputHost, KeyboardHost {
    private val inputMethodManager = context.getSystemService(InputMethodManager::class.java)
    private var display: TerminalDisplay? = null
    private val session: TerminalSession?
        get() = display?.session

    private var reporter: CursorAnchorReporter? = null

    /** The connection last made for the bound session, or null. */
    private var connection: TerminalInputConnection? = null

    /**
     * Handles hardware keys and keeps any pending dead-key accent for this terminal
     * (docs/decisions/0104).
     */
    private var keyHandler = KeyEventHandler()

    /** Whether the window has the focus, as last dispatched to this view. */
    private var windowFocused = false

    /** The session last told that it has the focus, so that each change is told once. */
    private var focusedSession: TerminalSession? = null

    /** The grid in this view's coordinates, set after layout. */
    var metrics: CellMetrics? = null

    /**
     * Called with whether this view gets the input, that is, whether both it and its window have
     * the focus, each time either changes.
     */
    var onFocusChange: (Boolean) -> Unit = {}

    /**
     * Called with each key event dispatched to this view before the IME sees it; returns whether
     * the app consumed it (docs/decisions/0085).
     */
    var onPreImeKeyEvent: (KeyEvent) -> Boolean = { false }

    /**
     * Whether Ctrl+Space and Ctrl+Shift+Space go to the IME, for it to switch its language, instead
     * of to the session before the IME (docs/decisions/0115).
     */
    var passCtrlSpaceToIme: Boolean = false

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        // Out of touch mode, the platform would draw its default focus highlight over this view,
        // which has no focused state. The grid's opaque background covers it today, but not a
        // translucent one, and the terminal's cursor already shows where the focus is.
        defaultFocusHighlightEnabled = false
        // The rows over this view expose the text to accessibility services (docs/decisions/0085).
        // This view only connects the IME; exposed, it would cover the rows and take a screen
        // reader's touches.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(display: TerminalDisplay?) {
        if (display === this.display) return
        // Drop any pending dead-key accent, and isolate any stale InputConnection for the previous
        // session from this view's new handler (docs/decisions/0104).
        keyHandler = KeyEventHandler()
        this.display?.let {
            if (it.inputHost === this) it.inputHost = null
            if (it.keyboardHost === this) it.keyboardHost = null
        }
        this.display = display
        display?.keyboardHost = this
        // The connection edits the previous session until the IME restarts.
        connection = null
        reporter?.stop()
        reporter = null
        if (display != null && hasFocus()) display.inputHost = this
        updateSessionFocus()
        inputMethodManager.restartInput(this)
    }

    /**
     * Tells the sessions and [onFocusChange] about a change of the view's or the window's focus.
     */
    private fun updateFocus() {
        updateSessionFocus()
        onFocusChange(isFocused && windowFocused)
    }

    /**
     * Tells the sessions about a change of the one that gets the input: the bound session, while
     * this view and its window have the focus. The other session, when the view is bound to
     * another, loses it (docs/design/ime-contract.md section 5.1, mode 1004).
     */
    private fun updateSessionFocus() {
        val focused = session?.takeIf { isFocused && windowFocused }
        val previous = focusedSession
        if (focused === previous) return
        focusedSession = focused
        previous?.onFocusChanged(false)
        focused?.onFocusChanged(true)
    }

    /** Focuses this view and shows the software keyboard. */
    override fun showKeyboard() {
        requestFocus()
        inputMethodManager.showSoftInput(this, 0)
    }

    /**
     * Hides the software keyboard if it shows for this view, and keeps the focus, so that the
     * hardware keys still come here. Without the focus, the keyboard in the window is another
     * view's, and stays.
     */
    override fun hideKeyboard() {
        if (isFocused) inputMethodManager.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onCheckIsTextEditor(): Boolean = session != null

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val display = display ?: return null
        val session = display.session
        val directInput = session.directInput
        session.edit { TerminalInputConnection.configure(outAttrs, it, directInput) }
        reporter?.stop()
        val anchor =
            CursorAnchorReporter(this, session, { metrics }) { GridZoom(display.zoom, display.pan) }
        reporter = anchor
        display.inputHost = this
        return TerminalInputConnection(
                view = this,
                session = session,
                cursorAnchor = anchor,
                keyHandler = keyHandler,
                onPaste = { session.pasteFromClipboard() },
                onEditorChanged = {
                    anchor.onEditorChanged()
                    display.notifyEditorChanged()
                },
            )
            .also { connection = it }
    }

    /**
     * Hardware keys before the IME: the window dispatches them here first, while this view has the
     * focus, then to the IME, then to [onKeyDown] and [onKeyUp]. A key consumed here reaches
     * neither the IME nor the session.
     *
     * After the app's [onPreImeKeyEvent], a key that the session gets with Alt goes to the session
     * here, so that the IME cannot take it for a shortcut of its own, as Gboard takes Alt+V for its
     * clipboard (docs/decisions/0106), and so does a key that it gets with Ctrl while the IME does
     * not compose, as Gboard takes Ctrl+Space to switch its language (docs/decisions/0115), unless
     * [passCtrlSpaceToIme] leaves Ctrl+Space and Ctrl+Shift+Space to the IME. The auto-repeats of a
     * character key follow its press here, since Gboard drops them (docs/decisions/0111).
     */
    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean {
        if (onPreImeKeyEvent(event)) {
            if (
                event.action == KeyEvent.ACTION_DOWN &&
                    !KeyEventHandler.isModifierKey(event.keyCode)
            ) {
                keyHandler.reset()
            }
            return true
        }
        // Before the Alt chords, so that their presses forget the held key too; it never has Alt.
        if (handleRepeat(event)) return true
        if (KeyEventHandler.sendsAlt(event) && handleKey(event)) return true
        if (sendsCtrlBeforeIme(event) && handleKey(event)) return true
        return super.dispatchKeyEventPreIme(event)
    }

    private fun sendsCtrlBeforeIme(event: KeyEvent): Boolean {
        val display = display ?: return false
        return keyHandler.sendsCtrlBeforeIme(display.session, event, passCtrlSpaceToIme)
    }

    /** Hardware keys that the IME did not consume (docs/design/ime-contract.md section 6.3). */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        handleKey(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        handleKey(event) || super.onKeyUp(keyCode, event)

    private fun handleKey(event: KeyEvent): Boolean {
        val display = display ?: return false
        val handled = keyHandler.handle(display.session, event)
        if (handled) display.notifyEditorChanged()
        return handled
    }

    private fun handleRepeat(event: KeyEvent): Boolean {
        val display = display ?: return false
        val handled = keyHandler.handleRepeatBeforeIme(display.session, event)
        if (handled) display.notifyEditorChanged()
        return handled
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (gainFocus) display?.inputHost = this else keyHandler.reset()
        updateFocus()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        windowFocused = hasWindowFocus
        if (!hasWindowFocus) keyHandler.reset()
        updateFocus()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        windowFocused = hasWindowFocus()
        updateFocus()
    }

    /**
     * Leaving the window takes the session's focus away, but keeps the view bound: Compose may move
     * the view to another place in the window without binding it again, and unbinds it itself when
     * it leaves the composition.
     */
    override fun onDetachedFromWindow() {
        reporter?.stop()
        windowFocused = false
        keyHandler.reset()
        updateFocus()
        super.onDetachedFromWindow()
    }

    // --- InputHost ---

    override fun restartInput() {
        inputMethodManager.restartInput(this)
    }

    override fun onScreenChanged() {
        reporter?.onEditorChanged()
    }

    override fun onEditorChangedOutsideIme() {
        connection?.onEditorChangedOutsideIme()
    }
}
