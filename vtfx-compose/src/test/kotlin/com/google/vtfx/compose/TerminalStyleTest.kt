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

import android.content.Context
import android.graphics.Typeface
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.ResourceFont
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.google.vtfx.core.CursorShape
import com.google.vtfx.core.CursorStyle
import com.google.vtfx.core.TerminalColorScheme
import com.google.vtfx.font.gate.FontLimits
import com.google.vtfx.font.gate.SanitizedFamily
import com.google.vtfx.font.gate.SanitizedFont
import com.google.vtfx.session.TerminalSession
import com.google.vtfx.session.TerminalSessionListener
import java.time.Duration
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SDK])
class TerminalStyleTest {
    @get:Rule val composeRule = createComposeRule()

    private val columns = mutableListOf<Int>()
    private val session =
        TerminalSession(
            {},
            listener =
                object : TerminalSessionListener {
                    override fun onResize(
                        columns: Int,
                        rows: Int,
                        widthPixels: Int,
                        heightPixels: Int,
                    ) {
                        this@TerminalStyleTest.columns += columns
                    }
                },
        )

    private fun cursorStyle() =
        session.snapshot().modes.let { Pair(it.cursorShape, it.cursorBlinking) }

    @Test
    fun aFontSizeThatMakesNoCellsIsRejected() {
        // A size of zero made cells of no size: a terminal of 300 by 200 dp told the host 2048
        // columns.
        for (size in
            listOf(
                0.sp,
                (-1).sp,
                Float.POSITIVE_INFINITY.sp,
                Float.NaN.sp,
                1.em,
                TextUnit.Unspecified,
            )) {
            assertThrows(IllegalArgumentException::class.java) {
                val unused = TerminalStyle(fontSize = size)
            }
            assertThrows(IllegalArgumentException::class.java) {
                val unused = TerminalStyle().copy(fontSize = size)
            }
        }
        assertEquals(0.5.sp, TerminalStyle(fontSize = 0.5.sp).fontSize)
    }

    @Test
    fun backgroundOpacityOutsideZeroToOneIsRejected() {
        for (bad in
            listOf(-0.01f, 1.01f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) {
                val unused = TerminalStyle(backgroundOpacity = bad)
            }
            assertThrows(IllegalArgumentException::class.java) {
                val unused = TerminalStyle().copy(backgroundOpacity = bad)
            }
        }
        assertEquals(0f, TerminalStyle(backgroundOpacity = 0f).backgroundOpacity)
        assertEquals(0.5f, TerminalStyle(backgroundOpacity = 0.5f).backgroundOpacity)
        assertEquals(1f, TerminalStyle(backgroundOpacity = 1f).backgroundOpacity)
        val posZero = TerminalStyle(backgroundOpacity = 0f)
        val negZero = TerminalStyle(backgroundOpacity = -0.0f)
        assertEquals(posZero, negZero)
        assertEquals(posZero.hashCode(), negZero.hashCode())
        assertEquals(posZero.toString(), negZero.toString())
        assertEquals(0, negZero.backgroundOpacity.toRawBits())
    }

    @Test
    fun stylesWithTheSameValuesAreEqual() {
        // Terminal keys its paints and cell size by the style, so that a style made again in each
        // composition must not make them again.
        assertEquals(TerminalStyle(), TerminalStyle())
        assertEquals(TerminalStyle().hashCode(), TerminalStyle().hashCode())
        assertNotEquals(TerminalStyle(), TerminalStyle(fontSize = 16.sp))
        assertEquals(
            TerminalStyle(fontSize = 16.sp, backgroundOpacity = 0.7f),
            TerminalStyle(backgroundOpacity = 0.7f).copy(fontSize = 16.sp),
        )
        assertEquals(
            TerminalStyle(padding = PaddingValues(start = 4.dp, top = 2.dp)),
            TerminalStyle().copy(padding = PaddingValues(start = 4.dp, top = 2.dp)),
        )
        assertNotEquals(TerminalStyle(), TerminalStyle(padding = PaddingValues(1.dp)))
        assertEquals(
            TerminalStyle(localeList = LocaleList("ja")),
            TerminalStyle().copy(localeList = LocaleList("ja")),
        )
        assertNotEquals(TerminalStyle(), TerminalStyle(localeList = LocaleList("ja")))
        val withHighlights =
            TerminalStyle(
                selectionColor = Color.Blue,
                searchMatchColor = Color.Red,
                searchCurrentMatchColor = Color.Green,
            )
        assertNotEquals(TerminalStyle(), withHighlights)
        assertEquals(
            TerminalStyle()
                .copy(
                    selectionColor = Color.Blue,
                    searchMatchColor = Color.Red,
                    searchCurrentMatchColor = Color.Green,
                ),
            withHighlights,
        )
    }

