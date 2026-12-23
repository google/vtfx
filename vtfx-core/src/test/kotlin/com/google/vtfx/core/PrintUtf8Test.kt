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

import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import org.junit.Test

/**
 * Checks that [Emulator.printUtf8] produces the exact same terminal state as decoding UTF-8 through
 * [com.google.vtfx.core.parser.Utf8Decoder] and printing one character at a time.
 */
class PrintUtf8Test {
    private fun narrowPair(columns: Int, rows: Int): PrintFastPathPair =
        PrintFastPathPair(
            columns,
            rows,
            TerminalLimits(scrollbackLines = 8),
            AmbiguousWidth.Narrow,
        )

    @Test
    fun printUtf8_randomMixedStreams_matchesReferenceCharacterByCharacter() {
        val random = Random(SEED)
        repeat(ITERATIONS) { iteration ->
            val columns = 1 + random.nextInt(12)
            val rows = 1 + random.nextInt(5)
            val ambiguousWidth =
                if (iteration % 3 == 0) AmbiguousWidth.Wide else AmbiguousWidth.Narrow
            val pair =
                PrintFastPathPair(
                    columns,
                    rows,
                    TerminalLimits(scrollbackLines = 8),
                    ambiguousWidth,
                )

            repeat(6) {
                val data = randomChunk(random)
                // Split randomly across calls so sequences are cut at arbitrary byte boundaries.
                var offset = 0
                while (offset < data.size) {
                    val remaining = data.size - offset
                    val len =
                        if (random.nextInt(3) == 0) 1 + random.nextInt(minOf(5, remaining))
                        else remaining
                    pair.write(data, offset, len)
                    offset += len
                }
            }

            pair.checkSameState("iteration $iteration")
            // Also exercise REP so any lastPrinted discrepancy shows up on the screen.
            pair.write("\u001b[2b")
            pair.checkSameState("iteration $iteration after REP")
        }
    }

    @Test
    fun printUtf8_malformedAndBoundarySequences_matchesOneByteStreaming() {
        val cases =
            listOf(
                // Valid boundaries: U+0080, U+009F (C1), U+00A0, U+07FF, U+0800, U+D7FF (Hangul),
                // U+E000, U+FFFF, U+10000, U+10FFFF.
                byteArrayOf(0xC2.toByte(), 0x80.toByte(), 0xC2.toByte(), 0x9F.toByte()),
                byteArrayOf(0xC2.toByte(), 0xA0.toByte(), 0xDF.toByte(), 0xBF.toByte()),
                byteArrayOf(0xE0.toByte(), 0xA0.toByte(), 0x80.toByte()),
                byteArrayOf(0xED.toByte(), 0x9F.toByte(), 0xBF.toByte()),
                byteArrayOf(0xEE.toByte(), 0x80.toByte(), 0x80.toByte()),
                byteArrayOf(0xEF.toByte(), 0xBF.toByte(), 0xBF.toByte()),
                byteArrayOf(0xF0.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte()),
                byteArrayOf(0xF4.toByte(), 0x8F.toByte(), 0xBF.toByte(), 0xBF.toByte()),
                // Invalid: overlong, surrogate, out-of-range, lone continuation, bad tail.
                byteArrayOf(0xC0.toByte(), 0xAF.toByte()),
                byteArrayOf(0xC1.toByte(), 0xBF.toByte()),
                byteArrayOf(0xE0.toByte(), 0x80.toByte(), 0xAF.toByte()),
                byteArrayOf(0xE0.toByte(), 0x9F.toByte(), 0xBF.toByte()),
                byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()),
                byteArrayOf(0xED.toByte(), 0xBF.toByte(), 0xBF.toByte()),
                byteArrayOf(0xF0.toByte(), 0x8F.toByte(), 0xBF.toByte(), 0xBF.toByte()),
                byteArrayOf(0xF4.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte()),
                byteArrayOf(0xF5.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte()),
                byteArrayOf(0x80.toByte(), 0xBF.toByte(), 0xFF.toByte()),
                byteArrayOf(0xE3.toByte(), 0x81.toByte(), 'A'.code.toByte()),
                byteArrayOf(0xF0.toByte(), 0x9F.toByte(), 0x98.toByte(), 'B'.code.toByte()),
            )
        val combined = ByteArrayOutputStream()
        for (c in cases) {
            combined.write("한".toByteArray(Charsets.UTF_8))
            combined.write(c)
            combined.write("あ".toByteArray(Charsets.UTF_8))
        }
        val bytes = combined.toByteArray()
        val whole = narrowPair(columns = 16, rows = 8)
        val byteByByte = narrowPair(columns = 16, rows = 8)

