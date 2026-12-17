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

package com.google.vtfx.core

/**
 * A 94-character set that can be designated to G0 to G3 (ctlseqs, "Controls beginning with ESC").
 */
internal enum class CharacterSet {
    Ascii,

    /** DEC Special Graphics: line drawing (ESC ( 0). */
    DecSpecialGraphics,

    /** United Kingdom: '#' is '£' (ESC ( A). */
    UnitedKingdom;

    /** Maps a printable ASCII [codePoint] through this set. Other code points are unchanged. */
    fun map(codePoint: Int): Int =
        when (this) {
            Ascii -> codePoint
            UnitedKingdom -> if (codePoint == '#'.code) 0x00A3 else codePoint
            DecSpecialGraphics ->
                if (codePoint in 0x5F..0x7E) DEC_SPECIAL_GRAPHICS[codePoint - 0x5F].code
                else codePoint
        }

    companion object {
        /** Returns the set for the final byte of a designation, or null if not supported. */
        fun forFinal(final: Int): CharacterSet? =
            when (final.toChar()) {
                'B' -> Ascii
                '0' -> DecSpecialGraphics
                'A' -> UnitedKingdom
                else -> null
            }

        /** 0x5F to 0x7E in DEC Special Graphics, as xterm maps them to Unicode. */
        private const val DEC_SPECIAL_GRAPHICS = " ◆▒␉␌␍␊°±␤␋┘┐┌└┼" + "⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"
    }
}

/**
 * The designated character sets (G0 to G3, two bits each in bits 0..7) and whether G1 is invoked
 * into GL (bit 8, set by SO and cleared by SI).
 */
@JvmInline
internal value class CharsetState private constructor(private val bits: Int) {
    /** Whether the set invoked into GL is ASCII, so that printing needs no mapping. */
    val isAscii: Boolean
        get() = activeOrdinal() == CharacterSet.Ascii.ordinal

    fun map(codePoint: Int): Int = CharacterSet.entries[activeOrdinal()].map(codePoint)

    fun designate(index: Int, set: CharacterSet): CharsetState {
        require(index in 0..3) { "index out of range: $index" }
        val shift = index shl 1
        return CharsetState((bits and (SLOT_MASK shl shift).inv()) or (set.ordinal shl shift))
    }

    fun withShiftOut(shiftOut: Boolean): CharsetState =
        CharsetState(if (shiftOut) bits or SHIFT_OUT_BIT else bits and SHIFT_OUT_BIT.inv())

    private fun activeOrdinal(): Int {
        // Bit 8 selects G1 (shift 2) over G0 (shift 0).
        val shift = (bits ushr 7) and 2
        return (bits ushr shift) and SLOT_MASK
    }

    companion object {
        private const val SLOT_MASK = 0x3
        private const val SHIFT_OUT_BIT = 1 shl 8

        init {
            check(CharacterSet.Ascii.ordinal == 0)
            check(CharacterSet.entries.size <= SLOT_MASK + 1)
        }

        /** All four sets designated to ASCII, with G0 invoked into GL. */
        val Default: CharsetState = CharsetState(0)
    }
}