    @Test
    fun composeColorSchemeFactoryValidatesAndConvertsColors() {
        val opaquePalette =
            List(16) { Color(0xFF000000.toInt() or TerminalColorScheme.Dark.palette[it]) }
        val scheme =
            TerminalColorScheme(
                foreground = Color(0xFFE5E5E5),
                background = Color(0xFF000000),
                cursor = Color(0xFFE5E5E5),
                palette = opaquePalette,
            )
        assertEquals(TerminalColorScheme.Dark, scheme)
        assertNull(scheme.cursorText)

        val withCursorText =
            TerminalColorScheme(
                foreground = Color.White,
                background = Color.Black,
                cursor = Color.Yellow,
                palette = opaquePalette,
                cursorText = Color.Blue,
            )
        assertEquals(0x0000FF, withCursorText.cursorText)

        // Non-sRGB colors (Display P3) are converted to sRGB, not read as raw components.
        val p3Color = Color(0.5f, 0.25f, 0.75f, 1f, ColorSpaces.DisplayP3)
        val p3Scheme =
            TerminalColorScheme(
                foreground = p3Color,
                background = Color.Black,
                cursor = Color.White,
                palette = opaquePalette,
            )
        assertNotEquals(0x8040BF, p3Scheme.foreground)
        assertEquals(0x893BC6, p3Scheme.foreground)

        // Color.Unspecified is rejected everywhere except cursorText.
        assertThrows(IllegalArgumentException::class.java) {
            val unused =
                TerminalColorScheme(Color.Unspecified, Color.Black, Color.White, opaquePalette)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val unused =
                TerminalColorScheme(Color.White, Color.Unspecified, Color.White, opaquePalette)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val unused =
                TerminalColorScheme(Color.White, Color.Black, Color.Unspecified, opaquePalette)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val unused =
                TerminalColorScheme(
                    Color.White,
                    Color.Black,
                    Color.White,
                    opaquePalette.toMutableList().apply { this[5] = Color.Unspecified },
                )
        }

        // Translucent colors are rejected everywhere, including cursorText.
        val translucent = Color(0x80112233)
        assertThrows(IllegalArgumentException::class.java) {
            val unused = TerminalColorScheme(translucent, Color.Black, Color.White, opaquePalette)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val unused = TerminalColorScheme(Color.White, translucent, Color.White, opaquePalette)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val unused = TerminalColorScheme(Color.White, Color.Black, translucent, opaquePalette)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val unused =
                TerminalColorScheme(
                    Color.White,
                    Color.Black,
                    Color.White,
                    opaquePalette.toMutableList().apply { this[2] = translucent },
                )
        }
        assertThrows(IllegalArgumentException::class.java) {
            val unused =
                TerminalColorScheme(
                    Color.White,
                    Color.Black,
                    Color.White,
                    opaquePalette,
                    cursorText = translucent,
                )
        }
    }

    @Test
    fun cursorStyleIsTheAppsUntilTheHostSetsOne() {
        session.cursorStyle = CursorStyle(CursorShape.Bar, blinking = true)
        composeRule.setContent { Terminal(session, Modifier.size(300.dp, 200.dp)) }
        composeRule.waitForIdle()
        assertEquals(Pair(CursorShape.Bar, true), cursorStyle())

        session.feed("\u001b[4 q".toByteArray())
        session.cursorStyle = CursorStyle(CursorShape.Block, blinking = false)
        composeRule.waitForIdle()
        assertEquals(Pair(CursorShape.Underline, false), cursorStyle())

        session.feed("\u001b[0 q".toByteArray())
        composeRule.waitForIdle()
        assertEquals(Pair(CursorShape.Block, false), cursorStyle())
    }

    @Test
    fun colorQueriesReportTheColorsOfTheSession() {
        val sent = StringBuilder()
        val replying =
            TerminalSession(
                { sent.append(String(it, Charsets.UTF_8)) },
                colors = TerminalColorScheme.Light,
            )
        replying.feed("\u001b]11;?\u0007\u001b]4;9;?\u0007\u001b]4;196;?\u0007".toByteArray())
        assertEquals(
            "\u001b]11;rgb:ffff/ffff/ffff\u001b\\\u001b]4;9;rgb:ffff/0000/0000\u001b\\" +
                "\u001b]4;196;rgb:ffff/0000/0000\u001b\\",
            sent.toString(),
        )
    }

