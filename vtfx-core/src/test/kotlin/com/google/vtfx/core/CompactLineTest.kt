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

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/** Checks that the scrollback's [CompactLine] gives back the line it was made from. */
class CompactLineTest {
    private val red = CellStyle.Default.withForeground(TerminalColor.indexed(1))
    private val blueBackground = CellStyle.Default.withBackground(TerminalColor.indexed(4))

    private fun assertRoundTrip(line: Line) {
        val expanded = line.compact().expand()
        assertEquals(line.columns, expanded.columns)
        assertTrue(expanded.contentEquals(line), "content")
        assertEquals(line.isWrapped, expanded.isWrapped, "wrapped")
    }

    private fun Line.write(
        column: Int,
        text: String,
        style: CellStyle = CellStyle.Default,
        link: Int = 0,
    ) {
        var x = column
        text.codePoints().forEach { codePoint ->
            val width = CharWidth.of(codePoint)
            set(x, codePoint, width, style, link)
            x += width
        }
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
        line.erase(4, 10, blueBackground.erased())
        assertRoundTrip(line)
    }

    @Test
    fun blankCellsErasedWithAnotherBackgroundThanTheLastCellKeepIt() {
        val redBackground = CellStyle.Default.withBackground(TerminalColor.indexed(1))
        // A blank line erased at its start, text followed by erased cells before the end, and two
        // backgrounds erased at the end, with uniform text and with mixed styles.
        val erasedAtTheStart = Line(10)
        erasedAtTheStart.erase(0, 4, blueBackground.erased())
        val erasedBeforeTheEnd = Line(10)
        erasedBeforeTheEnd.write(0, "ab")
        erasedBeforeTheEnd.erase(3, 6, blueBackground.erased())
        val twoBackgrounds = Line(10)
        twoBackgrounds.write(0, "ab", red)
        twoBackgrounds.erase(2, 10, blueBackground.erased())
        twoBackgrounds.erase(8, 10, redBackground.erased())
        val uniformTextAndAnotherBackground = Line(10)
        uniformTextAndAnotherBackground.write(0, "ab")
        uniformTextAndAnotherBackground.erase(2, 9, blueBackground.erased())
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
        assertRoundTrip(line)
        val links = mutableListOf<Int>()
        line.compact().forEachLink { links += it }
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
        val expanded = line.compact().expand()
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
        assertTrue(line.compact().estimatedBytes <= 120 * 14, "${line.compact().estimatedBytes}")
    }

    @Test
    fun underlineColorsComeBackInTheirCells() {
        val underlined = CellStyle.Default.withUnderline(UnderlineStyle.Curly)
        val line = Line(10)
        line.write(0, "ab", underlined)
        line.set(2, 'c'.code, 1, underlined, underlineColor = TerminalColor.indexed(1).bits)
        line.set(3, 'あ'.code, 2, underlined, underlineColor = TerminalColor.rgb(1, 2, 3).bits)
        assertRoundTrip(line)
        val expanded = line.compact().expand()
        assertEquals(0, expanded.underlineColorAt(1))
        assertEquals(TerminalColor.indexed(1).bits, expanded.underlineColorAt(2))
        assertEquals(TerminalColor.rgb(1, 2, 3).bits, expanded.underlineColorAt(4))
        assertEquals(0, expanded.underlineColorAt(5))
    }

    @Test
    fun underlineColorsTakeNoMemoryUnlessUsed() {
        val underlined = CellStyle.Default.withUnderline(UnderlineStyle.Single)
        val plain = Line(120)
        plain.write(0, "a".repeat(120), underlined)
        val colored = Line(120)
        colored.write(0, "a".repeat(120), underlined)
        colored.set(0, 'a'.code, 1, underlined, underlineColor = TerminalColor.indexed(1).bits)
        // A line whose colors were all erased does not keep the array either.
        val erased = Line(120)
        erased.set(0, 'a'.code, 1, underlined, underlineColor = TerminalColor.indexed(1).bits)
        erased.erase(0, 1, CellStyle.Default)
        erased.write(0, "a".repeat(120), underlined)
        assertEquals(
            plain.compact().estimatedBytes + 16 + 120 * 4,
            colored.compact().estimatedBytes,
        )
        assertEquals(plain.compact().estimatedBytes, erased.compact().estimatedBytes)
    }

