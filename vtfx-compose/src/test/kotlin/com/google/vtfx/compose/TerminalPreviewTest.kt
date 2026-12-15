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

import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.google.vtfx.core.TerminalColorScheme
import com.google.vtfx.session.TerminalSession
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [TerminalPreview] sizing, clipping, non-interactivity, accessibility semantics, and cursor
 * rendering (docs/decisions/0113).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [SDK],
    qualifiers = "w1500dp-h1000dp-mdpi",
    shadows = [ShadowToolAccessibilityManager::class],
)
class TerminalPreviewTest {
    @get:Rule val composeRule = createComposeRule()

    private fun snapshotOf(columns: Int, rows: Int, output: String = "") =
        TerminalSession({}, columns = columns, rows = rows)
            .apply { if (output.isNotEmpty()) feed(output.toByteArray(Charsets.UTF_8)) }
            .snapshot()

    private fun findInputView(view: View): TerminalInputView? {
        if (view is TerminalInputView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findInputView(view.getChildAt(i))?.let {
                return it
            }
        }
        return null
    }

    @Test
    fun unboundedSizeMatchesSnapshotGridPlusPadding() {
        val padding = PaddingValues(start = 12.dp, top = 8.dp, end = 6.dp, bottom = 4.dp)
        val style = TerminalStyle(padding = padding)
        val snapshot = snapshotOf(columns = 20, rows = 5, output = "hello")
        lateinit var metrics: CellMetrics

        composeRule.setContent {
            metrics = rememberTerminalRendering(style).metrics
            Box(Modifier.size(50.dp).wrapContentSize(unbounded = true)) {
                TerminalPreview(snapshot, Modifier.testTag("preview"), style = style)
            }
        }
        composeRule.waitForIdle()

        assertTrue("cell metrics must be positive", metrics.width > 0f && metrics.height > 0f)
        val horizontalPadding = with(composeRule.density) { 12.dp.roundToPx() + 6.dp.roundToPx() }
        val verticalPadding = with(composeRule.density) { 8.dp.roundToPx() + 4.dp.roundToPx() }
        val expectedWidth = ceil(20 * metrics.width).toInt() + horizontalPadding
        val expectedHeight = ceil(5 * metrics.height).toInt() + verticalPadding

        val node = composeRule.onNodeWithTag("preview").fetchSemanticsNode()
        assertEquals(expectedWidth, node.size.width)
        assertEquals(expectedHeight, node.size.height)
    }

