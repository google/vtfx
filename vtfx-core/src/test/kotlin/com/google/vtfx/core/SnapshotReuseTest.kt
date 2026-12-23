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

import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Test

/**
 * Checks that [Terminal.snapshot] reuses [LineSnapshot] instances for unchanged lines and replaces
 * them on every mutation path, without ever serving stale cells, attributes, hyperlinks, or wrap
 * flags.
 */
class SnapshotReuseTest {
    private fun Terminal.write(text: String) = write(text.toByteArray(Charsets.UTF_8))

    private fun screen(columns: Int = 10, rows: Int = 5): Terminal =
        Terminal(
                columns,
                rows,
                colors = TerminalColorScheme.Dark,
                cursorStyle = CursorStyle.Default,
                acceptsProgramStatuses = false,
            )
            .apply {
                for (row in 0 until rows) {
                    write("\u001b[${row + 1};1Hrow$row")
                }
            }

    @Test
    fun unchangedScreenReusesEveryLineSnapshot() {
        val t = screen()
        val first = t.snapshot()
        val second = t.snapshot()
        for (row in 0 until first.rows) assertSame(first.line(row), second.line(row))

        // Cursor movement, modes, and host colors do not mutate any line's cells.
        t.write(
            "\u001b[3;4H\u001b[?5h\u001b[?25l\u001b[5 q\u001b]4;1;#112233\u0007\u001b]11;#010203\u0007"
        )
        val third = t.snapshot()
        for (row in 0 until first.rows) assertSame(first.line(row), third.line(row))
    }

    @Test
    fun printingAsciiReplacesOnlyChangedRowAndKeepsPreviousSnapshotImmutable() {
        val t = screen(columns = 6, rows = 4)
        val before = t.snapshot()

        // Run of ASCII via printAscii -> setAscii.
        t.write("\u001b[2;1Habc")
        val afterRun = t.snapshot()
        assertSame(before.line(0), afterRun.line(0))
        assertNotSame(before.line(1), afterRun.line(1))
        assertSame(before.line(2), afterRun.line(2))
        assertSame(before.line(3), afterRun.line(3))
        assertEquals("row1  ", before.line(1).text())
        assertEquals("abc1  ", afterRun.line(1).text())

        // Last column of a line via printAscii -> setNarrow.
        t.write("\u001b[3;6HZ")
        val afterLastCol = t.snapshot()
        assertSame(afterRun.line(0), afterLastCol.line(0))
        assertSame(afterRun.line(1), afterLastCol.line(1))
        assertNotSame(afterRun.line(2), afterLastCol.line(2))
        assertSame(afterRun.line(3), afterLastCol.line(3))
        assertEquals("row2 Z", afterLastCol.line(2).text())
    }

    @Test
    fun printingNonAsciiWideAndBreakingWideReplacesOnlyChangedRow() {
        val t = screen(columns = 8, rows = 3)
        val before = t.snapshot()

        t.write("\u001b[2;1Hあい")
        val afterWide = t.snapshot()
        assertSame(before.line(0), afterWide.line(0))
        assertNotSame(before.line(1), afterWide.line(1))
        assertSame(before.line(2), afterWide.line(2))
        assertEquals("あい    ", afterWide.line(1).text())

        // Overwriting the right half of a wide character erases its left half.
        t.write("\u001b[2;2HX")
        val afterBreak = t.snapshot()
        assertSame(afterWide.line(0), afterBreak.line(0))
        assertNotSame(afterWide.line(1), afterBreak.line(1))
        assertSame(afterWide.line(2), afterBreak.line(2))
        assertEquals(" Xい    ", afterBreak.line(1).text())
    }

    @Test
    fun printingInInsertModeReplacesOnlyChangedRow() {
        val t = screen(columns = 8, rows = 3)
        val before = t.snapshot()

        t.write("\u001b[4h\u001b[2;1HXY")
        val after = t.snapshot()
        assertSame(before.line(0), after.line(0))
        assertNotSame(before.line(1), after.line(1))
        assertSame(before.line(2), after.line(2))
        assertEquals("XYrow1  ", after.line(1).text())
    }

