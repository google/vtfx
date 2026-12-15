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
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.vtfx.core.TerminalColorScheme
import com.google.vtfx.session.TerminalSession
import java.util.Base64
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that [TerminalStyle.backgroundOpacity] composites the default background once across the
 * grid and padding (including when the host sets OSC 11 or enables DECSCNM), while text, explicit
 * SGR backgrounds, inverse cells, DECSCNM text and cursor, text under the block cursor, and IME
 * composing cells remain opaque.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SDK])
class TranslucentBackgroundTest {
    @get:Rule val composeRule = createComposeRule()

    private val session = TerminalSession({})

    @Test
    fun translucentDefaultBackgroundIsCompositedOnceAcrossGridAndPadding() {
        val style =
            TerminalStyle(
                fontSize = 40.sp,
                padding = PaddingValues(20.dp),
                backgroundOpacity = 0.5f,
            )
        composeRule.setContent {
            Box(Modifier.size(400.dp, 200.dp).background(Color.White)) {
                Terminal(session, Modifier.fillMaxSize(), style = style)
            }
        }
        composeRule.waitForIdle()
        session.feed("\u001b[?25l".toByteArray())
        composeRule.waitForIdle()

        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val expected = Color.Black.copy(alpha = 0.5f).compositeOver(Color.White).toArgb()
        // Padding near the top-left corner and an empty cell well inside the grid both match a
        // single composite of the translucent default background over white.
        assertColorNear(expected, bitmap.getPixel(5, 5), "padding")
        assertColorNear(expected, bitmap.getPixel(bitmap.width / 2, bitmap.height / 2), "grid")
    }

    @Test
    fun backgroundOpacityAppliesWhenHostSetsOsc11() {
        val style =
            TerminalStyle(
                fontSize = 40.sp,
                padding = PaddingValues(20.dp),
                backgroundOpacity = 0.5f,
            )
        composeRule.setContent {
            Box(Modifier.size(400.dp, 200.dp).background(Color.White)) {
                Terminal(session, Modifier.fillMaxSize(), style = style)
            }
        }
        composeRule.waitForIdle()
        session.feed("\u001b[?25l\u001b]11;#0000ff\u001b\\".toByteArray())
        composeRule.waitForIdle()

        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val expected = Color(0xFF0000FF).copy(alpha = 0.5f).compositeOver(Color.White).toArgb()
        assertColorNear(expected, bitmap.getPixel(5, 5), "OSC 11 padding")
        assertColorNear(
            expected,
            bitmap.getPixel(bitmap.width / 2, bitmap.height / 2),
            "OSC 11 grid",
        )
    }

    @Test
    fun terminalPreviewCompositesTranslucentDefaultBackgroundOnce() {
        val style =
            TerminalStyle(
                fontSize = 40.sp,
                padding = PaddingValues(20.dp),
                backgroundOpacity = 0.5f,
            )
        val previewSession = TerminalSession({}, columns = 10, rows = 3)
        previewSession.feed("\u001b[?25l".toByteArray())
        val snapshot = previewSession.snapshot()
        composeRule.setContent {
            Box(Modifier.background(Color.White)) { TerminalPreview(snapshot, style = style) }
        }
        composeRule.waitForIdle()

        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val expected = Color.Black.copy(alpha = 0.5f).compositeOver(Color.White).toArgb()
        assertColorNear(expected, bitmap.getPixel(5, 5), "preview padding")
        assertColorNear(
            expected,
            bitmap.getPixel(bitmap.width / 2, bitmap.height / 2),
            "preview grid",
        )
    }

