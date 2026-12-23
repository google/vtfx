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
 * Checks that the SoA and chunked-slab [Scrollback] preserves lines across round-trips, eviction,
 * chunk wraparound, ring growth with non-zero head, memory-budget eviction, reflow, and anchors.
 */
class ScrollbackTest {
    private val red = CellStyle.Default.withForeground(TerminalColor.indexed(1))
    private val green = CellStyle.Default.withForeground(TerminalColor.indexed(2))
    private val blueBg = CellStyle.Default.withBackground(TerminalColor.indexed(4))
    private val underlined = CellStyle.Default.withUnderline(UnderlineStyle.Curly)

    private data class ExpectedLine(
        val line: Line,
        val estimatedBytes: Int,
        val links: List<Int>,
    )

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

    private fun roundTrip(line: Line): Line {
        val scrollback = Scrollback(1)
        scrollback.push(line)
        return scrollback[0]
    }

    private fun estimatedBytesFor(line: Line): Long {
        val scrollback = Scrollback(1)
        scrollback.push(line)
        return scrollback.estimatedBytes()
    }

    private fun assertRoundTrip(line: Line) {
        val scrollback = Scrollback(1)
        scrollback.push(line)
        val expanded = scrollback[0]
        assertEquals(line.columns, expanded.columns)
        assertTrue(expanded.contentEquals(line), "content")
        assertEquals(line.isWrapped, scrollback.isWrapped(0), "scrollback wrapped")
        assertEquals(line.isWrapped, expanded.isWrapped, "expanded wrapped")
    }

