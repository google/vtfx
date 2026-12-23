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

import android.content.Context
import android.util.Log
import android.view.ContextThemeWrapper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.magnifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import com.google.vtfx.core.Hyperlink
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.core.LinkFinder
import com.google.vtfx.core.LinkPattern
import com.google.vtfx.core.TerminalLimits
import com.google.vtfx.core.TerminalSnapshot
import com.google.vtfx.session.TerminalSession
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

// The touch input follows docs/decisions/0085, and the links and the keys docs/decisions/0087.
/**
 * Displays [session] and sends the user's input to it.
 *
 * The number of columns and rows follows the size of this composable, inside the padding of
 * [style][TerminalStyle.padding]; the session reports them through
 * [com.google.vtfx.session.TerminalSessionListener.onResize] when the composable is first laid out,
 * even if they are the session's size, and then when they change. A tap focuses the terminal and
 * shows the keyboard (unless the host gets it as a click, as below). A pinch zooms into a part of
 * the terminal without changing its columns and rows, so the host is not told; [TerminalState.zoom]
 * of [state] tells the zoom. How scrolling and moving the view work may change in a minor version:
 * a vertical swipe scrolls through the scrollback (or, when the host asks for them, sends mouse
 * wheel events or arrow keys), going on after a flick until a touch stops it; while zoomed in, one
 * finger moves the zoomed part before it scrolls, and typing brings the cursor into view.
 *
 * When the user opens a link, the terminal calls [onLinkClick], which then neither focuses the
 * terminal nor shows the keyboard. The terminal decides which gestures open a link, so that links
 * open the same way in every app, and they may change in a minor version: a tap or a mouse click
 * with Ctrl held, and the menu of a long press or a right click on the link, while a tap or a click
 * without Ctrl acts as one elsewhere. When the host asks for mouse reports, it gets the taps and
 * the clicks, except those that still open a link then, such as a click with Ctrl. A tap or a click
 * that the host gets focuses the terminal but leaves the software keyboard as it is, shown or
 * hidden, so that taps on the host's panes and buttons do not bring the keyboard up over the
 * terminal; the app shows it with [TerminalState.showKeyboard], as from a button of its own. Links
 * include OSC 8 hyperlinks ([TerminalLink.Explicit]) and the text that [linkPatterns] match
 * ([TerminalLink.Matched]), which the terminal marks as links; where they overlap, the hyperlink
 * wins, and so does the earlier pattern of two. A match over concealed text (SGR 8) is not a link.
 * The URL of any link may differ from what the user sees: an OSC 8 hyperlink's text and URL come
 * from the host apart, and text in the background's color or out of view can be part of a match.
 * Show the URL to the user, and call [TerminalSession.openUrl] only when they confirm. Without
 * [onLinkClick], links are not clickable, and [linkPatterns] are not matched.
 *
 * Hardware keys go to the focused terminal. An app takes keys for its own shortcuts, such as
 * Ctrl+Shift+C and Ctrl+Shift+V for copy and paste, with [onPreImeKeyEvent], which sees them before
 * the IME. `Modifier.onPreviewKeyEvent` on an ancestor of this composable is not enough: it sees
 * only the keys that the IME passes on, and an IME such as Gboard takes the keys of a physical
 * keyboard and sends them itself.
 *
 * The terminal lets the user select text with touch and shows a menu for it. How touch selection
 * works may change in a minor version: a long press selects the link under it, or else the word, a
 * drag after it going on by words, and shows a menu to copy, paste, and select all, and handles
 * that move the ends of the selection by cells; while the finger selects, the platform's loupe
 * shows the text under it. The menu on a link also opens the link, by calling [onLinkClick], and
 * copies its URL; the string resource `vtfx_open_link` names the item that opens it, in English
 * unless the app defines the resource itself. The app reads and changes the selection through
 * [state], for its own Copy command or shortcut, and searches the text through it, for its own
 * search field.
 *
 * With a mouse, the secondary button calls [onContextClick], or shows a menu. When the host asks
 * for mouse reports, it gets the buttons, the wheel, and the motion that it asked for. How the
 * other mouse gestures work, and when the terminal keeps pointer input from the host, may change in
 * a minor version: the primary button selects (a drag selects the text it goes over, a double click
 * a word, and a triple click a line, a drag after either going on by words or lines, and
 * Shift+click extends the selection by the unit that made it), a click without a drag is a tap, and
 * the wheel scrolls as a swipe does. When the host asks for mouse reports, holding Shift leaves the
 * mouse to the terminal, as in xterm; while the display shows the scrollback, the mouse and touches
 * are the terminal's too, as a report could not tell its rows from the screen's, until the display
 * is back at the bottom.
 *
 * @param session The session to display, which may outlive this composable.
 * @param modifier The modifier to apply to the terminal. Its size sets the number of columns and
 *   rows. Where the constraints leave the size free, the terminal takes 80 columns and 24 rows, or
 *   as much of that as the constraints allow; give it a size, such as with `fillMaxSize` or
 *   `weight`, to fill the space instead. Laid out with no width or height, it leaves the session's
 *   size as it was. A `focusRequester` here lets the app focus the terminal, which then gets the
 *   hardware keys; a tap that the host does not get also shows the software keyboard, and so does
 *   [TerminalState.showKeyboard].
 * @param state The selection, the search, the scroll position, the zoom, and the software keyboard,
 *   which the app can read and change. By default, a state that the app cannot reach.
 * @param style The appearance of the terminal.
 * @param linkPatterns The text to show as links, besides OSC 8 hyperlinks, in order of priority. By
 *   default, the URLs in the text. The patterns run on the main thread when the display changes,
 *   without a bound on their work; see [LinkPattern] for the patterns to give.
 * @param onLinkClick Called on the main thread with the link that the user opened. Show its URL,
 *   and open it only when the user confirms. Null to make links not clickable.
 * @param onContextClick Called on the main thread when the user clicks the secondary mouse button
 *   and the host does not get the click, with a [TerminalContextClick] holding the position of the
 *   click in pixels from the top left of this composable (within the padding that [modifier] may
 *   add) and the link there, if any, for the app's own menu; it can offer Copy while
 *   [TerminalState.hasSelection] of [state] is true. Null to show the menu of the long press at the
 *   click.
 * @param onPreImeKeyEvent Called on the main thread with each hardware key event while the terminal
 *   has the focus, before the IME and the session see it: presses, repeated presses, and releases.
 *   Return true to consume the event, which then reaches neither the IME nor the session, and
 *   consume a key's release with its press. Return false for the keys the app does not use,
 *   including system keys such as Back. A key held with Alt that the app does not consume goes to
 *   the session without passing through the IME, so that the IME cannot take it for a shortcut of
 *   its own, and so does a key held with Ctrl while the IME has no composing text, except as
 *   [passCtrlSpaceToIme] says. Keys from a software keyboard and keys sent with
 *   [TerminalSession.sendKey] do not pass through it. Null to pass all hardware key events on
 *   without intercepting them.
 * @param passCtrlSpaceToIme Whether Ctrl+Space and Ctrl+Shift+Space of a hardware keyboard go to
 *   the IME, which may switch its language with them, as Gboard does, instead of to the session.
 *   False by default: like other keys held with Ctrl, they go to the session without passing
 *   through the IME while it has no composing text, so that Ctrl+Space reaches the host as NUL.
 *   When true, they go through the IME as keys without Ctrl do, and reach the session only if the
 *   IME passes them on.
 */
