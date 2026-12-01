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

import android.graphics.Bitmap
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.google.vtfx.session.TerminalSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that the symbols for legacy computing are drawn as shapes that fill their cells (section
 * 7.3 of emulation.md), which no font on the test's system has glyphs for.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SDK])
class LegacyComputingTest {
    @get:Rule val composeRule = createComposeRule()

    private fun capture(session: TerminalSession, output: String): Bitmap {
        composeRule.setContent { Terminal(session, Modifier.size(300.dp, 200.dp)) }
        composeRule.waitForIdle()
        session.feed(output.toByteArray(Charsets.UTF_8))
        composeRule.waitForIdle()
        return composeRule.onRoot().captureToImage().asAndroidBitmap()
    }

    /**
     * Shows, without the cursor, [cells] cells in reverse video, which fill them with the default
     * foreground, on the first row, and [text] on the third. Returns the runs of pixels of the
     * default foreground along a pixel row of the first row and along the pixel row of the third
     * row that has the most of them.
     */
    private fun foregroundRuns(cells: Int, text: String): Pair<List<IntRange>, List<IntRange>> {
        val filled = " ".repeat(cells)
        val bitmap =
            capture(TerminalSession({}), "\u001b[?25l\u001b[7m$filled\u001b[m\r\n\r\n$text")
        val rowHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val y =
            (2 * rowHeight until 3 * rowHeight).maxBy { y ->
                (0 until bitmap.width).count { bitmap.getPixel(it, y) == FOREGROUND }
            }
        return Pair(runs(bitmap, 0), runs(bitmap, y))
    }

