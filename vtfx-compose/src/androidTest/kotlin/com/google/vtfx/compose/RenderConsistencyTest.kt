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

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.vtfx.core.CursorShape
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.core.TerminalColorScheme
import com.google.vtfx.core.TerminalLimits
import com.google.vtfx.session.TerminalSession
import java.util.Base64
import kotlin.math.abs
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Checks on a device that what the display shows matches the terminal state (docs/design/testing.md
 * section 8). The display draws with hardware acceleration, which caches the drawing of lines
 * (docs/decisions/0089); the reference draws the same snapshot on a software canvas, which does
 * not. Each cell must have ink in both or in neither. Exact pixels are not compared, since the two
 * pipelines antialias text differently.
 *
 * Each step feeds host output and lets the display draw at least one frame, since the cache keeps
 * state across frames.
 */
@RunWith(AndroidJUnit4::class)
class RenderConsistencyTest {
    @get:Rule val composeRule = createComposeRule()

    // A small scrollback, so that the tests also reach its capacity.
    private val session =
        TerminalSession({}, limits = TerminalLimits(scrollbackLines = SCROLLBACK_LINES))
    private val display = TerminalDisplay(session)
    private val style = TerminalStyle()
    private var width by mutableStateOf(320.dp)
    private lateinit var density: Density
    private lateinit var fontFamilyResolver: FontFamily.Resolver

    private fun show() {
        composeRule.setContent {
            density = LocalDensity.current
            fontFamilyResolver = LocalFontFamilyResolver.current
            Terminal(display, Modifier.size(width, 200.dp), style = style)
        }
        settle()
    }

    /** Feeds [output] and waits until the display has drawn it. */
    private fun step(output: String) {
        session.feed(output.toByteArray())
        settle()
    }

    private fun settle() {
        composeRule.waitForIdle()
        // A few frames, so that the renderer has synced what the UI thread recorded.
        SystemClock.sleep(SETTLE_MILLIS)
        composeRule.waitForIdle()
    }

    /** Fails if a cell has ink on the display but not in the reference, or the other way round. */
    private fun assertDisplayMatchesState() {
        val shown = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val reference = Bitmap.createBitmap(shown.width, shown.height, Bitmap.Config.ARGB_8888)
        val paints = textPaints()
        val metrics = CellMetrics.measure(paints)
        val renderer = TerminalRenderer(paints, metrics, density)
        val snapshot = display.displaySnapshot()
        composeRule.runOnIdle {
            CanvasDrawScope().draw(
                density,
                LayoutDirection.Ltr,
                Canvas(android.graphics.Canvas(reference)),
                Size(shown.width.toFloat(), shown.height.toFloat()),
            ) {
                drawRect(
                    renderer.backgroundFill(
                        snapshot,
                        snapshot.defaultColors,
                        style.backgroundOpacity,
                    )
                )
                with(renderer) {
                    draw(
                        snapshot,
                        snapshot.defaultColors,
                        snapshot.modes.cursorShape,
                        ImageBitmaps(),
                        links = emptyList(),
                        session.edit { it.composing },
                        session.ambiguousWidth,
                        focused = false,
                        selection = null,
                        searchMatches = null,
                        cursorOn = true,
                        selectionColor = style.selectionColor,
                        searchMatchColor = style.searchMatchColor,
                        searchCurrentMatchColor = style.searchCurrentMatchColor,
                    )
                }
            }
        }
        val background = 0xFF000000.toInt() or session.colors.background
        val mismatches = mutableListOf<String>()
        val map = StringBuilder()
        for (row in 0 until snapshot.rows) {
            for (column in 0 until snapshot.columns) {
                val left = (column * metrics.width).toInt() + INSET
                val top = (row * metrics.height).toInt() + INSET
                val right = ((column + 1) * metrics.width).toInt() - INSET
                val bottom = ((row + 1) * metrics.height).toInt() - INSET
                val inkShown = ink(shown, left, top, right, bottom, background)
                val inkReference = ink(reference, left, top, right, bottom, background)
                map.append(
                    when {
                        inkShown == inkReference -> if (inkShown) '#' else '.'
                        inkShown -> '+'
                        else -> '-'
                    }
                )
                if (inkShown != inkReference)
                    mismatches += "($column,$row) ${if (inkShown) "extra" else "missing"}"
            }
            map.append('\n')
        }
        if (mismatches.isNotEmpty()) {
            fail(
                "The display differs from the terminal state at ${mismatches.joinToString()}:\n" +
                    "(# ink in both, . in neither, + only on the display, - only in the reference)\n$map"
            )
        }
    }