@Composable
public fun Terminal(
    session: TerminalSession,
    modifier: Modifier = Modifier,
    state: TerminalState = rememberTerminalState(),
    style: TerminalStyle = TerminalStyle(),
    linkPatterns: List<LinkPattern> = listOf(LinkPattern.Urls),
    onLinkClick: ((TerminalLinkClick) -> Unit)? = null,
    onContextClick: ((TerminalContextClick) -> Unit)? = null,
    onPreImeKeyEvent: ((KeyEvent) -> Boolean)? = null,
    passCtrlSpaceToIme: Boolean = false,
) {
    val display = remember(session) { TerminalDisplay(session) }
    Terminal(
        display,
        modifier,
        state,
        style,
        linkPatterns,
        onLinkClick,
        onContextClick,
        onPreImeKeyEvent,
        passCtrlSpaceToIme,
    )
}

/** Displays [display]'s session; [Terminal] with the display state given, for tests. */
@Composable
internal fun Terminal(
    display: TerminalDisplay,
    modifier: Modifier = Modifier,
    state: TerminalState = rememberTerminalState(),
    style: TerminalStyle = TerminalStyle(),
    linkPatterns: List<LinkPattern> = listOf(LinkPattern.Urls),
    onLinkClick: ((TerminalLinkClick) -> Unit)? = null,
    onContextClick: ((TerminalContextClick) -> Unit)? = null,
    onPreImeKeyEvent: ((KeyEvent) -> Boolean)? = null,
    passCtrlSpaceToIme: Boolean = false,
) {
    val session = display.session
    DisposableEffect(display) {
        display.attach()
        onDispose { display.detach() }
    }
    DisposableEffect(state, display) {
        state.attach(display)
        onDispose { state.detach(display) }
    }
    val density = LocalDensity.current
    val loupeCornerRadius = rememberTextLoupeCornerRadius()
    val rendering = rememberTerminalRendering(style)
    val metrics = rendering.metrics
    val renderer = rendering.renderer
    // Per display: each session numbers its images from 1, so another session's bitmaps would show
    // in place of this one's images (docs/decisions/0080).
    val images = remember(display) { ImageBitmaps() }
    var focused by remember { mutableStateOf(false) }
    var inputView by remember { mutableStateOf<TerminalInputView?>(null) }
    val toolbar = LocalTextToolbar.current
    val linkMenu = remember(display) { LinkMenu() }
    DisposableEffect(linkMenu) { onDispose { linkMenu.hide() } }
    val hideMenu = {
        toolbar.hide()
        linkMenu.hide()
    }
    // The cursor blinks while focused, if the effective cursor style blinks (the session's default
    // or the host's DECSCUSR / mode 12).
    var cursorOn by remember { mutableStateOf(true) }
    // Derived, so that a screen update recomposes only when the blinking changes.
    val blinking by
        remember(display) {
            derivedStateOf {
                focused && display.observeVersion().let { session.modes().cursorBlinking }
            }
        }
    // The menu points at the text that it was shown for: when the display zooms, moves, or scrolls,
    // it would point elsewhere, so it goes, as TextView hides its menu while it scrolls
    // (docs/decisions/0100). Collected rather than read in the composition, so that a pinch does
    // not recompose the terminal.
    LaunchedEffect(display, toolbar, linkMenu) {
        snapshotFlow { Triple(display.zoom, display.pan, display.scrollOffset) }
            .drop(1)
            .collectLatest { hideMenu() }
    }
    LaunchedEffect(blinking) {
        cursorOn = true
        if (!blinking) return@LaunchedEffect
        // The user's input shows the cursor and starts its phase again, so that it stays on while
        // the user types, also when the host does not echo; so does output that moves the cursor,
        // as in xterm.js. Output that leaves the cursor where it was, such as a redraw that
        // returns it, does not (docs/decisions/0085). Collected rather than read in the
        // composition, so that typing and output do not recompose the terminal.
        snapshotFlow {
            display.observeVersion().let {
                Pair(display.observeEditorVersion(), session.cursorPosition())
            }
        }
            .collectLatest {
                cursorOn = true
                while (true) {
                    delay(CURSOR_BLINK_MILLIS)
                    cursorOn = !cursorOn
                }
            }
    }
    var gridOrigin by remember { mutableStateOf(Offset.Zero) }
    // The rows that fit, for the accessibility nodes; the session's size follows with a delay.
    var gridRows by remember { mutableIntStateOf(0) }
    val displayText = remember(display) { DisplayText(display) }
    val linkFinder = remember(linkPatterns) { LinkFinder(linkPatterns) }
    // The gesture detector outlives recompositions, so it reads the latest values.
    val currentOnLinkClick by rememberUpdatedState(onLinkClick)
    val currentLinkFinder by rememberUpdatedState(linkFinder)
    val currentOnPreImeKeyEvent by rememberUpdatedState(onPreImeKeyEvent)
    val currentOnContextClick by rememberUpdatedState(onContextClick)
    val currentHaptics by rememberUpdatedState(LocalHapticFeedback.current)
    // The terminal's position in the root, where the mouse's positions start.
    var origin by remember { mutableStateOf(Offset.Zero) }
    // The pointer icon: a hand over a link that a click would open, the arrow while the host gets
    // the mouse.
    var hoverIcon by remember { mutableStateOf(PointerIcon.Text) }
    // A tap, on the grid or in the padding, or a click drops the selection (docs/decisions/0085).
    val onTap: () -> Unit = {
        display.selection = null
        hideMenu()
        inputView?.showKeyboard()
    }
    // A tap or a click that the host gets focuses the terminal, for the hardware keys, but leaves
    // the software keyboard as it is: in a program that asks for the mouse, such as tmux with its
    // mouse on, taps go to its panes and buttons, and the keyboard would come up over the screen at
    // each of them. The app shows it with TerminalState.showKeyboard (docs/decisions/0085).
    val onReportedTap: () -> Unit = {
        display.selection = null
        hideMenu()
        inputView?.requestFocus()
    }
    // The link at a cell of the display, if links are clickable.
    val clickableLinkAt = { snapshot: TerminalSnapshot, cell: Cell ->
        if (currentOnLinkClick == null) null else linkAt(snapshot, cell, currentLinkFinder)
    }
    val onLinkTap: (TerminalLink) -> Unit = { link ->
        hideMenu()
        currentOnLinkClick?.invoke(TerminalLinkClick(link))
    }

    // Shares the snapshot taken in the outer background fill with the grid's Canvas in the same
    // draw pass so padding and grid always draw from one consistent snapshot (docs/decisions/0114).
    val frame = remember(display) { FrameSnapshot() }
    val layoutDirection = LocalLayoutDirection.current
    // The menu of a selection with handles covers the row at a position of the grid and the
    // handles below it, so that the menu, placed below when there is no room above, does not cover
    // the handles, as TextView places it.
    // The position is in pixels of the grid, which the zoom magnifies on the display.
    val handlesMenuRect = { position: Offset ->
        val top = floor(position.y / metrics.height) * metrics.height
        val height = metrics.height * display.zoom + with(density) { HANDLE_SIZE.toPx() }
        Rect(gridOrigin + display.toDisplay(Offset(position.x, top)), Size(1f, height))
    }
    // Shows the menu at rect, in the root's coordinates, for a press on link, or off links if null.
    val openMenu = { rect: Rect, link: TerminalLink?, withHandles: Boolean ->
        hideMenu()
        val view = inputView
        if (link == null || view == null) {
            showMenu(toolbar, display, rect, withHandles)
        } else {
            val items =
                linkMenuItems(
                    display,
                    link,
                    onOpen = { currentOnLinkClick?.invoke(TerminalLinkClick(link)) },
                    onSelectAll = {
                        display.selectAll()
                        if (withHandles) display.showHandles()
                        showMenu(toolbar, display, rect, withHandles)
                    },
                )
            // The input view has the bounds of the grid.
            linkMenu.show(view, rect.translate(-gridOrigin), items)
        }
    }
    // Whether to clip the zoomed grid to its bounds; not zoomed, the host's glyphs may reach into
    // the padding, as they always could. Derived, so that a pinch recomposes only when it changes.
    val zoomed by remember(display) { derivedStateOf { display.zoom != 1f } }

    Box(
        modifier
            .preferredGridSize(DEFAULT_COLUMNS, DEFAULT_ROWS, metrics, style.padding)
            // The host's glyphs, stacked combining marks or a glyph wider than its cell, may reach
            // beyond the grid; they must not draw over the app's UI around the terminal.
            .clipToBounds()
            .drawBehind {
                val version = display.observeVersion()
                val snapshot = display.displaySnapshot()
                frame.version = version
                frame.scrollOffset = display.scrollOffset
                frame.snapshot = snapshot
                drawRect(
                    renderer.backgroundFill(
                        snapshot,
                        snapshot.defaultColors,
                        style.backgroundOpacity,
                    )
                )
            }
            // Over the padding too, before the touch gestures, which then do not see the mouse.
            .terminalMouse(
                display,
                metrics,
                style.padding,
                layoutDirection,
                onClick = onTap,
                onReportedClick = onReportedTap,
                linkAt = clickableLinkAt,
                onLinkClick = onLinkTap,
                onContextClick = { position, link ->
                    val click = currentOnContextClick
                    if (click != null) {
                        hideMenu()
                        click(TerminalContextClick(position, link))
                    } else {
                        openMenu(Rect(origin + position, Size(1f, metrics.height)), link, false)
                    }
                },
                onPointerIcon = { hoverIcon = it },
            )
            .pointerHoverIcon(hoverIcon)
            .paddingTaps(style.padding, layoutDirection, toolbar, onTap = onTap)
            .onGloballyPositioned { origin = it.positionInRoot() }
    ) {
        // Behind the grid with the same bounds, so that it does not take the touches and its
        // coordinates are the grid's.
        AndroidView(
            factory = { context ->
                TerminalInputView(context).also { view ->
                    view.onFocusChange = { focused = it }
                    view.onPreImeKeyEvent = {
                        currentOnPreImeKeyEvent?.invoke(KeyEvent(it)) ?: false
                    }
                    inputView = view
                }
            },
            modifier = Modifier.matchParentSize().padding(style.padding),
            update = { view ->
                view.metrics = metrics
                view.passCtrlSpaceToIme = passCtrlSpaceToIme
                view.bind(display)
            },
            onRelease = { view -> view.bind(null) },
        )
        // The grid's place in the terminal, which zooming does not change: the touches that move
        // and the loupe are in its pixels, those of the display. Inside, the zoom magnifies the
        // grid, and its taps, long presses, and accessibility nodes are in pixels of the grid
        // (docs/decisions/0100).
        Box(
            Modifier.matchParentSize()
                .padding(style.padding)
                .onSizeChanged { size ->
                    if (size.width == 0 || size.height == 0) {
                        // The session keeps its size: resizing the host to one cell would reflow
                        // its output for nothing (docs/decisions/0085).
                        Log.w(LOG_TAG, "Terminal laid out with no room for the grid: $size")
                        gridRows = 0
                        return@onSizeChanged
                    }
                    val max = TerminalLimits.MAX_DIMENSION
                    val columns = (size.width / metrics.width).toInt().coerceIn(1, max)
                    val rows = (size.height / metrics.height).toInt().coerceIn(1, max)
                    gridRows = rows
                    display.setViewport(size.toSize(), Size(metrics.width, metrics.height))
                    // The size of a cell in pixels, for images and the host's queries
                    // (docs/decisions/0080).
                    display.resize(
                        columns,
                        rows,
                        metrics.width.roundToInt().coerceIn(1, MAX_CELL_PIXELS),
                        metrics.height.roundToInt().coerceIn(1, MAX_CELL_PIXELS),
                    )
                }
                .onGloballyPositioned { gridOrigin = it.positionInRoot() }
                // Outside the zoom, so that the amounts to scroll are in pixels of the display.
                .scrollbackSemantics(display, metrics)
                // The platform's text loupe, over the text that a touch selects.
                .magnifier(
                    sourceCenter = {
                        display.loupeCenter?.let { display.toDisplay(it) } ?: Offset.Unspecified
                    },
                    cornerRadius = loupeCornerRadius,
                )
                .terminalPanAndZoom(display, metrics)
                .then(if (zoomed) Modifier.clipToBounds() else Modifier)
                .graphicsLayer {
                    val zoom = display.zoom
                    val pan = display.pan
                    scaleX = zoom
                    scaleY = zoom
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = -pan.x * zoom
                    translationY = -pan.y * zoom
                }
        ) {
            Canvas(
                Modifier.matchParentSize()
                    .terminalGestures(
                        display,
                        metrics,
                        onTap = onTap,
                        onReportedTap = onReportedTap,
                        linkAt = clickableLinkAt,
                        onLinkTap = onLinkTap,
                        onSelectionStart = {
                            // The menu of the last selection would cover the loupe, and point at
                            // the last selection, until the finger is lifted (docs/decisions/0100).
                            hideMenu()
                            currentHaptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onSelectionEnd = { position, link ->
                            display.showHandles()
                            openMenu(handlesMenuRect(position), link, true)
                        },
                    )
            ) {
                val version = display.observeVersion()
                val scrollOffset = display.scrollOffset
                val snapshot =
                    frame.snapshot?.takeIf {
                        frame.version == version && frame.scrollOffset == scrollOffset
                    } ?: display.displaySnapshot()
                val links = if (onLinkClick != null) linkFinder.find(snapshot) else emptyList()
                with(renderer) {
                    draw(
                        snapshot,
                        snapshot.defaultColors,
                        snapshot.modes.cursorShape,
                        images,
                        links,
                        display.observeEditorVersion().let { session.edit { it.composing } },
                        session.ambiguousWidth,
                        focused,
                        display.selection,
                        display.visibleMatches(snapshot),
                        cursorOn,
                        selectionColor = style.selectionColor,
                        searchMatchColor = style.searchMatchColor,
                        searchCurrentMatchColor = style.searchCurrentMatchColor,
                    )
                }
            }
            // Over the grid, without handling touches, so that a tap reaches the grid.
            RowSemantics(display, gridRows, metrics, displayText, Modifier.matchParentSize())
        }
        SelectionHandles(
            display,
            metrics,
            onDragStart = { hideMenu() },
            onDragEnd = { tip ->
                // At the row that the tip is under, as the menu of a long press.
                val row = tip - Offset(0f, metrics.height / 2)
                openMenu(handlesMenuRect(row), null, true)
            },
            Modifier.matchParentSize().padding(style.padding),
        )
        FlingRunner(display)
    }
}

/**
 * Lets accessibility services scroll the display through the scrollback, as a swipe does (section
 * 11 of compose-input.md, docs/decisions/0085). The rows are the children of the node, so that a
 * screen reader that scrolls a container when its focus leaves the first child can scroll back.
 *
 * The position counts the lines from the screen up, as in a list laid out from its end, so that it
 * stays put while the display follows the output; on the alternate screen, there is no scrollback,
 * and nothing to scroll.
 */
/**
 * The corner radius of the platform's text loupe: that of the dialogs of the device's default
 * theme, whatever the app's theme, as `android.widget.Magnifier` takes it for the loupe of text
 * fields. Compose's public `Modifier.magnifier` shows the platform's generic loupe, whose corners
 * are almost square (docs/decisions/0100).
 */
@Composable
private fun rememberTextLoupeCornerRadius(): Dp {
    val context = LocalContext.current
    val density = LocalDensity.current
    return remember(context, density) {
        val deviceDefault: Context =
            ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault)
        val attributes =
            deviceDefault.obtainStyledAttributes(intArrayOf(android.R.attr.dialogCornerRadius))
        val radius =
            try {
                attributes.getDimension(0, 0f)
            } finally {
                attributes.recycle()
            }
        with(density) { radius.toDp() }
    }
}