    private fun runs(bitmap: Bitmap, y: Int): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        var x = 0
        while (x < bitmap.width) {
            if (bitmap.getPixel(x, y) != FOREGROUND) {
                x++
                continue
            }
            val start = x
            while (x < bitmap.width && bitmap.getPixel(x, y) == FOREGROUND) x++
            runs += start until x
        }
        return runs
    }

    @Test
    fun aRowOfSextantsIsUnbroken() {
        // U+1FB0B BLOCK SEXTANT-34: the middle third of the cell.
        val (cells, sextants) = foregroundRuns(4, "\uD83E\uDF0B".repeat(4))

        assertEquals(cells, sextants)
    }

    @Test
    fun aRowOfHeavyHorizontalFillsIsUnbroken() {
        val (cells, fills) = foregroundRuns(4, "\uD83E\uDF97".repeat(4))

        assertEquals(cells, fills)
    }

    /**
     * Shows [text] under the focused block cursor, which the default foreground fills, and returns
     * how many pixels of the default foreground are left after the character is drawn over it in
     * the default background.
     */
    private fun cursorPixelsLeftOver(text: String): Int {
        val session = TerminalSession({})
        composeRule.setContent { Terminal(session, Modifier.size(300.dp, 200.dp)) }
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { click(Offset(5f, 5f)) }
        session.feed("$text\u001b[1;1H".toByteArray(Charsets.UTF_8))
        composeRule.waitForIdle()
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        return (0 until bitmap.height).sumOf { y ->
            (0 until bitmap.width).count { x -> bitmap.getPixel(x, y) == FOREGROUND }
        }
    }

    @Test
    fun aSextantUnderTheCursorLeavesTheOtherSextants() {
        // U+1FB3B BLOCK SEXTANT-23456 leaves sextant 1, the upper left, of the cursor.
        assertEquals(UPPER_LEFT_SEXTANT_PIXELS, cursorPixelsLeftOver("\uD83E\uDF3B"))
    }

    @Test
    fun picturesAndUnassignedLegacyPointsAreLeftToFonts() {
        for (cp in 0x1FBB0..0x1FBCD) {
            assertFalse("U+%05X should be left to fonts".format(cp), LegacyComputing.isDrawn(cp))
        }
        for (cp in 0x1FBCE..0x1FBF9) {
            assertTrue("U+%05X should be drawn".format(cp), LegacyComputing.isDrawn(cp))
        }
        for (cp in 0x1FBFA..0x1FBFF) {
            assertFalse("U+%05X should be left to fonts".format(cp), LegacyComputing.isDrawn(cp))
        }
    }

    @Test
    fun thirdBlocksJoinAcrossRowsWithoutSeams() {
        // Row 0 measures cell size; rows 2..4 stack U+1FBCE (left 2/3) and U+1FBCF (left 1/3).
        val bitmap =
            capture(
                TerminalSession({}),
                "\u001b[?25l\u001b[7m \u001b[m\r\n\r\n" +
                    "\uD83E\uDFCE \uD83E\uDFCF\r\n" +
                    "\uD83E\uDFCE \uD83E\uDFCF\r\n" +
                    "\uD83E\uDFCE \uD83E\uDFCF",
            )
        val cellWidth = (0 until bitmap.width).first { bitmap.getPixel(it, 0) != FOREGROUND }
        val cellHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val startY = 2 * cellHeight + 2
        val endY = 5 * cellHeight - 2

        // Unbroken vertical column across all three rows for both U+1FBCE and U+1FBCF.
        for (y in startY..endY) {
            assertEquals("U+1FBCE at y=$y", FOREGROUND, bitmap.getPixel(1, y))
            assertEquals("U+1FBCF at y=$y", FOREGROUND, bitmap.getPixel(2 * cellWidth + 1, y))
        }
        // U+1FBCE covers the middle of the cell width; U+1FBCF stops before it.
        assertEquals(FOREGROUND, bitmap.getPixel(cellWidth / 2, startY))
        assertEquals(BACKGROUND, bitmap.getPixel(2 * cellWidth + cellWidth / 2, startY))
    }

    @Test
    fun centeredQuarterBlocksJoinAcrossRowsAndColumns() {
        // U+1FBE5 above U+1FBE4 joins vertically; U+1FBE7 left of U+1FBE6 joins horizontally.
        val bitmap =
            capture(
                TerminalSession({}),
                "\u001b[?25l\u001b[7m \u001b[m\r\n\r\n" +
                    "\uD83E\uDFE5 \uD83E\uDFE7\uD83E\uDFE6\r\n" +
                    "\uD83E\uDFE4",
            )
        val cellWidth = (0 until bitmap.width).first { bitmap.getPixel(it, 0) != FOREGROUND }
        val cellHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val midX = cellWidth / 2
        val row2MidY = 2 * cellHeight + cellHeight / 2
        val row3MidY = 3 * cellHeight + cellHeight / 2

        for (y in row2MidY + 1 until row3MidY) {
            assertEquals("vertical join at y=$y", FOREGROUND, bitmap.getPixel(midX, y))
        }
        for (x in 2 * cellWidth + cellWidth / 2 + 1 until 3 * cellWidth + cellWidth / 2) {
            assertEquals("horizontal join at x=$x", FOREGROUND, bitmap.getPixel(x, row2MidY))
        }
    }

    @Test
    fun justifiedQuarterCirclesMeetAtTheSharedCorner() {
        // 2x2 circle: 1FBEE 1FBED over 1FBEC 1FBEF meets at (cellWidth, 3 * cellHeight).
        val bitmap =
            capture(
                TerminalSession({}),
                "\u001b[?25l\u001b[7m \u001b[m\r\n\r\n" +
                    "\uD83E\uDFEE\uD83E\uDFED\r\n" +
                    "\uD83E\uDFEC\uD83E\uDFEF",
            )
        val cellWidth = (0 until bitmap.width).first { bitmap.getPixel(it, 0) != FOREGROUND }
        val cellHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val cornerY = 3 * cellHeight

        for (dy in -2..2) {
            for (dx in -2..2) {
                assertEquals(
                    "shared center ($dx, $dy)",
                    FOREGROUND,
                    bitmap.getPixel(cellWidth + dx, cornerY + dy),
                )
            }
        }
    }

    @Test
    fun cellDiagonalsMeetAtTheSharedEdge() {
        // U+1FBD0 (middle right to lower left) + U+1FBD1 (upper right to middle left) meet at
        // the middle of the vertical boundary between columns 0 and 1.
        val bitmap =
            capture(
                TerminalSession({}),
                "\u001b[?25l\u001b[7m \u001b[m\r\n\r\n\uD83E\uDFD0\uD83E\uDFD1",
            )
        val cellWidth = (0 until bitmap.width).first { bitmap.getPixel(it, 0) != FOREGROUND }
        val cellHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val midY = 2 * cellHeight + cellHeight / 2

        assertTrue(
            "left of join should have ink",
            (-1..1).any { bitmap.getPixel(cellWidth - 1, midY + it) != BACKGROUND },
        )
        assertTrue(
            "right of join should have ink",
            (-1..1).any { bitmap.getPixel(cellWidth, midY + it) != BACKGROUND },
        )
    }

    @Test
    fun segmentedDigitsDrawTenDistinctGlyphs() {
        val digits = (0x1FBF0..0x1FBF9).joinToString("") { String(Character.toChars(it)) }
        val bitmap = capture(TerminalSession({}), "\u001b[?25l\u001b[7m \u001b[m\r\n\r\n$digits")
        val cellWidth = (0 until bitmap.width).first { bitmap.getPixel(it, 0) != FOREGROUND }
        val cellHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val patterns =
            (0 until 10).map { i ->
                val x0 = i * cellWidth
                val y0 = 2 * cellHeight
                buildString {
                    for (y in y0 until y0 + cellHeight) {
                        for (x in x0 until x0 + cellWidth) {
                            append(if (bitmap.getPixel(x, y) != BACKGROUND) '#' else '.')
                        }
                    }
                }
            }

        assertTrue("every digit should draw ink", patterns.all { '#' in it })
        assertEquals("all ten digits should be distinct", 10, patterns.toSet().size)
    }

    private companion object {
        /** The default foreground of the default style. */
        const val FOREGROUND = 0xFFE5E5E5.toInt()

        /** The default background of the default style. */
        const val BACKGROUND = 0xFF000000.toInt()

        /** The pixels of a sixth of a cell at the test's density. */
        const val UPPER_LEFT_SEXTANT_PIXELS = 20
    }
}
