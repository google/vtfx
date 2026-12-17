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

import com.google.vtfx.core.parser.Params

/**
 * The mutable rendition that SGR sets, updated in place to avoid allocating on every SGR sequence.
 * The underline color is kept apart from [style], whose 64 bits have no room for it, and is written
 * to the cells' side storage only while the style underlines (docs/decisions/0079).
 */
internal class Rendition {
    var style: CellStyle = CellStyle.Default
        private set

    var underlineColor: TerminalColor = TerminalColor.Default
        private set

    /**
     * The underline color written to cells, as [TerminalColor.bits]: 0 (the default) unless the
     * style underlines, so that a color left set after the underline ends takes no memory. Kept in
     * sync by [set], [reset], and [apply], since every character printed reads it.
     */
    var cellUnderlineColor: Int = 0
        private set

    /** Replaces the style and underline color, keeping [cellUnderlineColor] in sync. */
    fun set(style: CellStyle, underlineColor: TerminalColor) {
        this.style = style
        this.underlineColor = underlineColor
        cellUnderlineColor = if (style.underlines) underlineColor.bits else 0
    }

    /** Returns the rendition to default colors and no attributes. */
    fun reset() {
        style = CellStyle.Default
        underlineColor = TerminalColor.Default
        cellUnderlineColor = 0
    }

    /**
     * Applies SGR (Select Graphic Rendition) [params] in place.
     *
     * Extended colors accept both the ITU T.416 form with ':' (38:2::R:G:B, 38:2:R:G:B, 38:5:N) and
     * the common xterm form with ';' (38;2;R;G;B, 38;5;N), for the foreground (38), the background
     * (48), and the underline (58). Unknown parameters are ignored.
     */
    fun apply(params: Params) {
        val size = params.size
        if (size == 0 || (size == 1 && params[0] == 0)) {
            reset()
            return
        }
        val hasSubParameters = params.hasSubParameters
        var result = style
        var underlineColor = underlineColor
        var i = 0
        while (i < size) {
            val p = params[i]
            // The number of sub-parameters that follow p.
            var subCount = 0
            if (hasSubParameters && i + 1 < size) {
                while (params.isSubParameter(i + 1 + subCount)) subCount++
            }
            when (p) {
                0 -> {
                    result = CellStyle.Default
                    underlineColor = TerminalColor.Default
                }
                1 -> result = result.withFlag(CellStyle.BOLD, true)
                2 -> result = result.withFlag(CellStyle.FAINT, true)
                3 -> result = result.withFlag(CellStyle.ITALIC, true)
                4 ->
                    result =
                        result.withUnderlineOrdinal(
                            underlineOrdinal(if (subCount > 0) params[i + 1] else 1)
                        )
                5,
                6 -> result = result.withFlag(CellStyle.BLINK, true)
                7 -> result = result.withFlag(CellStyle.INVERSE, true)
                8 -> result = result.withFlag(CellStyle.INVISIBLE, true)
                9 -> result = result.withFlag(CellStyle.STRIKETHROUGH, true)
                21 -> result = result.withUnderline(UnderlineStyle.Double)
                22 -> result = result.withFlag(CellStyle.BOLD or CellStyle.FAINT, false)
                23 -> result = result.withFlag(CellStyle.ITALIC, false)
                24 -> result = result.withUnderline(UnderlineStyle.None)
                25 -> result = result.withFlag(CellStyle.BLINK, false)
                27 -> result = result.withFlag(CellStyle.INVERSE, false)
                28 -> result = result.withFlag(CellStyle.INVISIBLE, false)
                29 -> result = result.withFlag(CellStyle.STRIKETHROUGH, false)
                // Listed explicitly rather than as ranges so kotlinc emits a tableswitch.
                30,
                31,
                32,
                33,
                34,
                35,
                36,
                37 -> result = result.withForeground(TerminalColor.indexedUnchecked(p - 30))
                38 -> {
                    val packed = extendedColor(params, i, subCount)
                    val colorBits = packed.toInt()
                    if (colorBits != NO_COLOR) {
                        result = result.withForeground(TerminalColor(colorBits))
                    }
                    i += (packed ushr 32).toInt()
                }
                39 -> result = result.withForeground(TerminalColor.Default)
                40,
                41,
                42,
                43,
                44,
                45,
                46,
                47 -> result = result.withBackground(TerminalColor.indexedUnchecked(p - 40))
                48 -> {
                    val packed = extendedColor(params, i, subCount)
                    val colorBits = packed.toInt()
                    if (colorBits != NO_COLOR) {
                        result = result.withBackground(TerminalColor(colorBits))
                    }
                    i += (packed ushr 32).toInt()
                }
                49 -> result = result.withBackground(TerminalColor.Default)
                53 -> result = result.withFlag(CellStyle.OVERLINE, true)
                55 -> result = result.withFlag(CellStyle.OVERLINE, false)
                58 -> {
                    val packed = extendedColor(params, i, subCount)
                    val colorBits = packed.toInt()
                    if (colorBits != NO_COLOR) underlineColor = TerminalColor(colorBits)
                    i += (packed ushr 32).toInt()
                }
                59 -> underlineColor = TerminalColor.Default
                90,
                91,
                92,
                93,
                94,
                95,
                96,
                97 -> result = result.withForeground(TerminalColor.indexedUnchecked(p - 90 + 8))
                100,
                101,
                102,
                103,
                104,
                105,
                106,
                107 -> result = result.withBackground(TerminalColor.indexedUnchecked(p - 100 + 8))
            }
            i += 1 + subCount
        }
        set(result, underlineColor)
    }