    @Test
    fun combiningCharacterAndRegionalIndicatorFlagReplaceOnlyChangedRow() {
        val t = screen(columns = 8, rows = 3)
        t.write("\u001b[1;1He")
        val beforeCombine = t.snapshot()

        t.write("\u0301")
        val afterCombine = t.snapshot()
        assertNotSame(beforeCombine.line(0), afterCombine.line(0))
        assertSame(beforeCombine.line(1), afterCombine.line(1))
        assertSame(beforeCombine.line(2), afterCombine.line(2))
        assertEquals("e\u0301", afterCombine.line(0).textAt(0))

        // First regional indicator, then second pairs it into a wide flag via Line.makeWide.
        t.write("\u001b[2;1H\uD83C\uDDEF")
        val beforePair = t.snapshot()
        t.write("\uD83C\uDDF5")
        val afterPair = t.snapshot()
        assertSame(beforePair.line(0), afterPair.line(0))
        assertNotSame(beforePair.line(1), afterPair.line(1))
        assertSame(beforePair.line(2), afterPair.line(2))
        assertEquals("\uD83C\uDDEF\uD83C\uDDF5", afterPair.line(1).textAt(0))
        assertEquals(2, afterPair.line(1).widthAt(0))
    }

    @Test
    fun autowrapFlagChangeReplacesWrappedRow() {
        val t =
            Terminal(
                4,
                3,
                colors = TerminalColorScheme.Dark,
                cursorStyle = CursorStyle.Default,
                acceptsProgramStatuses = false,
            )
        t.write("abcd")
        val beforeWrap = t.snapshot()
        assertFalse(beforeWrap.line(0).isWrapped)

        // Writing one more character sets row 0's isWrapped = true without changing row 0's cells.
        t.write("e")
        val afterWrap = t.snapshot()
        assertNotSame(beforeWrap.line(0), afterWrap.line(0))
        assertNotSame(beforeWrap.line(1), afterWrap.line(1))
        assertSame(beforeWrap.line(2), afterWrap.line(2))
        assertFalse(beforeWrap.line(0).isWrapped)
        assertTrue(afterWrap.line(0).isWrapped)
        assertEquals("e   ", afterWrap.line(1).text())
    }

    @Test
    fun repeatLastPrintedReplacesOnlyChangedRow() {
        val t = screen(columns = 8, rows = 3)
        t.write("\u001b[2;1HA")
        val before = t.snapshot()

        t.write("\u001b[3b")
        val after = t.snapshot()
        assertSame(before.line(0), after.line(0))
        assertNotSame(before.line(1), after.line(1))
        assertSame(before.line(2), after.line(2))
        assertEquals("AAAA    ", after.line(1).text())
    }

    @Test
    fun attributeUnderlineColorAndHyperlinkChangesReplaceRowEvenWithSameText() {
        val t = screen(columns = 8, rows = 3)
        t.write("\u001b[1;1Habc")
        val plain = t.snapshot()

        // Same text, different SGR foreground/bold.
        t.write("\u001b[1;1H\u001b[1;31mabc\u001b[0m")
        val colored = t.snapshot()
        assertNotSame(plain.line(0), colored.line(0))
        assertSame(plain.line(1), colored.line(1))
        assertSame(plain.line(2), colored.line(2))
        assertEquals(TerminalColor.Default, plain.line(0).styleAt(0).foreground)
        assertEquals(TerminalColor.indexed(1), colored.line(0).styleAt(0).foreground)
        assertTrue(colored.line(0).styleAt(0).isBold)

        // Same text, underline + underline color (SGR 58).
        t.write("\u001b[1;1H\u001b[4;58:5:2mabc\u001b[0m")
        val underlined = t.snapshot()
        assertNotSame(colored.line(0), underlined.line(0))
        assertSame(colored.line(1), underlined.line(1))
        assertEquals(TerminalColor.indexed(2), underlined.line(0).underlineColorAt(0))

        // Same text, OSC 8 hyperlink.
        t.write("\u001b[1;1H\u001b]8;;https://example.com\u0007abc\u001b]8;;\u0007")
        val linked = t.snapshot()
        assertNotSame(underlined.line(0), linked.line(0))
        assertSame(underlined.line(1), linked.line(1))
        assertEquals("https://example.com", linked.line(0).hyperlinkAt(0)?.uri)
    }