    /**
     * Independent reference calculation for a line's estimated byte size and referenced links,
     * scanning the full arrays without relying on [Line.touchedEnd] or [Line.allClearStyle].
     */
    private fun snapshotExpected(line: Line): ExpectedLine {
        val cols = line.columns
        val codes = line.codes
        val styles = line.styles
        var end = cols
        while (end > 0 && codes[end - 1] == Line.BLANK) end--
        val trailingStyle = if (cols == 0) 0L else styles[cols - 1]
        var styleEnd = cols
        while (styleEnd > end && styles[styleEnd - 1] == trailingStyle) styleEnd--
        val firstStyle = if (cols == 0) 0L else styles[0]
        var uniform = true
        for (i in 1 until styleEnd) {
            if (styles[i] != firstStyle) {
                uniform = false
                break
            }
        }
        var est = 16 // object header
        if (end > 0) est += 16 + end * 4
        if (!uniform) {
            est += 16 + styleEnd * 8
        } else if (styleEnd > 0 && firstStyle != trailingStyle) {
            est += 16 + 8
        }
        val clusters = line.clusters
        if (clusters != null) {
            var count = 0
            var totalChars = 0
            for (c in 0 until end) {
                val cluster = clusters[c]
                if (cluster != null) {
                    count++
                    totalChars += cluster.length
                }
            }
            if (count > 0) est += 16 + 16 + totalChars * 2 + 16 + count * 4
        }
        val lineLinks = mutableListOf<Int>()
        val linksArray = line.links
        if (linksArray != null) {
            for (c in 0 until end) {
                val id = linksArray[c]
                if (id != 0) lineLinks += id
            }
            if (lineLinks.isNotEmpty()) est += 16 + end * 4
        }
        val underlineColors = line.underlineColors
        if (underlineColors != null && (0 until end).any { underlineColors[it] != 0 }) {
            est += 16 + end * 4
        }
        return ExpectedLine(line.copy(), est, lineLinks)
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
    fun blankLine() {
        assertRoundTrip(Line(10))
    }

    @Test
    fun uniformStyle() {
        val line = Line(10)
        line.write(0, "abc", red)
        assertRoundTrip(line)
    }

    @Test
    fun mixedStylesAndAnErasedBackgroundAtTheEnd() {
        val line = Line(10)
        line.write(0, "ab", red)
        line.write(2, "cd")
        line.erase(4, 10, blueBg.erased())
        assertRoundTrip(line)
    }

    @Test
    fun blankCellsErasedWithAnotherBackgroundThanTheLastCellKeepIt() {
        val redBackground = CellStyle.Default.withBackground(TerminalColor.indexed(1))
        // A blank line erased at its start, text followed by erased cells before the end, and two
        // backgrounds erased at the end, with uniform text and with mixed styles.
        val erasedAtTheStart = Line(10)
        erasedAtTheStart.erase(0, 4, blueBg.erased())
        val erasedBeforeTheEnd = Line(10)
        erasedBeforeTheEnd.write(0, "ab")
        erasedBeforeTheEnd.erase(3, 6, blueBg.erased())
        val twoBackgrounds = Line(10)
        twoBackgrounds.write(0, "ab", red)
        twoBackgrounds.erase(2, 10, blueBg.erased())
        twoBackgrounds.erase(8, 10, redBackground.erased())
        val uniformTextAndAnotherBackground = Line(10)
        uniformTextAndAnotherBackground.write(0, "ab")
        uniformTextAndAnotherBackground.erase(2, 9, blueBg.erased())
        for (line in
            listOf(
                erasedAtTheStart,
                erasedBeforeTheEnd,
                twoBackgrounds,
                uniformTextAndAnotherBackground,
            )) {
            assertRoundTrip(line)
        }
    }

    @Test
    fun clustersWideCharactersAndLinks() {
        val line = Line(10)
        line.write(0, "e")
        line.combine(0, 0x0301)
        line.write(1, "あ", link = 3)
        line.write(3, "x", red, link = 3)
        line.isWrapped = true
        val scrollback = Scrollback(1)
        scrollback.push(line)
        val expanded = scrollback[0]
        assertEquals(line.columns, expanded.columns)
        assertTrue(expanded.contentEquals(line))
        assertEquals(line.isWrapped, expanded.isWrapped)
        val links = mutableListOf<Int>()
        scrollback.forEachLink { links += it }
        assertEquals(listOf(3, 3, 3), links)
    }

    @Test
    fun clustersInSeveralCellsComeBackInTheirCells() {
        val line = Line(10)
        line.write(0, "abcdef")
        line.combine(1, 0x0301)
        line.combine(1, 0x0302)
        line.combine(4, 0x0308)
        line.write(6, "😀")
        line.combine(6, 0xFE0F)
        assertRoundTrip(line)
        val expanded = roundTrip(line)
        assertEquals("b\u0301\u0302", expanded.textAt(1))
        assertEquals("c", expanded.textAt(2))
        assertEquals("e\u0308", expanded.textAt(4))
        assertEquals("😀\uFE0F", expanded.textAt(6))
    }

    @Test
    fun clustersDoNotTakeAnObjectPerCell() {
        // Text in which every cell has a cluster, as in Indic scripts: the text is 4 bytes a
        // cell, the code point and the cluster's place 8 more, and an object per cell would take
        // several times that.
        val line = Line(120)
        for (column in 0 until 120) {
            line.write(column, "e")
            line.combine(column, 0x0301)
        }
        val estimated = estimatedBytesFor(line)
        assertTrue(estimated <= 120 * 14, "$estimated")
    }

    @Test
    fun underlineColorsComeBackInTheirCells() {
        val line = Line(10)
        line.write(0, "ab", underlined)
        line.set(2, 'c'.code, 1, underlined, underlineColor = TerminalColor.indexed(1).bits)
        line.set(3, 'あ'.code, 2, underlined, underlineColor = TerminalColor.rgb(1, 2, 3).bits)
        assertRoundTrip(line)
        val expanded = roundTrip(line)
        assertEquals(0, expanded.underlineColorAt(1))
        assertEquals(TerminalColor.indexed(1).bits, expanded.underlineColorAt(2))
        assertEquals(TerminalColor.rgb(1, 2, 3).bits, expanded.underlineColorAt(4))
        assertEquals(0, expanded.underlineColorAt(5))
    }

    @Test
    fun underlineColorsTakeNoMemoryUnlessUsed() {
        val singleUnderlined = CellStyle.Default.withUnderline(UnderlineStyle.Single)
        val plain = Line(120)
        plain.write(0, "a".repeat(120), singleUnderlined)
        val colored = Line(120)
        colored.write(0, "a".repeat(120), singleUnderlined)
        colored.set(
            0,
            'a'.code,
            1,
            singleUnderlined,
            underlineColor = TerminalColor.indexed(1).bits,
        )
        // A line whose colors were all erased does not keep the array either.
        val erased = Line(120)
        erased.set(
            0,
            'a'.code,
            1,
            singleUnderlined,
            underlineColor = TerminalColor.indexed(1).bits,
        )
        erased.erase(0, 1, CellStyle.Default)
        erased.write(0, "a".repeat(120), singleUnderlined)
        assertEquals(estimatedBytesFor(plain) + 16 + 120 * 4, estimatedBytesFor(colored))
        assertEquals(estimatedBytesFor(plain), estimatedBytesFor(erased))
    }

    @Test
    fun blankEndIsNotStored() {
        val short = Line(200)
        short.write(0, "abc")
        val long = Line(200)
        long.write(0, "a".repeat(200))
        assertTrue(estimatedBytesFor(short) < estimatedBytesFor(long) / 10)
    }

    @Test
    fun highWaterMarkPreservesMutationsAndBackgroundErase() {
        // Same-style clear followed by short ASCII write.
        val line = Line(20)
        line.setAscii(0, "hello world".toByteArray(), 0, 11, CellStyle.Default.bits, 0, 0)
        line.clear(CellStyle.Default)
        line.setNarrow(0, 'x'.code, red.bits, 0, 0)
        assertEquals(1, line.contentEnd())
        assertRoundTrip(line)

        // Clear with a non-default background, then erase a prefix back to default.
        line.clear(blueBg.erased())
        assertEquals(0, line.contentEnd())
        assertRoundTrip(line)
        line.erase(0, 5, CellStyle.Default)
        assertRoundTrip(line)

        // insertBlanks shifts text past the previous high-water mark and supports background erase.
        val ins = Line(12)
        ins.write(0, "abcd")
        ins.insertBlanks(1, 3, blueBg.erased())
        assertEquals(7, ins.contentEnd())
        assertRoundTrip(ins)

        // deleteChars fills the right edge with a non-default background.
        val del = Line(12)
        del.write(0, "abcd")
        del.deleteChars(1, 2, blueBg.erased())
        assertEquals(2, del.contentEnd())
        assertRoundTrip(del)

        // makeWide extends the high-water mark by one column past the narrow base cell.
        val flag = Line(10)
        flag.set(3, 0x1F1EF, 1, CellStyle.Default)
        flag.makeWide(3, 0x1F1F5)
        assertEquals(5, flag.contentEnd())
        assertRoundTrip(flag)

        // copy, resized (grow and shrink with non-default clear style), and round-trip mutation.
        val styled = Line(8, blueBg.erased())
        styled.write(0, "hi")
        assertRoundTrip(styled.copy())
        assertRoundTrip(styled.resized(14))
        assertRoundTrip(styled.resized(4))
        val reExpanded = roundTrip(styled)
        reExpanded.write(3, "z", red)
        assertRoundTrip(reExpanded)
    }

    @Test
    fun reusedClustersAndScratchBuffersDoNotLeakAcrossClear() {
        val line = Line(16)
        line.write(0, "e")
        line.combine(0, 0x0301)
        line.combine(0, 0x0302)
        // Regional indicator flag via makeWide (two supplementary code points = 4 UTF-16 units).
        line.set(2, 0x1F1EF, 1, CellStyle.Default)
        line.makeWide(2, 0x1F1F5)
        // Supplementary base + combining mark.
        line.write(5, "😀")
        line.combine(5, 0xFE0F)
        // Cap at MAX_CLUSTER_LENGTH (32 UTF-16 units).
        line.write(8, "a")
        repeat(40) { line.combine(8, 0x0301) }
        assertEquals(Line.MAX_CLUSTER_LENGTH, line.textAt(8)!!.length)
        assertRoundTrip(line)

        // Clear reuses the cluster array; subsequent plain writes must not see old clusters.
        line.clear(CellStyle.Default)
        line.write(0, "abcdefghi")
        assertEquals("a", line.textAt(0))
        assertEquals("c", line.textAt(2))
        assertEquals("f", line.textAt(5))
        assertEquals("i", line.textAt(8))
        assertRoundTrip(line)
        assertTrue(line.copy().contentEquals(line))
        assertTrue(roundTrip(line.resized(20)).contentEquals(line.resized(20)))

        // Reuse again with new clusters on the same Line instance.
        line.combine(1, 0x0308)
        assertEquals("b\u0308", line.textAt(1))
        assertRoundTrip(line)
    }

    @Test
    fun uniformTrailingStyleAndBlankLinesAvoidPerCellStyleStorage() {
        val blank = Line(20)
        assertRoundTrip(blank)
        val plain = Line(20)
        plain.write(0, "hello")
        assertRoundTrip(plain)
        val uniformNonDefault = Line(20, blueBg.erased())
        uniformNonDefault.write(0, "hello", blueBg.erased())
        assertRoundTrip(uniformNonDefault)
        // Uniform text whose style differs from trailingStyle still keeps its style on round-trip.
        val uniformDiff = Line(20)
        uniformDiff.write(0, "hello", red)
        assertRoundTrip(uniformDiff)
        assertTrue(estimatedBytesFor(blank) < estimatedBytesFor(plain))
        assertTrue(estimatedBytesFor(plain) < estimatedBytesFor(uniformDiff))
    }

    @Test
    fun overwriteStyledCellsWithClearStyleAcrossWritePaths() {
        val line = Line(16)
        // Dirty allClearStyle via set, setNarrow, and setAscii (run == 1 and run > 1), then
        // overwrite each cell back with clearStyleBits to ensure style writes are not skipped.
        line.set(0, 'A'.code, 1, red)
        line.set(1, 'あ'.code, 2, red)
        line.setNarrow(3, 'B'.code, red.bits, 0, 0)
        line.setAscii(4, "C".toByteArray(), 0, 1, red.bits, 0, 0)
        line.setAscii(5, "DEF".toByteArray(), 0, 3, red.bits, 0, 0)
        assertRoundTrip(line)

        line.set(0, 'a'.code, 1, CellStyle.Default)
        line.set(1, 'い'.code, 2, CellStyle.Default)
        line.setNarrow(3, 'b'.code, CellStyle.Default.bits, 0, 0)
        line.setAscii(4, "c".toByteArray(), 0, 1, CellStyle.Default.bits, 0, 0)
        line.setAscii(5, "def".toByteArray(), 0, 3, CellStyle.Default.bits, 0, 0)
        for (column in 0 until 8) {
            assertEquals(CellStyle.Default.bits, line.styles[column], "column $column")
        }
        assertRoundTrip(line)
    }

    @Test
    fun setAsciiSingleAndMultiByteHandleWideBreakAndClusters() {
        val boldDefault = CellStyle.Default.withFlag(CellStyle.BOLD, true)
        val line = Line(12, boldDefault)
        line.set(0, 'あ'.code, 2, boldDefault)
        line.set(2, 'い'.code, 2, boldDefault)
        line.set(4, 'e'.code, 1, boldDefault)
        line.combine(4, 0x0301)

        // Single-byte setAscii breaks the wide char at 0..1 with erased() (non-bold), which
        // differs from boldDefault; the written cell must still keep boldDefault.
        line.setAscii(1, "x".toByteArray(), 0, 1, boldDefault.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, line.styles[0])
        assertEquals(boldDefault.bits, line.styles[1])
        assertEquals("x", line.textAt(1))

        // Multi-byte setAscii crosses wide char at 2..3 and overwrites the cluster at 4.
        line.setAscii(3, "yz!".toByteArray(), 0, 3, boldDefault.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, line.styles[2])
        assertEquals(boldDefault.bits, line.styles[3])
        assertEquals("z", line.textAt(4))
        assertEquals("!", line.textAt(5))
        assertRoundTrip(line)
    }

    @Test
    fun clearAndEraseTransitionsPreserveAllClearStyleInvariant() {
        val line = Line(12)
        // Partial erase with non-clear style must drop allClearStyle.
        line.erase(2, 5, blueBg.erased())
        assertRoundTrip(line)
        line.setAscii(2, "ab".toByteArray(), 0, 2, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, line.styles[2])
        assertEquals(CellStyle.Default.bits, line.styles[3])
        assertEquals(blueBg.erased().bits, line.styles[4])
        assertRoundTrip(line)

        // Full-row erase back to clearStyle restores allClearStyle without losing prior clears.
        line.erase(0, 12, CellStyle.Default)
        line.setAscii(0, "ok".toByteArray(), 0, 2, CellStyle.Default.bits, 0, 0)
        assertRoundTrip(line)

        // Partial erase with clearStyle keeping styled prefix must not claim allClearStyle.
        line.set(0, 'R'.code, 1, red)
        line.erase(1, 12, CellStyle.Default)
        assertEquals(red.bits, line.styles[0])
        assertRoundTrip(line)
        line.setNarrow(0, 'D'.code, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, line.styles[0])
        assertRoundTrip(line)

        // Full-row erase with a new background sets new clearStyleBits and allClearStyle.
        line.erase(0, 12, blueBg.erased())
        line.setAscii(0, "bg".toByteArray(), 0, 2, blueBg.erased().bits, 0, 0)
        assertRoundTrip(line)

        // clear with same style after dirty writes restores uniform styles.
        line.set(0, 'R'.code, 1, red)
        line.clear(blueBg.erased())
        assertEquals(blueBg.erased().bits, line.styles[0])
        assertRoundTrip(line)
    }

    @Test
    fun copyResizedAndExpandedLinesDoNotSkipClearStyleOverwrites() {
        val styled = Line(10)
        styled.write(0, "hello", red)

        // copy() must preserve allClearStyle = false.
        val copied = styled.copy()
        copied.setAscii(0, "hi".toByteArray(), 0, 2, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, copied.styles[0])
        assertEquals(red.bits, copied.styles[2])
        assertRoundTrip(copied)

        // resized() from styled or non-default clearStyle must preserve allClearStyle = false.
        val grown = styled.resized(14)
        grown.setNarrow(0, 'x'.code, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, grown.styles[0])
        assertEquals(red.bits, grown.styles[1])
        assertRoundTrip(grown)

        val bgLine = Line(8, blueBg.erased())
        bgLine.write(0, "ab", blueBg.erased())
        val shrunk = bgLine.resized(4)
        shrunk.setAscii(0, "cd".toByteArray(), 0, 2, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, shrunk.styles[0])
        assertEquals(blueBg.erased().bits, shrunk.styles[2])
        assertRoundTrip(shrunk)
        assertRoundTrip(bgLine.resized(0))

        // Scrollback.get() must pass allClearStyle = false when styledCells > 0.
        val expanded = roundTrip(styled)
        expanded.setAscii(0, "ok".toByteArray(), 0, 2, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, expanded.styles[0])
        assertEquals(red.bits, expanded.styles[2])
        assertRoundTrip(expanded)
    }

    @Test
    fun insertDeleteAndMakeWideMaintainStylesWhenClearOrDirty() {
        // insertBlanks and deleteChars with non-clear style on an initially clear line.
        val ins = Line(10)
        ins.write(0, "abcd")
        ins.insertBlanks(1, 2, blueBg.erased())
        ins.setAscii(1, "xy".toByteArray(), 0, 2, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, ins.styles[1])
        assertEquals(CellStyle.Default.bits, ins.styles[2])
        assertRoundTrip(ins)

        val del = Line(10)
        del.write(0, "abcd")
        del.deleteChars(1, 2, blueBg.erased())
        del.setNarrow(8, 'z'.code, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, del.styles[8])
        assertEquals(blueBg.erased().bits, del.styles[9])
        assertRoundTrip(del)

        // makeWide copies non-clear style to the trailing cell and keeps clear style when uniform.
        val flagStyled = Line(8)
        flagStyled.set(2, 0x1F1EF, 1, red)
        flagStyled.makeWide(2, 0x1F1F5)
        assertEquals(red.bits, flagStyled.styles[3])
        assertRoundTrip(flagStyled)

        val flagClear = Line(8)
        flagClear.set(2, 0x1F1EF, 1, CellStyle.Default)
        flagClear.makeWide(2, 0x1F1F5)
        assertEquals(CellStyle.Default.bits, flagClear.styles[3])
        assertRoundTrip(flagClear)
    }

    @Test
    fun chunkWraparoundAndRecyclingMatchReferenceAndEstimatedBytes() {
        val capacity = 96
        val scrollback = Scrollback(capacity)
        val reference = ArrayDeque<ExpectedLine>()
        var referenceBytes = 0L

        // Push 600 varied lines of 80 columns (> 10 code chunks and > 20 style chunks) so chunks
        // allocate, retire, recycle, and wrap around both ring buffers repeatedly.
        for (i in 0 until 600) {
            val line = makeVariedLine(i, 80)
            val expected = snapshotExpected(line)
            scrollback.push(line)

            reference.addLast(expected)
            referenceBytes += expected.estimatedBytes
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
        reference.forEach { expectedLinks += it.links }
        assertEquals(expectedLinks, actualLinks)

        for (i in 0 until reference.size) {
            val expected = reference[i].line
            val actual = scrollback[i]
            assertEquals(expected.columns, actual.columns, "columns at $i")
            assertTrue(actual.contentEquals(expected), "content at $i")
            assertEquals(expected.isWrapped, scrollback.isWrapped(i), "wrapped at $i")
            assertEquals(expected.isWrapped, actual.isWrapped, "expanded wrapped at $i")
        }
    }

    @Test
    fun growRingWithNonZeroHeadPreservesAllLazyArrays() {
        // Trigger budget eviction before the ring reaches capacity so head > 0 when growRing runs.
        val capacity = 64
        val scrollback = Scrollback(capacity)
        val expected = ArrayDeque<ExpectedLine>()
        var expectedBytes = 0L

        fun pushBoth(line: Line) {
            val ref = snapshotExpected(line)
            scrollback.push(line)
            expected.addLast(ref)
            expectedBytes += ref.estimatedBytes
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
            assertTrue(scrollback[i].contentEquals(expected[i].line), "line $i")
            assertEquals(expected[i].line.isWrapped, scrollback.isWrapped(i), "wrapped $i")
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
        assertEquals(snapshotExpected(after).estimatedBytes.toLong(), scrollback.estimatedBytes())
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
                acceptsProgramStatuses = false,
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
        val expected = snapshotExpected(wide)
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
    fun randomizedOperationsMatchReference() {
        val random = Random(20261216L)
        for (capacity in listOf(1, 2, 15, 16, 17, 64)) {
            val scrollback = Scrollback(capacity)
            val reference = ArrayDeque<ExpectedLine>()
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
                            val expected = snapshotExpected(l)
                            reference.addLast(expected)
                            refBytes += expected.estimatedBytes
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
                        val expected = snapshotExpected(line)
                        scrollback.push(line)
                        reference.addLast(expected)
                        refBytes += expected.estimatedBytes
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
                        scrollback[idx].contentEquals(reference[idx].line),
                        "cap=$capacity step=$step idx=$idx",
                    )
                    assertEquals(reference[idx].line.isWrapped, scrollback.isWrapped(idx))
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
