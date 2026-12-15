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

import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LocaleSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.core.LinkPattern
import com.google.vtfx.core.SearchQuery
import com.google.vtfx.font.gate.FontLimits
import com.google.vtfx.font.gate.SanitizedFamily
import com.google.vtfx.font.gate.SanitizedFont
import com.google.vtfx.session.TerminalSession
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshot tests against the provisional goldens in src/test/screenshots (docs/design/testing.md
 * section 5). Record new goldens with `./gradlew :vtfx-compose:recordRoborazziDebug`, and explain
 * what changed and why in the commit message.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SDK], qualifiers = "w400dp-h300dp-xhdpi")
class TerminalScreenshotTest {
    @get:Rule val composeRule = createComposeRule()

    private val session = TerminalSession({})
    private val display = TerminalDisplay(session)

    private fun show(
        style: TerminalStyle = TerminalStyle(),
        output: String,
        linkPatterns: List<LinkPattern> = listOf(LinkPattern.Urls),
        onLinkClick: ((TerminalLinkClick) -> Unit)? = null,
    ) {
        composeRule.setContent {
            Terminal(
                display,
                Modifier.size(320.dp, 160.dp),
                style = style,
                linkPatterns = linkPatterns,
                onLinkClick = onLinkClick,
            )
        }
        composeRule.waitForIdle()
        session.feed(output.toByteArray(Charsets.UTF_8))
        composeRule.waitForIdle()
    }