private fun Modifier.scrollbackSemantics(display: TerminalDisplay, metrics: CellMetrics): Modifier =
    this then ScrollbackSemanticsElement(display, metrics)

private data class ScrollbackSemanticsElement(
    private val display: TerminalDisplay,
    private val metrics: CellMetrics,
) : ModifierNodeElement<ScrollbackSemanticsNode>() {
    override fun create() = ScrollbackSemanticsNode(display, metrics)

    override fun update(node: ScrollbackSemanticsNode) {
        node.display = display
        node.metrics = metrics
        node.observeDisplay()
        node.invalidateSemantics()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "scrollbackSemantics"
    }
}

/**
 * The scroll range and action of the display, applied again when the display gains or loses its
 * scrollback. Accessibility services keep the actions they were told of until the node changes:
 * output that fills the first screen, or a switch to the alternate screen, changes no snapshot
 * state that the range reads, and a screen reader then did not scroll a terminal that it had seen
 * empty.
 */
private class ScrollbackSemanticsNode(
    var display: TerminalDisplay,
    var metrics: CellMetrics,
) : Modifier.Node(), SemanticsModifierNode, ObserverModifierNode {
    override fun onAttach() {
        observeDisplay()
    }

    override fun onObservedReadsChanged() {
        observeDisplay()
        invalidateSemantics()
    }

    fun observeDisplay() {
        observeReads { display.hasScrollbackState.value }
    }

    override fun SemanticsPropertyReceiver.applySemantics() {
        val display = display
        val metrics = metrics
        verticalScrollAxisRange =
            ScrollAxisRange(
                value = {
                    display.scrollOffset.coerceAtMost(display.session.scrollbackSize).toFloat()
                },
                maxValue = { display.session.scrollbackSize.toFloat() },
                reverseScrolling = true,
            )
        scrollBy { _, pixels ->
            // A row on the display is magnified by the zoom, so that a page is the rows in view.
            val rows = pixels / (metrics.height * display.zoom)
            // At least a line, so that an amount smaller than a row still scrolls.
            val lines = rows.toInt().takeIf { it != 0 } ?: rows.sign.toInt()
            val before = display.scrollOffset
            display.stopFling()
            display.scrollBy(lines)
            display.scrollOffset != before
        }
    }
}