    /**
     * The ordinal of the [UnderlineStyle] for SGR 4:[value]. SGR numbers the styles in the order of
     * [UnderlineStyle]; an unknown value underlines once.
     */
    private fun underlineOrdinal(value: Int): Int =
        if (value in 0 until UNDERLINE_STYLE_COUNT) value else UnderlineStyle.Single.ordinal

    /**
     * Parses the color after 38, 48, or 58 at [i]. Packs the number of ';'-separated parameters
     * consumed beyond those counted in [subCount] in the high 32 bits, and [TerminalColor.bits] (or
     * [NO_COLOR] if malformed) in the low 32 bits.
     */
    private fun extendedColor(params: Params, i: Int, subCount: Int): Long {
        if (subCount > 0) {
            val colorBits =
                when (params[i + 1]) {
                    // 38:5:N
                    5 -> if (subCount >= 2) indexedBits(params[i + 2]) else NO_COLOR
                    // 38:2:CS:R:G:B, with an optional color space id, or 38:2:R:G:B.
                    2 ->
                        when {
                            subCount >= 5 -> rgbBits(params[i + 3], params[i + 4], params[i + 5])
                            subCount == 4 -> rgbBits(params[i + 2], params[i + 3], params[i + 4])
                            else -> NO_COLOR
                        }
                    else -> NO_COLOR
                }
            return packExtendedColor(colorBits, 0)
        }
        val size = params.size
        if (i + 1 >= size) return packExtendedColor(NO_COLOR, 0)
        return when (params[i + 1]) {
            5 ->
                if (i + 2 < size) packExtendedColor(indexedBits(params[i + 2]), 2)
                else packExtendedColor(NO_COLOR, size - i - 1)
            2 ->
                if (i + 4 < size) {
                    packExtendedColor(rgbBits(params[i + 2], params[i + 3], params[i + 4]), 4)
                } else {
                    packExtendedColor(NO_COLOR, size - i - 1)
                }
            else -> packExtendedColor(NO_COLOR, 1)
        }
    }

    private fun packExtendedColor(colorBits: Int, consumed: Int): Long =
        (consumed.toLong() shl 32) or (colorBits.toLong() and 0xFFFF_FFFFL)

    private fun indexedBits(value: Int): Int =
        if (value in 0..255) TerminalColor.indexedUnchecked(value).bits else NO_COLOR

    private fun rgbBits(red: Int, green: Int, blue: Int): Int =
        // All three components are in 0..255 iff no bit above bit 7 is set in any of them.
        if ((red or green or blue) ushr 8 == 0) {
            TerminalColor.rgbUnchecked(red, green, blue).bits
        } else {
            NO_COLOR
        }

    private companion object {
        /** Sentinel in the low 32 bits of [extendedColor] when a color is malformed. */
        const val NO_COLOR = -1

        val UNDERLINE_STYLE_COUNT = UnderlineStyle.entries.size
    }
}
