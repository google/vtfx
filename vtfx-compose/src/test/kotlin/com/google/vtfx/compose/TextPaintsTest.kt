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

import android.graphics.Typeface
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks which styles of [TextPaints] have printable ASCII of the cell width, whose runs are drawn
 * as strings (docs/decisions/0112), with the system's monospace and sans-serif fonts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SDK])
class TextPaintsTest {
    private val monospace = Typeface.MONOSPACE
    private val monospaceBold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val monospaceItalic = Typeface.create(Typeface.MONOSPACE, Typeface.ITALIC)
    private val sansSerif = Typeface.SANS_SERIF
    private val sansSerifBold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    private fun textPaints(typefaces: TextTypefaces): TextPaints =
        TextPaints(TerminalStyle(), Density(2f), typefaces)

    @Test
    fun monospaceFontHasMonospacedAscii() {
        val paints = textPaints(TextTypefaces(monospace, monospace, monospace, monospace))

        assertTrue(paints.isAsciiMonospaced(isBold = false, isItalic = false))
    }

    @Test
    fun boldOfMonospaceFontHasMonospacedAscii() {
        val paints = textPaints(TextTypefaces(monospace, monospaceBold, monospace, monospace))

        assertTrue(paints.isAsciiMonospaced(isBold = true, isItalic = false))
    }

    /**
     * The platform synthesizes the italic of the system's monospace font by skewing it, without
     * rounding its advances to whole pixels as it rounds those of the regular face, which sets the
     * cell, so a run of italic drifts off the grid.
     */
    @Test
    fun synthesizedItalicOfMonospaceFontDoesNotHaveMonospacedAscii() {
        val paints = textPaints(TextTypefaces(monospace, monospace, monospaceItalic, monospace))

        assertFalse(paints.isAsciiMonospaced(isBold = false, isItalic = true))
    }

    @Test
    fun proportionalFontDoesNotHaveMonospacedAscii() {
        val paints = textPaints(TextTypefaces(sansSerif, sansSerif, sansSerif, sansSerif))

        assertFalse(paints.isAsciiMonospaced(isBold = false, isItalic = false))
    }

    /** A bold face that is proportional, while the regular face that sets the cell is not. */
    @Test
    fun proportionalFaceOfOneStyleDoesNotHaveMonospacedAscii() {
        val paints = textPaints(TextTypefaces(monospace, sansSerifBold, monospace, monospace))

        assertFalse(paints.isAsciiMonospaced(isBold = true, isItalic = false))
    }

    @Test
    fun otherStylesKeepMonospacedAsciiBesideAProportionalFace() {
        val paints = textPaints(TextTypefaces(monospace, sansSerifBold, monospace, monospace))

        assertTrue(paints.isAsciiMonospaced(isBold = false, isItalic = false))
        assertTrue(paints.isAsciiMonospaced(isBold = false, isItalic = true))
        assertTrue(paints.isAsciiMonospaced(isBold = true, isItalic = true))
    }
}