    @Test
    fun constrainedSizeClampsToIncomingBoundsAndDoesNotResize() {
        val session = TerminalSession({}, columns = 40, rows = 12)
        session.feed("constrained preview".toByteArray())
        val snapshot = session.snapshot()

        composeRule.setContent {
            Box(Modifier.size(120.dp, 60.dp)) {
                TerminalPreview(snapshot, Modifier.testTag("preview"))
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("preview").assertWidthIsEqualTo(120.dp)
        composeRule.onNodeWithTag("preview").assertHeightIsEqualTo(60.dp)
        assertEquals(40, session.snapshot().columns)
        assertEquals(12, session.snapshot().rows)
    }

    @Test
    fun contentBeyondBoundsIsClipped() {
        val snapshot =
            snapshotOf(columns = 40, rows = 6, output = "\u001b[?25l\u001b[41m" + "X".repeat(40))
        composeRule.setContent {
            Box {
                Box(Modifier.padding(start = 100.dp).size(100.dp, 60.dp).background(Color.White))
                TerminalPreview(snapshot, Modifier.size(100.dp, 60.dp))
            }
        }
        composeRule.waitForIdle()

        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val left = with(composeRule.density) { 100.dp.roundToPx() }
        val right = with(composeRule.density) { 200.dp.roundToPx() }
        val bottom = with(composeRule.density) { 60.dp.roundToPx() }
        val paintedOver =
            (0 until minOf(bottom, bitmap.height)).sumOf { y ->
                (left until minOf(right, bitmap.width)).count { x ->
                    bitmap.getPixel(x, y) != Color.White.toArgb()
                }
            }
        assertEquals(0, paintedOver)
    }

    @Test
    fun hasNoFocusableNodesAndNoInputView() {
        val snapshot = snapshotOf(columns = 20, rows = 4, output = "preview")
        lateinit var root: View

        composeRule.setContent {
            root = LocalView.current
            TerminalPreview(snapshot, Modifier.testTag("preview"))
        }
        composeRule.waitForIdle()

        composeRule.onAllNodes(isFocusable()).assertCountEquals(0)
        composeRule.runOnIdle { assertNull(findInputView(root)) }
    }

    @Test
    fun clickOnPreviewReachesClickableParent() {
        val snapshot = snapshotOf(columns = 20, rows = 4, output = "tap me")
        var clicks = 0

        composeRule.setContent {
            Box(Modifier.clickable { clicks++ }) {
                TerminalPreview(snapshot, Modifier.testTag("preview"))
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("preview", useUnmergedTree = true).performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun exposesSingleNonSensitiveSemanticsNodeWithTrailingBlankRowsDropped() {
        val snapshot =
            snapshotOf(
                columns = 20,
                rows = 5,
                output = "hello   \r\n\r\nvisible\u001b[8msecret\u001b[28m!\u3000  ",
            )
        lateinit var view: View

        composeRule.setContent {
            view = LocalView.current
            TerminalPreview(snapshot, Modifier.testTag("preview"))
        }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithTag("preview").fetchSemanticsNode()
        assertEquals(emptyList<SemanticsNode>(), node.children)
        assertEquals(
            listOf(AnnotatedString("hello\n\nvisible      !\u3000")),
            node.config[SemanticsProperties.Text],
        )
        assertFalse(SemanticsProperties.IsSensitiveData in node.config)

        val info = view.accessibilityNodeProvider.createAccessibilityNodeInfo(node.id)!!
        assertFalse(info.isAccessibilityDataSensitive)
    }

    @Test
    fun modifierCanMarkPreviewAsSensitiveData() {
        val snapshot = snapshotOf(columns = 20, rows = 3, output = "top secret")
        lateinit var view: View

        composeRule.setContent {
            view = LocalView.current
            TerminalPreview(
                snapshot,
                Modifier.testTag("preview").semantics { isSensitiveData = true },
            )
        }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithTag("preview").fetchSemanticsNode()
        assertEquals(emptyList<SemanticsNode>(), node.children)
        assertTrue(SemanticsProperties.IsSensitiveData in node.config)
        assertEquals(listOf(AnnotatedString("top secret")), node.config[SemanticsProperties.Text])

        val provider = view.accessibilityNodeProvider
        assertTrue(provider.createAccessibilityNodeInfo(node.id)!!.isAccessibilityDataSensitive)
        ShadowToolAccessibilityManager.requestsFromTool = false
        try {
            assertNull(provider.createAccessibilityNodeInfo(node.id))
        } finally {
            ShadowToolAccessibilityManager.requestsFromTool = true
        }
    }

    @Test
    fun modifierCanReplaceSemanticsWithClearAndSetSemantics() {
        val snapshot = snapshotOf(columns = 20, rows = 3, output = "sample text")

        composeRule.setContent {
            TerminalPreview(
                snapshot,
                Modifier.testTag("preview").clearAndSetSemantics {
                    contentDescription = "Dark theme preview"
                },
            )
        }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithTag("preview").fetchSemanticsNode()
        assertFalse(SemanticsProperties.Text in node.config)
        assertEquals(
            listOf("Dark theme preview"),
            node.config[SemanticsProperties.ContentDescription],
        )
    }

    @Test
    fun drawsFocusedCursorWhenVisibleAndOmitsItWhenHiddenByDectcem() {
        val style = TerminalStyle()
        val session =
            TerminalSession(
                {},
                columns = 10,
                rows = 3,
                colors = TerminalColorScheme.Dark.copy(cursor = CURSOR.toArgb() and 0xFFFFFF),
            )
        session.feed("abc".toByteArray())
        var snapshot by mutableStateOf(session.snapshot())
        lateinit var metrics: CellMetrics

        composeRule.setContent {
            metrics = rememberTerminalRendering(style).metrics
            TerminalPreview(snapshot, Modifier.testTag("preview"), style = style)
        }
        composeRule.waitForIdle()

        val visibleBitmap = composeRule.onNodeWithTag("preview").captureToImage().asAndroidBitmap()
        val cursorArgb = CURSOR.toArgb()
        val cellLeft = (3 * metrics.width).toInt()
        val cellRight = minOf(ceil(4 * metrics.width).toInt(), visibleBitmap.width)
        val cellBottom = minOf(ceil(metrics.height).toInt(), visibleBitmap.height)
        val cellWidth = cellRight - cellLeft
        val cellTotalPixels = cellWidth * cellBottom
        assertTrue("cursor cell must be non-empty", cellTotalPixels > 0)

        val cursorPixelsInCell =
            (0 until cellBottom).sumOf { y ->
                (cellLeft until cellRight).count { x -> visibleBitmap.getPixel(x, y) == cursorArgb }
            }
        // Focused block cursor fills the cell rather than drawing a 1px unfocused outline.
        assertTrue(
            "expected filled cursor block ($cursorPixelsInCell / $cellTotalPixels pixels)",
            cursorPixelsInCell * 2 > cellTotalPixels,
        )
        // Center pixel of the cursor cell is filled.
        assertEquals(
            cursorArgb,
            visibleBitmap.getPixel(cellLeft + cellWidth / 2, cellBottom / 2),
        )
        // Cell (0, 0) has no cursor pixels.
        val firstCellCursorPixels =
            (0 until cellBottom).sumOf { y ->
                (0 until cellLeft.coerceAtMost(visibleBitmap.width)).count { x ->
                    visibleBitmap.getPixel(x, y) == cursorArgb
                }
            }
        assertEquals(0, firstCellCursorPixels)

        // Hide cursor with DECTCEM.
        session.feed("\u001b[?25l".toByteArray())
        snapshot = session.snapshot()
        composeRule.waitForIdle()

        val hiddenBitmap = composeRule.onNodeWithTag("preview").captureToImage().asAndroidBitmap()
        val pixels = IntArray(hiddenBitmap.width * hiddenBitmap.height)
        hiddenBitmap.getPixels(
            pixels,
            0,
            hiddenBitmap.width,
            0,
            0,
            hiddenBitmap.width,
            hiddenBitmap.height,
        )
        assertFalse("cursor pixels must be absent after ESC[?25l", cursorArgb in pixels)
    }

    @Test
    fun paddingBackgroundFollowsReverseVideoAndHostColors() {
        val hostBg = Color(0xFF112233)
        val hostFg = Color(0xFF445566)
        val style = TerminalStyle(padding = PaddingValues(16.dp))
        val session = TerminalSession({}, columns = 10, rows = 3)
        session.feed("\u001b]10;#445566\u001b\\\u001b]11;#112233\u001b\\hi".toByteArray())
        var snapshot by mutableStateOf(session.snapshot())

        composeRule.setContent {
            TerminalPreview(snapshot, Modifier.testTag("preview"), style = style)
        }
        composeRule.waitForIdle()

        val normalBitmap = composeRule.onNodeWithTag("preview").captureToImage().asAndroidBitmap()
        assertEquals(hostBg.toArgb(), normalBitmap.getPixel(4, 4))

        // Reverse video swaps default foreground and background in the padding too.
        session.feed("\u001b[?5h".toByteArray())
        snapshot = session.snapshot()
        composeRule.waitForIdle()

        val reverseBitmap = composeRule.onNodeWithTag("preview").captureToImage().asAndroidBitmap()
        assertEquals(hostFg.toArgb(), reverseBitmap.getPixel(4, 4))
    }

    private companion object {
        val CURSOR = Color(0xFFFF00FF)
    }
}