/**
 * Exposes the displayed text to accessibility services as one node per row, so that a screen reader
 * can move through it line by line (requirement 6.3, docs/decisions/0085).
 *
 * The rows have no click action: Compose would extend the bounds of a clickable node to the minimum
 * touch target, and the rows, shorter than that, would be reported over each other. A screen
 * reader's double tap on a row without the action becomes a tap at the row, as on the grid.
 *
 * While the display is scrolled back, each row's node is keyed by the row's line, so that it moves
 * with the line: a screen reader that scrolled past the first or last row finds the rows that came
 * into view as new nodes, before or after the line it read. Without that, the nodes stayed in
 * place, and a screen reader scrolled on to the end of the scrollback. While the display follows
 * the output, the nodes stay with the rows, and output recomposes nothing.
 */
@Composable
private fun RowSemantics(
    display: TerminalDisplay,
    rows: Int,
    metrics: CellMetrics,
    displayText: DisplayText,
    modifier: Modifier,
) {
    Layout(
        content = {
            val firstLine = display.firstLineKey
            repeat(rows) { row ->
                key(firstLine != null, (firstLine ?: 0L) + row) {
                    Box(TerminalRowSemanticsElement(displayText, row))
                }
            }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        // Rows do not overlap, although the cell height may be fractional.
        fun top(row: Int) = (row * metrics.height).roundToInt()
        val placeables = measurables.mapIndexed { row, measurable ->
            measurable.measure(Constraints.fixed(constraints.maxWidth, top(row + 1) - top(row)))
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEachIndexed { row, placeable -> placeable.place(0, top(row)) }
        }
    }
}

/** The cell metrics and renderer for a [TerminalStyle] at the current density and font resolver. */
internal class TerminalRendering(val metrics: CellMetrics, val renderer: TerminalRenderer)

/**
 * Holds the snapshot taken for the current draw pass so outer padding and grid draw match.
 *
 * Relies on the outer [Box]'s `drawBehind` running before the child grid's `Canvas` draw in the
 * same draw pass; if the child redraws independently (for example on a cursor-blink or pan-only
 * invalidation), it reuses the cached snapshot when `version` and `scrollOffset` still match, and
 * falls back to taking a fresh snapshot otherwise.
 */
private class FrameSnapshot {
    var version: Int = -1
    var scrollOffset: Int = -1
    var snapshot: TerminalSnapshot? = null
}

@Composable
internal fun rememberTerminalRendering(style: TerminalStyle): TerminalRendering {
    val density = LocalDensity.current
    val fontFamilyResolver = LocalFontFamilyResolver.current
    val typefaces = rememberTextTypefaces(style.font, fontFamilyResolver)
    val paints =
        remember(style.fontSize, style.localeList, density, typefaces) {
            TextPaints(style, density, typefaces)
        }
    val metrics = remember(paints) { CellMetrics.measure(paints) }
    val renderer = remember(paints, metrics, density) { TerminalRenderer(paints, metrics, density) }
    return remember(metrics, renderer) { TerminalRendering(metrics, renderer) }
}

/**
 * Sizes a terminal grid to [columns] by [rows] cells of [metrics] and [padding], as close as the
 * incoming constraints allow, the way text sizes to its content (docs/decisions/0085).
 */
internal fun Modifier.preferredGridSize(
    columns: Int,
    rows: Int,
    metrics: CellMetrics,
    padding: PaddingValues,
): Modifier = layout { measurable, constraints ->
    // Rounded as Modifier.padding rounds them, so that the cells fit in the grid's bounds.
    val horizontal =
        padding.calculateLeftPadding(layoutDirection).roundToPx() +
            padding.calculateRightPadding(layoutDirection).roundToPx()
    val vertical =
        padding.calculateTopPadding().roundToPx() + padding.calculateBottomPadding().roundToPx()
    val gridWidth = ceil(columns * metrics.width).toInt()
    val gridHeight = ceil(rows * metrics.height).toInt()
    val width = constraints.constrainWidth(gridWidth + horizontal)
    val height = constraints.constrainHeight(gridHeight + vertical)
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(width, height) { placeable.place(0, 0) }
}

/**
 * Calls [onTap] for a tap in [padding], outside the grid, which handles its own touches; a tap
 * there focuses the terminal as one on the grid does, while long presses and drags there do
 * nothing. [keys] restart the detector when they change.
 */
private fun Modifier.paddingTaps(
    padding: PaddingValues,
    layoutDirection: LayoutDirection,
    vararg keys: Any?,
    onTap: () -> Unit,
): Modifier =
    pointerInput(padding, layoutDirection, *keys) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val grid =
                Rect(
                    padding.calculateLeftPadding(layoutDirection).roundToPx().toFloat(),
                    padding.calculateTopPadding().roundToPx().toFloat(),
                    size.width -
                        padding.calculateRightPadding(layoutDirection).roundToPx().toFloat(),
                    size.height - padding.calculateBottomPadding().roundToPx().toFloat(),
                )
            if (grid.contains(down.position)) return@awaitEachGesture
            // terminalMouse handles a mouse in the padding too, and consumes its events.
            if (down.isConsumed) return@awaitEachGesture
            if (awaitPress(down) == Press.Tap) onTap()
        }
    }