    @Test
    fun eraseInLineAndEraseCharactersReplaceOnlyCursorRow() {
        val t = screen(columns = 8, rows = 4)
        var prev = t.snapshot()

        // EL 0 (to end of line).
        t.write("\u001b[2;3H\u001b[K")
        var next = t.snapshot()
        assertSame(prev.line(0), next.line(0))
        assertNotSame(prev.line(1), next.line(1))
        assertSame(prev.line(2), next.line(2))
        assertSame(prev.line(3), next.line(3))
        assertEquals("ro      ", next.line(1).text())
        prev = next

        // EL 1 (from start of line).
        t.write("\u001b[3;2H\u001b[1K")
        next = t.snapshot()
        assertSame(prev.line(1), next.line(1))
        assertNotSame(prev.line(2), next.line(2))
        assertSame(prev.line(3), next.line(3))
        assertEquals("  w2    ", next.line(2).text())
        prev = next

        // EL 2 (whole line) with BCE background color.
        t.write("\u001b[4;1H\u001b[44m\u001b[2K\u001b[0m")
        next = t.snapshot()
        assertSame(prev.line(2), next.line(2))
        assertNotSame(prev.line(3), next.line(3))
        assertEquals(TerminalColor.indexed(4), next.line(3).styleAt(0).background)
        prev = next

        // ECH (CSI X).
        t.write("\u001b[1;2H\u001b[2X")
        next = t.snapshot()
        assertNotSame(prev.line(0), next.line(0))
        assertSame(prev.line(1), next.line(1))
        assertEquals("r  0    ", next.line(0).text())
    }

    @Test
    fun eraseInDisplayReplacesOnlyAffectedRows() {
        val t = screen(columns = 8, rows = 5)
        // Push one line into scrollback so ED 3 has something to clear.
        t.write("\u001b[5;1H\r\nbottom")
        val beforeEd3 = t.snapshot()
        assertTrue(t.scrollbackSize > 0)

        // ED 3 clears scrollback only: all screen rows stay unchanged.
        t.write("\u001b[3J")
        val afterEd3 = t.snapshot()
        assertEquals(0, t.scrollbackSize)
        for (row in 0 until 5) assertSame(beforeEd3.line(row), afterEd3.line(row))

        // ED 0 from row 3 (index 2): rows 0 and 1 stay, rows 2..4 change.
        t.write("\u001b[3;3H\u001b[0J")
        val afterEd0 = t.snapshot()
        assertSame(afterEd3.line(0), afterEd0.line(0))
        assertSame(afterEd3.line(1), afterEd0.line(1))
        for (row in 2..4) assertNotSame(afterEd3.line(row), afterEd0.line(row))

        // ED 1 from row 2 (index 1): rows 0..1 change, rows 2..4 stay.
        t.write("\u001b[2;2H\u001b[1J")
        val afterEd1 = t.snapshot()
        for (row in 0..1) assertNotSame(afterEd0.line(row), afterEd1.line(row))
        for (row in 2..4) assertSame(afterEd0.line(row), afterEd1.line(row))

        // ED 2 replaces every row.
        t.write("\u001b[41m\u001b[2J\u001b[0m")
        val afterEd2 = t.snapshot()
        for (row in 0..4) {
            assertNotSame(afterEd1.line(row), afterEd2.line(row))
            assertEquals(TerminalColor.indexed(1), afterEd2.line(row).styleAt(0).background)
        }
    }