        whole.write(bytes)
        for (k in bytes.indices) byteByByte.write(bytes, k, 1)

        whole.checkSameState("whole buffer")
        PrintFastPathPair.checkSameEmulatorState(
            whole.fast,
            byteByByte.reference,
            "whole vs 1-byte streaming",
        )
    }

    @Test
    fun printUtf8_wideCharAtLastColumnWithAutowrapOn_erasesPaddingAndWraps() {
        val pair = narrowPair(columns = 5, rows = 4)

        pair.write("\u001b[41m日本語")

        pair.checkSameState("autowrap wide at last column")
    }

    @Test
    fun printUtf8_wideCharAtLastColumnWithAutowrapOff_dropsCharAndUpdatesLastPrinted() {
        val pair = narrowPair(columns = 5, rows = 4)

        pair.write("\u001b[?7l\u001b[1;1Habcdあ\u001b[2;1H\u001b[2b\u001b[3;1Habcde漢")

        pair.checkSameState("no-autowrap wide at last column and REP")
    }

    @Test
    fun printUtf8_combiningAfterPendingWrapWithAutowrapOff_clearsClusterOnOverwrite() {
        val pair = narrowPair(columns = 4, rows = 2)

        pair.write("\u001b[?7lあe\u0301é\u0308Z")

        pair.checkSameState("overwrite combined last cell with UTF-8 and ASCII")
    }

    @Test
    fun printUtf8_overwriteStyledWideTailWithAutowrapOff_erasesOrphanedHeadStyle() {
        val pair = narrowPair(columns = 2, rows = 2)

        // Row 0 has default clearStyleBits and row 1 is erased with blue background; in both cases
        // curStyle differs from clearStyleBits while curStyle.erased() matches it.
        pair.write("\u001b[?7l\u001b[31mあb\u001b[2;1H\u001b[31;44m\u001b[2Kあé")

        pair.checkSameState("overwrite styled wide tail on allClearStyle line")
        assertEquals(CellStyle.Default, CellStyle(pair.fast.screen[0].styles[0]))
        assertEquals(
            CellStyle.Default.withBackground(TerminalColor.indexed(4)),
            CellStyle(pair.fast.screen[1].styles[0]),
        )
    }

    @Test
    fun printUtf8_regionalIndicatorsAtWrapCombiningAndLinkBoundaries_matchesReference() {
        val pair = narrowPair(columns = 5, rows = 4)

        pair.write(
            "🇯🇵🇺🇸🇯" +
                "\u001b[3;1H🇯\u0301🇵" +
                "\u001b[4;1H\u001b]8;;https://a\u0007🇯\u001b]8;;\u0007🇵"
        )

        pair.checkSameState("regional indicators across wrap, combining, and link boundaries")
    }

    @Test
    fun printUtf8_interleavedAsciiOverwritingWideCharsAndMetadata_matchesReference() {
        val pair = narrowPair(columns = 10, rows = 4)
        pair.write(
            "\u001b[4:3;58:5:3m\u001b]8;;https://a\u0007あいe\u0301うえ\u001b]8;;\u0007\u001b[0m" +
                "\u001b[2;1Hあいうえお"
        )

        pair.write("\u001b[1;2H─xyz\u001b[2;2H─a")

        pair.checkSameState("overwrite straddling wide chars and metadata")
    }

    @Test
    fun printUtf8_c1Controls_doNotModifyLastPrinted() {
        val pair = narrowPair(columns = 8, rows = 2)

        pair.write("あ\u009b\u001b[2b")

        pair.checkSameState("C1 between UTF-8 and REP")
    }

    @Test
    fun printUtf8_c1Controls_doNotInvalidateCachedLineSnapshot() {
        val terminal =
            Terminal(
                8,
                2,
                colors = TerminalColorScheme.Dark,
                cursorStyle = CursorStyle.Default,
                acceptsProgramStatuses = false,
            )
        terminal.write("あ".toByteArray(Charsets.UTF_8))
        val before = terminal.snapshot()

        terminal.write(byteArrayOf(0xC2.toByte(), 0x80.toByte(), 0xC2.toByte(), 0x9B.toByte()))

        val after = terminal.snapshot()
        assertSame(before.line(0), after.line(0))
        assertSame(before.line(1), after.line(1))
    }

    @Test
    fun printUtf8_kittyPlaceholder_fallsBackAndPreservesUnderlineColor() {
        val pair = narrowPair(columns = 8, rows = 2)

        // SGR 58 without SGR 4: cellUnderlineColor is 0, but underlineColor is indexed(7).
        pair.write("\u001b[38:5:1;58:5:7mあ\uDBFB\uDEEEい")

        pair.checkSameState("placeholder inside UTF-8 run")
    }

    @Test
    fun printUtf8_activeHyperlinkAndUnderlineColor_fallBackAndMatchReference() {
        val pair = narrowPair(columns = 6, rows = 4)

        pair.write(
            "\u001b]8;;https://example.com\u0007日本語a\u0301🇯🇵\u001b]8;;\u0007" +
                "\u001b[4:3;58:5:196m漢字é\u0308b\u001b[0m"
        )

        pair.checkSameState("active hyperlink and underline color fallback")
    }

    @Test
    fun printUtf8_insertModeAndNonAsciiCharset_fallBackAndMatchReference() {
        val pair = narrowPair(columns = 8, rows = 3)
        pair.write("あいうえ\u001b[1;2H")

        pair.write("\u001b[4h漢e\u0301\u001b[4l\u001b[2;1H\u001b(0あqい\u001b(B")

        pair.checkSameState("insert mode and DEC Special Graphics fallback")
    }

    @Test
    fun printUtf8_singleColumnTerminal_fallsBackAndMatchesReference() {
        val pair = narrowPair(columns = 1, rows = 4)

        pair.write("é\u0301あa\u0308い\u001b[2b")

        pair.checkSameState("single-column terminal fallback")
    }

    @Test
    fun printUtf8_clearStyleAndStyledOverwrites_preserveStylesAndScrollback() {
        val pair = narrowPair(columns = 6, rows = 2)
        // Clear with blue background, write matching-background UTF-8 to scrollback, then dirty a
        // row with red foreground and overwrite with clear-style UTF-8 and interleaved ASCII.
        pair.write("\u001b[44m\u001b[2J\u001b[H日本語の端末\u001b[31m漢字a")

        pair.write("\u001b[39m\u001b[2;1Hあxyい")

        pair.checkSameState("clear-style and styled overwrites")
    }

    @Test
    fun printUtf8_combiningPastMaxClusterLength_capsClusterAndMatchesReference() {
        val pair = narrowPair(columns = 6, rows = 2)

        pair.write("あ" + "\u0301".repeat(Line.MAX_CLUSTER_LENGTH + 8) + "い\u001b[2b")

        pair.checkSameState("combining past MAX_CLUSTER_LENGTH")
    }

    @Test
    fun printUtf8_singleRowScrollRegion_wrapsIntoScrollback() {
        val singleRow = narrowPair(columns = 6, rows = 3)

        singleRow.write("\u001b[1;1r日本語の端末")

        singleRow.checkSameState("1-row scroll region wrap")
    }

    @Test
    fun printUtf8_cursorBelowScrollRegion_wrapsOnSameRow() {
        val belowRegion = narrowPair(columns = 6, rows = 3)

        belowRegion.write("\u001b[1;2r\u001b[3;1H日本語abc漢字")

        belowRegion.checkSameState("cursor below scroll region wrap")
    }

    @Test
    fun printUtf8_batchMutation_invalidatesCachedSnapshotOnlyOnChangedRow() {
        val terminal =
            Terminal(
                6,
                3,
                colors = TerminalColorScheme.Dark,
                cursorStyle = CursorStyle.Default,
                acceptsProgramStatuses = false,
            )
        terminal.write("row0\r\nrow1\r\nrow2".toByteArray(Charsets.UTF_8))
        val before = terminal.snapshot()

        terminal.write("\u001b[2;1Hあa".toByteArray(Charsets.UTF_8))

        val after = terminal.snapshot()
        assertSame(before.line(0), after.line(0))
        assertNotSame(before.line(1), after.line(1))
        assertSame(before.line(2), after.line(2))
        assertEquals("あa1  ", after.line(1).text())
    }

    @Test
    fun printUtf8_droppedWideCharWithAutowrapOff_keepsCachedSnapshot() {
        val terminal =
            Terminal(
                6,
                3,
                colors = TerminalColorScheme.Dark,
                cursorStyle = CursorStyle.Default,
                acceptsProgramStatuses = false,
            )
        terminal.write("row0\r\nrow1\r\nrow2\u001b[?7l\u001b[1;6H".toByteArray(Charsets.UTF_8))
        val beforeDrop = terminal.snapshot()

        terminal.write("漢".toByteArray(Charsets.UTF_8))

        val afterDrop = terminal.snapshot()
        assertSame(beforeDrop.line(0), afterDrop.line(0))
        assertSame(beforeDrop.line(1), afterDrop.line(1))
        assertSame(beforeDrop.line(2), afterDrop.line(2))
    }

    private fun randomChunk(random: Random): ByteArray {
        val out = ByteArrayOutputStream()
        repeat(1 + random.nextInt(8)) {
            if (random.nextInt(10) == 0) {
                out.write(MALFORMED[random.nextInt(MALFORMED.size)])
            } else {
                out.write(PIECES[random.nextInt(PIECES.size)].toByteArray(Charsets.UTF_8))
            }
            if (random.nextInt(3) == 0) {
                repeat(1 + random.nextInt(6)) { out.write(' '.code + random.nextInt(95)) }
            }
        }
        return out.toByteArray()
    }

    private companion object {
        const val SEED = 20261216L
        const val ITERATIONS = 2000

        val PIECES =
            listOf(
                "あ",
                "日本語",
                "한글크",
                "─│",
                "é",
                "Ω",
                "\u0800",
                "\uD7FF",
                "\u0301",
                "\u0308",
                "\u200D",
                "\uFE0F",
                "\uD834\uDD67",
                "🚀",
                "👍🏽",
                "🇯",
                "🇵",
                "🇺",
                "🇸",
                "\uD800\uDC00",
                "\uDBFF\uDFFF",
                "\uDBFB\uDEEE",
                "\u0080",
                "\u009B",
                "\r",
                "\n",
                "\b",
                "\t",
                "\u001b[1;31;44m",
                "\u001b[0m",
                "\u001b[4:3;58:5:3m",
                "\u001b[58:5:2m",
                "\u001b[59m",
                "\u001b[4h",
                "\u001b[4l",
                "\u001b[?7l",
                "\u001b[?7h",
                "\u001b(0",
                "\u001b(A",
                "\u001b(B",
                "\u000e",
                "\u000f",
                "\u001b[2b",
                "\u001b[H",
                "\u001b[3G",
                "\u001b]8;;http://a\u0007",
                "\u001b]8;;\u0007",
                "\u001b[1;1r",
                "\u001b[1;2r",
                "\u001b[r",
                "\u001b[?1049h",
                "\u001b[?1049l",
                "\u001b[2J",
                "\u001b[K",
            )

        val MALFORMED =
            listOf(
                byteArrayOf(0x80.toByte()),
                byteArrayOf(0xC0.toByte(), 0xAF.toByte()),
                byteArrayOf(0xE0.toByte(), 0x80.toByte(), 0xAF.toByte()),
                byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()),
                byteArrayOf(0xF0.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte()),
                byteArrayOf(0xF4.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte()),
                byteArrayOf(0xF5.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte()),
                byteArrayOf(0xE3.toByte(), 0x81.toByte()),
                byteArrayOf(0xFF.toByte()),
            )
    }
}
