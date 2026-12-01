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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.sqrt

/**
 * Draws the block mosaics and cell-joining geometric shapes of Symbols for Legacy Computing
 * Supplement (U+1CC00 to U+1CEBF, Unicode 16.0): edge-junction and double-diagonal box drawings
 * (U+1CC1B to U+1CC20, U+1CE09 to U+1CE0A, U+1CE16 to U+1CE19), separated block quadrants (U+1CC21
 * to U+1CC2F), twelfth and quarter circle segments (U+1CC30 to U+1CC3F), fill patterns (U+1CC40 to
 * U+1CC47), block octants (U+1CD00 to U+1CDE5), separated block sextants (U+1CE51 to U+1CE8F),
 * one-sixteenth blocks (U+1CE90 to U+1CE9F), and edge quarter blocks (U+1CEA0 to U+1CEAF). Game
 * sprites, schematics, icons, outlined letters and digits, large type pieces, and other pictures
 * are left to fonts.
 *
 * Rectangles are filled with [GridFill], so that adjacent cells join without seams. Strokes and
 * arcs extend past the cell boundary and are clipped to the cell so that lines and curves join
 * across cells.
 */
internal object LegacyComputingSupplement {
    fun isDrawn(codePoint: Int): Boolean =
        codePoint in 0x1CC1B..0x1CC47 ||
            codePoint in 0x1CD00..0x1CDE5 ||
            codePoint in 0x1CE09..0x1CE0A ||
            codePoint in 0x1CE16..0x1CE19 ||
            codePoint in 0x1CE51..0x1CEAF

