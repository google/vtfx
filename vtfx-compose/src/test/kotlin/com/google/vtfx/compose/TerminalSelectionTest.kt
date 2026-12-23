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

package com.google.vtfx.compose

import com.google.vtfx.core.CursorStyle
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.core.Terminal
import com.google.vtfx.core.TerminalColorScheme
import com.google.vtfx.core.TerminalSnapshot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalSelectionTest {
    private fun snapshot(columns: Int, rows: Int, output: String) =
        Terminal(
                columns,
                rows,
                colors = TerminalColorScheme.Dark,
                cursorStyle = CursorStyle.Default,
                acceptsProgramStatuses = false,
            )
            .apply { write(output.toByteArray()) }
            .snapshot()

    /** The selected text of what [snapshot] shows. */
    private fun TerminalSelection.text(snapshot: TerminalSnapshot): String =
        text(List(snapshot.rows) { snapshot.line(it) }, snapshot.firstLine)

    @Test
    fun textAcrossLinesDropsTrailingBlanks() {
        val s = snapshot(10, 3, "first  \r\nsecond\r\nthird")
        assertEquals(
            "rst\nsecond\nth",
            TerminalSelection.onDisplay(s, Cell(2, 0), Cell(1, 2)).text(s),
        )
    }

    @Test
    fun charactersThatAreNotBlankCellsAreKeptAtTheEndOfALine() {
        // An ideographic space, a no-break space, and an ogham space mark (which has ink) are
        // characters that the host wrote, not blank cells, as the search reads them too.
        val s = snapshot(10, 3, "a\u3000\r\nb\u00a0\r\nc\u1680")
        assertEquals(
            "a\u3000\nb\u00a0\nc\u1680",
            TerminalSelection.onDisplay(s, Cell(0, 0), Cell(9, 2)).text(s),
        )
    }

    @Test
    fun selectionCanBeBackwards() {
        val s = snapshot(10, 2, "abc\r\ndef")
        assertEquals("bc\nde", TerminalSelection.onDisplay(s, Cell(1, 1), Cell(1, 0)).text(s))
    }

    @Test
    fun wrappedLinesAreJoined() {
        val s = snapshot(5, 2, "abcdefgh")
        assertEquals("abcdefgh", TerminalSelection.onDisplay(s, Cell(0, 0), Cell(4, 1)).text(s))
    }

    @Test
    fun cellsBeyondTheLinesAreNotRead() {
        // A selection made on a wider display, for example before a resize.
        val s = snapshot(5, 2, "abc\r\ndef")
        assertEquals("", TerminalSelection.onDisplay(s, Cell(7, 0), Cell(9, 0)).text(s))
        assertEquals("\nde", TerminalSelection.onDisplay(s, Cell(7, 0), Cell(1, 1)).text(s))
        assertEquals("abc\ndef", TerminalSelection.onDisplay(s, Cell(0, 0), Cell(9, 1)).text(s))
    }

    @Test
    fun selectingTheWholeScreenCopiesTheLinesWritten() {
        // Random lines of letters, spaces, and wide characters, wrapped at random widths.
        for (seed in 0 until 300) {
            val random = Random(seed)
            val lines =
                List(random.nextInt(1, 6)) {
                    buildString {
                        repeat(random.nextInt(0, 40)) {
                            append(listOf('あ', '漢', ' ', 'a' + random.nextInt(26)).random(random))
                        }
                    }
                        .trimEnd()
                }
            val columns = random.nextInt(3, 30)
            // Tall enough that no line scrolls off.
            val s = snapshot(columns, ROWS, lines.joinToString("\r\n"))
            val text =
                TerminalSelection.onDisplay(s, Cell(0, 0), Cell(columns - 1, ROWS - 1)).text(s)
            assertEquals("seed $seed", lines.joinToString("\n").trimEnd('\n'), text.trimEnd('\n'))
        }
    }

    @Test
    fun theCellLeftBlankBeforeAWrappedWideCharacterIsNotCopied() {
        // "あ" does not fit in the last column, so autowrap leaves it blank. Copying used to
        // include that cell as a space.
        val s = snapshot(10, 2, "aaaaaaaaaあb")
        assertEquals("aaaaaaaaaあb", TerminalSelection.onDisplay(s, Cell(0, 0), Cell(2, 1)).text(s))
        // A selection that starts on that cell.
        assertEquals("あ", TerminalSelection.onDisplay(s, Cell(9, 0), Cell(1, 1)).text(s))
        // A space that the host wrote there is text.
        val space = snapshot(10, 2, "aaaaaaaaa あ")
        assertEquals(
            "aaaaaaaaa あ",
            TerminalSelection.onDisplay(space, Cell(0, 0), Cell(1, 1)).text(space),
        )
        // A cell erased there before a narrow character is a space, as in the middle of a line.
        val erased = snapshot(10, 2, "aaaaaaaaaxb\u001b[1;10H\u001b[K")
        assertEquals(
            "aaaaaaaaa b",
            TerminalSelection.onDisplay(erased, Cell(0, 0), Cell(0, 1)).text(erased),
        )
    }

    @Test
    fun wideCharactersAreIncludedWhole() {
        val s = snapshot(10, 1, "aあいb")
        // From the right half of あ to the left half of い.
        assertEquals("あい", TerminalSelection.onDisplay(s, Cell(2, 0), Cell(3, 0)).text(s))
    }

    @Test
    fun wordIsTheRunOfNonBlankCharacters() {
        val s = snapshot(20, 1, "ls -la /tmp/日本 x")
        assertEquals("/tmp/日本", TerminalSelection.word(s, Cell(9, 0)).text(s))
        assertEquals("-la", TerminalSelection.word(s, Cell(3, 0)).text(s))
        assertEquals("", TerminalSelection.word(s, Cell(2, 0)).text(s))
    }

    @Test
    fun aBlankOrConcealedWideCharacterEndsAWord() {
        // An ideographic space (U+3000) at 0 and 1, "foo" at 2 to 4, concealed "秘密" at 6 to 9.
        val s = snapshot(20, 1, "\u3000foo \u001b[8m秘密\u001b[28mbar")
        assertEquals(
            TerminalSelection.onDisplay(s, Cell(2, 0), Cell(4, 0), SelectionUnit.Word),
            TerminalSelection.word(s, Cell(3, 0)),
        )
        assertEquals(
            TerminalSelection.onDisplay(s, Cell(10, 0), Cell(12, 0), SelectionUnit.Word),
            TerminalSelection.word(s, Cell(11, 0)),
        )
        // Either half of a blank wide character selects both of its halves alone.
        for (column in 0..1) {
            assertEquals(
                TerminalSelection.onDisplay(s, Cell(0, 0), Cell(1, 0), SelectionUnit.Word),
                TerminalSelection.word(s, Cell(column, 0)),
            )
        }
        assertEquals(
            TerminalSelection.onDisplay(s, Cell(8, 0), Cell(9, 0), SelectionUnit.Word),
            TerminalSelection.word(s, Cell(9, 0)),
        )
    }

    @Test
    fun wordStopsAtQuotesAndParentheses() {
        val s = snapshot(40, 1, "\"foo/bar.txt\" (https://example.com)")
        assertEquals(
            TerminalSelection.onDisplay(s, Cell(1, 0), Cell(11, 0), SelectionUnit.Word),
            TerminalSelection.word(s, Cell(5, 0)),
        )
        assertEquals("foo/bar.txt", TerminalSelection.word(s, Cell(5, 0)).text(s))
        assertEquals(
            TerminalSelection.onDisplay(s, Cell(15, 0), Cell(33, 0), SelectionUnit.Word),
            TerminalSelection.word(s, Cell(20, 0)),
        )
        assertEquals("https://example.com", TerminalSelection.word(s, Cell(20, 0)).text(s))
    }

    @Test
    fun wordKeepsUrlAndPathCharactersWhole() {
        val url = "https://user@example.com:8080/a/b-c_d.txt?k=1&m=2%20+3#frag!~\\x"
        val s = snapshot(80, 1, "($url)")
        assertEquals(url, TerminalSelection.word(s, Cell(10, 0)).text(s))
    }

    @Test
    fun wordStopsAtAsciiDelimiters() {
        val delimiters =
            listOf('"', '\'', '`', '(', ')', '[', ']', '{', '}', '<', '>', '|', ',', ';')
        for (d in delimiters) {
            val s = snapshot(10, 1, "foo${d}bar")
            assertEquals("before '$d'", "foo", TerminalSelection.word(s, Cell(1, 0)).text(s))
            assertEquals("after '$d'", "bar", TerminalSelection.word(s, Cell(5, 0)).text(s))
        }
    }

    @Test
    fun wordStopsAtBoxDrawingVerticalDividers() {
        val s = snapshot(30, 1, "left\u2502mid\u2503right\u2551end")
        assertEquals("left", TerminalSelection.word(s, Cell(0, 0)).text(s))
        assertEquals("mid", TerminalSelection.word(s, Cell(5, 0)).text(s))
        assertEquals("right", TerminalSelection.word(s, Cell(10, 0)).text(s))
        assertEquals("end", TerminalSelection.word(s, Cell(16, 0)).text(s))
    }

    @Test
    fun wordStopsAtCjkPunctuationAndBrackets() {
        // 「(0-1) 日(2-3) 本(4-5) 語(6-7) 」(8-9) 、(10-11) foo(12-14) 。(15-16)
        val sentence = snapshot(30, 1, "「日本語」、foo。")
        assertEquals(
            TerminalSelection.onDisplay(sentence, Cell(2, 0), Cell(7, 0), SelectionUnit.Word),
            TerminalSelection.word(sentence, Cell(5, 0)),
        )
        assertEquals("日本語", TerminalSelection.word(sentence, Cell(5, 0)).text(sentence))
        assertEquals(
            TerminalSelection.onDisplay(sentence, Cell(12, 0), Cell(14, 0), SelectionUnit.Word),
            TerminalSelection.word(sentence, Cell(13, 0)),
        )

        // Fullwidth colon separates a label from a URL while ASCII colon stays inside the URL.
        val labeledUrl = snapshot(40, 1, "URL：https://example.com；次")
        assertEquals("URL", TerminalSelection.word(labeledUrl, Cell(1, 0)).text(labeledUrl))
        assertEquals(
            "https://example.com",
            TerminalSelection.word(labeledUrl, Cell(10, 0)).text(labeledUrl),
        )
        assertEquals("次", TerminalSelection.word(labeledUrl, Cell(26, 0)).text(labeledUrl))

        val cjkDelimiters =
            listOf(
                '\u3001',
                '\u3002',
                '\u3008',
                '\u3009',
                '\u300A',
                '\u300B',
                '\u300C',
                '\u300D',
                '\u300E',
                '\u300F',
                '\u3010',
                '\u3011',
                '\uFF08',
                '\uFF09',
                '\uFF0C',
                '\uFF1A',
                '\uFF1B',
            )
        for (d in cjkDelimiters) {
            val s = snapshot(20, 1, "ab${d}cd")
            assertEquals("before '$d'", "ab", TerminalSelection.word(s, Cell(0, 0)).text(s))
            assertEquals("after '$d'", "cd", TerminalSelection.word(s, Cell(4, 0)).text(s))
        }
    }

    @Test
    fun pressingOnADelimiterSelectsThatSingleCharacter() {
        val narrow = snapshot(20, 1, "((foo))\u2502bar")
        assertEquals(
            TerminalSelection.onDisplay(narrow, Cell(0, 0), Cell(0, 0), SelectionUnit.Word),
            TerminalSelection.word(narrow, Cell(0, 0)),
        )
        assertEquals("(", TerminalSelection.word(narrow, Cell(0, 0)).text(narrow))
        assertEquals(
            TerminalSelection.onDisplay(narrow, Cell(1, 0), Cell(1, 0), SelectionUnit.Word),
            TerminalSelection.word(narrow, Cell(1, 0)),
        )
        assertEquals(
            TerminalSelection.onDisplay(narrow, Cell(7, 0), Cell(7, 0), SelectionUnit.Word),
            TerminalSelection.word(narrow, Cell(7, 0)),
        )
        assertEquals("\u2502", TerminalSelection.word(narrow, Cell(7, 0)).text(narrow))

        // Either half of a wide delimiter selects both of its halves alone, not adjacent ones.
        // 「(0-1) 『(2-3) あ(4-5) 』(6-7) 」(8-9)
        val wide = snapshot(20, 1, "「『あ』」")
        for (column in 0..1) {
            assertEquals(
                TerminalSelection.onDisplay(wide, Cell(0, 0), Cell(1, 0), SelectionUnit.Word),
                TerminalSelection.word(wide, Cell(column, 0)),
            )
            assertEquals("「", TerminalSelection.word(wide, Cell(column, 0)).text(wide))
        }
        for (column in 8..9) {
            assertEquals(
                TerminalSelection.onDisplay(wide, Cell(8, 0), Cell(9, 0), SelectionUnit.Word),
                TerminalSelection.word(wide, Cell(column, 0)),
            )
            assertEquals("」", TerminalSelection.word(wide, Cell(column, 0)).text(wide))
        }
    }

    @Test
    fun extendedToByWordUsesDelimiters() {
        // "(0) foo/bar.txt(1-11) "(12) ,(13) ((14) baz(15-17) )(18)
        val s = snapshot(30, 1, "\"foo/bar.txt\",(baz)")
        val origin = TerminalSelection.word(s, Cell(4, 0))
        assertEquals(
            TerminalSelection.onDisplay(s, Cell(1, 0), Cell(12, 0), SelectionUnit.Word),
            origin.extendedTo(s, Cell(12, 0)),
        )
        assertEquals(
            TerminalSelection.onDisplay(s, Cell(1, 0), Cell(17, 0), SelectionUnit.Word),
            origin.extendedTo(s, Cell(16, 0)),
        )
        assertEquals(
            TerminalSelection.onDisplay(s, Cell(11, 0), Cell(0, 0), SelectionUnit.Word),
            origin.extendedTo(s, Cell(0, 0)),
        )

        // Wide delimiter takes both of its halves when extending backward onto its right half.
        // 「(0-1) 日(2-3) 本(4-5) 語(6-7) 」(8-9) 、(10-11) foo(12-14)
        val cjk = snapshot(30, 1, "「日本語」、foo")
        val cjkOrigin = TerminalSelection.word(cjk, Cell(4, 0))
        assertEquals(
            TerminalSelection.onDisplay(cjk, Cell(7, 0), Cell(0, 0), SelectionUnit.Word),
            cjkOrigin.extendedTo(cjk, Cell(1, 0)),
        )
        assertEquals(
            TerminalSelection.onDisplay(cjk, Cell(2, 0), Cell(14, 0), SelectionUnit.Word),
            cjkOrigin.extendedTo(cjk, Cell(12, 0)),
        )
    }

    @Test
    fun withEndAt_start_movesTheStartAndKeepsTheEnd() {
        val s = snapshot(10, 2, "abc def\r\nghi")
        val selection = TerminalSelection.word(s, Cell(5, 0))

        val moved = selection.withEndAt(SelectionEnd.Start, s, Cell(1, 0))

        assertEquals(TerminalSelection.onDisplay(s, Cell(6, 0), Cell(1, 0)), moved)
    }

    @Test
    fun withEndAt_end_movesTheEndToAnotherLine() {
        val s = snapshot(10, 2, "abc def\r\nghi")
        val selection = TerminalSelection.word(s, Cell(1, 0))

        val moved = selection.withEndAt(SelectionEnd.End, s, Cell(1, 1))

        assertEquals(TerminalSelection.onDisplay(s, Cell(0, 0), Cell(1, 1)), moved)
    }

    @Test
    fun withEndAt_startPastTheEnd_stopsAtTheEnd() {
        val s = snapshot(10, 2, "abc def\r\nghi")
        val selection = TerminalSelection.word(s, Cell(1, 0))

        val moved = selection.withEndAt(SelectionEnd.Start, s, Cell(2, 1))

        assertEquals(TerminalSelection.onDisplay(s, Cell(2, 0), Cell(2, 0)), moved)
    }

    @Test
    fun withEndAt_endBeforeTheStart_stopsAtTheStart() {
        val s = snapshot(10, 2, "abc def\r\nghi")
        val selection = TerminalSelection.word(s, Cell(5, 0))

        val moved = selection.withEndAt(SelectionEnd.End, s, Cell(0, 0))

        assertEquals(TerminalSelection.onDisplay(s, Cell(4, 0), Cell(4, 0)), moved)
    }

    @Test
    fun withEndAt_startOnTheRightHalfOfAWideCharacter_takesItWhole() {
        val s = snapshot(10, 1, "aあb")
        val selection = TerminalSelection.onDisplay(s, Cell(3, 0), Cell(3, 0))

        val moved = selection.withEndAt(SelectionEnd.Start, s, Cell(2, 0))

        assertEquals(TerminalSelection.onDisplay(s, Cell(3, 0), Cell(1, 0)), moved)
    }

    @Test
    fun withEndAt_endOnTheLeftHalfOfAWideCharacter_takesItWhole() {
        val s = snapshot(10, 1, "aあb")
        val selection = TerminalSelection.onDisplay(s, Cell(0, 0), Cell(0, 0))

        val moved = selection.withEndAt(SelectionEnd.End, s, Cell(1, 0))

        assertEquals(TerminalSelection.onDisplay(s, Cell(0, 0), Cell(2, 0)), moved)
    }

    private companion object {
        const val ROWS = 200
    }
}
