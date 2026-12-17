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

package com.google.vtfx.core

import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/**
 * Checks that the SoA and chunked-slab [Scrollback] matches [CompactLine] across eviction, chunk
 * wraparound, ring growth with non-zero head, memory-budget eviction, reflow, and anchors.
 */
class ScrollbackTest {
    private val red = CellStyle.Default.withForeground(TerminalColor.indexed(1))
    private val green = CellStyle.Default.withForeground(TerminalColor.indexed(2))
    private val blueBg = CellStyle.Default.withBackground(TerminalColor.indexed(4))
    private val underlined = CellStyle.Default.withUnderline(UnderlineStyle.Curly)

    private fun Terminal.write(text: String) {
        write(text.toByteArray(Charsets.UTF_8))
    }

    private fun Line.write(
        column: Int,
        text: String,
        style: CellStyle = CellStyle.Default,
        link: Int = 0,
        underlineColor: Int = 0,
    ) {
        var x = column
        text.codePoints().forEach { codePoint ->
            val width = CharWidth.of(codePoint)
            if (x + width > columns) return@forEach
            set(x, codePoint, width, style, link, underlineColor)
            x += width
        }
    }

    private fun makeVariedLine(index: Int, columns: Int): Line {
        val line =
            when (index % 9) {
                0 -> Line(columns) // blank
                1 -> Line(columns).apply { write(0, "short-$index") } // plain short (<= 32)
                2 ->
                    Line(columns).apply {
                        val s = "long-plain-line-$index-".repeat(3).take(columns)
                        write(0, s)
                    } // plain long (> 32)
                3 ->
                    Line(columns, blueBg.erased()).apply {
                        write(0, "erased-$index", blueBg.erased())
                    } // non-default trailing style, uniform
                4 ->
                    Line(columns).apply {
                        write(0, "uniform-diff-$index", red)
                    } // uniform style != trailingStyle
                5 ->
                    Line(columns).apply {
                        val half = minOf(columns / 2, 40)
                        for (c in 0 until half) {
                            write(c, "${('a' + (c + index) % 26)}", if (c % 2 == 0) red else green)
                        }
                    } // mixed styles (> 32 when columns >= 80)
                6 ->
                    Line(columns).apply {
                        if (columns >= 1) {
                            write(0, "e")
                            combine(0, 0x0301)
                            combine(0, 0x0302)
                        }
                        if (columns >= 4) {
                            write(2, "😀")
                            combine(2, 0xFE0F)
                        }
                        if (columns >= 8) write(5, "k$index", red)
                    } // clusters + styles
                7 ->
                    Line(columns).apply {
                        write(
                            0,
                            "link-$index",
                            underlined,
                            link = 1 + (index % 7),
                            underlineColor = TerminalColor.indexed(1 + (index % 15)).bits,
                        )
                    } // links + underline colors
                else ->
                    Line(columns).apply {
                        write(0, "mix-$index", red)
                        if (columns >= 12) erase(6, 10, blueBg.erased())
                    } // erased background before end
            }
        line.isWrapped = (index % 4 == 0)
        return line
    }

    @Test
    fun chunkWraparoundAndRecyclingMatchCompactLineAndEstimatedBytes() {
        val capacity = 96
        val scrollback = Scrollback(capacity)
        val reference = ArrayDeque<CompactLine>()
        var referenceBytes = 0L

        // Push 600 varied lines of 80 columns (> 10 code chunks and > 20 style chunks) so chunks
        // allocate, retire, recycle, and wrap around both ring buffers repeatedly.
        for (i in 0 until 600) {
            val line = makeVariedLine(i, 80)
            val compact = line.compact()
            scrollback.push(line)

            reference.addLast(compact)
            referenceBytes += compact.estimatedBytes
            val budget = capacity * (Scrollback.BYTES_PER_LINE + 80 * Scrollback.BYTES_PER_CELL)
            while (reference.size > capacity || (referenceBytes > budget && reference.size > 1)) {
                referenceBytes -= reference.removeFirst().estimatedBytes
            }

            assertEquals(reference.size, scrollback.size, "size at push $i")
            assertEquals(referenceBytes, scrollback.estimatedBytes(), "bytes at push $i")
        }

        val actualLinks = mutableListOf<Int>()
        val expectedLinks = mutableListOf<Int>()
        scrollback.forEachLink { actualLinks += it }
        reference.forEach { it.forEachLink { id -> expectedLinks += id } }
        assertEquals(expectedLinks, actualLinks)

        for (i in 0 until reference.size) {
            val expected = reference[i].expand()
            val actual = scrollback[i]
            assertEquals(expected.columns, actual.columns, "columns at $i")
            assertTrue(actual.contentEquals(expected), "content at $i")
            assertEquals(reference[i].isWrapped, scrollback.isWrapped(i), "wrapped at $i")
            assertEquals(expected.isWrapped, actual.isWrapped, "expanded wrapped at $i")
        }
    }