    @Test
    fun changingSessionColorsRedrawsWithoutMovingPanSelectionOrSearch() {
        val display = TerminalDisplay(session)
        val state = TerminalState()
        composeRule.setContent { Terminal(display, Modifier.size(300.dp, 200.dp), state = state) }
        composeRule.waitForIdle()
        // Populate scrollback, hide cursor so pixels are predictable, and put cursor at top-left.
        session.feed("\u001b[?25l".toByteArray())
        for (i in 1..40) session.feed("line $i\r\n".toByteArray())
        session.feed("\u001b[1;1H".toByteArray())
        composeRule.waitForIdle()

        // Zoom in on top-left and arm cursor-following via user input while cursor is at (0, 0),
        // then scroll back so the cursor is below the zoomed viewport while pan stays at (0, 0).
        // Calling invalidate() instead of onAppearanceChanged()'s lightweight redraw would call
        // revealCursor() and move pan away from Offset.Zero.
        composeRule.runOnIdle { display.zoomBy(2f, Offset.Zero, Offset.Zero) }
        session.sendText("a")
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            state.search("line", ignoreCase = false)
            display.scrollBy(8)
            display.selection =
                TerminalSelection.onDisplay(display.displaySnapshot(), Cell(0, 0), Cell(3, 0))
        }
        composeRule.waitForIdle()

        val panBefore = display.pan
        val scrollBefore = display.scrollOffset
        val selectionBefore = display.selection
        val searchBefore = state.searchResult
        val topBefore = display.displaySnapshot().line(0).text()
        assertTrue(display.zoom > 1f)
        assertEquals(Offset.Zero, panBefore)
        assertEquals(8, scrollBefore)
        assertTrue(selectionBefore != null)
        assertEquals(40, searchBefore?.matchCount)

        session.colors = TerminalColorScheme.Light
        composeRule.waitForIdle()