    /** Reused across draws, since the renderer draws on one thread. */
    private val path = Path()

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
            in 0x1CC1B..0x1CC1E,
            in 0x1CE16..0x1CE19 -> drawEdgeBox(codePoint, topLeft, size, color, fill)
            0x1CC1F,
            0x1CC20,
            0x1CE09,
            0x1CE0A -> drawDoubleDiagonal(codePoint, topLeft, size, color)
            in 0x1CC21..0x1CC2F ->
                drawSeparatedMosaic(codePoint - 0x1CC21 + 1, rows = 2, topLeft, size, color, fill)
            in 0x1CC30..0x1CC3F -> drawCircleSegment(codePoint - 0x1CC30, topLeft, size, color)
            in 0x1CC40..0x1CC47 -> drawFillPattern(codePoint, topLeft, size, color, fill)
            in 0x1CD00..0x1CDE5 -> drawOctants(codePoint, topLeft, size, color, fill)
            in 0x1CE51..0x1CE8F ->
                drawSeparatedMosaic(codePoint - 0x1CE51 + 1, rows = 3, topLeft, size, color, fill)
            in 0x1CE90..0x1CE9F ->
                drawSixteenthBlock(codePoint - 0x1CE90, topLeft, size, color, fill)
            in 0x1CEA0..0x1CEAF ->
                drawQuarterRect(
                    EDGE_QUARTER_BLOCKS[codePoint - 0x1CEA0],
                    topLeft,
                    size,
                    color,
                    fill,
                )
            else -> throw IllegalArgumentException("not drawn here: U+%04X".format(codePoint))
        }
    }

    // --- Box drawings (U+1CC1B to U+1CC20, U+1CE09 to U+1CE0A, U+1CE16 to U+1CE19) ---

    /**
     * Draws the light edge-junction box drawing characters with [BuiltinGlyphs.lightLineWidth] so
     * that their centerlines join [BoxDrawing] and their edge lines meet neighboring cells.
     */
    private fun DrawScope.drawEdgeBox(
        codePoint: Int,
        topLeft: Offset,
        size: Size,
        color: Color,
        fill: GridFill,
    ) {
        val light = BuiltinGlyphs.lightLineWidth(size)
        val half = light / 2
        val left = topLeft.x
        val top = topLeft.y
        val right = left + size.width
        val bottom = top + size.height
        val midX = left + size.width / 2
        val midY = top + size.height / 2
        when (codePoint) {
            0x1CC1B -> {
                fill.rect(this, color, Offset(left, midY - half), Size(size.width, light))
                fill.rect(this, color, Offset(right - light, top), Size(light, midY + half - top))
            }
            0x1CC1C -> {
                fill.rect(this, color, Offset(left, midY - half), Size(size.width, light))
                fill.rect(
                    this,
                    color,
                    Offset(right - light, midY - half),
                    Size(light, bottom - (midY - half)),
                )
            }
            0x1CC1D -> {
                fill.rect(this, color, Offset(left, top), Size(size.width, light))
                fill.rect(this, color, Offset(left, top), Size(light, size.height / 2))
            }
            0x1CC1E -> {
                fill.rect(this, color, Offset(left, bottom - light), Size(size.width, light))
                fill.rect(this, color, Offset(left, midY), Size(light, size.height / 2))
            }
            0x1CE16 -> {
                fill.rect(this, color, Offset(midX - half, top), Size(light, size.height))
                fill.rect(this, color, Offset(midX - half, top), Size(right - (midX - half), light))
            }
            0x1CE17 -> {
                fill.rect(this, color, Offset(midX - half, top), Size(light, size.height))
                fill.rect(
                    this,
                    color,
                    Offset(midX - half, bottom - light),
                    Size(right - (midX - half), light),
                )
            }
            0x1CE18 -> {
                fill.rect(this, color, Offset(midX - half, top), Size(light, size.height))
                fill.rect(this, color, Offset(left, top), Size(midX + half - left, light))
            }
            0x1CE19 -> {
                fill.rect(this, color, Offset(midX - half, top), Size(light, size.height))
                fill.rect(
                    this,
                    color,
                    Offset(left, bottom - light),
                    Size(midX + half - left, light),
                )
            }
        }
    }

    /**
     * Draws U+1CC1F, U+1CC20 (full double diagonals) and U+1CE09, U+1CE0A (double V-diagonals to
     * the center) as pairs of light lines separated perpendicularly by two light line widths,
     * matching [BoxDrawing]'s double line spacing.
     */
    private fun DrawScope.drawDoubleDiagonal(
        codePoint: Int,
        topLeft: Offset,
        size: Size,
        color: Color,
    ) {
        val light = BuiltinGlyphs.lightLineWidth(size)
        val left = topLeft.x
        val top = topLeft.y
        val right = left + size.width
        val bottom = top + size.height
        val midX = left + size.width / 2
        val midY = top + size.height / 2
        clipRect(left, top, right, bottom) {
            when (codePoint) {
                0x1CC1F,
                0x1CC20 -> {
                    val start = if (codePoint == 0x1CC1F) Offset(right, top) else Offset(left, top)
                    val end =
                        if (codePoint == 0x1CC1F) Offset(left, bottom) else Offset(right, bottom)
                    val delta = end - start
                    val length = sqrt(delta.x * delta.x + delta.y * delta.y)
                    val ext = delta * (3 * light / length)
                    val normal = Offset(-delta.y / length, delta.x / length) * light
                    drawLine(color, start - ext + normal, end + ext + normal, light)
                    drawLine(color, start - ext - normal, end + ext - normal, light)
                }
                0x1CE09,
                0x1CE0A -> {
                    val cornerY = if (codePoint == 0x1CE09) bottom else top
                    val halfW = size.width / 2
                    val halfH = size.height / 2
                    val armLength = sqrt(halfW * halfW + halfH * halfH)
                    // Shifting vertically by light * armLength / halfW offsets both symmetric arms
                    // perpendicularly by light while keeping their apex aligned on midX.
                    val dyShift = light * armLength / halfW
                    val leftArm = Offset(left - midX, cornerY - midY) * (3 * light / armLength)
                    val rightArm = Offset(right - midX, cornerY - midY) * (3 * light / armLength)
                    val stroke = Stroke(light, miter = 10f, join = StrokeJoin.Miter)
                    for (sign in intArrayOf(-1, 1)) {
                        val sy = sign * dyShift
                        path.reset()
                        path.moveTo(left + leftArm.x, cornerY + leftArm.y + sy)
                        path.lineTo(midX, midY + sy)
                        path.lineTo(right + rightArm.x, cornerY + rightArm.y + sy)
                        drawPath(path, color, style = stroke)
                    }
                }
            }
        }
    }

    // --- Separated block quadrants (U+1CC21..U+1CC2F) and sextants (U+1CE51..U+1CE8F) ---

    /**
     * Draws a separated mosaic on a 2-column by [rows]-row grid (2 for quadrants, 3 for sextants).
     * Each active sub-cell is inset by half a light line width on every side so that gaps inside a
     * cell and gaps across neighboring cells have the same width.
     */
    private fun DrawScope.drawSeparatedMosaic(
        pattern: Int,
        rows: Int,
        topLeft: Offset,
        size: Size,
        color: Color,
        fill: GridFill,
    ) {
        val gap = BuiltinGlyphs.lightLineWidth(size)
        val halfWidth = size.width / 2
        val totalCells = 2 * rows
        for (cell in 0 until totalCells) {
            if (pattern and (1 shl cell) == 0) continue
            val row = cell / 2
            val col = cell % 2
            val x0 = topLeft.x + halfWidth * col
            val x1 = x0 + halfWidth
            val y0 = topLeft.y + size.height * row / rows
            val y1 = topLeft.y + size.height * (row + 1) / rows
            val insetX = minOf(gap / 2f, maxOf(0f, (x1 - x0 - 1f) / 2f))
            val insetY = minOf(gap / 2f, maxOf(0f, (y1 - y0 - 1f) / 2f))
            fill.rect(
                this,
                color,
                Offset(x0 + insetX, y0 + insetY),
                Size(x1 - x0 - 2 * insetX, y1 - y0 - 2 * insetY),
            )
        }
    }

    // --- Circle segments (U+1CC30 to U+1CC3F) ---

    /**
     * U+1CC30 to U+1CC3F lie on a 4 by 4 grid: the outer 12 cells are twelfth-circle arcs of an
     * ellipse spanning 4 by 4 cells, and the inner 4 (U+1CC35, U+1CC36, U+1CC39, U+1CC3A) are
     * quarter-circle arcs of an ellipse spanning 2 by 2 cells. Both share the grid center, so
     * drawing the full stroked ellipse clipped to the cell joins every arc smoothly across cells.
     */
    private fun DrawScope.drawCircleSegment(
        index: Int,
        topLeft: Offset,
        size: Size,
        color: Color,
    ) {
        val row = index / 4
        val col = index % 4
        val radiusCells = if (row in 1..2 && col in 1..2) 1 else 2
        val light = BuiltinGlyphs.lightLineWidth(size)
        val centerX = topLeft.x + (2 - col) * size.width
        val centerY = topLeft.y + (2 - row) * size.height
        val ovalWidth = 2 * radiusCells * size.width - light
        val ovalHeight = 2 * radiusCells * size.height - light
        clipRect(topLeft.x, topLeft.y, topLeft.x + size.width, topLeft.y + size.height) {
            drawOval(
                color = color,
                topLeft = Offset(centerX - ovalWidth / 2, centerY - ovalHeight / 2),
                size = Size(ovalWidth, ovalHeight),
                style = Stroke(light),
            )
        }
    }

    // --- Fill patterns (U+1CC40 to U+1CC47) ---

    /**
     * Draws U+1CC40 to U+1CC47 in patterns anchored to the cell grid with even periods so adjacent
     * cells tile seamlessly into one filled area.
     */
    private fun DrawScope.drawFillPattern(
        codePoint: Int,
        topLeft: Offset,
        size: Size,
        color: Color,
        fill: GridFill,
    ) {
        when (codePoint) {
            0x1CC40 -> drawHorizontalStripes(intArrayOf(1, 5), topLeft, size, color, fill)
            0x1CC41 -> drawVerticalStripes(intArrayOf(1, 5), topLeft, size, color, fill)
            0x1CC42 -> {
                drawHorizontalStripes(intArrayOf(1, 5), topLeft, size, color, fill)
                drawVerticalStripes(intArrayOf(1, 5), topLeft, size, color, fill)
            }
            0x1CC43 -> drawDiagonalCrosshatch(topLeft, size, color)
            0x1CC44 -> drawVerticalStripes(intArrayOf(0, 2, 4, 6), topLeft, size, color, fill)
            0x1CC45 -> drawHorizontalStripes(intArrayOf(0, 2, 4, 6), topLeft, size, color, fill)
            0x1CC46 -> drawSpeckleFill(frame = 0, topLeft, size, color, fill)
            0x1CC47 -> drawSpeckleFill(frame = 1, topLeft, size, color, fill)
        }
    }

    private fun DrawScope.drawHorizontalStripes(
        rows: IntArray,
        topLeft: Offset,
        size: Size,
        color: Color,
        fill: GridFill,
    ) {
        for (row in rows) {
            val top = topLeft.y + size.height * row / 8
            val bottom = topLeft.y + size.height * (row + 1) / 8
            fill.rect(this, color, Offset(topLeft.x, top), Size(size.width, bottom - top))
        }
    }

    private fun DrawScope.drawVerticalStripes(
        columns: IntArray,
        topLeft: Offset,
        size: Size,
        color: Color,
        fill: GridFill,
    ) {
        for (column in columns) {
            val left = topLeft.x + size.width * column / 8
            val right = topLeft.x + size.width * (column + 1) / 8
            fill.rect(this, color, Offset(left, topLeft.y), Size(right - left, size.height))
        }
    }

    /**
     * U+1CC43: two falling and two rising light diagonals per cell, parallel to the cell's
     * diagonals, so stripes leaving any edge enter the neighboring cell at the same point.
     */
    private fun DrawScope.drawDiagonalCrosshatch(topLeft: Offset, size: Size, color: Color) {
        val light = BuiltinGlyphs.lightLineWidth(size)
        val left = topLeft.x
        val right = topLeft.x + size.width
        val top = topLeft.y - light
        val bottom = topLeft.y + size.height + light
        val past = light / size.height
        clipRect(left, topLeft.y, right, topLeft.y + size.height) {
            for (stripe in -CROSSHATCH_STRIPES..CROSSHATCH_STRIPES) {
                val start = stripe.toFloat() / CROSSHATCH_STRIPES
                drawLine(
                    color,
                    Offset(left + size.width * (start - past), top),
                    Offset(left + size.width * (start + 1 + past), bottom),
                    light,
                )
                drawLine(
                    color,
                    Offset(right - size.width * (start - past), top),
                    Offset(right - size.width * (start + 1 + past), bottom),
                    light,
                )
            }
        }
    }

    /**
     * U+1CC46 (frame 0) and U+1CC47 (frame 1): complementary staggered dot grids on a 4 by 8 cell
     * grid so runs of either frame tile evenly across cells.
     */
    private fun DrawScope.drawSpeckleFill(
        frame: Int,
        topLeft: Offset,
        size: Size,
        color: Color,
        fill: GridFill,
    ) {
        for (row in 0 until 8) {
            if (row % 2 != frame) continue
            val top = topLeft.y + size.height * row / 8
            val bottom = topLeft.y + size.height * (row + 1) / 8
            val colParity = (row / 2 + frame) % 2
            for (column in 0 until 4) {
                if (column % 2 != colParity) continue
                val left = topLeft.x + size.width * column / 4
                val right = topLeft.x + size.width * (column + 1) / 4
                fill.rect(this, color, Offset(left, top), Size(right - left, bottom - top))
            }
        }
    }

    private const val CROSSHATCH_STRIPES = 2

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

    // --- Sixteenth and edge quarter blocks (U+1CE90 to U+1CEAF) ---

    /** U+1CE90 to U+1CE9F: one cell of a 4 by 4 grid, row-major from upper left to lower right. */
    private fun DrawScope.drawSixteenthBlock(
        index: Int,
        topLeft: Offset,
        size: Size,
        color: Color,
        fill: GridFill,
    ) {
        val row = index / 4
        val col = index % 4
        val left = topLeft.x + size.width * col / 4
        val right = topLeft.x + size.width * (col + 1) / 4
        val top = topLeft.y + size.height * row / 4
        val bottom = topLeft.y + size.height * (row + 1) / 4
        fill.rect(this, color, Offset(left, top), Size(right - left, bottom - top))
    }

    /**
     * U+1CEA0 to U+1CEAF: edge quarter blocks, each four digits (left, top, right, bottom) in
     * quarters of the cell (0 to 4). U+1CEA0, U+1CEA3, U+1CEA8, and U+1CEAB are the four
     * single-octant blocks omitted from U+1CD00 to U+1CDE5.
     */
    private val EDGE_QUARTER_BLOCKS =
        listOf(
            "2344", // 1CEA0: right half lower one quarter block (octant 8)
            "1344", // 1CEA1: right three quarters lower one quarter block
            "0334", // 1CEA2: left three quarters lower one quarter block
            "0324", // 1CEA3: left half lower one quarter block (octant 7)
            "0214", // 1CEA4: lower half left one quarter block
            "0114", // 1CEA5: lower three quarters left one quarter block
            "0013", // 1CEA6: upper three quarters left one quarter block
            "0012", // 1CEA7: upper half left one quarter block
            "0021", // 1CEA8: left half upper one quarter block (octant 1)
            "0031", // 1CEA9: left three quarters upper one quarter block
            "1041", // 1CEAA: right three quarters upper one quarter block
            "2041", // 1CEAB: right half upper one quarter block (octant 2)
            "3042", // 1CEAC: upper half right one quarter block
            "3043", // 1CEAD: upper three quarters right one quarter block
            "3144", // 1CEAE: lower three quarters right one quarter block
            "3244", // 1CEAF: lower half right one quarter block
        )

    private fun DrawScope.drawQuarterRect(
        rect: String,
        topLeft: Offset,
        size: Size,
        color: Color,
        fill: GridFill,
    ) {
        val left = topLeft.x + size.width * (rect[0] - '0') / 4
        val top = topLeft.y + size.height * (rect[1] - '0') / 4
        val right = topLeft.x + size.width * (rect[2] - '0') / 4
        val bottom = topLeft.y + size.height * (rect[3] - '0') / 4
        fill.rect(this, color, Offset(left, top), Size(right - left, bottom - top))
    }
}
