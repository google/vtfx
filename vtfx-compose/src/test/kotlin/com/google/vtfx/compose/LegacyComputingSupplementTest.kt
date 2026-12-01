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

    private companion object {
        /** The default foreground of the default style. */
        const val FOREGROUND = 0xFFE5E5E5.toInt()
    }
}
