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
 * Checks that the block mosaics of Symbols for Legacy Computing Supplement are drawn as shapes that
 * join across cells (section 7.3 of emulation.md).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SDK])
class LegacyComputingSupplementTest {
    @get:Rule val composeRule = createComposeRule()

    private fun capture(session: TerminalSession, output: String): Bitmap {
        composeRule.setContent { Terminal(session, Modifier.size(300.dp, 200.dp)) }
        composeRule.waitForIdle()
        session.feed(output.toByteArray(Charsets.UTF_8))
        composeRule.waitForIdle()
        return composeRule.onRoot().captureToImage().asAndroidBitmap()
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
    fun octantPatternsMatchUnicodeOrderAndSkipExistingBlocks() {
        val patterns = (0x1CD00..0x1CDE5).map { LegacyComputingSupplement.octantPattern(it) }
        val excluded = LegacyComputingSupplement.OCTANT_EXCLUDED.toSet()

        assertEquals(230, patterns.size)
        assertEquals(26, excluded.size)
        assertTrue(patterns.zipWithNext().all { (a, b) -> a < b })
        assertEquals((0..255).toSet(), patterns.toSet() + excluded)
        assertTrue((patterns.toSet() intersect excluded).isEmpty())

        // Spot checks against Unicode 16.0 character names.
        assertEquals(0b00000100, LegacyComputingSupplement.octantPattern(0x1CD00)) // OCTANT-3
        assertEquals(0b00000110, LegacyComputingSupplement.octantPattern(0x1CD01)) // OCTANT-23
        assertEquals(0b00000111, LegacyComputingSupplement.octantPattern(0x1CD02)) // OCTANT-123
        assertEquals(0b00001000, LegacyComputingSupplement.octantPattern(0x1CD03)) // OCTANT-4
        assertEquals(0b00001100, LegacyComputingSupplement.octantPattern(0x1CD06)) // OCTANT-34
        assertEquals(0b00110000, LegacyComputingSupplement.octantPattern(0x1CD27)) // OCTANT-56
        assertEquals(0b11111101, LegacyComputingSupplement.octantPattern(0x1CDE4)) // OCTANT-1345678
        assertEquals(0b11111110, LegacyComputingSupplement.octantPattern(0x1CDE5)) // OCTANT-2345678
    }

    @Test
    fun aRowOfOctantsIsUnbroken() {
        // U+1CD06 BLOCK OCTANT-34: the second quarter row across the full cell width.
        val filled = " ".repeat(4)
        val octants = String(Character.toChars(0x1CD06)).repeat(4)
        val bitmap =
            capture(TerminalSession({}), "\u001b[?25l\u001b[7m$filled\u001b[m\r\n\r\n$octants")
        val rowHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val y =
            (2 * rowHeight until 3 * rowHeight).maxBy { rowY ->
                (0 until bitmap.width).count { bitmap.getPixel(it, rowY) == FOREGROUND }
            }

        assertEquals(runs(bitmap, 0), runs(bitmap, y))
    }

    @Test
    fun aColumnOfOctantsJoinsAcrossRowsWithoutSeams() {
        // U+1CDE5 BLOCK OCTANT-2345678 fills the entire right half of the cell.
        val octant = String(Character.toChars(0x1CDE5))
        val bitmap =
            capture(
                TerminalSession({}),
                "\u001b[?25l\u001b[7m \u001b[m\r\n\r\n$octant\r\n$octant\r\n$octant",
            )
        val cellWidth = (0 until bitmap.width).first { bitmap.getPixel(it, 0) != FOREGROUND }
        val cellHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val rightX = cellWidth - 1

        for (y in 2 * cellHeight + 2 until 5 * cellHeight - 2) {
            assertEquals("vertical join at y=$y", FOREGROUND, bitmap.getPixel(rightX, y))
        }
    }

    @Test
    fun anOctantUnderTheCursorLeavesTheMissingOctant() {
        val session = TerminalSession({})
        composeRule.setContent { Terminal(session, Modifier.size(300.dp, 200.dp)) }
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { click(Offset(5f, 5f)) }
        // U+1CDE5 BLOCK OCTANT-2345678 leaves octant 1 (the upper left eighth) of the cursor.
        val octant = String(Character.toChars(0x1CDE5))
        session.feed("$octant\u001b[1;1H".toByteArray(Charsets.UTF_8))
        composeRule.waitForIdle()
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val leftover =
            (0 until bitmap.height).sumOf { y ->
                (0 until bitmap.width).count { x -> bitmap.getPixel(x, y) == FOREGROUND }
            }

        assertEquals(FOREGROUND, bitmap.getPixel(0, 0))
        assertTrue("only octant 1 should remain, got $leftover pixels", leftover in 12..24)
    }

    @Test
    fun picturesAndUnassignedSupplementPointsAreLeftToFonts() {
        val drawn =
            (0x1CC1B..0x1CC47).toSet() +
                (0x1CD00..0x1CDE5) +
                (0x1CE09..0x1CE0A) +
                (0x1CE16..0x1CE19) +
                (0x1CE51..0x1CEAF)
        for (cp in 0x1CC00..0x1CEBF) {
            if (cp in drawn) {
                assertTrue(
                    "U+%05X should be drawn".format(cp),
                    LegacyComputingSupplement.isDrawn(cp),
                )
            } else {
                assertFalse(
                    "U+%05X should be left to fonts".format(cp),
                    LegacyComputingSupplement.isDrawn(cp),
                )
            }
        }
    }

    @Test
    fun separatedQuadrantsAndSextantsLeaveGapsBetweenSubCells() {
        val quad = String(Character.toChars(0x1CC2F))
        val sextant = String(Character.toChars(0x1CE8F))
        val bitmap =
            capture(TerminalSession({}), "\u001b[?25l\u001b[7m \u001b[m\r\n\r\n$quad$sextant")
        val cellWidth = (0 until bitmap.width).first { bitmap.getPixel(it, 0) != FOREGROUND }
        val cellHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val rowY = 2 * cellHeight

        // U+1CC2F: all four quadrant centers have ink, and the cell boundary between col 0 and
        // col 1 is a background gap.
        assertEquals(FOREGROUND, bitmap.getPixel(cellWidth / 4, rowY + cellHeight / 4))
        assertEquals(FOREGROUND, bitmap.getPixel(cellWidth * 3 / 4, rowY + cellHeight * 3 / 4))
        assertEquals(BACKGROUND, bitmap.getPixel(0, rowY + cellHeight / 2))
        assertEquals(BACKGROUND, bitmap.getPixel(cellWidth / 2, rowY + cellHeight / 2))

        // U+1CE8F: top, middle, and bottom sextant rows all have ink, separated vertically.
        val sLeft = cellWidth + cellWidth / 4
        assertEquals(FOREGROUND, bitmap.getPixel(sLeft, rowY + cellHeight / 6))
        assertEquals(FOREGROUND, bitmap.getPixel(sLeft, rowY + cellHeight / 2))
        assertEquals(FOREGROUND, bitmap.getPixel(sLeft, rowY + cellHeight * 5 / 6))
    }

    @Test
    fun circleSegmentsJoinAcrossCellEdges() {
        // Inner 2x2 circle: U+1CC35 U+1CC36 over U+1CC39 U+1CC3A.
        val top = String(Character.toChars(0x1CC35)) + String(Character.toChars(0x1CC36))
        val bottom = String(Character.toChars(0x1CC39)) + String(Character.toChars(0x1CC3A))
        val bitmap =
            capture(
                TerminalSession({}),
                "\u001b[?25l\u001b[7m \u001b[m\r\n\r\n$top\r\n$bottom",
            )
        val cellWidth = (0 until bitmap.width).first { bitmap.getPixel(it, 0) != FOREGROUND }
        val cellHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val topRowY = 2 * cellHeight

        // Top of the 2x2 circle meets across the boundary between col 0 and col 1.
        assertTrue(
            "left side of top arc should have ink",
            (0..2).any { bitmap.getPixel(cellWidth - 1, topRowY + it) != BACKGROUND },
        )
        assertTrue(
            "right side of top arc should have ink",
            (0..2).any { bitmap.getPixel(cellWidth, topRowY + it) != BACKGROUND },
        )
    }

    @Test
    fun horizontalAndVerticalFillsJoinAcrossCells() {
        val filled = " ".repeat(4)
        val sparseH = String(Character.toChars(0x1CC40)).repeat(4)
        val sparseV = String(Character.toChars(0x1CC41))
        val bitmap =
            capture(
                TerminalSession({}),
                "\u001b[?25l\u001b[7m$filled\u001b[m\r\n\r\n$sparseH\r\n$sparseV\r\n$sparseV\r\n$sparseV",
            )
        val cellWidth = (0 until bitmap.width).first { bitmap.getPixel(it, 0) != FOREGROUND }
        val rowHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val hY =
            (2 * rowHeight until 3 * rowHeight).maxBy { y ->
                (0 until bitmap.width).count { bitmap.getPixel(it, y) == FOREGROUND }
            }
        assertEquals(runs(bitmap, 0), runs(bitmap, hY))

        // Vertical fill stripes run unbroken across rows 3..5.
        val vX =
            (0 until cellWidth).first { x ->
                bitmap.getPixel(x, 3 * rowHeight + 2) == FOREGROUND
            }
        for (y in 3 * rowHeight + 2 until 6 * rowHeight - 2) {
            assertEquals("vertical fill at y=$y", FOREGROUND, bitmap.getPixel(vX, y))
        }
    }

    @Test
    fun edgeQuarterBlocksJoinAcrossColumnsAndRows() {
        // U+1CEAB (right half upper quarter) + U+1CEA8 (left half upper quarter) join across the
        // column boundary; U+1CEAE (lower 3/4 right quarter) over U+1CEAC (upper half right
        // quarter) joins across the row boundary.
        val c1 = String(Character.toChars(0x1CEAB)) + String(Character.toChars(0x1CEA8))
        val top = String(Character.toChars(0x1CEAE))
        val bottom = String(Character.toChars(0x1CEAC))
        val bitmap =
            capture(
                TerminalSession({}),
                "\u001b[?25l\u001b[7m \u001b[m\r\n\r\n$c1 $top\r\n   $bottom",
            )
        val cellWidth = (0 until bitmap.width).first { bitmap.getPixel(it, 0) != FOREGROUND }
        val cellHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val row2Top =
            (2 * cellHeight until bitmap.height).first { y ->
                bitmap.getPixel(cellWidth, y) == FOREGROUND
            }

        for (x in cellWidth - 2..cellWidth + 2) {
            assertEquals("horizontal join at x=$x", FOREGROUND, bitmap.getPixel(x, row2Top))
        }
        val rightEdgeX = 4 * cellWidth - 1
        for (y in 2 * cellHeight + cellHeight / 2 until 3 * cellHeight + cellHeight / 3) {
            assertEquals("vertical join at y=$y", FOREGROUND, bitmap.getPixel(rightEdgeX, y))
        }
    }

    @Test
    fun edgeBoxDrawingsJoinBoxDrawingLines() {
        // U+2500 (light horizontal) followed by U+1CC1B (light horizontal and upper right) forms
        // one unbroken horizontal stroke across both cells.
        val pair = "\u2500" + String(Character.toChars(0x1CC1B))
        val bitmap = capture(TerminalSession({}), "\u001b[?25l\u001b[7m  \u001b[m\r\n\r\n$pair")
        val rowHeight = (0 until bitmap.height).first { bitmap.getPixel(0, it) != FOREGROUND }
        val midY =
            (2 * rowHeight until 3 * rowHeight).maxBy { y ->
                (0 until bitmap.width).count { bitmap.getPixel(it, y) == FOREGROUND }
            }

        assertEquals(runs(bitmap, 0), runs(bitmap, midY))
    }

    private companion object {
        /** The default foreground of the default style. */
        const val FOREGROUND = 0xFFE5E5E5.toInt()

        /** The default background of the default style. */
        const val BACKGROUND = 0xFF000000.toInt()
    }
}