    @Test
    fun insertAndDeleteCharactersReplaceOnlyCursorRow() {
        val t = screen(columns = 8, rows = 3)
        val before = t.snapshot()

        // ICH (CSI @).
        t.write("\u001b[2;2H\u001b[2@")
        val afterIch = t.snapshot()
        assertSame(before.line(0), afterIch.line(0))
        assertNotSame(before.line(1), afterIch.line(1))
        assertSame(before.line(2), afterIch.line(2))
        assertEquals("r  ow1  ", afterIch.line(1).text())

        // DCH (CSI P).
        t.write("\u001b[3;2H\u001b[2P")
        val afterDch = t.snapshot()
        assertSame(afterIch.line(0), afterDch.line(0))
        assertSame(afterIch.line(1), afterDch.line(1))
        assertNotSame(afterIch.line(2), afterDch.line(2))
        assertEquals("r2      ", afterDch.line(2).text())
    }

    @Test
    fun scrollingUpAndDownReusesShiftedLinesAtTheirNewRows() {
        val t = screen(columns = 8, rows = 5)
        val before = t.snapshot()

        // Full-screen scroll up by 1 (LF at bottom row).
        t.write("\u001b[5;1H\n")
        val afterLf = t.snapshot()
        for (row in 0..3) assertSame(before.line(row + 1), afterLf.line(row))
        assertNotSame(before.line(0), afterLf.line(4))
        assertEquals("        ", afterLf.line(4).text())

        // Scroll up inside a scroll region (rows 2..4, 1-based) with SU (CSI S).
        t.write("\u001b[2;4r\u001b[1S")
        val afterSu = t.snapshot()
        assertSame(afterLf.line(0), afterSu.line(0))
        assertSame(afterLf.line(2), afterSu.line(1))
        assertSame(afterLf.line(3), afterSu.line(2))
        assertNotSame(afterLf.line(1), afterSu.line(3))
        assertSame(afterLf.line(4), afterSu.line(4))

        // Scroll down inside the same scroll region with SD (CSI T).
        t.write("\u001b[1T")
        val afterSd = t.snapshot()
        assertSame(afterSu.line(0), afterSd.line(0))
        assertNotSame(afterSu.line(3), afterSd.line(1))
        assertSame(afterSu.line(1), afterSd.line(2))
        assertSame(afterSu.line(2), afterSd.line(3))
        assertSame(afterSu.line(4), afterSd.line(4))

        // Reverse index (RI / ESC M) at top margin of the scroll region.
        t.write("\u001b[2;1H\u001bM")
        val afterRi = t.snapshot()
        assertSame(afterSd.line(0), afterRi.line(0))
        assertNotSame(afterSd.line(3), afterRi.line(1))
        assertSame(afterSd.line(1), afterRi.line(2))
        assertSame(afterSd.line(2), afterRi.line(3))
        assertSame(afterSd.line(4), afterRi.line(4))
    }

    @Test
    fun insertAndDeleteLinesReuseShiftedLinesAndOutsideRegion() {
        val t = screen(columns = 8, rows = 5)
        t.write("\u001b[2;4r")
        val before = t.snapshot()

        // IL (CSI L) at row 2 (index 1): row 1 shifts to 2, row 2 shifts to 3, row 1 is new.
        t.write("\u001b[2;1H\u001b[1L")
        val afterIl = t.snapshot()
        assertSame(before.line(0), afterIl.line(0))
        assertNotSame(before.line(3), afterIl.line(1))
        assertSame(before.line(1), afterIl.line(2))
        assertSame(before.line(2), afterIl.line(3))
        assertSame(before.line(4), afterIl.line(4))

        // DL (CSI M) at row 2 (index 1): row 2 shifts to 1, row 3 shifts to 2, row 3 is new.
        t.write("\u001b[2;1H\u001b[1M")
        val afterDl = t.snapshot()
        assertSame(afterIl.line(0), afterDl.line(0))
        assertSame(afterIl.line(2), afterDl.line(1))
        assertSame(afterIl.line(3), afterDl.line(2))
        assertNotSame(afterIl.line(1), afterDl.line(3))
        assertSame(afterIl.line(4), afterDl.line(4))
    }