/**
 * Shows the text toolbar at [rect], in the root's coordinates, with the commands for [display]'s
 * selection: Copy, which drops the selection, while there is one; Paste; and Select all, which
 * shows the toolbar again to copy, and the handles if [withHandles], for a menu that a touch opened
 * (docs/decisions/0097).
 */
private fun showMenu(
    toolbar: TextToolbar,
    display: TerminalDisplay,
    rect: Rect,
    withHandles: Boolean,
) {
    toolbar.showMenu(
        rect = rect,
        // Nothing is left to do when there is no clipboard to copy to.
        onCopyRequested =
            if (display.selection != null)
                ({
                    val unused = display.copySelection()
                })
            else null,
        onPasteRequested = { display.session.pasteFromClipboard() },
        onSelectAllRequested = {
            display.selectAll()
            if (withHandles) display.showHandles()
            showMenu(toolbar, display, rect, withHandles)
        },
    )
}

/**
 * The commands of the menu of [link]: those of [showMenu], and the ones that open the link, with
 * [onOpen], and copy its URL. The latter only if Copy does not copy the URL already, so that the
 * menu does not offer the same twice, and so that it tells when the link goes elsewhere than its
 * text says (docs/decisions/0085).
 */
private fun linkMenuItems(
    display: TerminalDisplay,
    link: TerminalLink,
    onOpen: () -> Unit,
    onSelectAll: () -> Unit,
): List<LinkMenuItem> = buildList {
    // The menu goes, and what it was for with it, but not a selection that the user made otherwise.
    val dropLinkSelection = { if (display.selection?.isLink == true) display.selection = null }
    val selection = display.selection
    add(
        LinkMenuItem(R.string.vtfx_open_link) {
            dropLinkSelection()
            onOpen()
        }
    )
    // Nothing is left to do when there is no clipboard to copy to.
    if (selection != null) {
        add(
            LinkMenuItem(android.R.string.copy) {
                val unused = display.copySelection()
            }
        )
    }
    if (selection?.isLink != true || link.url != link.text) {
        add(
            LinkMenuItem(android.R.string.copyUrl) {
                dropLinkSelection()
                val unused = display.session.copyToClipboard(link.url)
            }
        )
    }
    add(LinkMenuItem(android.R.string.paste) { display.session.pasteFromClipboard() })
    add(LinkMenuItem(android.R.string.selectAll, onSelectAll))
}