    @Test
    fun growRingWithNonZeroHeadPreservesAllLazyArrays() {
        // Trigger budget eviction before the ring reaches capacity so head > 0 when growRing runs.
        val capacity = 64
        val scrollback = Scrollback(capacity)
        val expected = ArrayDeque<CompactLine>()
        var expectedBytes = 0L

        fun pushBoth(line: Line) {
            val compact = line.compact()
            scrollback.push(line)
            expected.addLast(compact)
            expectedBytes += compact.estimatedBytes
            val budget =
                capacity * (Scrollback.BYTES_PER_LINE + line.columns * Scrollback.BYTES_PER_CELL)
            while (expected.size > capacity || (expectedBytes > budget && expected.size > 1)) {
                expectedBytes -= expected.removeFirst().estimatedBytes
            }
        }

        // Fill initial ring (16) partially with every lazy feature present.
        for (i in 0 until 12) pushBoth(makeVariedLine(i, 40))

        // Force budget eviction with heavy combining lines at narrow width so head advances > 0.
        val heavyCluster = "e" + "\u0301".repeat(Line.MAX_CLUSTER_LENGTH - 1)
        for (i in 0 until 6) {
            val heavy = Line(10)
            for (c in 0 until 10) {
                heavy.write(c, "e", if (c % 2 == 0) red else green, link = 5)
                repeat(Line.MAX_CLUSTER_LENGTH - 1) { heavy.combine(c, 0x0301) }
            }
            pushBoth(heavy)
            assertEquals(heavyCluster, scrollback[scrollback.size - 1].textAt(0))
        }

        // Now push enough wide lines to grow ringCap across 16 -> 32 -> 64 while head > 0.
        for (i in 0 until 80) pushBoth(makeVariedLine(i + 100, 60))

        assertEquals(expected.size, scrollback.size)
        assertEquals(expectedBytes, scrollback.estimatedBytes())
        for (i in 0 until expected.size) {
            assertTrue(scrollback[i].contentEquals(expected[i].expand()), "line $i")
            assertEquals(expected[i].isWrapped, scrollback.isWrapped(i), "wrapped $i")
        }
    }

    @Test
    fun plainFastPathEvictingRichLinesAndClearResetWorkCleanly() {
        val scrollback = Scrollback(10)
        // Fill with rich lines (styles, clusters, links, underline colors, trailing style).
        for (i in 0 until 10) scrollback.push(makeVariedLine(i + 3, 50))
        // Evict all 10 rich lines using plain lines (exercises addPlainAfterSlowDrop), then evict
        // 20 more plain lines (exercises in-place addPlainLine fast path).
        for (i in 0 until 30) {
            val plain = Line(50)
            if (i % 3 != 0) plain.write(0, "plain-$i")
            plain.isWrapped = (i % 2 == 0)
            scrollback.push(plain)
        }

        assertEquals(10, scrollback.size)
        assertEquals(40L, scrollback.pushes)
        for (i in 0 until 10) {
            val idx = 20 + i
            val line = scrollback[i]
            if (idx % 3 == 0) {
                assertEquals(0, line.contentEnd(), "blank line $i")
            } else {
                assertEquals(
                    "plain-$idx",
                    buildString {
                        for (c in 0 until line.contentEnd()) append(line.textAt(c))
                    },
                )
            }
            assertEquals(idx % 2 == 0, scrollback.isWrapped(i))
        }

        val genBefore = scrollback.generation
        scrollback.clear()
        assertEquals(genBefore + 1, scrollback.generation)
        assertEquals(0, scrollback.size)
        assertEquals(0L, scrollback.estimatedBytes())
        assertEquals(0, scrollback.anchorCount())

        // Pushing again after clear works cleanly.
        val after = Line(20).apply { write(0, "after-clear", red) }
        scrollback.push(after)
        assertEquals(1, scrollback.size)
        assertTrue(scrollback[0].contentEquals(after))
        assertEquals(after.compact().estimatedBytes.toLong(), scrollback.estimatedBytes())
    }

    @Test
    fun capacityOneCarriesAnchorsAcrossPlainAndGeneralPushes() {
        val terminal =
            Terminal(
                columns = 10,
                rows = 2,
                limits = TerminalLimits(scrollbackLines = 1),
                colors = TerminalColorScheme.Dark,
                cursorStyle = CursorStyle.Default,
            )
        // Transmit 1x1 RGB image with id=1 and place a 4-row placement on row 0.
        terminal.write("\u001b_Ga=t,i=1,f=24,s=1,v=1,q=2;AAAA\u001b\\")
        terminal.write("\u001b_Ga=p,i=1,c=1,r=4,C=1,q=2\u001b\\")
        // Scroll row 0 into the 1-line scrollback, then push a plain line and a styled line.
        terminal.write("\u001b[2;1H\n")
        assertEquals(1, terminal.scrollbackSize)
        assertEquals(1, terminal.scrollbackAnchorCount())
        // Plain line evicts the anchored line in scrollback; placement moves down to the new line.
        terminal.write("plain\r\n")
        assertEquals(1, terminal.scrollbackSize)
        assertEquals(1, terminal.scrollbackAnchorCount())
        assertEquals(-1, terminal.snapshot(scrollOffset = 1).imagePlacements.single().row)
        // Styled line evicts again; placement still has 2 rows left.
        terminal.write("\u001b[31mred\u001b[0m\r\n")
        assertEquals(1, terminal.scrollbackAnchorCount())
        assertEquals(-2, terminal.snapshot(scrollOffset = 1).imagePlacements.single().row)
        // Third eviction leaves 1 row; fourth deletes the placement.
        terminal.write("third\r\n")
        assertEquals(1, terminal.scrollbackAnchorCount())
        terminal.write("fourth\r\n")
        assertEquals(0, terminal.scrollbackAnchorCount())
        assertEquals(0, terminal.graphicsLayer.placementCount)
    }