    @Test
    fun explicitSgrBackgroundMatchingDefaultRgbIsStillPaintedOpaque() {
        session.colors = TerminalColorScheme.Dark.copy(background = 0x102030)
        val opaqueSameRgb = 0xFF102030.toInt()
        val display = TerminalDisplay(session)
        val style = TerminalStyle(fontSize = 40.sp, backgroundOpacity = 0.5f)
        composeRule.setContent {
            Box(Modifier.size(400.dp, 200.dp).background(Color.White)) {
                Terminal(display, Modifier.fillMaxSize(), style = style)
            }
        }
        composeRule.waitForIdle()
        session.feed("\u001b[?25l \u001b[48;2;16;32;48m \u001b[0m".toByteArray())
        composeRule.waitForIdle()

        val metrics = checkNotNull((display.keyboardHost as TerminalInputView).metrics)
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        assertColorNear(
            Color(opaqueSameRgb).copy(alpha = 0.5f).compositeOver(Color.White).toArgb(),
            bitmap.cellCenter(0, metrics),
            "default cell",
        )
        assertColorNear(opaqueSameRgb, bitmap.cellCenter(1, metrics), "explicit SGR cell")
    }

    @Test
    fun explicitSgrBackgroundMatchingOpaqueDefaultCoversNegativeZImage() {
        val opaqueBg = 0x102030
        val green = 0xFF00FF00.toInt()
        session.colors = TerminalColorScheme.Dark.copy(background = opaqueBg)
        val display = TerminalDisplay(session)
        val style = TerminalStyle(fontSize = 40.sp, backgroundOpacity = 1f)
        composeRule.setContent {
            Terminal(display, Modifier.size(400.dp, 200.dp), style = style)
        }
        composeRule.waitForIdle()
        // Place a green negative-z image across cells 0..1 on row 0 without moving the cursor, then
        // write a default-background space at cell 0 and an explicit same-RGB SGR space at cell 1.
        session.feed(
            ("\u001b[?25l" +
                    kittyImage("a=T,c=2,r=1,z=-1,C=1", green) +
                    " \u001b[48;2;16;32;48m \u001b[0m")
                .toByteArray()
        )
        composeRule.waitForIdle()

        val metrics = checkNotNull((display.keyboardHost as TerminalInputView).metrics)
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        // Default cell lets the negative-z image show through; explicit SGR cell covers it.
        assertColorNear(green, bitmap.cellCenter(0, metrics), "default cell over negative-z image")
        assertColorNear(
            0xFF000000.toInt() or opaqueBg,
            bitmap.cellCenter(1, metrics),
            "explicit SGR cell covering negative-z image",
        )
    }