/**
 * Returns the link at [cell] of [snapshot]: its OSC 8 hyperlink, else a match of [finder], or null.
 */
private fun linkAt(snapshot: TerminalSnapshot, cell: Cell, finder: LinkFinder): LinkHit? {
    snapshot.line(cell.row).hyperlinkAt(cell.column)?.let {
        return hyperlinkHit(snapshot, cell, it)
    }
    val found =
        finder.find(snapshot).firstOrNull { it.contains(cell.column, cell.row) } ?: return null
    // With the rows beyond the display, so that copying the selection copies the whole text.
    val first = found.extent.first()
    val last = found.extent.last()
    return LinkHit(
        TerminalLink.Matched(found.text, found.url, found.pattern),
        linkSelection(snapshot, Cell(first.start, first.row), Cell(last.end - 1, last.row)),
    )
}

/** The selection of a link from [first] to [last], whose rows may be beyond the display. */
private fun linkSelection(snapshot: TerminalSnapshot, first: Cell, last: Cell): TerminalSelection =
    TerminalSelection.onDisplay(snapshot, first, last, SelectionUnit.Word).copy(isLink = true)

/**
 * Returns [link] at [cell] of [snapshot], with the text of the cells around [cell] that have it, in
 * reading order, across the rows that autowrap joins, within the display. The blank that autowrap
 * leaves before a wide character that did not fit, which has no link, does not end the link.
 */
