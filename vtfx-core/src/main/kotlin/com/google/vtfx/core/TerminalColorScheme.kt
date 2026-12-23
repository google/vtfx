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

package com.google.vtfx.core

// Not a data class, so that apps cannot destructure it and depend on the order of its properties
// (docs/decisions/0087). Opaque RGB ints follow docs/decisions/0114.
/**
 * The app's color scheme for a terminal: default foreground, default background, cursor, 16 ANSI
 * palette colors, and optional text color under a focused block cursor. Colors 16 to 255 are the
 * fixed xterm color cube and gray ramp.
 *
 * Every color is an opaque RGB integer in `0x000000..0xFFFFFF` (no alpha channel). Transparency is
 * a display concern, not part of the color scheme. Immutable, and equal to a scheme with the same
 * values.
 *
 * @param foreground The default foreground color (`0xRRGGBB`).
 * @param background The default background color (`0xRRGGBB`).
 * @param cursor The cursor color (`0xRRGGBB`).
 * @param palette The 16 ANSI colors, 0 to 15, each `0xRRGGBB`.
 * @param cursorText The color of text under a focused block cursor (`0xRRGGBB`), or null to draw it
 *   in the effective background color so the cell looks inverted.
 * @throws IllegalArgumentException if any color is outside `0x000000..0xFFFFFF`, or if
 *   [palette][TerminalColorScheme.palette] does not have 16 colors.
 */
public class TerminalColorScheme(
    /** The default color of text (`0xRRGGBB`). */
    public val foreground: Int,
    /** The default color behind text (`0xRRGGBB`). */
    public val background: Int,
    /**
     * The color of the cursor (`0xRRGGBB`). Text under a focused block cursor is drawn in
     * [cursorText][TerminalColorScheme.cursorText].
     */
    public val cursor: Int,
    palette: List<Int>,
    /**
     * The color of text under a focused block cursor (`0xRRGGBB`), or null to draw it in the
     * effective background color so the cell looks inverted.
     */
    public val cursorText: Int? = null,
) {
    /** The 16 ANSI colors, 0 to 15, each `0xRRGGBB`. A copy of the list given. */
    public val palette: List<Int> = palette.toList()

    init {
        checkRgb("foreground", foreground)
        checkRgb("background", background)
        checkRgb("cursor", cursor)
        if (cursorText != null) checkRgb("cursorText", cursorText)
        require(this.palette.size == ANSI_COLORS) { "palette must have $ANSI_COLORS colors" }
        for ((index, color) in this.palette.withIndex()) {
            checkRgb("palette[$index]", color)
        }
    }

    /**
     * Returns this color scheme with the given values replaced.
     *
     * @throws IllegalArgumentException if any color is outside `0x000000..0xFFFFFF`, or if
     *   [palette] does not have 16 colors.
     */
    public fun copy(
        foreground: Int = this.foreground,
        background: Int = this.background,
        cursor: Int = this.cursor,
        palette: List<Int> = this.palette,
        cursorText: Int? = this.cursorText,
    ): TerminalColorScheme =
        TerminalColorScheme(foreground, background, cursor, palette, cursorText)

    /**
     * Returns the color (`0xRRGGBB`) of [index] in 0..255: the ANSI palette for 0..15, and xterm's
     * color cube and gray ramp for 16..255.
     *
     * @suppress
     */
    @InternalVtfxApi
    public fun indexed(index: Int): Int {
        require(index in 0 until INDEXED_COLORS) { "index out of range: $index" }
        return if (index < ANSI_COLORS) palette[index] else XTERM_COLORS[index - ANSI_COLORS]
    }

    /**
     * Returns the color (`0xRRGGBB`) for [target] from this scheme.
     *
     * @suppress
     */
    @InternalVtfxApi
    public fun rgb(target: ColorTarget): Int =
        when (target) {
            ColorTarget.Foreground -> foreground
            ColorTarget.Background -> background
            ColorTarget.Cursor -> cursor
            is ColorTarget.Palette -> indexed(target.index)
        }

    override fun equals(other: Any?): Boolean =
        other is TerminalColorScheme &&
            other.foreground == foreground &&
            other.background == background &&
            other.cursor == cursor &&
            other.palette == palette &&
            other.cursorText == cursorText

    override fun hashCode(): Int {
        var result = foreground
        result = 31 * result + background
        result = 31 * result + cursor
        result = 31 * result + palette.hashCode()
        result = 31 * result + (cursorText ?: 0)
        return result
    }

    override fun toString(): String =
        "TerminalColorScheme(foreground=${hex(foreground)}, background=${hex(background)}, " +
            "cursor=${hex(cursor)}, palette=${palette.map { hex(it) }}, " +
            "cursorText=${cursorText?.let { hex(it) }})"

    public companion object {
        private const val ANSI_COLORS = 16
        private const val INDEXED_COLORS = 256

        private val XTERM_PALETTE: List<Int> =
            listOf(
                0x000000,
                0xCD0000,
                0x00CD00,
                0xCDCD00,
                0x0000EE,
                0xCD00CD,
                0x00CDCD,
                0xE5E5E5,
                0x7F7F7F,
                0xFF0000,
                0x00FF00,
                0xFFFF00,
                0x5C5CFF,
                0xFF00FF,
                0x00FFFF,
                0xFFFFFF,
            )

        /** xterm's colors 16 to 255, which do not depend on the palette. */
        private val XTERM_COLORS: IntArray =
            IntArray(INDEXED_COLORS - ANSI_COLORS) { xtermColor(it + ANSI_COLORS) }

        /**
         * Light text on a dark background. The colors may change in a minor version; for colors
         * that stay the same, give a [TerminalColorScheme] of your own.
         */
        public val Dark: TerminalColorScheme =
            TerminalColorScheme(
                foreground = 0xE5E5E5,
                background = 0x000000,
                cursor = 0xE5E5E5,
                palette = XTERM_PALETTE,
            )

        /**
         * Dark text on a light background. The colors may change in a minor version; for colors
         * that stay the same, give a [TerminalColorScheme] of your own.
         */
        public val Light: TerminalColorScheme =
            TerminalColorScheme(
                foreground = 0x000000,
                background = 0xFFFFFF,
                cursor = 0x000000,
                palette = XTERM_PALETTE,
            )

        private fun checkRgb(name: String, rgb: Int) {
            require(rgb in 0..0xFFFFFF) { "$name must be 0xRRGGBB (0..0xFFFFFF): $rgb" }
        }

        private fun hex(rgb: Int): String = "#${rgb.toString(16).padStart(6, '0')}"

        /** The color cube (16-231) and the gray ramp (232-255) of xterm's 256 colors. */
        private fun xtermColor(index: Int): Int {
            if (index >= 232) {
                val level = 8 + (index - 232) * 10
                return (level shl 16) or (level shl 8) or level
            }
            val i = index - 16
            fun component(value: Int) = if (value == 0) 0 else 55 + value * 40
            return (component(i / 36) shl 16) or (component(i / 6 % 6) shl 8) or component(i % 6)
        }
    }
}
