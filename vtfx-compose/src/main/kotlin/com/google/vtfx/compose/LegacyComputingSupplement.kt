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

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * Draws the block mosaics of Symbols for Legacy Computing Supplement (U+1CC00 to U+1CEBF, Unicode
 * 16.0) that are meant to join across cells, so that high-resolution mosaics and graphs show
 * without a font that has them.
 *
 * Rectangles are filled with [GridFill], so that adjacent cells join without seams.
 */
internal object LegacyComputingSupplement {
    fun isDrawn(codePoint: Int): Boolean = codePoint in 0x1CD00..0x1CDE5

    /**
     * Draws [codePoint] in the cell at [topLeft] of [size], for [BuiltinGlyphs]. Rectangles are
     * filled with [fill], so that they join the next cells without seams.
     */
    fun DrawScope.drawLegacyComputingSupplement(
        codePoint: Int,
        topLeft: Offset,
        size: Size,
        color: Color,
        fill: GridFill,
    ) {
        when (codePoint) {
            in 0x1CD00..0x1CDE5 -> drawOctants(codePoint, topLeft, size, color, fill)
            else -> throw IllegalArgumentException("not drawn here: U+%04X".format(codePoint))
        }
    }

    // --- Octants (U+1CD00 to U+1CDE5) ---

    /**
     * The 26 eight-bit octant patterns omitted from U+1CD00 to U+1CDE5 because they are already
     * encoded as space, block elements (U+2580 to U+259F), or legacy quarter blocks (U+1FB82,
     * U+1FB85, U+1FBE6, U+1FBE7, U+1CEA0, U+1CEA3, U+1CEA8, U+1CEAB), in ascending order. Bit n - 1
     * is octant n on the 2-column by 4-row grid numbered left to right, top to bottom.
     */
    internal val OCTANT_EXCLUDED =
        intArrayOf(
            0x00, // U+0020 SPACE
            0x01, // U+1CEA8 LEFT HALF UPPER ONE QUARTER BLOCK
            0x02, // U+1CEAB RIGHT HALF UPPER ONE QUARTER BLOCK
            0x03, // U+1FB82 UPPER ONE QUARTER BLOCK
            0x05, // U+2598 QUADRANT UPPER LEFT
            0x0A, // U+259D QUADRANT UPPER RIGHT
            0x0F, // U+2580 UPPER HALF BLOCK
            0x14, // U+1FBE6 MIDDLE LEFT ONE QUARTER BLOCK
            0x28, // U+1FBE7 MIDDLE RIGHT ONE QUARTER BLOCK
            0x3F, // U+1FB85 UPPER THREE QUARTERS BLOCK
            0x40, // U+1CEA3 LEFT HALF LOWER ONE QUARTER BLOCK
            0x50, // U+2596 QUADRANT LOWER LEFT
            0x55, // U+258C LEFT HALF BLOCK
            0x5A, // U+259E QUADRANT UPPER RIGHT AND LOWER LEFT
            0x5F, // U+259B QUADRANT UPPER LEFT AND UPPER RIGHT AND LOWER LEFT
            0x80, // U+1CEA0 RIGHT HALF LOWER ONE QUARTER BLOCK
            0xA0, // U+2597 QUADRANT LOWER RIGHT
            0xA5, // U+259A QUADRANT UPPER LEFT AND LOWER RIGHT
            0xAA, // U+2590 RIGHT HALF BLOCK
            0xAF, // U+259C QUADRANT UPPER LEFT AND UPPER RIGHT AND LOWER RIGHT
            0xC0, // U+2582 LOWER ONE QUARTER BLOCK
            0xF0, // U+2584 LOWER HALF BLOCK
            0xF5, // U+2599 QUADRANT UPPER LEFT AND LOWER LEFT AND LOWER RIGHT
            0xFA, // U+259F QUADRANT UPPER RIGHT AND LOWER LEFT AND LOWER RIGHT
            0xFC, // U+2586 LOWER THREE QUARTERS BLOCK
            0xFF, // U+2588 FULL BLOCK
        )

    /** Returns the 8-bit octant mask for [codePoint] in U+1CD00..U+1CDE5. */
    internal fun octantPattern(codePoint: Int): Int {
        var pattern = codePoint - 0x1CD00
        for (excluded in OCTANT_EXCLUDED) {
            if (pattern >= excluded) pattern++ else break
        }
        return pattern
    }

    /**
     * U+1CD00 to U+1CDE5: the cell in two columns and four rows, numbered 1 to 8 left to right and
     * top to bottom, as in the names ("BLOCK OCTANT-123").
     */
    private fun DrawScope.drawOctants(
        codePoint: Int,
        topLeft: Offset,
        size: Size,
        color: Color,
        fill: GridFill,
    ) {
        val pattern = octantPattern(codePoint)
        val halfWidth = size.width / 2
        for (cell in 0 until 8) {
            if (pattern and (1 shl cell) == 0) continue
            val row = cell / 2
            val top = topLeft.y + size.height * row / 4
            val bottom = topLeft.y + size.height * (row + 1) / 4
            fill.rect(
                this,
                color,
                Offset(topLeft.x + halfWidth * (cell % 2), top),
                Size(halfWidth, bottom - top),
            )
        }
    }
}
