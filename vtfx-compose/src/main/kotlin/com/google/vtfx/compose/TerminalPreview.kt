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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import com.google.vtfx.core.AmbiguousWidth
import com.google.vtfx.core.CursorShape
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.core.TerminalColorScheme
import com.google.vtfx.core.TerminalSnapshot
import com.google.vtfx.input.ComposingText

// The design of TerminalPreview is in docs/decisions/0113.
/**
 * Draws [snapshot] as a non-interactive preview with the same rendering as [Terminal]: colors
 * (including host colors and reverse video), font, glyph fallback, box-drawing and block shapes,
 * images, and [TerminalStyle.padding].
 *
 * Unlike [Terminal], this composable takes no input and no focus: it handles no touches, mouse
 * events, or keys, so taps pass through to an ancestor such as a clickable row, and it never
 * resizes a session. It draws no interaction overlays (selection, search matches, pattern-matched
 * links, or IME composing text); OSC 8 hyperlinks keep their underline.
 *
 * To build a sample preview, create a [com.google.vtfx.session.TerminalSession] with an empty
 * connection, feed it sample bytes with [com.google.vtfx.session.TerminalSession.feed], and pass
 * its [com.google.vtfx.session.TerminalSession.snapshot]; a live session's snapshot works too. One
 * snapshot can be rendered across multiple candidate themes or cursor shapes by overriding [colors]
 * and [cursorShape].
 *
 * The cursor follows the state carried by [snapshot] (visibility, host DECSCUSR shape, and position
 * including [TerminalSnapshot.scrollOffset]) and is always drawn in the focused look without
 * blinking. [cursorShape] replaces only the app's default shape; a shape the host set with DECSCUSR
 * 1–6 still wins. To hide the cursor in a sample preview, feed DECTCEM (`\u001b[?25l`).
 *
 * Exposes a single semantics node whose text is the visible text of the rows (with concealed SGR 8
 * cells as spaces, trailing spaces trimmed on each row, and trailing blank rows dropped, joined by
 * `\n`). Unlike [Terminal], it does not set `isSensitiveData`. When [snapshot] may show secrets
 * (such as one taken from a live session), add `Modifier.semantics { isSensitiveData = true }` to
 * [modifier], or replace the semantics with `Modifier.clearAndSetSemantics`.
 *
 * Main-thread-only, as Compose composables are.
 *
 * @param snapshot The immutable screen state to draw.
 * @param modifier The modifier to apply to the preview. Where the constraints leave the size free,
 *   the preview takes [TerminalSnapshot.columns] by [TerminalSnapshot.rows] cells plus
 *   [TerminalStyle.padding], or as much of that as the constraints allow; content beyond the bounds
 *   is clipped.
 * @param style The display appearance of the preview (font, size, locale, padding, background
 *   opacity).
 * @param colors The app color scheme to draw with, defaulting to [TerminalSnapshot.defaultColors].
 *   Replaces only the app's scheme; colors the host set with OSC 4, 10, 11, or 12 still win.
 * @param cursorShape The app default cursor shape to draw with, defaulting to
 *   [TerminalSnapshot.defaultCursorStyle]'s shape. Replaces only the app's default shape; a shape
 *   the host set with DECSCUSR 1–6 still wins. Previews do not blink, so only the shape is taken.
 */
@Composable
public fun TerminalPreview(
    snapshot: TerminalSnapshot,
    modifier: Modifier = Modifier,
    style: TerminalStyle = TerminalStyle(),
    colors: TerminalColorScheme = snapshot.defaultColors,
    cursorShape: CursorShape = snapshot.defaultCursorStyle.shape,
) {
    val rendering = rememberTerminalRendering(style)
    val metrics = rendering.metrics
    val renderer = rendering.renderer
    // Per snapshot: image keys are unique only within a session, and a preview may receive
    // snapshots from different sessions (docs/decisions/0113).
    val images = remember(snapshot) { ImageBitmaps() }
    val effectiveCursorShape = snapshot.hostCursorShape ?: cursorShape

    Canvas(
        modifier
            .preferredGridSize(snapshot.columns, snapshot.rows, metrics, style.padding)
            .semantics { text = AnnotatedString(previewText(snapshot)) }
            .clipToBounds()
            .drawBehind {
                drawRect(renderer.backgroundFill(snapshot, colors, style.backgroundOpacity))
            }
            .padding(style.padding)
    ) {
        with(renderer) {
            draw(
                snapshot,
                colors,
                effectiveCursorShape,
                images,
                emptyList(),
                ComposingText.Empty,
                // TerminalRenderer uses ambiguousWidth only for composing text, which is empty.
                AmbiguousWidth.Narrow,
                focused = true,
                selection = null,
                searchMatches = null,
                cursorOn = true,
                selectionColor = style.selectionColor,
                searchMatchColor = style.searchMatchColor,
                searchCurrentMatchColor = style.searchCurrentMatchColor,
            )
        }
    }
}

/**
 * Returns the visible text of [snapshot] for accessibility: each row's visible text with trailing
 * spaces trimmed, trailing blank rows dropped, joined with `\n`.
 */
private fun previewText(snapshot: TerminalSnapshot): String =
    List(snapshot.rows) { snapshot.line(it).visibleText().trimEnd(' ') }
        .dropLastWhile { it.isEmpty() }
        .joinToString("\n")