    @Test
    fun screenAlignmentAndResetReplaceAllRows() {
        val t = screen(columns = 6, rows = 3)
        val before = t.snapshot()

        // DECALN (ESC # 8).
        t.write("\u001b#8")
        val afterAlign = t.snapshot()
        for (row in 0 until 3) {
            assertNotSame(before.line(row), afterAlign.line(row))
            assertEquals("EEEEEE", afterAlign.line(row).text())
        }

        // RIS (ESC c).
        t.write("\u001bc")
        val afterRis = t.snapshot()
        for (row in 0 until 3) {
            assertNotSame(afterAlign.line(row), afterRis.line(row))
            assertEquals("      ", afterRis.line(row).text())
        }

        // Terminal.reset().
        t.write("hi")
        val beforeReset = t.snapshot()
        t.reset()
        val afterReset = t.snapshot()
        for (row in 0 until 3) {
            assertNotSame(beforeReset.line(row), afterReset.line(row))
            assertEquals("      ", afterReset.line(row).text())
        }
    }

    @Test
    fun alternateScreenSwitchReusesMainAndPreservedAlternateLines() {
        val t = screen(columns = 8, rows = 3)
        val mainBefore = t.snapshot()

        // Mode 1049: enters and clears alternate screen.
        t.write("\u001b[?1049h\u001b[1;1Halt0")
        val alt1049 = t.snapshot()
        for (row in 0 until 3) assertNotSame(mainBefore.line(row), alt1049.line(row))
        assertEquals("alt0    ", alt1049.line(0).text())

        // Leaving 1049 returns to untouched main screen lines.
        t.write("\u001b[?1049l")
        val mainAfter = t.snapshot()
        for (row in 0 until 3) assertSame(mainBefore.line(row), mainAfter.line(row))

        // Mode 47 does not clear alternate screen, so re-entering reuses alt1049's lines.
        t.write("\u001b[?47h")
        val alt47 = t.snapshot()
        for (row in 0 until 3) assertSame(alt1049.line(row), alt47.line(row))

        // Mode 1047l clears alternate screen on exit, so re-entering gives fresh blank lines.
        t.write("\u001b[?1047l\u001b[?47h")
        val altAfter1047 = t.snapshot()
        for (row in 0 until 3) {
            assertNotSame(alt47.line(row), altAfter1047.line(row))
            assertEquals("        ", altAfter1047.line(row).text())
        }
    }

    @Test
    fun resizeAndReflowReplaceLinesAndReuseAfterward() {
        val t =
            Terminal(
                8,
                3,
                colors = TerminalColorScheme.Dark,
                cursorStyle = CursorStyle.Default,
                acceptsProgramStatuses = false,
            )
        t.write("abcdefgh\r\nrow1")
        val before = t.snapshot()

        // Narrow width triggers reflow on main screen.
        t.resize(4, 4)
        val afterNarrow = t.snapshot()
        assertEquals(4, afterNarrow.columns)
        assertEquals("abcd", afterNarrow.line(0).text())
        assertTrue(afterNarrow.line(0).isWrapped)
        assertEquals("efgh", afterNarrow.line(1).text())
        assertEquals("row1", afterNarrow.line(2).text())
        for (row in 0 until 3) assertNotSame(before.line(row), afterNarrow.line(row))

        // Subsequent snapshot without changes reuses the reflowed lines.
        val afterNarrowAgain = t.snapshot()
        for (row in 0 until 4) assertSame(afterNarrow.line(row), afterNarrowAgain.line(row))

        // Height-only resize replaces lines and keeps content.
        t.resize(4, 3)
        val afterHeight = t.snapshot()
        assertEquals(3, afterHeight.rows)
        val afterHeightAgain = t.snapshot()
        for (row in 0 until 3) assertSame(afterHeight.line(row), afterHeightAgain.line(row))

        // Alternate screen resize (cut/pad without reflow).
        t.write("\u001b[?1049h\u001b[1;1H1234")
        val altBefore = t.snapshot()
        t.resize(6, 2)
        val altAfter = t.snapshot()
        assertNotSame(altBefore.line(0), altAfter.line(0))
        assertEquals("1234  ", altAfter.line(0).text())
        val altAfterAgain = t.snapshot()
        for (row in 0 until 2) assertSame(altAfter.line(row), altAfterAgain.line(row))
    }

