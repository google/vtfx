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

import androidx.compose.ui.graphics.Color
import com.google.vtfx.core.ColorTarget
import com.google.vtfx.core.HostColors
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.core.TerminalColor
import com.google.vtfx.core.TerminalColorScheme

/**
 * The colors that a display draws with: the app's [scheme] overridden by any colors the host set
 * ([host]; docs/decisions/0096, docs/decisions/0114).
 *
 * All scheme and host colors are opaque; only [backgroundFill] applies the display's background
 * opacity.
 */
internal class DisplayColors(val scheme: TerminalColorScheme, val host: HostColors) {
    /** The default color of text (opaque). */
    val foreground: Color = color(ColorTarget.Foreground)

    /** The default background as an opaque ink color, for text, inverse cells, and the cursor. */
    val background: Color = color(ColorTarget.Background)

    /** The color of the cursor (opaque). */
    val cursor: Color = color(ColorTarget.Cursor)

    /**
     * The color of text under a focused block cursor (opaque), or [Color.Unspecified] to use the
     * effective background ink.
     */
    val cursorText: Color = scheme.cursorText?.let { opaque(it) } ?: Color.Unspecified

    /**
     * The color that fills default-background areas (default cells and padding), applying
     * [backgroundOpacity] even when the host set OSC 11 or turned on DECSCNM reverse video.
     */
    fun backgroundFill(reverse: Boolean, backgroundOpacity: Float): Color =
        (if (reverse) foreground else background).copy(alpha = backgroundOpacity)

    /**
     * The 256 indexed colors, made once, so that resolving the color of a cell allocates nothing.
     */
    private val indexed: List<Color> = List(INDEXED_COLORS) { color(ColorTarget.Palette(it)) }

    /** Resolves [color] to a display color, using [default] for the default color. */
    fun resolve(color: TerminalColor, default: Color): Color =
        when {
            color.isDefault -> default
            color.isIndexed -> indexed[color.index]
            else -> opaque(color.rgb)
        }

    private fun color(target: ColorTarget): Color = opaque(host.rgb(target) ?: scheme.rgb(target))

    private companion object {
        const val INDEXED_COLORS = 256

        fun opaque(rgb: Int): Color = Color(0xFF000000.toInt() or rgb)
    }
}