    private fun kittyImage(keys: String, rgb: Int): String {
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

    @Test
    fun sgr7InverseTextStaysOpaqueWithTranslucentDefaultBackground() {
        session.colors = TerminalColorScheme.Dark.copy(foreground = 0xFFFFFF, background = 0x000000)
        val display = TerminalDisplay(session)
        val style = TerminalStyle(fontSize = 40.sp, backgroundOpacity = 0.5f)
        composeRule.setContent {
            Box(Modifier.size(400.dp, 200.dp).background(Color.Red)) {
                Terminal(display, Modifier.fillMaxSize(), style = style)
            }
        }
        composeRule.waitForIdle()
        // A full block drawn under SGR 7 uses the default background as its ink color.
        session.feed("\u001b[?25l\u001b[7m\u2588\u001b[0m".toByteArray())
        composeRule.waitForIdle()

        val metrics = checkNotNull((display.keyboardHost as TerminalInputView).metrics)
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        assertColorNear(0xFF000000.toInt(), bitmap.cellCenter(0, metrics), "SGR 7 ink")
    }

    @Test
    fun decscnmTextAndCursorStayOpaqueWhileSurfaceKeepsBackgroundAlpha() {
        val foreground = Color(0xFF0000FF)
        session.colors = TerminalColorScheme.Dark.copy(foreground = 0x0000FF, background = 0x000000)
        val display = TerminalDisplay(session)
        val requester = FocusRequester()
        val style = TerminalStyle(fontSize = 40.sp, backgroundOpacity = 0.5f)
        composeRule.setContent {
            Box(Modifier.size(400.dp, 200.dp).background(Color.White)) {
                Terminal(display, Modifier.fillMaxSize().focusRequester(requester), style = style)
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { requester.requestFocus() }
        // DECSCNM on: cell 0 has a full block (drawn in background ink), cell 1 has the focused
        // block cursor (drawn in background ink), cell 5 is an empty default surface cell.
        session.feed("\u001b[?5h\u2588".toByteArray())
        composeRule.waitForIdle()

        val metrics = checkNotNull((display.keyboardHost as TerminalInputView).metrics)
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        assertColorNear(0xFF000000.toInt(), bitmap.cellCenter(0, metrics), "DECSCNM text")
        assertColorNear(0xFF000000.toInt(), bitmap.cellCenter(1, metrics), "DECSCNM cursor")
        assertColorNear(
            foreground.copy(alpha = 0.5f).compositeOver(Color.White).toArgb(),
            bitmap.cellCenter(5, metrics),
            "DECSCNM surface",
        )
    }

    @Test
    fun textUnderBlockCursorStaysOpaqueWithTranslucentDefaultBackground() {
        session.colors =
            TerminalColorScheme.Dark.copy(
                background = 0x000000,
                cursor = 0xFFFFFF,
                cursorText = null,
            )
        val display = TerminalDisplay(session)
        val requester = FocusRequester()
        val style = TerminalStyle(fontSize = 40.sp, backgroundOpacity = 0.5f)
        composeRule.setContent {
            Box(Modifier.size(400.dp, 200.dp).background(Color.Red)) {
                Terminal(display, Modifier.fillMaxSize().focusRequester(requester), style = style)
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { requester.requestFocus() }
        // A full block at cell 0 under the focused block cursor uses the default background ink.
        session.feed("\u2588\u001b[D".toByteArray())
        composeRule.waitForIdle()

        val metrics = checkNotNull((display.keyboardHost as TerminalInputView).metrics)
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        assertColorNear(0xFF000000.toInt(), bitmap.cellCenter(0, metrics), "cursor text ink")
    }

    @Test
    fun composingCellCoversUnderlyingCellTextWithOpaqueInk() {
        session.colors = TerminalColorScheme.Dark.copy(foreground = 0xFF0000, background = 0x000000)
        val display = TerminalDisplay(session)
        val style = TerminalStyle(fontSize = 40.sp, backgroundOpacity = 0.25f)
        composeRule.setContent {
            Box(Modifier.size(400.dp, 200.dp).background(Color.White)) {
                Terminal(display, Modifier.fillMaxSize(), style = style)
            }
        }
        composeRule.onRoot().performClick()
        composeRule.waitForIdle()
        // A red full block sits under the cursor at cell 0; composing a space over it must cover
        // the red cell with the opaque background ink rather than letting red show through.
        session.feed("\u2588\u001b[D".toByteArray())
        composeRule.waitForIdle()

        val view = checkNotNull(display.inputHost as TerminalInputView)
        val metrics = checkNotNull(view.metrics)
        val connection = checkNotNull(view.onCreateInputConnection(EditorInfo()))
        composeRule.runOnIdle { connection.setComposingText(" ", 1) }
        composeRule.waitForIdle()

        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        assertColorNear(0xFF000000.toInt(), bitmap.cellCenter(0, metrics), "composing cell cover")
    }

    private fun Bitmap.cellCenter(column: Int, metrics: CellMetrics): Int =
        getPixel(((column + 0.5f) * metrics.width).toInt(), (metrics.height * 0.4f).toInt())

    private fun assertColorNear(expected: Int, actual: Int, label: String) {
        val dr = abs(((expected shr 16) and 0xFF) - ((actual shr 16) and 0xFF))
        val dg = abs(((expected shr 8) and 0xFF) - ((actual shr 8) and 0xFF))
        val db = abs((expected and 0xFF) - (actual and 0xFF))
        val da = abs(((expected ushr 24) and 0xFF) - ((actual ushr 24) and 0xFF))
        assertTrue(
            "$label: expected #%08X, got #%08X".format(expected, actual),
            dr <= 2 && dg <= 2 && db <= 2 && da <= 2,
        )
    }
}