    @Test
    fun linesAndSearchLinesShareCachedScreenSnapshots() {
        val t = screen(columns = 8, rows = 3)
        val snap = t.snapshot()
        val lines = t.lines(3)
        val search = t.searchLines(0, 10)
        for (row in 0 until 3) {
            assertSame(snap.line(row), lines[row])
            assertSame(snap.line(row), search.lines[row])
        }
    }

    @Test
    fun contentEqualsAndContentHashCodeMatchForReusedAndFreshSnapshots() {
        val t1 =
            Terminal(
                    8,
                    2,
                    colors = TerminalColorScheme.Dark,
                    cursorStyle = CursorStyle.Default,
                    acceptsProgramStatuses = false,
                )
                .apply { write("\u001b[32mhello\u001b[0m") }
        val t2 =
            Terminal(
                    8,
                    2,
                    colors = TerminalColorScheme.Dark,
                    cursorStyle = CursorStyle.Default,
                    acceptsProgramStatuses = false,
                )
                .apply { write("\u001b[32mhello\u001b[0m") }
        val t3 =
            Terminal(
                    8,
                    2,
                    colors = TerminalColorScheme.Dark,
                    cursorStyle = CursorStyle.Default,
                    acceptsProgramStatuses = false,
                )
                .apply { write("\u001b[31mhello\u001b[0m") }

        val s1a = t1.snapshot().line(0)
        val s1b = t1.snapshot().line(0)
        val s2 = t2.snapshot().line(0)
        val s3 = t3.snapshot().line(0)

        assertSame(s1a, s1b)
        assertTrue(s1a.contentEquals(s1b))
        assertTrue(s1a.contentEquals(s2))
        assertEquals(s1a.contentHashCode(), s2.contentHashCode())
        assertEquals(s1a.contentHashCode(), s1b.contentHashCode())
        assertFalse(s1a.contentEquals(s3))
    }

