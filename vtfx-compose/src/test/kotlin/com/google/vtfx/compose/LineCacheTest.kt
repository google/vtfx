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

import androidx.compose.ui.unit.Density
import com.google.vtfx.core.CursorStyle
import com.google.vtfx.core.HostColors
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.core.Terminal
import com.google.vtfx.core.TerminalColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SDK])
class LineCacheTest {
    private val cache =
        LineCache(CellMetrics(width = 10f, height = 20f, baseline = 15f), Density(1f))
    private val prompt =
        Terminal(
                10,
                1,
                colors = TerminalColorScheme.Dark,
                cursorStyle = CursorStyle.Default,
                acceptsProgramStatuses = false,
            )
            .apply { write("$ ".toByteArray()) }
            .snapshot()
            .line(0)
    private var recordings = 0

    private fun frame(vararg lines: com.google.vtfx.core.LineSnapshot) =
        lines
            .map { line ->
                cache.nodeFor(line) { recordings++ }
            }
            .also { cache.endFrame() }

    private fun startFrame(
        scheme: TerminalColorScheme = TerminalColorScheme.Dark,
        hostColors: HostColors = HostColors.None,
    ) = cache.startFrame(columns = 10, reverse = false, scheme = scheme, hostColors = hostColors)

    @Test
    fun unchangedLinesAreNotRecordedAgain() {
        startFrame()
        val first = frame(prompt).single()
        startFrame()
        assertSame(first, frame(prompt).single())
        assertEquals(1, recordings)
    }

    @Test
    fun aNodeThatLostItsDisplayListIsRecordedAgain() {
        // Found on a device: the renderer discards the display list of a node that a frame did not
        // draw, and the prompt reused such a node and was not shown.
        startFrame()
        val node = frame(prompt).single()
        node.discardDisplayList()
        startFrame()
        assertSame(node, frame(prompt).single())
        assertEquals(2, recordings)
        assertTrue(node.hasDisplayList())
    }

    @Test
    fun linesAreRecordedAgainWhenTheHostChangesItsColors() {
        val hostBackground =
            Terminal(
                    1,
                    1,
                    colors = TerminalColorScheme.Dark,
                    cursorStyle = CursorStyle.Default,
                    acceptsProgramStatuses = false,
                )
                .apply { write("\u001b]11;#102030\u0007".toByteArray()) }
                .hostColors
        startFrame()
        val node = frame(prompt).single()

        startFrame(hostColors = hostBackground)
        val nodeInTheHostColors = frame(prompt).single()

        // The node is kept for reuse, and recorded again.
        assertSame(node, nodeInTheHostColors)
        assertEquals(2, recordings)
    }

    @Test
    fun linesAreRecordedAgainWhenTheColorSchemeChanges() {
        startFrame(scheme = TerminalColorScheme.Dark)
        val node = frame(prompt).single()
        assertEquals(1, recordings)

        // An equal scheme hits the cache without re-recording.
        startFrame(scheme = TerminalColorScheme.Dark.copy())
        assertSame(node, frame(prompt).single())
        assertEquals(1, recordings)

        // A different scheme clears the cache and re-records the reused node.
        startFrame(scheme = TerminalColorScheme.Light)
        val nodeInLight = frame(prompt).single()
        assertSame(node, nodeInLight)
        assertEquals(2, recordings)
    }
}