private fun hyperlinkHit(snapshot: TerminalSnapshot, cell: Cell, link: Hyperlink): LinkHit {
    fun hasLink(row: Int, column: Int) = snapshot.line(row).hyperlinkAt(column) == link
    // The last cell of the row's text, if autowrap joins the next row to it, else -1.
    fun wrapEnd(row: Int): Int {
        val line = snapshot.line(row)
        if (!line.isWrapped || row >= snapshot.rows - 1) return -1
        return if (line.endsWithWidePadding(snapshot.line(row + 1))) line.columns - 2
        else line.columns - 1
    }
    // The first cell of the link, going back over the rows that wrap into the next.
    var row = cell.row
    var column = cell.column
    while (true) {
        if (column > 0 && hasLink(row, column - 1)) {
            column--
        } else if (
            column == 0 && row > 0 && wrapEnd(row - 1).let { it >= 0 && hasLink(row - 1, it) }
        ) {
            row--
            column = wrapEnd(row)
        } else {
            break
        }
    }
    val first = Cell(column, row)
    var last = first
    val text = buildString {
        while (hasLink(row, column)) {
            last = Cell(column, row)
            val line = snapshot.line(row)
            // The right half of a wide character adds nothing; a blank cell is a space.
            if (line.widthAt(column) > 0) append(line.visibleTextAt(column) ?: " ")
            if (column == wrapEnd(row)) {
                row++
                column = 0
            } else if (column < line.columns - 1) {
                column++
            } else {
                break
            }
        }
    }
    return LinkHit(TerminalLink.Explicit(text, link), linkSelection(snapshot, first, last))
}