    private fun textPaints(forStyle: TerminalStyle = style): TextPaints =
        TextPaints(
            forStyle,
            density,
            resolveTextTypefaces(forStyle.font, fontFamilyResolver),
        )

    private fun assertColorNear(expected: Int, actual: Int, label: String) {
        val dr = abs(((expected shr 16) and 0xFF) - ((actual shr 16) and 0xFF))
        val dg = abs(((expected shr 8) and 0xFF) - ((actual shr 8) and 0xFF))
        val db = abs((expected and 0xFF) - (actual and 0xFF))
        if (dr > STRICT_TOLERANCE || dg > STRICT_TOLERANCE || db > STRICT_TOLERANCE) {
            fail(
                "$label: expected #%06X, got #%06X"
                    .format(expected and 0xFFFFFF, actual and 0xFFFFFF)
            )
        }
    }

    /**
     * Fails unless the middle of each cell in [cells] (column to row) shows [rgb] on the display,
     * so that a test does not pass when neither the display nor the reference draws an image.
     */
    private fun assertShows(rgb: Int, vararg cells: Pair<Int, Int>) {
        val shown = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val metrics = CellMetrics.measure(textPaints())
        for ((column, row) in cells) {
            val x = ((column + 0.5f) * metrics.width).toInt()
            val y = ((row + 0.5f) * metrics.height).toInt()
            val pixel = shown.getPixel(x, y)
            if (differs(pixel, rgb)) {
                fail(
                    "The cell ($column,$row) shows #%06X instead of #%06X"
                        .format(pixel and 0xFFFFFF, rgb and 0xFFFFFF)
                )
            }
        }
    }

    /**
     * Returns a graphics command that transmits an image of 4 by 4 pixels of the color [rgb], with
     * the control data [keys].
     */
    private fun image(keys: String, rgb: Int): String {
        val pixels = ByteArray(4 * 4 * 4)
        for (i in 0 until 4 * 4) {
            pixels[i * 4] = (rgb shr 16).toByte()
            pixels[i * 4 + 1] = (rgb shr 8).toByte()
            pixels[i * 4 + 2] = rgb.toByte()
            pixels[i * 4 + 3] = 0xFF.toByte()
        }
        val data = Base64.getEncoder().encodeToString(pixels)
        return "\u001b_G$keys,f=32,s=4,v=4,q=2;$data\u001b\\"
    }

    private fun ink(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        background: Int,
    ): Boolean {
        var count = 0
        for (y in top until minOf(bottom, bitmap.height)) {
            for (x in left until minOf(right, bitmap.width)) {
                if (differs(bitmap.getPixel(x, y), background)) count++
            }
        }
        return count >= MIN_INK_PIXELS
    }