    @Test
    fun blankEndIsNotStored() {
        val short = Line(200)
        short.write(0, "abc")
        val long = Line(200)
        long.write(0, "a".repeat(200))
        assertTrue(short.compact().estimatedBytes < long.compact().estimatedBytes / 10)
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
        line.clear(blueBackground.erased())
        assertEquals(0, line.contentEnd())
        assertRoundTrip(line)
        line.erase(0, 5, CellStyle.Default)
        assertRoundTrip(line)

        // insertBlanks shifts text past the previous high-water mark and supports background erase.
        val ins = Line(12)
        ins.write(0, "abcd")
        ins.insertBlanks(1, 3, blueBackground.erased())
        assertEquals(7, ins.contentEnd())
        assertRoundTrip(ins)

        // deleteChars fills the right edge with a non-default background.
        val del = Line(12)
        del.write(0, "abcd")
        del.deleteChars(1, 2, blueBackground.erased())
        assertEquals(2, del.contentEnd())
        assertRoundTrip(del)

        // makeWide extends the high-water mark by one column past the narrow base cell.
        val flag = Line(10)
        flag.set(3, 0x1F1EF, 1, CellStyle.Default)
        flag.makeWide(3, 0x1F1F5)
        assertEquals(5, flag.contentEnd())
        assertRoundTrip(flag)

        // copy, resized (grow and shrink with non-default clear style), and expand->compact.
        val styled = Line(8, blueBackground.erased())
        styled.write(0, "hi")
        assertRoundTrip(styled.copy())
        assertRoundTrip(styled.resized(14))
        assertRoundTrip(styled.resized(4))
        val reExpanded = styled.compact().expand()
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
        assertTrue(line.resized(20).compact().expand().contentEquals(line.resized(20)))

        // Reuse again with new clusters on the same Line instance.
        line.combine(1, 0x0308)
        assertEquals("b\u0308", line.textAt(1))
        assertRoundTrip(line)
    }

    @Test
    fun uniformTrailingStyleAndBlankLinesShareEmptyArrays() {
        val blank = Line(20)
        assertRoundTrip(blank)
        val plain = Line(20)
        plain.write(0, "hello")
        assertRoundTrip(plain)
        val uniformNonDefault = Line(20, blueBackground.erased())
        uniformNonDefault.write(0, "hello", blueBackground.erased())
        assertRoundTrip(uniformNonDefault)
        // Uniform text whose style differs from trailingStyle still keeps its style on round-trip.
        val uniformDiff = Line(20)
        uniformDiff.write(0, "hello", red)
        assertRoundTrip(uniformDiff)
        assertTrue(blank.compact().estimatedBytes < plain.compact().estimatedBytes)
        assertTrue(plain.compact().estimatedBytes < uniformDiff.compact().estimatedBytes)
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
        line.erase(2, 5, blueBackground.erased())
        assertRoundTrip(line)
        line.setAscii(2, "ab".toByteArray(), 0, 2, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, line.styles[2])
        assertEquals(CellStyle.Default.bits, line.styles[3])
        assertEquals(blueBackground.erased().bits, line.styles[4])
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
        line.erase(0, 12, blueBackground.erased())
        line.setAscii(0, "bg".toByteArray(), 0, 2, blueBackground.erased().bits, 0, 0)
        assertRoundTrip(line)

        // clear with same style after dirty writes restores uniform styles.
        line.set(0, 'R'.code, 1, red)
        line.clear(blueBackground.erased())
        assertEquals(blueBackground.erased().bits, line.styles[0])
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

        val bgLine = Line(8, blueBackground.erased())
        bgLine.write(0, "ab", blueBackground.erased())
        val shrunk = bgLine.resized(4)
        shrunk.setAscii(0, "cd".toByteArray(), 0, 2, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, shrunk.styles[0])
        assertEquals(blueBackground.erased().bits, shrunk.styles[2])
        assertRoundTrip(shrunk)
        assertRoundTrip(bgLine.resized(0))

        // CompactLine.expand() must pass allClearStyle = false when styledCells > 0.
        val expanded = styled.compact().expand()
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
        ins.insertBlanks(1, 2, blueBackground.erased())
        ins.setAscii(1, "xy".toByteArray(), 0, 2, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, ins.styles[1])
        assertEquals(CellStyle.Default.bits, ins.styles[2])
        assertRoundTrip(ins)

        val del = Line(10)
        del.write(0, "abcd")
        del.deleteChars(1, 2, blueBackground.erased())
        del.setNarrow(8, 'z'.code, CellStyle.Default.bits, 0, 0)
        assertEquals(CellStyle.Default.bits, del.styles[8])
        assertEquals(blueBackground.erased().bits, del.styles[9])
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
}