private const val CURSOR_BLINK_MILLIS = 500L
private const val LOG_TAG = "vtfx"

/** The largest size of a cell in pixels that `TerminalSession.resize` takes. */
private const val MAX_CELL_PIXELS = 1000

/** The size that the terminal takes when the constraints leave it free, as xterm's default. */
private const val DEFAULT_COLUMNS = 80
private const val DEFAULT_ROWS = 24

/**
 * The text of each displayed row, made once per change of the display and shared by the rows'
 * accessibility nodes. Made only when they ask, which is when an accessibility service or a test
 * asks for the semantics.
 */
private class DisplayText(private val display: TerminalDisplay) {
    private var version = -1
    private var scrollOffset = -1
    private var lines = emptyList<String>()

    /** Reads the state that the text depends on, so that an observer is told when it changes. */
    fun observe() {
        val unused = Pair(display.observeVersion(), display.scrollOffset)
    }

    /**
     * Returns the text of [row] without trailing blanks, or an empty string if there is no such
     * row.
     */
    fun line(row: Int): String {
        val currentVersion = display.observeVersion()
        val currentOffset = display.scrollOffset
        if (currentVersion != version || currentOffset != scrollOffset) {
            val snapshot = display.displaySnapshot()
            lines = List(snapshot.rows) { snapshot.line(it).visibleText().trimEnd(' ') }
            version = currentVersion
            scrollOffset = currentOffset
        }
        return lines.getOrElse(row) { "" }
    }
}

private data class TerminalRowSemanticsElement(
    private val displayText: DisplayText,
    private val row: Int,
) : ModifierNodeElement<TerminalRowSemanticsNode>() {
    override fun create() = TerminalRowSemanticsNode(displayText, row)

    override fun update(node: TerminalRowSemanticsNode) {
        node.displayText = displayText
        node.row = row
        node.invalidateSemantics()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "terminalRowSemantics"
        properties["row"] = row
    }
}

/** The semantics of one row, invalidated when the display changes. */
private class TerminalRowSemanticsNode(
    var displayText: DisplayText,
    var row: Int,
) : Modifier.Node(), SemanticsModifierNode, ObserverModifierNode {
    override fun onAttach() {
        observeDisplay()
    }

    override fun onObservedReadsChanged() {
        observeDisplay()
        invalidateSemantics()
    }

    private fun observeDisplay() {
        observeReads { displayText.observe() }
    }

    override fun SemanticsPropertyReceiver.applySemantics() {
        text = AnnotatedString(displayText.line(row))
        // The host may show secrets. Android then shows the row only to services that declare
        // isAccessibilityTool, such as TalkBack (docs/decisions/0085).
        isSensitiveData = true
    }
}