    /**
     * The padding takes the default background around the grid, which the host painted blue (the
     * erase takes the current background), with more at the start than at the end.
     */
    @Test
    fun padding() {
        show(
            style =
                TerminalStyle(
                    padding = PaddingValues(start = 24.dp, top = 8.dp, end = 4.dp, bottom = 16.dp)
                ),
            output = "\u001b[44m\u001b[2Jtop left\r\n\$ ",
        )
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun attributes() {
        show(
            output =
                "plain \u001b[1mbold\u001b[0m \u001b[3mitalic\u001b[0m \u001b[4munder\u001b[0m " +
                    "\u001b[9mstrike\u001b[0m \u001b[2mfaint\u001b[0m\r\n" +
                    "\u001b[7minverse\u001b[0m \u001b[8mhidden\u001b[0m end\r\n" +
                    (0..7).joinToString("") { "\u001b[${30 + it}m#" } +
                    (0..7).joinToString("") { "\u001b[${90 + it}m#" } +
                    "\u001b[0m " +
                    (0..7).joinToString("") { "\u001b[${40 + it}m " } +
                    "\u001b[0m\r\n" +
                    "\u001b[38;5;208m256\u001b[0m \u001b[38;2;255;128;0;48;2;0;64;128mtruecolor\u001b[0m\r\n"
        )
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Each underline style, overline, and underline colors (SGR 58), over whole cells, spaces too.
     * An OSC 8 hyperlink with an underline of its own keeps its style.
     */
    @Test
    fun underlinesAndOverline() {
        show(
            output =
                "\u001b[4msingle\u001b[0m \u001b[4:2mdouble\u001b[0m \u001b[4:3mcurly\u001b[0m\r\n" +
                    "\u001b[4:4mdotted\u001b[0m \u001b[4:5mdashed\u001b[0m \u001b[53moverline\u001b[0m\r\n" +
                    "\u001b[4:3;58;5;9mred curly\u001b[0m \u001b[4;58;2;0;160;255mblue" +
                    "\u001b[59m text\u001b[0m\r\n" +
                    "\u001b[4m   spaces   \u001b[0m| \u001b[2;4:2;53mfaint\u001b[0m " +
                    "\u001b[7;4mreverse\u001b[0m\r\n" +
                    "\u001b]8;;https://example.com\u001b\\link\u001b]8;;\u001b\\ " +
                    "\u001b]8;;https://example.com\u001b\\\u001b[4:3;58;5;11mcurly link\u001b[0m" +
                    "\u001b]8;;\u001b\\ 日本\u001b[4:3m語\u001b[0m\r\n"
        )
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun wideCharacters() {
        show(output = "日本語のテキスト abc\r\n한국어 混在 mixed\r\n\u001b[44m全角の背景\u001b[0m|\r\n")
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun composingTextAtTheCursor() {
        show(output = "$ echo ")
        session.edit { it.setComposingText("にほんご") }
        display.notifyEditorChanged()
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Gboard's Japanese conversion spans on dark colors: translucent red backgrounds over the
     * focused clause and the rest, keeping the terminal's text color and underline
     * (docs/decisions/0103).
     */
    @Test
    fun composingColorsGboardDark() {
        showComposingSpans(TerminalColors.Dark, gboardConvertingSpans())
        composeRule.onRoot().captureRoboImage()
    }

    /** Gboard's Japanese conversion spans on light colors (docs/decisions/0103). */
    @Test
    fun composingColorsGboardLight() {
        showComposingSpans(TerminalColors.Light, gboardConvertingSpans())
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Simeji's Japanese conversion spans on dark colors: opaque light backgrounds over the focused
     * clause and the rest, with a black foreground for the text and its underline
     * (docs/decisions/0103).
     */
    @Test
    fun composingColorsSimejiDark() {
        showComposingSpans(TerminalColors.Dark, simejiConvertingSpans())
        composeRule.onRoot().captureRoboImage()
    }

    /** Simeji's Japanese conversion spans on light colors (docs/decisions/0103). */
    @Test
    fun composingColorsSimejiLight() {
        showComposingSpans(TerminalColors.Light, simejiConvertingSpans())
        composeRule.onRoot().captureRoboImage()
    }

    private fun showComposingSpans(colors: TerminalColors, composing: CharSequence) {
        show(style = TerminalStyle(colors = colors), output = "$ echo ")
        composeRule.onRoot().performClick()
        composeRule.waitForIdle()
        val view = checkNotNull(display.inputHost as? View)
        val connection = checkNotNull(view.onCreateInputConnection(EditorInfo()))
        composeRule.runOnIdle { connection.setComposingText(composing, 1) }
        composeRule.waitForIdle()
    }

    private fun gboardConvertingSpans(): SpannableString =
        SpannableString("今日はいい天気").apply {
            setSpan(UnderlineSpan(), 0, length, Spanned.SPAN_COMPOSING)
            setSpan(BackgroundColorSpan(0x66ef3566), 0, 3, Spanned.SPAN_COMPOSING)
            setSpan(BackgroundColorSpan(0x19ef3566), 3, length, Spanned.SPAN_COMPOSING)
            setSpan(LocaleSpan(Locale.JAPANESE), 0, length, Spanned.SPAN_COMPOSING)
        }

    private fun simejiConvertingSpans(): SpannableString =
        SpannableString("今日はいい天気").apply {
            setSpan(BackgroundColorSpan(0xff8888ff.toInt()), 0, 3, Spanned.SPAN_COMPOSING)
            setSpan(BackgroundColorSpan(0xfff0ffff.toInt()), 3, length, Spanned.SPAN_COMPOSING)
            setSpan(ForegroundColorSpan(0xff000000.toInt()), 0, length, Spanned.SPAN_COMPOSING)
            setSpan(UnderlineSpan(), 0, length, Spanned.SPAN_COMPOSING)
        }

    @Test
    fun lineDrawingAndHyperlinks() {
        show(
            output =
                "\u001b(0lqqqqwqqqqk\r\nx    x    x\r\nmqqqqvqqqqj\u001b(B\r\n" +
                    "see \u001b]8;;https://example.com\u001b\\example.com\u001b]8;;\u001b\\ here\r\n"
        )
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * URLs and an app's pattern are underlined, across autowrapped rows too, in the text's color.
     */
    @Test
    fun linksInTheText() {
        show(
            output =
                "see https://example.com/a. and \u001b[32mcrbug/123\u001b[0m\r\n" +
                    "wrapped https://example.com/a/long/path/that/autowraps/to/the/next/row/" +
                    "\r\nnot a link: https:// crbug/x\r\n",
            linkPatterns =
                listOf(
                    LinkPattern.Urls,
                    LinkPattern(Regex("""\bcrbug/(\d+)"""), "https://crbug.com/{1}"),
                ),
            onLinkClick = {},
        )
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun boxDrawingAndBlocks() {
        val box = (0x2500..0x257F).joinToString("") { String(Character.toChars(it)) }
        val blocks = (0x2580..0x259F).joinToString("") { String(Character.toChars(it)) }
        show(
            output =
                box.chunked(32).joinToString("\r\n") +
                    "\r\n" +
                    blocks +
                    "\r\n" +
                    "╭──┬──╮ ┏━━┳━━┓ ╔══╦══╗\r\n│  │  │ ┃  ┃  ┃ ║  ║  ║\r\n├──┼──┤ ┣━━╋━━┫ ╠══╬══╣\r\n╰──┴──╯ ┗━━┻━━┛ ╚══╩══╝\r\n"
        )
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Every braille pattern, 32 to a row, and a graph and a bar drawn with them as btop draws its
     * graphs: the dots keep their spacing across cells.
     */
    @Test
    fun braille() {
        val patterns = (0x2800..0x28FF).joinToString("") { String(Character.toChars(it)) }
        show(
            output =
                patterns.chunked(32).joinToString("\r\n") +
                    "\r\n\r\n\u2840\u2844\u2846\u2847\u28C7\u28E7\u28F7\u28FF\u28FE\u28FC\u28F8\u28B8\u2838\u2818\u2808\r\n" +
                    "\u28FF\u28FF\u28FF\u28FF\u28FF\u28C0\u28C0\u28C0\r\n"
        )
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Every separator of Powerline and Powerline Extra (U+E0B0 to U+E0BF, U+E0D2, U+E0D4, U+E0D6,
     * and U+E0D7), each between cells of other backgrounds, and prompts of segments that they join.
     */
    @Test
    fun powerlineSeparators() {
        val extra = listOf(0xE0D2, 0xE0D4, 0xE0D6, 0xE0D7)
        val separators =
            (0xE0B0..0xE0BF).joinToString(" ") {
                "\u001b[34;41m" + String(Character.toChars(it)) + "\u001b[m"
            }
        val extraRow =
            extra.joinToString(" ") { "\u001b[34;41m" + String(Character.toChars(it)) + "\u001b[m" }
        show(
            output =
                separators +
                    "\r\n" +
                    extraRow +
                    "\r\n\r\n" +
                    "\u001b[30;42m user \u001b[32;44m\uE0B0\u001b[37;44m ~/src \u001b[34;49m\uE0B0\u001b[m " +
                    "\u001b[33m\uE0B6\u001b[30;43m main \u001b[33;49m\uE0B4\u001b[m " +
                    "\u001b[35m\uE0BA\u001b[30;45m 12:00 \u001b[35;49m\uE0BC\u001b[m\r\n" +
                    "\u001b[30;47m a \uE0B1 b \uE0B1 c \u001b[m " +
                    "\u001b[36m\uE0D7\u001b[30;46m inv \u001b[36;49m\uE0D6\u001b[m " +
                    "\u001b[32m\uE0D4\u001b[30;42m trap \u001b[32;49m\uE0D2\u001b[m\r\n"
        )
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Icons of a test font whose U+E000 is 1.8 cells wide and advances one cell, as in a Nerd Font
     * that is not "Mono": before a space it takes both cells; before a character, under the cursor,
     * and in the last column it is scaled down into its cell. U+E001 fits and is drawn as it is.
     */
    @Test
    fun privateUseIcons() {
        val bytes = checkNotNull(javaClass.getResourceAsStream("sanitized-icons.ttf")).readBytes()
        val font =
            TerminalFont.Sanitized(
                listOf(SanitizedFamily(SanitizedFont.fromCanonical(bytes, FontLimits())))
            )
        show(
            style = TerminalStyle(font = font),
            output =
                "\uE000 \uE001 MM\r\n" +
                    "\uE000\uE001\uE000M\r\n" +
                    "\u001b[31m\uE000 \u001b[32m\uE000\u001b[44m\uE000\u001b[m\r\n" +
                    "\u001b[3;100H\uE000\u001b[2;1H",
        )
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * A proportional font, whose cells are drawn one at a time (docs/decisions/0112): on cells of
     * alternating backgrounds, narrow glyphs ("i", "l") centered in their cells and wide ones ("W",
     * "m", "@") compressed horizontally to them, in each style; CJK characters centered in their
     * two cells; strikethrough over the advance of each glyph; an underline, the selection over
     * "plain", and a focused block cursor on "y" over the cells of the characters they belong to.
     */
    @Test
    fun proportionalFont() {
        show(
            style = TerminalStyle(font = TerminalFont.System("sans-serif")),
            output =
                "\u001b[41mi\u001b[42mi\u001b[41ml\u001b[42ml\u001b[41mW\u001b[42mW" +
                    "\u001b[41mm\u001b[42mm\u001b[41m@\u001b[42m@\u001b[41mM\u001b[42mM\u001b[m\r\n" +
                    "plain \u001b[1mbold\u001b[0m \u001b[3mitalic\u001b[0m \u001b[4munder\u001b[0m\r\n" +
                    "\u001b[1;3mboth\u001b[0m \u001b[9mstrike\u001b[0m 日本語 |illW|\r\n" +
                    "$ typed\u001b[4D",
        )
        composeRule.onRoot().performClick()
        composeRule.waitForIdle()
        display.selection = display.selectionOf(Cell(0, 1), Cell(4, 1))
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Composing text in a proportional font, each glyph placed in its cell (docs/decisions/0112).
     */
    @Test
    fun proportionalFontComposingText() {
        show(style = TerminalStyle(font = TerminalFont.System("sans-serif")), output = "$ echo ")
        session.edit { it.setComposingText("Will 日本") }
        display.notifyEditorChanged()
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Every symbol for legacy computing, 32 to a row, with a space for the unassigned U+1FB93.
     * Then, two rows high so that they join across rows too: the pattern fills, a slope of smooth
     * mosaic wedges, and a rising line of eighth blocks. Last, light diagonals between box drawing
     * lines.
     */
    @Test
    fun symbolsForLegacyComputing() {
        fun text(codePoints: Iterable<Int>) =
            codePoints.joinToString("") {
                if (it == 0x1FB93) " " else String(Character.toChars(it))
            }
        val rows = (0x1FB00..0x1FBAF).chunked(32).joinToString("\r\n") { text(it) }
        val fills =
            text(
                listOf(0x1FB95, 0x1FB95, 0x1FB95, 0x20, 0x1FB96, 0x1FB96, 0x1FB96, 0x20) +
                    listOf(0x1FB97, 0x1FB97, 0x1FB97, 0x20, 0x1FB98, 0x1FB98, 0x1FB98, 0x20) +
                    listOf(0x1FB99, 0x1FB99, 0x1FB99, 0x20) +
                    listOf(0x1FB48, 0x1FB46, 0x1FB42, 0x1FB4D, 0x1FB51, 0x1FB3D, 0x20) +
                    listOf(0x2581, 0x1FB7B, 0x1FB7A, 0x1FB79, 0x1FB78, 0x1FB77, 0x1FB76, 0x2594)
            )
        val diagonals =
            text(
                listOf(0x2500, 0x1FBA6, 0x2500, 0x1FBA7, 0x2500, 0x1FBA6, 0x2500, 0x20) +
                    listOf(0x2500, 0x1FBA4, 0x1FBA5, 0x2500, 0x20, 0x2500, 0x1FBAE, 0x2500) +
                    listOf(0x20, 0x2500, 0x1FBAF, 0x2500, 0x20, 0x250C, 0x1FBA0, 0x1FBA1, 0x2510)
            )
        show(output = "\u001b[?25l$rows\r\n$fills\r\n$fills\r\n$diagonals")
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * The rest of Symbols for Legacy Computing drawn by `LegacyComputing` (U+1FBCE to U+1FBF9):
     * third blocks, cell diagonals, justified half and quarter circles, centered quarter blocks,
     * and segmented digits 0 to 9; below them, pairs and 2 by 2 groups showing their joins across
     * rows and columns.
     */
    @Test
    fun symbolsForLegacyComputingRest() {
        fun text(codePoints: Iterable<Int>) =
            codePoints.joinToString("") { String(Character.toChars(it)) }
        fun spaced(codePoints: Iterable<Int>) =
            codePoints.joinToString(" ") { String(Character.toChars(it)) }
        val row1 = spaced(0x1FBCE..0x1FBDF)
        val row2 = spaced(0x1FBE0..0x1FBEF)
        val digits = text(0x1FBF0..0x1FBF9)
        // Joins across columns and rows: two-cell diagonals, joined circles, quarter blocks, and
        // third blocks stacked across two rows.
        val joinTop =
            text(
                listOf(0x1FBD0, 0x1FBD1, 0x20, 0x1FBD2, 0x1FBD3, 0x20, 0x1FBD4, 0x20, 0x1FBD6) +
                    listOf(0x20, 0x1FBE2, 0x20, 0x1FBE1, 0x1FBE3, 0x20, 0x1FBEA, 0x20) +
                    listOf(0x1FBE9, 0x1FBEB, 0x20, 0x1FBEE, 0x1FBED, 0x20, 0x1FBE5, 0x20) +
                    listOf(0x1FBE7, 0x1FBE6, 0x20, 0x1FBCE, 0x20, 0x1FBCF)
            )
        val joinBottom =
            text(
                listOf(0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 0x1FBD5, 0x20, 0x1FBD7) +
                    listOf(0x20, 0x1FBE0, 0x20, 0x20, 0x20, 0x20, 0x1FBE8, 0x20) +
                    listOf(0x20, 0x20, 0x20, 0x1FBEC, 0x1FBEF, 0x20, 0x1FBE4, 0x20) +
                    listOf(0x20, 0x20, 0x20, 0x1FBCE, 0x20, 0x1FBCF)
            )
        show(output = "\u001b[?25l$row1\r\n$row2\r\n$digits\r\n\r\n$joinTop\r\n$joinBottom")
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Every block octant (U+1CD00 to U+1CDE5), 32 to a row, followed by a bar and wave of octants
     * joining across columns.
     */
    @Test
    fun blockOctants() {
        fun text(codePoints: Iterable<Int>) =
            codePoints.joinToString("") { String(Character.toChars(it)) }
        val rows = (0x1CD00..0x1CDE5).chunked(32).joinToString("\r\n") { text(it) }
        val joined =
            text(
                listOf(0x1CD06, 0x1CD06, 0x1CD06, 0x1CD06, 0x20, 0x1CD27, 0x1CD27, 0x1CD27, 0x20) +
                    listOf(0x1CDE5, 0x1CDE4, 0x1CDE5, 0x1CDE4, 0x20, 0x1CD00, 0x1CD03, 0x1CD06)
            )
        show(output = "\u001b[?25l$rows\r\n$joined")
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * The other cell-joining shapes of Symbols for Legacy Computing Supplement: edge-junction and
     * double-diagonal box drawings (U+1CC1B to U+1CC20, U+1CE09 to U+1CE0A, U+1CE16 to U+1CE19),
     * separated block quadrants (U+1CC21 to U+1CC2F), twelfth and quarter circle segments (U+1CC30
     * to U+1CC3F, arranged as their 4 by 4 circle with the inner 2 by 2 circle), fill patterns
     * (U+1CC40 to U+1CC47), separated block sextants (U+1CE51 to U+1CE8F), one-sixteenth blocks
     * (U+1CE90 to U+1CE9F), and edge quarter blocks (U+1CEA0 to U+1CEAF).
     */
    @Test
    fun legacyComputingSupplementMosaics() {
        fun text(codePoints: Iterable<Int>) =
            codePoints.joinToString("") { String(Character.toChars(it)) }
        val boxes =
            text(
                (0x1CC1B..0x1CC20) +
                    listOf(0x20) +
                    (0x1CE09..0x1CE0A) +
                    listOf(0x20) +
                    (0x1CE16..0x1CE19) +
                    listOf(0x20) +
                    (0x1CC21..0x1CC2F)
            )
        val sextants1 = text(0x1CE51..0x1CE70)
        val sextants2 = text(0x1CE71..0x1CE8F)
        val smallBlocks = text((0x1CE90..0x1CE9F) + listOf(0x20) + (0x1CEA0..0x1CEAF))
        // 4 by 4 circle (U+1CC30..U+1CC3F) on the left, 2 by 2 fill tiles (U+1CC40..U+1CC47) on
        // the right, showing joins across both rows and columns.
        val circleAndFills =
            (0 until 4).joinToString("\r\n") { row ->
                val circle = text((0x1CC30 + row * 4)..(0x1CC33 + row * 4))
                val fillBase = if (row < 2) 0x1CC40 else 0x1CC44
                val fills =
                    (0 until 4).joinToString(" ") { i ->
                        String(Character.toChars(fillBase + i)).repeat(3)
                    }
                val edgeJoin =
                    when (row) {
                        0 -> text(listOf(0x1CEA8, 0x1CEAB, 0x20, 0x1CC1F, 0x1CC20))
                        1 -> text(listOf(0x1CEA3, 0x1CEA0, 0x20, 0x1CC20, 0x1CC1F))
                        2 -> text(listOf(0x2500, 0x1CC1B, 0x20, 0x1CE18, 0x1CE16))
                        else -> text(listOf(0x2500, 0x1CC1C, 0x20, 0x1CE19, 0x1CE17))
                    }
                "$circle  $fills  $edgeJoin"
            }
        show(
            output =
                "\u001b[?25l$boxes\r\n$sextants1\r\n$sextants2\r\n$smallBlocks\r\n\r\n$circleAndFills"
        )
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * The progress bar and spinner characters U+EE00 to U+EE0B, one apart, then bars at 0%, 50%,
     * and 100%, each segments joined into one outlined bar, and the spinner frames in order.
     */
    @Test
    fun progressBarGlyphs() {
        val all = (0xEE00..0xEE0B).joinToString(" ") { String(Character.toChars(it)) }
        show(
            output =
                "$all\r\n\r\n" +
                    "\uEE00\uEE01\uEE01\uEE01\uEE01\uEE01\uEE01\uEE02   0%\r\n" +
                    "\uEE03\uEE04\uEE04\uEE04\uEE01\uEE01\uEE01\uEE02  50%\r\n" +
                    "\uEE03\uEE04\uEE04\uEE04\uEE04\uEE04\uEE04\uEE05 100%\r\n\r\n" +
                    "\uEE06 \uEE07 \uEE08 \uEE09 \uEE0A \uEE0B Loading\r\n"
        )
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * A graph as vim-flog draws one, where a feature branch leaves main and merges back, its lines
     * joined across cells, and box drawing lines that join a commit. Below it, the branch drawing
     * characters U+F5D0 to U+F60D, one apart, 16 to a row: lines, fading lines, arcs, branches, and
     * commits. The cursor is hidden, so that the nine rows fit.
     */
    @Test
    fun gitBranchGlyphs() {
        val all = (0xF5D0..0xF60D).map { String(Character.toChars(it)) }
        show(
            output =
                "\uF5FC\uF5D0\uF5D7 Merge branch 'feature'\r\n" +
                    "\uF5D1 \uF5FB Add the feature\r\n" +
                    "\uF5FA \uF5D1 Fix a bug\r\n" +
                    "\uF5DA\uF5D0\uF5D9 Start the feature\r\n" +
                    "\uF5F8\u2500\u2500 Initial commit\r\n" +
                    all.chunked(16).joinToString("\r\n") { it.joinToString(" ") } +
                    "\u001b[?25l"
        )
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun selection() {
        show(output = "first line\r\nsecond 日本語 line\r\nthird\r\n")
        display.selection = display.selectionOf(Cell(6, 0), Cell(10, 1))
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * The display zoomed twice, from 10 by 15 pixels into the grid: the rows cut at the top and
     * left edges, and the text, the selection over "日本", and the cursor twice as large and sharp
     * (docs/decisions/0100).
     */
    @Test
    fun zoomed() {
        show(output = "first line\r\nsecond \u001b[1;31m日本語\u001b[0m line\r\nthird\r\n")
        display.selection = display.selectionOf(Cell(7, 1), Cell(10, 1))
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            display.zoomBy(2f, Offset.Zero, Offset.Zero)
            display.panBy(Offset(-20f, -30f))
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * The handles of a selection made by touch, in popups over the window: the start handle left of
     * "line" on the first row, and the end handle right of "second", in the default handle color.
     */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun selectionHandles() {
        show(output = "first line\r\nsecond line\r\n")
        display.selection = display.selectionOf(Cell(6, 0), Cell(5, 1))
        display.showHandles()
        composeRule.waitForIdle()
        captureScreenRoboImage()
    }

    /**
     * A selection from the first column of a terminal at the window's left edge: the start handle,
     * which would leave the window on the left of its tip, hangs on its right, pointing at the top
     * left, as the end handle does.
     */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun selectionHandlesAtTheWindowEdge() {
        show(output = "first line\r\nsecond line\r\n")
        display.selection = display.selectionOf(Cell(0, 0), Cell(4, 0))
        display.showHandles()
        composeRule.waitForIdle()
        captureScreenRoboImage()
    }

    /**
     * The matches of a search, the current one (the newest, at the bottom) in its own color, one
     * after wide characters, and one over rows that autowrap joins.
     */
    @Test
    fun searchMatches() {
        show(output = "line one\r\n日本語 line\r\n" + " ".repeat(36) + "line wraps\r\nline")
        display.search(SearchQuery("line", ignoreCase = false))
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun focusedBarCursor() {
        show(output = "\u001b[5 q$ ")
        composeRule.onRoot().performClick()
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    /** The text and the underline under a focused block cursor take `cursorText`. */
    @Test
    fun cursorTextColor() {
        show(
            TerminalStyle(
                colors =
                    TerminalColors.Dark.copy(cursor = Color(0xFFFFCC00), cursorText = Color.Blue)
            ),
            output = "$ \u001b[4:3mtyped\u001b[0m\u001b[3D",
        )
        composeRule.onRoot().performClick()
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun lightColors() {
        show(
            TerminalStyle(colors = TerminalColors.Light),
            output = "light \u001b[31mred\u001b[0m \u001b[7minverse\u001b[0m\r\n",
        )
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun reverseVideo() {
        show(output = "\u001b[?5hreverse video \u001b[7minverse\u001b[0m\r\n")
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Colors that the host set (docs/decisions/0096): a dark blue background, in the padding too,
     * light yellow text, an orange focused cursor, color 1 (red) as green, for text and for a
     * background, and color 208 as blue.
     */
    @Test
    fun hostColors() {
        show(
            TerminalStyle(padding = PaddingValues(8.dp)),
            output =
                "\u001b]10;#ffffcc;#000040;#ff8000\u0007\u001b]4;1;rgb:00/c0/00;208;#0000ff\u0007" +
                    "host \u001b[31mred\u001b[0m \u001b[38;5;208m208\u001b[0m " +
                    "\u001b[41m \u001b[0m\r\n$ ",
        )
        composeRule.onRoot().performClick()
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * The base64 of an image of 64 by 64 pixels for the tests of images, RGBA: four quarters, red,
     * green, blue, and translucent white, the first three each a checkerboard of squares of 8
     * pixels in its color and a darker one. Its edges are sharp, so that the screenshots show how
     * it is scaled and cut, and it is about as large as the cells it is drawn in, so that it is not
     * blurred much by scaling.
     */
    private fun quarters(): String {
        val pixels = ByteArray(IMAGE_SIZE * IMAGE_SIZE * 4)
        val half = IMAGE_SIZE / 2
        for (y in 0 until IMAGE_SIZE) {
            for (x in 0 until IMAGE_SIZE) {
                var rgba =
                    when {
                        y < half && x < half -> intArrayOf(255, 0, 0, 255)
                        y < half -> intArrayOf(0, 160, 0, 255)
                        x < half -> intArrayOf(0, 0, 255, 255)
                        else -> intArrayOf(255, 255, 255, 128)
                    }
                if (rgba[3] == 255 && (x / 8 + y / 8) % 2 == 1) {
                    rgba = intArrayOf(rgba[0] / 2, rgba[1] / 2, rgba[2] / 2, 255)
                }
                for (c in 0 until 4) pixels[(y * IMAGE_SIZE + x) * 4 + c] = rgba[c].toByte()
            }
        }
        return java.util.Base64.getEncoder().encodeToString(pixels)
    }

    /**
     * Images of the kitty graphics protocol (docs/decisions/0080), each from [quarters]: scaled to
     * 6 by 3 cells; at its natural size, which takes 4 by 2 cells and leaves the cursor on its last
     * row; its middle cut from a source rectangle, with an offset in its cell; under the text with
     * a negative z-index; and its translucent quarter stretched over the text.
     */
    @Test
    fun images() {
        val data = quarters()
        fun image(keys: String) =
            "\u001b_Ga=T,f=32,s=$IMAGE_SIZE,v=$IMAGE_SIZE,q=2,$keys;$data\u001b\\"
        show(
            output =
                image("c=6,r=3") +
                    " scaled\r\n\r\n" +
                    image("") +
                    " natural " +
                    image("x=16,y=16,w=32,h=32,X=4,Y=6,c=2,r=1") +
                    " cut\r\n" +
                    "text \u001b[1mover\u001b[0m an image " +
                    "\u001b[s\u001b[7;6H" +
                    image("c=4,r=1,z=-1,C=1") +
                    "\u001b[u\r\n" +
                    "under a translucent one" +
                    "\u001b[8;1H" +
                    image("x=32,y=32,c=16,r=1,C=1")
        )
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * Unicode placeholders (docs/decisions/0080): the image of [quarters] in a virtual placement of
     * 8 by 2 cells, fitted and centered, written as placeholders with only the row diacritic on the
     * first cell of each row, as the protocol's example does; then the same placeholders with their
     * columns in reverse, which show the image in vertical strips swapped.
     */
    @Test
    fun imagePlaceholders() {
        val data = quarters()
        // The diacritics for 0 to 7, from the protocol's list.
        val diacritics = intArrayOf(0x0305, 0x030D, 0x030E, 0x0310, 0x0312, 0x033D, 0x033E, 0x033F)
        fun cell(vararg values: Int) = buildString {
            appendCodePoint(0x10EEEE)
            for (value in values) appendCodePoint(diacritics[value])
        }
        show(
            output =
                "\u001b_Ga=T,i=42,U=1,c=8,r=2,f=32,s=$IMAGE_SIZE,v=$IMAGE_SIZE,q=2;$data\u001b\\" +
                    "\u001b[38;5;42m" +
                    cell(0) +
                    cell().repeat(7) +
                    "\u001b[39m fitted\r\n\u001b[38;5;42m" +
                    cell(1) +
                    cell().repeat(7) +
                    "\u001b[39m\r\n\u001b[38;5;42m" +
                    (7 downTo 0).joinToString("") { cell(0, it) } +
                    "\u001b[39m reversed\r\n\u001b[38;5;42m" +
                    (7 downTo 0).joinToString("") { cell(1, it) } +
                    "\u001b[39m"
        )
        composeRule.onRoot().captureRoboImage()
    }

    /**
     * [TerminalPreview] with SGR colors, box drawing, padding, and a visible focused cursor
     * (docs/decisions/0113).
     */
    @Test
    fun terminalPreview() {
        val previewSession = TerminalSession({}, columns = 34, rows = 6)
        previewSession.feed(
            ("\u001b[36m┌──────────────────────────────┐\u001b[0m\r\n" +
                    "\u001b[36m│\u001b[0m \u001b[1;32mvtfx\u001b[0m \u001b[33mpreview\u001b[0m \u001b[38;5;208m256\u001b[0m \u001b[38;2;255;128;0;48;2;0;64;128mtruecolor\u001b[0m   \u001b[36m│\u001b[0m\r\n" +
                    "\u001b[36m└──────────────────────────────┘\u001b[0m\r\n" +
                    "\u001b[1;32muser@host\u001b[0m:\u001b[1;34m~/src\u001b[0m$ ls -la\r\n" +
                    "\u001b[34mdrwxr-xr-x\u001b[0m  \u001b[31merror.log\u001b[0m  \u001b[35mREADME.md\u001b[0m\r\n" +
                    "\u001b[1;32muser@host\u001b[0m:\u001b[1;34m~/src\u001b[0m$ ")
                .toByteArray(Charsets.UTF_8)
        )
        val snapshot = previewSession.snapshot()
        composeRule.setContent {
            TerminalPreview(
                snapshot,
                style = TerminalStyle(padding = PaddingValues(12.dp)),
            )
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    private companion object {
        /** The width and height of the image of [quarters]. */
        const val IMAGE_SIZE = 64
    }
}
