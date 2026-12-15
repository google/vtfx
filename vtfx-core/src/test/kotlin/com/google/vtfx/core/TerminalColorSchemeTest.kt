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

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import org.junit.Test

class TerminalColorSchemeTest {
    @Test
    fun darkAndLightHaveExpectedDefaults() {
        assertEquals(0xE5E5E5, TerminalColorScheme.Dark.foreground)
        assertEquals(0x000000, TerminalColorScheme.Dark.background)
        assertEquals(0xE5E5E5, TerminalColorScheme.Dark.cursor)
        assertNull(TerminalColorScheme.Dark.cursorText)
        assertEquals(16, TerminalColorScheme.Dark.palette.size)

        assertEquals(0x000000, TerminalColorScheme.Light.foreground)
        assertEquals(0xFFFFFF, TerminalColorScheme.Light.background)
        assertEquals(0x000000, TerminalColorScheme.Light.cursor)
        assertNull(TerminalColorScheme.Light.cursorText)
        assertEquals(TerminalColorScheme.Dark.palette, TerminalColorScheme.Light.palette)
    }

    @Test
    fun indexedReturnsAnsiPaletteAndXtermCubeAndGrayRamp() {
        val scheme = TerminalColorScheme.Dark
        assertEquals(0xCD0000, scheme.indexed(1))
        assertEquals(0xFFFFFF, scheme.indexed(15))
        // 6x6x6 color cube (16..231)
        assertEquals(0x000000, scheme.indexed(16))
        assertEquals(0x0000FF, scheme.indexed(21))
        assertEquals(0xFF0000, scheme.indexed(196))
        assertEquals(0xFFFFFF, scheme.indexed(231))
        // Gray ramp (232..255)
        assertEquals(0x080808, scheme.indexed(232))
        assertEquals(0xEEEEEE, scheme.indexed(255))
        assertFailsWith<IllegalArgumentException> { scheme.indexed(-1) }
        assertFailsWith<IllegalArgumentException> { scheme.indexed(256) }
    }

    @Test
    fun rejectsOutOfRangeColorsAndWrongPaletteSize() {
        val validPalette = TerminalColorScheme.Dark.palette
        for (bad in listOf(-1, 0x1000000, 0xFF000000.toInt())) {
            assertFailsWith<IllegalArgumentException> {
                TerminalColorScheme(bad, 0, 0, validPalette)
            }
            assertFailsWith<IllegalArgumentException> {
                TerminalColorScheme(0, bad, 0, validPalette)
            }
            assertFailsWith<IllegalArgumentException> {
                TerminalColorScheme(0, 0, bad, validPalette)
            }
            assertFailsWith<IllegalArgumentException> {
                TerminalColorScheme(0, 0, 0, validPalette, cursorText = bad)
            }
            val badPalette = validPalette.toMutableList().apply { this[3] = bad }
            assertFailsWith<IllegalArgumentException> { TerminalColorScheme(0, 0, 0, badPalette) }
        }
        assertFailsWith<IllegalArgumentException> {
            TerminalColorScheme(0, 0, 0, validPalette.dropLast(1))
        }
        assertFailsWith<IllegalArgumentException> {
            TerminalColorScheme(0, 0, 0, validPalette + 0x123456)
        }
    }

    @Test
    fun copiesPaletteListAndSupportsCopyEqualityAndToString() {
        val mutable = TerminalColorScheme.Dark.palette.toMutableList()
        val scheme =
            TerminalColorScheme(0x112233, 0x445566, 0x778899, mutable, cursorText = 0xAABBCC)
        mutable[0] = 0x123456
        assertEquals(0x000000, scheme.palette[0])
        assertEquals(0x000000, scheme.indexed(0))

        val mutableForCopy = TerminalColorScheme.Dark.palette.toMutableList()
        mutableForCopy[1] = 0x223344
        val copiedPalette = scheme.copy(palette = mutableForCopy)
        mutableForCopy[1] = 0x654321
        assertEquals(0x223344, copiedPalette.palette[1])
        assertEquals(0x223344, copiedPalette.indexed(1))

        val copy = scheme.copy(background = 0x010203, cursorText = null)
        assertEquals(0x112233, copy.foreground)
        assertEquals(0x010203, copy.background)
        assertEquals(0x778899, copy.cursor)
        assertNull(copy.cursorText)
        assertNotEquals(scheme, copy)

        val same = scheme.copy()
        assertEquals(scheme, same)
        assertEquals(scheme.hashCode(), same.hashCode())
        assertEquals(scheme.toString(), same.toString())
    }

    @Test
    fun cursorStyleDefaultsCopyAndEquality() {
        assertEquals(CursorShape.Block, CursorStyle.Default.shape)
        assertEquals(false, CursorStyle.Default.blinking)

        val bar = CursorStyle.Default.copy(shape = CursorShape.Bar, blinking = true)
        assertEquals(CursorStyle(CursorShape.Bar, blinking = true), bar)
        assertEquals(CursorStyle(CursorShape.Bar, blinking = true).hashCode(), bar.hashCode())
        assertNotEquals(CursorStyle.Default, bar)
        assertEquals("CursorStyle(shape=Bar, blinking=true)", bar.toString())
    }
}