    @Test
    fun randomOperationsNeverReturnStaleCachedLineSnapshots() {
        val rng = Random(20261201)
        val live =
            Terminal(
                10,
                5,
                TerminalLimits(scrollbackLines = 8),
                colors = TerminalColorScheme.Dark,
                cursorStyle = CursorStyle.Default,
                acceptsProgramStatuses = false,
            )
        val history = ArrayList<(Terminal) -> Unit>()

        fun writeOp(text: String): (Terminal) -> Unit {
            val bytes = text.toByteArray(Charsets.UTF_8)
            return { it.write(bytes) }
        }

        val builders =
            listOf<() -> (Terminal) -> Unit>(
                { writeOp("abc") },
                { writeOp("xyz0123456789") },
                { writeOp("あいう") },
                { writeOp("\u0301") },
                { writeOp("\uD83C\uDDEF\uD83C\uDDF5") },
                { writeOp("\u001b[${1 + rng.nextInt(5)};${1 + rng.nextInt(10)}H") },
                { writeOp("\u001b[1;3${rng.nextInt(8)};4${rng.nextInt(8)}m") },
                { writeOp("\u001b[4:3;58:5:${rng.nextInt(16)}m") },
                { writeOp("\u001b[0m") },
                {
                    writeOp(
                        "\u001b]8;;https://example.com/${rng.nextInt(3)}\u0007link\u001b]8;;\u0007"
                    )
                },
                { writeOp("\u001b[${rng.nextInt(3)}K") },
                { writeOp("\u001b[${rng.nextInt(4)}J") },
                { writeOp("\u001b[${1 + rng.nextInt(3)}X") },
                { writeOp("\u001b[${1 + rng.nextInt(3)}@") },
                { writeOp("\u001b[${1 + rng.nextInt(3)}P") },
                { writeOp("\u001b[${1 + rng.nextInt(2)}L") },
                { writeOp("\u001b[${1 + rng.nextInt(2)}M") },
                { writeOp("\u001b[${1 + rng.nextInt(2)}S") },
                { writeOp("\u001b[${1 + rng.nextInt(2)}T") },
                { writeOp("\r\n") },
                { writeOp("\u001bM") },
                { writeOp("\u001b[4hQ\u001b[4l") },
                { writeOp("\u001b[${1 + rng.nextInt(4)}b") },
                { writeOp("\u001b[2;4r") },
                { writeOp("\u001b[r") },
                { writeOp("\u001b#8") },
                { writeOp("\u001b[?1049h") },
                { writeOp("\u001b[?1049l") },
                { writeOp("\u001b[?47h") },
                { writeOp("\u001b[?47l") },
                { writeOp("\u001b[?1047l") },
                { writeOp("\u001bc") },
                {
                    val cols = 3 + rng.nextInt(10)
                    val rows = 2 + rng.nextInt(5)
                    val op: (Terminal) -> Unit = { it.resize(cols, rows) }
                    op
                },
            )

        for (step in 1..500) {
            val op = builders[rng.nextInt(builders.size)]()
            history += op
            op(live)
            // Snapshot on every step so every line is cached as often as possible.
            val liveSnap = live.snapshot()
            if (step % 50 == 0) {
                // Replay into a fresh terminal that has never cached a snapshot before.
                val fresh =
                    Terminal(
                        10,
                        5,
                        TerminalLimits(scrollbackLines = 8),
                        colors = TerminalColorScheme.Dark,
                        cursorStyle = CursorStyle.Default,
                        acceptsProgramStatuses = false,
                    )
                for (past in history) past(fresh)
                assertSnapshotsEqual(fresh.snapshot(), liveSnap, step)
                val scroll = minOf(live.scrollbackSize, 2)
                if (scroll > 0) {
                    assertSnapshotsEqual(fresh.snapshot(scroll), live.snapshot(scroll), step)
                }
            }
        }
    }

    private fun assertSnapshotsEqual(
        expected: TerminalSnapshot,
        actual: TerminalSnapshot,
        step: Int,
    ) {
        assertEquals(expected.columns, actual.columns, "columns at step $step")
        assertEquals(expected.rows, actual.rows, "rows at step $step")
        assertEquals(expected.linesAbove.size, actual.linesAbove.size, "linesAbove at step $step")
        assertEquals(expected.linesBelow.size, actual.linesBelow.size, "linesBelow at step $step")
        assertEquals(expected.isCutAbove, actual.isCutAbove, "isCutAbove at step $step")
        assertEquals(expected.isCutBelow, actual.isCutBelow, "isCutBelow at step $step")
        for (row in 0 until expected.rows) {
            val e = expected.line(row)
            val a = actual.line(row)
            assertEquals(e.isWrapped, a.isWrapped, "isWrapped at step $step row $row")
            assertEquals(e.text(), a.text(), "text at step $step row $row")
            assertTrue(e.contentEquals(a), "contentEquals at step $step row $row")
            assertEquals(e.contentHashCode(), a.contentHashCode(), "hash at step $step row $row")
            for (col in 0 until expected.columns) {
                assertEquals(e.textAt(col), a.textAt(col), "textAt($col) at step $step row $row")
                assertEquals(e.widthAt(col), a.widthAt(col), "widthAt($col) at step $step row $row")
                assertEquals(e.styleAt(col), a.styleAt(col), "styleAt($col) at step $step row $row")
                assertEquals(
                    e.underlineColorAt(col),
                    a.underlineColorAt(col),
                    "underlineColorAt($col) at step $step row $row",
                )
                assertEquals(
                    e.hyperlinkAt(col),
                    a.hyperlinkAt(col),
                    "hyperlinkAt($col) at step $step row $row",
                )
            }
        }
    }
}
