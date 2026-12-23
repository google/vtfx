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

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.vtfx.core.TerminalColorScheme

/** Translucent blue, which shows on both dark and light backgrounds. */
private val DefaultSelectionColor = Color(0x664D90FE)

/** Translucent yellow and orange, which show on both dark and light backgrounds. */
private val DefaultSearchMatchColor = Color(0x66FFD600)
private val DefaultSearchCurrentMatchColor = Color(0xAAFF8F00)

/**
 * Creates a [TerminalColorScheme] from Jetpack Compose [Color] values.
 *
 * Every color must be opaque (`alpha == 1f`) and specified; non-sRGB colors (such as Display P3)
 * are converted to sRGB. [cursorText] may be [Color.Unspecified] (the default), which maps to
 * `null` so text under a focused block cursor is drawn in the effective background color.
 *
 * @param foreground The default foreground color (opaque, specified).
 * @param background The default background color (opaque, specified).
 * @param cursor The cursor color (opaque, specified).
 * @param palette The 16 ANSI colors, 0 to 15 (each opaque and specified).
 * @param cursorText The color of text under a focused block cursor (opaque), or [Color.Unspecified]
 *   to draw it in the effective background color.
 * @throws IllegalArgumentException if any color is translucent, if a color other than [cursorText]
 *   is [Color.Unspecified], or if [palette] does not have 16 colors.
 */
public fun TerminalColorScheme(
    foreground: Color,
    background: Color,
    cursor: Color,
    palette: List<Color>,
    cursorText: Color = Color.Unspecified,
): TerminalColorScheme =
    TerminalColorScheme(
        foreground = opaqueSrgb("foreground", foreground),
        background = opaqueSrgb("background", background),
        cursor = opaqueSrgb("cursor", cursor),
        palette = palette.mapIndexed { index, color -> opaqueSrgb("palette[$index]", color) },
        cursorText = if (cursorText.isUnspecified) null else opaqueSrgb("cursorText", cursorText),
    )

private fun opaqueSrgb(name: String, color: Color): Int {
    require(!color.isUnspecified) { "$name must not be Color.Unspecified" }
    require(color.alpha == 1f) { "$name must be opaque (alpha == 1f): alpha=${color.alpha}" }
    // Color.toArgb converts non-sRGB color spaces (e.g., Display P3) to sRGB.
    return color.toArgb() and 0xFFFFFF
}

// Not a data class, so that apps cannot destructure it and depend on the order of its properties
// (docs/decisions/0087). Display-only settings follow docs/decisions/0114.
/**
 * The display appearance of a terminal: font, size, glyph locale, padding, background opacity, and
 * highlight overlays. Colors and default cursor style belong to
 * [com.google.vtfx.session.TerminalSession] (`colors` and `cursorStyle`). Immutable, and equal to a
 * style with the same values.
 *
 * @throws IllegalArgumentException if [fontSize][TerminalStyle.fontSize] is not a finite, positive
 *   size in sp, or if [backgroundOpacity][TerminalStyle.backgroundOpacity] is not a finite value in
 *   `0f..1f`.
 */