    private fun differs(a: Int, b: Int): Boolean =
        abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)) > TOLERANCE ||
            abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)) > TOLERANCE ||
            abs((a and 0xFF) - (b and 0xFF)) > TOLERANCE

    @Test
    fun promptAfterACommand() {
        // Found on a device: the line "$ " came back after one frame without it and was not shown.
        show()
        step("\u001b[32m$\u001b[0m ")
        step("a")
        step("\r\na\r\n\u001b[32m$\u001b[0m ")
        assertDisplayMatchesState()
        step("b")
        step("\b \b")
        assertDisplayMatchesState()
    }

    @Test
    fun scrolling() {
        show()
        for (i in 1..40) step("line $i\r\n")
        assertDisplayMatchesState()
    }

    @Test
    fun outputWhileViewingTheScrollback() {
        show()
        for (i in 1..SCROLLBACK_LINES + 10) step("line $i\r\n")
        composeRule.runOnIdle { display.scrollBy(5) }
        settle()
        assertDisplayMatchesState()
        val top = display.displaySnapshot().line(0).text()
        // The lines shown stay while output arrives, and while the full scrollback drops lines.
        for (i in 1..3) step("more $i\r\n")
        assertEquals(top, display.displaySnapshot().line(0).text())
        assertDisplayMatchesState()
    }

    @Test
    fun theSameContentAfterClearing() {
        show()
        val page = (1..5).joinToString("\r\n") { "row $it" }
        step(page)
        step("\u001b[2J\u001b[H")
        assertDisplayMatchesState()
        step(page)
        assertDisplayMatchesState()
    }

    @Test
    fun leavingTheAlternateScreen() {
        show()
        step("main 1\r\nmain 2\r\n$ ")
        step("\u001b[?1049h\u001b[H\u001b[2Jalternate")
        step("\u001b[2;1Hmore")
        step("\u001b[?1049l")
        assertDisplayMatchesState()
    }

    @Test
    fun colorsAndReverseVideo() {
        show()
        step("\u001b[41m red \u001b[0m \u001b[7m inverse \u001b[0m\r\n$ ")
        step("\u001b[?5h")
        step("\u001b[?5l")
        assertDisplayMatchesState()
    }

    /**
     * The cache keys lines by their content, which colors that the host sets do not change, so the
     * lines drawn before must be drawn again in the new colors, and again after the reset
     * (docs/decisions/0096).
     */
    @Test
    fun linesDrawnBeforeTheHostSetsColors() {
        show()
        step("\u001b[41m   \u001b[0m\r\n$ ")

        step("\u001b]4;1;#00ff00\u0007\u001b]11;#000080\u0007")
        assertShows(0x00FF00, 1 to 0)
        assertShows(0x000080, 10 to 3)

        step("\u001b]104\u0007\u001b]111\u0007")
        assertShows(0xFF000000.toInt() or session.colors.palette[1], 1 to 0)
        assertShows(0xFF000000.toInt() or session.colors.background, 10 to 3)
        assertDisplayMatchesState()
    }

    @Test
    fun resizing() {
        show()
        step("a long line that wraps when the terminal is narrow\r\n$ ")
        width = 200.dp
        settle()
        settle()
        assertDisplayMatchesState()
        width = 320.dp
        settle()
        settle()
        assertDisplayMatchesState()
    }

    @Test
    fun imageAfterAPrompt() {
        // As kitten icat shows an image: put at the cursor, which then goes past it.
        show()
        step("\u001b[32m$\u001b[0m icat\r\n")
        step(image("a=T,c=4,r=2", RED))
        step("\r\n\u001b[32m$\u001b[0m ")
        assertDisplayMatchesState()
        assertShows(RED, 0 to 1, 3 to 1, 0 to 2, 3 to 2)
    }

    @Test
    fun imagesScrollWithTheText() {
        // The line cache must not keep an image where its line was, nor drop it from the
        // scrollback.
        show()
        step("before\r\n")
        step(image("a=T,c=3,r=1", BLUE))
        step("\r\n")
        for (i in 1..20) step("line $i\r\n")
        assertDisplayMatchesState()
        assertEquals(emptyList<Any>(), display.displaySnapshot().imagePlacements)
        composeRule.runOnIdle { display.scrollBy(SCROLLBACK_LINES) }
        settle()
        assertDisplayMatchesState()
        val placement = display.displaySnapshot().imagePlacements.single()
        assertShows(BLUE, placement.column to placement.row, 2 to placement.row)
    }

    @Test
    fun imageUnderText() {
        // A negative z-index draws under the text, and under the backgrounds of cells.
        show()
        step(image("a=T,c=6,r=2,z=-1,C=1", GREEN))
        step("\u001b[1mbold text\u001b[0m")
        assertDisplayMatchesState()
        assertShows(GREEN, 2 to 1, 5 to 1)
    }

    @Test
    fun deletedImagesGo() {
        show()
        step(image("a=T,i=7,c=4,r=2", RED))
        step("\r\n$ ")
        assertShows(RED, 1 to 0)
        step("\u001b_Ga=d,d=I,i=7,q=2\u001b\\")
        assertEquals(emptyList<Any>(), display.displaySnapshot().imagePlacements)
        assertDisplayMatchesState()
    }

    @Test
    fun unicodePlaceholders() {
        // As tmux passes images through: a virtual placement and placeholder cells colored with
        // the image id, the first of each row with its row diacritic.
        show()
        step(image("a=T,i=42,U=1,c=4,r=2", BLUE))
        val placeholder = String(Character.toChars(0x10EEEE))
        val rows = listOf(0x0305, 0x030D).map { String(Character.toChars(it)) }
        step(
            "\u001b[38;5;42m" +
                rows.joinToString("\u001b[39m\r\n\u001b[38;5;42m") {
                    placeholder + it + placeholder.repeat(3)
                } +
                "\u001b[39m\r\n$ "
        )
        assertDisplayMatchesState()
        assertShows(BLUE, 0 to 0, 3 to 0, 0 to 1, 3 to 1)
    }

    @Test
    fun imagesOfTheMainScreenAfterTheAlternateScreen() {
        show()
        step(image("a=T,c=4,r=1", RED))
        step("\r\n$ ")
        step("\u001b[?1049h\u001b[H\u001b[2J")
        step(image("a=T,c=4,r=1", GREEN))
        assertShows(GREEN, 1 to 0)
        step("\u001b[?1049l")
        assertDisplayMatchesState()
        assertShows(RED, 1 to 0)
    }

    /**
     * Shapes drawn over whole cells meet the row above without a seam on every row, though the
     * display records a line at row 0 and draws it at its row, which is rarely at a whole pixel:
     * rows of full blocks alternate with rows of U+E0BC, a triangle whose top side spans the cell.
     * The first pixel row whose center is in a row of triangles must be the foreground at the left
     * of the cell, as it is inside the cell.
     */
    @Test
    fun drawnShapesJoinTheRowAboveOnEveryRow() {
        show()
        step("\u001b[?25l" + List(5) { "\u2588\u2588\r\n\uE0BC\uE0BC\r\n" }.joinToString(""))
        val shown = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val metrics = CellMetrics.measure(textPaints())
        val foreground = 0xFF000000.toInt() or session.colors.foreground
        val seams =
            (1 until 10 step 2).filter { row ->
                val y = ceil(row * metrics.height - 0.5f).toInt()
                differs(shown.getPixel((metrics.width / 4).toInt(), y), foreground)
            }
        if (seams.isNotEmpty()) fail("Seams above the rows $seams")
    }

    /**
     * On hardware-accelerated rendering (RenderNode line cache), changing `session.colors` must
     * invalidate cached lines and redraw them in the new scheme.
     */
    @Test
    fun linesDrawnBeforeSessionColorsChangeRedrawInNewScheme() {
        show()
        step("\u001b[?25l\u001b[41m   \u001b[0m\u2588\r\n$ ")

        val customPalette = TerminalColorScheme.Light.palette.toMutableList()
        customPalette[1] = 0x00CC44
        val customScheme =
            TerminalColorScheme.Light.copy(
                foreground = 0x2233AA,
                background = 0xF0E8D0,
                palette = customPalette,
            )
        session.colors = customScheme
        settle()

        assertShows(0x00CC44, 1 to 0)
        assertShows(0x2233AA, 3 to 0)
        assertShows(0xF0E8D0, 10 to 3)
        assertDisplayMatchesState()
    }

    /**
     * On the hardware RenderNode path, a translucent default background must composite once over
     * the backdrop (padding and default cells), while explicit SGR backgrounds (even matching the
     * default RGB) and foreground ink stay opaque, and OSC 11 / DECSCNM also composite once.
     */
    @Test
    fun translucentDefaultBackgroundFillsOnceAndKeepsInkOpaque() {
        val defaultBg = 0x102030
        val defaultFg = 0x208040
        session.colors =
            TerminalColorScheme.Dark.copy(foreground = defaultFg, background = defaultBg)
        val translucentStyle =
            TerminalStyle(
                fontSize = 24.sp,
                padding = PaddingValues(16.dp),
                backgroundOpacity = 0.5f,
            )
        composeRule.setContent {
            density = LocalDensity.current
            fontFamilyResolver = LocalFontFamilyResolver.current
            Box(Modifier.size(320.dp, 200.dp).background(Color.White).testTag("backdrop")) {
                Terminal(display, Modifier.fillMaxSize(), style = translucentStyle)
            }
        }
        settle()

        // Cell 0: default background; cell 1: explicit SGR with identical RGB; cell 2: full block.
        step("\u001b[?25l \u001b[48;2;16;32;48m \u001b[0m\u2588")
        val metrics = CellMetrics.measure(textPaints(translucentStyle))
        val padPx = with(density) { 16.dp.roundToPx() }
        fun cellCenter(bitmap: Bitmap, col: Int, row: Int = 0): Int =
            bitmap.getPixel(
                padPx + ((col + 0.5f) * metrics.width).toInt(),
                padPx + ((row + 0.5f) * metrics.height).toInt(),
            )

        val expectedDefaultOnce =
            Color(0xFF000000.toInt() or defaultBg)
                .copy(alpha = 0.5f)
                .compositeOver(Color.White)
                .toArgb()
        val shown = composeRule.onNodeWithTag("backdrop").captureToImage().asAndroidBitmap()
        assertColorNear(expectedDefaultOnce, shown.getPixel(4, 4), "padding")
        assertColorNear(expectedDefaultOnce, cellCenter(shown, 0), "default cell")
        assertColorNear(0xFF000000.toInt() or defaultBg, cellCenter(shown, 1), "explicit SGR cell")
        assertColorNear(0xFF000000.toInt() or defaultFg, cellCenter(shown, 2), "opaque full block")

        // Host OSC 11 background also composites once.
        step("\u001b]11;#800000\u001b\\")
        val expectedOsc11Once =
            Color(0xFF800000.toInt()).copy(alpha = 0.5f).compositeOver(Color.White).toArgb()
        val osc11Bitmap = composeRule.onNodeWithTag("backdrop").captureToImage().asAndroidBitmap()
        assertColorNear(expectedOsc11Once, osc11Bitmap.getPixel(4, 4), "OSC 11 padding")
        assertColorNear(expectedOsc11Once, cellCenter(osc11Bitmap, 0), "OSC 11 default cell")

        // DECSCNM reverse video composites swapped surface (defaultFg) once and keeps ink opaque.
        step("\u001b]111\u001b\\\u001b[?5h")
        val expectedReverseOnce =
            Color(0xFF000000.toInt() or defaultFg)
                .copy(alpha = 0.5f)
                .compositeOver(Color.White)
                .toArgb()
        val reverseBitmap = composeRule.onNodeWithTag("backdrop").captureToImage().asAndroidBitmap()
        assertColorNear(expectedReverseOnce, reverseBitmap.getPixel(4, 4), "DECSCNM padding")
        assertColorNear(expectedReverseOnce, cellCenter(reverseBitmap, 0), "DECSCNM default cell")
        assertColorNear(
            0xFF000000.toInt() or defaultBg,
            cellCenter(reverseBitmap, 2),
            "DECSCNM opaque full block",
        )
    }

    /**
     * Checks [TerminalPreview] on the hardware RenderNode path with translucent background,
     * `colors` override (with host OSC 4 precedence), and `cursorShape` override.
     */
    @Test
    fun terminalPreviewOverridesAndTranslucencyOnHardwarePath() {
        val previewSession =
            TerminalSession({}, columns = 8, rows = 3, colors = TerminalColorScheme.Dark)
        // Host overrides palette index 1 via OSC 4; cell 0 = SGR 41, cell 1 = SGR 42, cell 2 =
        // full block (default fg), cell 3 = cursor.
        previewSession.feed(
            "\u001b]4;1;#123456\u001b\\\u001b[41m \u001b[42m \u001b[0m\u2588".toByteArray()
        )
        val snapshot = previewSession.snapshot()
        val overridePalette = TerminalColorScheme.Dark.palette.toMutableList()
        overridePalette[1] = 0xFF0000
        overridePalette[2] = 0x00AAFF
        val overrideScheme =
            TerminalColorScheme.Dark.copy(
                foreground = 0x10B020,
                background = 0x202080,
                cursor = 0xFF00FF,
                palette = overridePalette,
            )
        val previewStyle =
            TerminalStyle(
                fontSize = 24.sp,
                padding = PaddingValues(16.dp),
                backgroundOpacity = 0.5f,
            )
        composeRule.setContent {
            density = LocalDensity.current
            fontFamilyResolver = LocalFontFamilyResolver.current
            Box(Modifier.background(Color.White).testTag("previewBackdrop")) {
                TerminalPreview(
                    snapshot,
                    style = previewStyle,
                    colors = overrideScheme,
                    cursorShape = CursorShape.Bar,
                )
            }
        }
        settle()

        val metrics = CellMetrics.measure(textPaints(previewStyle))
        val padPx = with(density) { 16.dp.roundToPx() }
        val bitmap = composeRule.onNodeWithTag("previewBackdrop").captureToImage().asAndroidBitmap()
        val centerY = padPx + (0.5f * metrics.height).toInt()
        val expectedBgOnce =
            Color(0xFF202080).copy(alpha = 0.5f).compositeOver(Color.White).toArgb()

        assertColorNear(expectedBgOnce, bitmap.getPixel(4, 4), "preview padding")
        assertColorNear(
            0xFF123456.toInt(),
            bitmap.getPixel(padPx + (0.5f * metrics.width).toInt(), centerY),
            "host OSC 4 palette cell",
        )
        assertColorNear(
            0xFF00AAFF.toInt(),
            bitmap.getPixel(padPx + (1.5f * metrics.width).toInt(), centerY),
            "override palette cell",
        )
        assertColorNear(
            0xFF10B020.toInt(),
            bitmap.getPixel(padPx + (2.5f * metrics.width).toInt(), centerY),
            "override foreground block",
        )
        // Cell 3: Bar cursor override draws at left edge; center shows translucent background.
        assertColorNear(
            0xFFFF00FF.toInt(),
            bitmap.getPixel(padPx + (3 * metrics.width).toInt() + 1, centerY),
            "bar cursor edge",
        )
        assertColorNear(
            expectedBgOnce,
            bitmap.getPixel(padPx + (3.5f * metrics.width).toInt(), centerY),
            "bar cursor cell center",
        )
    }

    private companion object {
        const val SETTLE_MILLIS = 120L
        const val INSET = 1
        const val TOLERANCE = 40
        const val STRICT_TOLERANCE = 4
        const val MIN_INK_PIXELS = 3
        const val SCROLLBACK_LINES = 30
        const val RED = 0xFFE00000.toInt()
        const val GREEN = 0xFF00C000.toInt()
        const val BLUE = 0xFF0000E0.toInt()
    }
}