        assertEquals(panBefore, display.pan)
        assertEquals(scrollBefore, display.scrollOffset)
        assertEquals(selectionBefore, display.selection)
        assertEquals(searchBefore, state.searchResult)
        assertEquals(topBefore, display.displaySnapshot().line(0).text())
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        // The bottom-right corner is blank and must have redrawn in Light's white background.
        assertEquals(0xFFFFFFFF.toInt(), bitmap.getPixel(bitmap.width - 5, bitmap.height - 5))
    }

    @Test
    fun changingOpacityOrHighlightColorsKeepsTerminalRenderer() {
        var style by mutableStateOf(TerminalStyle(backgroundOpacity = 1f))
        var renderer: TerminalRenderer? = null
        composeRule.setContent { renderer = rememberTerminalRendering(style).renderer }
        composeRule.waitForIdle()
        val initial = renderer!!

        style =
            style.copy(
                backgroundOpacity = 0.5f,
                selectionColor = Color.Blue,
                searchMatchColor = Color.Red,
                searchCurrentMatchColor = Color.Green,
            )
        composeRule.waitForIdle()
        assertSame(initial, renderer)
    }

    @Test
    fun changingOpacityAndSessionColorsTogetherInSideEffectRendersBothStates() {
        val redScheme = TerminalColorScheme.Dark.copy(background = 0xFF0000)
        val blueScheme = TerminalColorScheme.Dark.copy(background = 0x0000FF)
        val themed = TerminalSession({}, colors = redScheme)
        themed.feed("\u001b[?25l".toByteArray())
        var useBlue by mutableStateOf(false)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val targetColors = if (useBlue) blueScheme else redScheme
            val targetOpacity = if (useBlue) 1f else 0.5f
            SideEffect { themed.colors = targetColors }
            Box(Modifier.size(200.dp, 120.dp).background(Color.White)) {
                Terminal(
                    themed,
                    Modifier.fillMaxSize(),
                    style = TerminalStyle(backgroundOpacity = targetOpacity),
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        val initialBitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val expectedInitial = Color(0x80FF0000).compositeOver(Color.White).toArgb()
        assertColorNear(
            expectedInitial,
            initialBitmap.getPixel(initialBitmap.width / 2, initialBitmap.height / 2),
        )

        useBlue = true
        composeRule.mainClock.advanceTimeByFrame()

        val nextBitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        assertColorNear(
            0xFF0000FF.toInt(),
            nextBitmap.getPixel(nextBitmap.width / 2, nextBitmap.height / 2),
        )
    }

    private fun assertColorNear(expected: Int, actual: Int) {
        val dr = abs(((expected shr 16) and 0xFF) - ((actual shr 16) and 0xFF))
        val dg = abs(((expected shr 8) and 0xFF) - ((actual shr 8) and 0xFF))
        val db = abs((expected and 0xFF) - (actual and 0xFF))
        assertTrue(
            "expected #%08X, got #%08X".format(expected, actual),
            dr <= 2 && dg <= 2 && db <= 2,
        )
    }

    /** A font that loads asynchronously, as downloadable fonts do, when the test completes it. */
    private class SlowFont(val loaded: CompletableDeferred<Typeface>) :
        AndroidFont(FontLoadingStrategy.Async, Loader, FontVariation.Settings()) {
        override val weight: FontWeight = FontWeight.Normal
        override val style: FontStyle = FontStyle.Normal

        object Loader : TypefaceLoader {
            override fun loadBlocking(context: Context, font: AndroidFont): Typeface =
                error("loads only asynchronously")

            override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface =
                (font as SlowFont).loaded.await()
        }
    }

    /** Lets the composition, the font loading, and the debounced resize run. */
    private fun settle() {
        repeat(5) {
            composeRule.mainClock.advanceTimeBy(100)
            composeRule.waitForIdle()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        }
    }

    @Test
    fun systemFontsAreUsedByName() {
        // The cell size follows the font, so the columns tell which font is used.
        var style by mutableStateOf(TerminalStyle(font = TerminalFont.System("monospace")))
        composeRule.setContent { Terminal(session, Modifier.size(300.dp, 200.dp), style = style) }
        settle()
        val monospace = columns.last()
        style = TerminalStyle(font = TerminalFont.System("sans-serif"))
        settle()
        val sansSerif = columns.last()
        assertNotEquals(monospace, sansSerif)
        style = TerminalStyle()
        settle()
        assertEquals(monospace, columns.last())
        // An unknown family falls back to the system's default font.
        style = TerminalStyle(font = TerminalFont.System("no-such-family"))
        settle()
        assertEquals(sansSerif, columns.last())
        // A whitespace-only name does not crash Compose and falls back to the default font.
        style = TerminalStyle(font = TerminalFont.System(" "))
        settle()
        assertEquals(sansSerif, columns.last())
    }

    @Test
    fun emptySystemFontFamilyIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            val unused = TerminalFont.System("")
        }
    }

    @Test
    fun resourceFontsMapToTheirWeightsAndStyles() {
        val family =
            (TerminalFont.Resources(1, bold = 2, boldItalic = 4).prepare() as PreparedFont.Family)
                .fontFamily as FontListFontFamily
        assertEquals(
            listOf(
                Triple(1, FontWeight.Normal, FontStyle.Normal),
                Triple(2, FontWeight.Bold, FontStyle.Normal),
                Triple(4, FontWeight.Bold, FontStyle.Italic),
            ),
            family.fonts.map { Triple((it as ResourceFont).resId, it.weight, it.style) },
        )
    }

    @Test
    fun aVariableResourceFontIsLoadedAtTheWeightOfEachStyle() {
        val family =
            (TerminalFont.Resources(1, bold = 1, italic = 2, boldItalic = 2).prepare()
                    as PreparedFont.Family)
                .fontFamily as FontListFontFamily
        // The order of the settings is Compose's, not part of what is checked.
        assertEquals(
            listOf(
                setOf(FontVariation.weight(400), FontVariation.italic(0f)),
                setOf(FontVariation.weight(700), FontVariation.italic(0f)),
                setOf(FontVariation.weight(400), FontVariation.italic(1f)),
                setOf(FontVariation.weight(700), FontVariation.italic(1f)),
            ),
            family.fonts.map { (it as ResourceFont).variationSettings.settings.toSet() },
        )
    }

    @Test
    fun typefacesFollowAFontThatLoadsAsynchronously() {
        // Terminal makes its paints and cell size from these typefaces, keyed by them, so it
        // switches to the font once it has loaded. Apps cannot give such a font
        // (docs/decisions/0086), but a font family may still resolve asynchronously.
        val loaded = CompletableDeferred<Typeface>()
        val family = FontFamily(SlowFont(loaded))
        var typefaces: TextTypefaces? = null
        composeRule.setContent {
            typefaces = TextTypefaces.rememberTextTypefaces(family, LocalFontFamilyResolver.current)
        }
        settle()
        assertNotSame(Typeface.MONOSPACE, typefaces!!.regular)
        loaded.complete(Typeface.MONOSPACE)
        settle()
        assertSame(Typeface.MONOSPACE, typefaces.regular)
    }

    /** A family of one font from the test resources, sanitized by vtfx-font's test builder. */
    private fun sanitizedFamily(name: String): SanitizedFamily {
        val bytes = checkNotNull(javaClass.getResourceAsStream("sanitized-$name.ttf")).readBytes()
        return SanitizedFamily(SanitizedFont.fromCanonical(bytes, FontLimits()))
    }

    @Test
    fun sanitizedFontsSetTheCellSize() {
        // The two fonts are the same but for their advance widths: 1000 and 500 units of 1000.
        var style by
            mutableStateOf(
                TerminalStyle(font = TerminalFont.Sanitized(listOf(sanitizedFamily("narrow"))))
            )
        composeRule.setContent { Terminal(session, Modifier.size(300.dp, 200.dp), style = style) }
        settle()
        val narrow = columns.last()

        style = TerminalStyle(font = TerminalFont.Sanitized(listOf(sanitizedFamily("wide"))))
        settle()

        assertEquals(narrow / 2, columns.last())
    }

    @Test
    fun firstSanitizedFamilySetsTheCellSize() {
        var style by
            mutableStateOf(
                TerminalStyle(font = TerminalFont.Sanitized(listOf(sanitizedFamily("wide"))))
            )
        composeRule.setContent { Terminal(session, Modifier.size(300.dp, 200.dp), style = style) }
        settle()
        val wide = columns.last()

        style =
            TerminalStyle(
                font =
                    TerminalFont.Sanitized(
                        listOf(sanitizedFamily("wide"), sanitizedFamily("narrow"))
                    )
            )
        settle()

        assertEquals(listOf(wide), columns.distinct())
    }

    @Test
    fun switchingBetweenSystemAndSanitizedFontsUpdatesTheCellSize() {
        var style by mutableStateOf(TerminalStyle(font = TerminalFont.System("monospace")))
        composeRule.setContent { Terminal(session, Modifier.size(300.dp, 200.dp), style = style) }
        settle()
        val system = columns.last()

        style = TerminalStyle(font = TerminalFont.Sanitized(listOf(sanitizedFamily("wide"))))
        settle()
        val wide = columns.last()
        assertNotEquals(system, wide)

        style = TerminalStyle(font = TerminalFont.System("monospace"))
        settle()
        assertEquals(system, columns.last())
    }

    @Test
    fun sanitizedFontsWithTheSameFamiliesAreEqual() {
        val first = TerminalFont.Sanitized(listOf(sanitizedFamily("wide")))
        val second = TerminalFont.Sanitized(listOf(sanitizedFamily("wide")))

        assertEquals(first, second)
    }

    @Test
    fun sanitizedFontWithoutFamiliesIsAnError() {
        assertThrows(IllegalArgumentException::class.java) {
            val unused = TerminalFont.Sanitized(emptyList())
        }
    }

    @Test
    fun sanitizedFontKeepsItsFamiliesWhenTheCallerChangesItsList() {
        val families = mutableListOf(sanitizedFamily("wide"))
        val font = TerminalFont.Sanitized(families)

        families.clear()

        assertEquals(1, font.families.size)
    }

    private fun textLocales(localeList: LocaleList?): android.os.LocaleList {
        val typefaces =
            TextTypefaces(
                Typeface.MONOSPACE,
                Typeface.MONOSPACE,
                Typeface.MONOSPACE,
                Typeface.MONOSPACE,
            )
        return TextPaints(TerminalStyle(localeList = localeList), Density(1f), typefaces)
            .regular
            .textLocales
    }

    @Test
    fun localeListSetsTheTextLocalesOfThePaints() {
        assertEquals(
            android.os.LocaleList.forLanguageTags("ja,zh-TW"),
            textLocales(LocaleList("ja,zh-TW")),
        )
    }

    @Test
    fun emptyLocaleListLeavesTheSystemsLocaleLikeNull() {
        val system = textLocales(null)

        assertEquals(system, textLocales(LocaleList.Empty))
        assertEquals(system, textLocales(LocaleList(emptyList())))
    }

    @Test
    fun terminalWithAnEmptyLocaleListDraws() {
        composeRule.setContent {
            Terminal(
                session,
                Modifier.size(300.dp, 200.dp),
                style = TerminalStyle(localeList = LocaleList.Empty),
            )
        }
        session.feed("漢字".toByteArray())

        composeRule.waitForIdle()
    }
}