@Immutable
public class TerminalStyle(
    /**
     * The font, which should be monospaced: the cell size is measured from it, and a font whose
     * ASCII characters do not all have the width of a cell is drawn one cell at a time
     * ([TerminalFont]).
     */
    public val font: TerminalFont = TerminalFont.System(),
    /**
     * The font size, which sets the cell size and thus the number of columns and rows. It must be
     * in sp, finite, and positive.
     */
    public val fontSize: TextUnit = 14.sp,
    /**
     * The locales that select the glyphs of Han characters, which differ between Japanese, Chinese,
     * and Korean, or null or an empty list for the system's locale. Set it to `LocaleList("ja")` to
     * show Japanese glyphs on a device in another language.
     */
    public val localeList: LocaleList? = null,
    /**
     * The space between the edges of the terminal and its grid, drawn in the grid's default
     * background color (with [backgroundOpacity][TerminalStyle.backgroundOpacity]). Start and end
     * follow the layout direction. The columns and rows fit in the space inside it.
     */
    public val padding: PaddingValues = PaddingValues(0.dp),
    backgroundOpacity: Float = 1f,
    /** Drawn over selected text. Translucent, so that the text shows through. */
    public val selectionColor: Color = DefaultSelectionColor,
    /**
     * Drawn over the matches of a search ([TerminalState.search]), under the selection.
     * Translucent, so that the text shows through.
     */
    public val searchMatchColor: Color = DefaultSearchMatchColor,
    /**
     * Drawn over the current match of a search instead of
     * [searchMatchColor][TerminalStyle.searchMatchColor]. Translucent, so that the text shows
     * through.
     */
    public val searchCurrentMatchColor: Color = DefaultSearchCurrentMatchColor,
) {
    // Normalize -0.0f to +0.0f so equal TerminalStyle values produce identical hashCode() and
    // toString() (Float(-0f) == Float(0f) while Float(-0f).hashCode() != Float(0f).hashCode()).
    /**
     * Opacity of default-background areas (cells without an SGR background color and
     * [padding][TerminalStyle.padding]), in `0f..1f`. Applies to host-set OSC 11 backgrounds and
     * DECSCNM reverse-video surfaces as well. Text, explicit SGR cell backgrounds, inverse cells,
     * IME composing cells, and the cursor are always drawn opaque.
     */
    public val backgroundOpacity: Float = if (backgroundOpacity == 0f) 0f else backgroundOpacity

    init {
        // A size of zero would make cells of no size, and the grid as many columns and rows as
        // the session allows; a unit other than sp cannot be converted to pixels.
        require(fontSize.isSp && fontSize.value.isFinite() && fontSize.value > 0f) {
            "fontSize must be a finite, positive size in sp: $fontSize"
        }
        require(this.backgroundOpacity.isFinite() && this.backgroundOpacity in 0f..1f) {
            "backgroundOpacity must be a finite value in 0f..1f: $backgroundOpacity"
        }
    }

    /**
     * Returns this style with the given values replaced.
     *
     * @throws IllegalArgumentException if [fontSize] is not a finite, positive size in sp, or if
     *   [backgroundOpacity] is not a finite value in `0f..1f`.
     */
    public fun copy(
        font: TerminalFont = this.font,
        fontSize: TextUnit = this.fontSize,
        localeList: LocaleList? = this.localeList,
        padding: PaddingValues = this.padding,
        backgroundOpacity: Float = this.backgroundOpacity,
        selectionColor: Color = this.selectionColor,
        searchMatchColor: Color = this.searchMatchColor,
        searchCurrentMatchColor: Color = this.searchCurrentMatchColor,
    ): TerminalStyle =
        TerminalStyle(
            font,
            fontSize,
            localeList,
            padding,
            backgroundOpacity,
            selectionColor,
            searchMatchColor,
            searchCurrentMatchColor,
        )

    override fun equals(other: Any?): Boolean =
        other is TerminalStyle &&
            other.font == font &&
            other.fontSize == fontSize &&
            other.localeList == localeList &&
            other.padding == padding &&
            other.backgroundOpacity == backgroundOpacity &&
            other.selectionColor == selectionColor &&
            other.searchMatchColor == searchMatchColor &&
            other.searchCurrentMatchColor == searchCurrentMatchColor

    override fun hashCode(): Int =
        listOf(
                font,
                fontSize,
                localeList,
                padding,
                backgroundOpacity,
                selectionColor,
                searchMatchColor,
                searchCurrentMatchColor,
            )
            .hashCode()

    override fun toString(): String =
        "TerminalStyle(font=$font, fontSize=$fontSize, localeList=$localeList, padding=$padding, " +
            "backgroundOpacity=$backgroundOpacity, selectionColor=$selectionColor, " +
            "searchMatchColor=$searchMatchColor, searchCurrentMatchColor=$searchCurrentMatchColor)"
}