    @Test
    fun oversizedLineExceedingChunkSizeRoundTripsAndRetiresCleanly() {
        val scrollback = Scrollback(4)
        val wide = Line(5000)
        for (c in 0 until 5000) {
            wide.set(c, 'a'.code + (c % 26), 1, if (c % 2 == 0) red else green)
        }
        val expected = wide.compact()
        scrollback.push(wide)
        assertEquals(expected.estimatedBytes.toLong(), scrollback.estimatedBytes())
        assertTrue(scrollback[0].contentEquals(wide))

        // Push enough small lines to evict the oversized line and recycle normal chunks.
        for (i in 0 until 10) {
            val small =
                Line(20).apply { write(0, "small-$i", if (i % 2 == 0) red else CellStyle.Default) }
            scrollback.push(small)
        }
        assertEquals(4, scrollback.size)
        assertEquals(
            "small-9",
            buildString {
                val line = scrollback[3]
                for (c in 0 until line.contentEnd()) append(line.textAt(c))
            },
        )
    }

    @Test
    fun randomizedOperationsMatchCompactLineReference() {
        val random = Random(20261216L)
        for (capacity in listOf(1, 2, 15, 16, 17, 64)) {
            val scrollback = Scrollback(capacity)
            val reference = ArrayDeque<CompactLine>()
            var refBytes = 0L
            for (step in 0 until 150) {
                when (random.nextInt(20)) {
                    0 -> {
                        scrollback.clear()
                        reference.clear()
                        refBytes = 0L
                    }
                    1 -> {
                        val count = random.nextInt(capacity + 5)
                        val newLines =
                            List(count) { makeVariedLine(step * 100 + it, 1 + random.nextInt(40)) }
                        val nextLine = Line(10)
                        scrollback.replaceAll(newLines, nextLine)
                        reference.clear()
                        refBytes = 0L
                        val drop = newLines.size - minOf(newLines.size, capacity)
                        for (l in newLines.subList(drop, newLines.size)) {
                            val c = l.compact()
                            reference.addLast(c)
                            refBytes += c.estimatedBytes
                            val budget =
                                capacity *
                                    (Scrollback.BYTES_PER_LINE +
                                        l.columns * Scrollback.BYTES_PER_CELL)
                            while (
                                reference.size > capacity ||
                                    (refBytes > budget && reference.size > 1)
                            ) {
                                refBytes -= reference.removeFirst().estimatedBytes
                            }
                        }
                    }
                    else -> {
                        val cols = 1 + random.nextInt(80)
                        val line = makeVariedLine(random.nextInt(1000), cols)
                        val compact = line.compact()
                        scrollback.push(line)
                        reference.addLast(compact)
                        refBytes += compact.estimatedBytes
                        val budget =
                            capacity *
                                (Scrollback.BYTES_PER_LINE + cols * Scrollback.BYTES_PER_CELL)
                        while (
                            reference.size > capacity || (refBytes > budget && reference.size > 1)
                        ) {
                            refBytes -= reference.removeFirst().estimatedBytes
                        }
                    }
                }
                assertEquals(reference.size, scrollback.size, "cap=$capacity step=$step size")
                assertEquals(
                    refBytes,
                    scrollback.estimatedBytes(),
                    "cap=$capacity step=$step bytes",
                )
                if (reference.isNotEmpty()) {
                    val idx = random.nextInt(reference.size)
                    assertTrue(
                        scrollback[idx].contentEquals(reference[idx].expand()),
                        "cap=$capacity step=$step idx=$idx",
                    )
                    assertEquals(reference[idx].isWrapped, scrollback.isWrapped(idx))
                }
            }
        }
    }

    @Test
    fun boundsAndZeroCapacityAreChecked() {
        val zero = Scrollback(0)
        assertFailsWith<IllegalArgumentException> { zero.push(Line(10)) }
        assertFailsWith<IndexOutOfBoundsException> { zero[0] }
        assertFailsWith<IndexOutOfBoundsException> { zero.isWrapped(0) }

        val sb = Scrollback(4)
        sb.push(Line(10))
        assertFalse(sb.isWrapped(0))
        assertFailsWith<IndexOutOfBoundsException> { sb[-1] }
        assertFailsWith<IndexOutOfBoundsException> { sb[1] }
        assertFailsWith<IndexOutOfBoundsException> { sb.isWrapped(-1) }
        assertFailsWith<IndexOutOfBoundsException> { sb.isWrapped(1) }
    }
}
