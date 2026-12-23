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

import com.google.vtfx.core.graphics.Graphics
import com.google.vtfx.core.graphics.GraphicsLayer
import com.google.vtfx.core.graphics.Placeholders
import com.google.vtfx.core.parser.Params
import com.google.vtfx.core.parser.ParserHandler
import java.util.Base64

/**
 * Applies parsed control functions to the terminal state.
 *
 * Coordinates are 0-based. The semantics follow DEC STD 070 and xterm's ctlseqs
 * (docs/design/emulation.md section 1).
 */
internal class Emulator(
    columns: Int,
    rows: Int,
    limits: TerminalLimits,
    private val ambiguousWidth: AmbiguousWidth,
    defaultColors: TerminalColorScheme,
    defaultCursorStyle: CursorStyle,
    acceptsProgramStatuses: Boolean,
    private val listener: TerminalEventListener,
) : ParserHandler {
    var columns: Int = columns
        private set

    var rows: Int = rows
        private set

    val scrollback = Scrollback(limits.scrollbackLines)
    private val mainScreen = ScreenBuffer(columns, rows, scrollback)
    private val alternateScreen = ScreenBuffer(columns, rows, null)
    var screen: ScreenBuffer = mainScreen
        private set

    val isAlternateScreen: Boolean
        get() = screen === alternateScreen

    var cursorX: Int = 0
        private set

    var cursorY: Int = 0
        private set

    /**
     * Set after writing the last column: the cursor stays there, past the character written. With
     * autowrap on, the next character wraps first; with it off, the next character overwrites the
     * last column, and a combining character joins the character written there, as in xterm.
     */
    var pendingWrap: Boolean = false
        private set

    /**
     * The number of times the cursor went to another logical line: to a row that autowrap does not
     * join with its own, or onto a line that scrolling brought to its row (a line feed or a reverse
     * index at a margin, SU, SD, IL, DL, or the cursor moving after an image). Autowrap, and moves
     * between rows that autowrap joined, do not count.
     */
    var lineChanges: Long = 0L
        private set

    /** The rendition that SGR set: the style and the underline color of printed characters. */
    private val rendition = Rendition()
    private val style: CellStyle
        get() = rendition.style

    private var mainSavedCursor = SavedCursor.Default
    private var alternateSavedCursor = SavedCursor.Default

    /** The flags of the kitty keyboard protocol, one stack per screen (docs/decisions/0083). */
    private var mainKeyboardFlags = KeyboardFlagStack.Empty
    private var alternateKeyboardFlags = KeyboardFlagStack.Empty

    private var scrollTop = 0
    private var scrollBottom = rows - 1
    private var tabStops = defaultTabStops(columns)
    private var insertMode = false
    private var originMode = false
    private var autowrap = true
    var modes: TerminalModes =
        TerminalModes(
            cursorShape = defaultCursorStyle.shape,
            cursorBlinking = defaultCursorStyle.blinking,
        )
        private set

    /** The app's color scheme, used where the host has not set colors. */
    var defaultColors: TerminalColorScheme = defaultColors
        private set

    /** The cursor style that the app chose, shown where the host has not set one. */
    var defaultCursorStyle: CursorStyle = defaultCursorStyle
        private set

    /**
     * The cursor shape and blinking that the host set, tracked apart: DECSCUSR 1–6 sets both, mode
     * 12 sets only blinking, and DECSCUSR 0 or RIS clears both.
     */
    var hostCursorShape: CursorShape? = null
        private set

    var hostCursorBlinking: Boolean? = null
        private set

    /** The colors that the host set (OSC 4, 10, 11, 12; docs/decisions/0096). */
    var hostColors: HostColors = HostColors.None
        private set

    /** The last graphic character printed, for REP, or -1. */
    var lastPrinted: Int = -1
        private set

    private var charsets = CharsetState.Default

    private val hyperlinks = HyperlinkTable(MAX_HYPERLINKS)

    /** The hyperlink of the characters printed now (OSC 8), or 0. */
    private var activeLink = 0

    /** The window title that the host set last (OSC 0 and 2). Untrusted text. */
    private var title = ""
    private val savedTitles = TitleStack(MAX_SAVED_TITLES)

    /** The statuses that programs reported (OSC 7501), or null if they are not accepted. */
    private val programStatusTable = if (acceptsProgramStatuses) ProgramStatusTable() else null

    /** The statuses that programs reported: the same list until they change. */
    val programStatuses: List<ProgramStatus>
        get() = programStatusTable?.statuses.orEmpty()

    /** Images of the kitty graphics protocol (docs/decisions/0080), one layer per screen. */
    val graphics = Graphics(limits.maxImageBytes.toLong()) { reply(it) }
    private val mainLayer = GraphicsLayer(graphics, mainScreen, scrollback)
    private val alternateLayer = GraphicsLayer(graphics, alternateScreen, null)

    init {
        graphics.register(mainLayer)
        graphics.register(alternateLayer)
    }

    /** The images and placements of the screen displayed. */
    val layer: GraphicsLayer
        get() = if (isAlternateScreen) alternateLayer else mainLayer

    private val graphicsScreen =
        object : Graphics.Screen {
            override val layer: GraphicsLayer
                get() = this@Emulator.layer

            override val cursorColumn: Int
                get() = cursorX

            override val cursorRow: Int
                get() = cursorY

            override val rows: Int
                get() = this@Emulator.rows

            override fun moveCursorAfterImage(columns: Int, rows: Int) =
                this@Emulator.moveCursorAfterImage(columns, rows)
        }

    // --- Printing ---

    override fun print(codePoint: Int) {
        // REP repeats the character as received, before the character set maps it.
        lastPrinted = codePoint
        printMapped(if (codePoint < 0x7F) charsets.map(codePoint) else codePoint, insertMode)
    }

    override fun printAscii(bytes: ByteArray, from: Int, to: Int) {
        if (insertMode || !charsets.isAscii) {
            for (i in from until to) print(bytes[i].toInt())
            return
        }
        // Plain text: one cell per character, written directly.
        val styleBits = style.bits
        val underlineColor = rendition.cellUnderlineColor
        var i = from
        while (i < to) {
            if (pendingWrap && autowrap) wrap()
            val line = screen[cursorY]
            // The characters that fit on this line before the last column.
            val run = minOf(to - i, columns - 1 - cursorX)
            line.setAscii(cursorX, bytes, i, i + run, styleBits, activeLink, underlineColor)
            cursorX += run
            i += run
            if (i < to) {
                // The last column: the next character wraps first, as print does.
                line.setNarrow(cursorX, bytes[i].toInt(), styleBits, activeLink, underlineColor)
                pendingWrap = true
                i++
            }
        }
        lastPrinted = bytes[to - 1].toInt()
    }

    override fun printUtf8(bytes: ByteArray, from: Int, to: Int): Int {
        if (insertMode || columns < 2 || activeLink != 0 || rendition.cellUnderlineColor != 0) {
            return from
        }
        val cols = columns
        val lastCol = cols - 1
        val autoWrap = autowrap
        val ambig = ambiguousWidth
        val curStyle = style
        val styleBits = curStyle.bits
        val allowAscii = charsets.isAscii

        var line = screen[cursorY]
        var codes = line.codes
        var styles = line.styles
        var cleanFrom = line.touchedEnd
        var sameClearStyle = styleBits == line.clearStyleBits
        var hasMeta = line.hasCellMetadata
        var lineDirty = false

        var x = cursorX
        var pWrap = pendingWrap
        var lastCp = -1
        var i = from

        while (i < to) {
            val b0 = bytes[i].toInt()
            val cp: Int
            val seqLen: Int
            if (b0 in UTF8_3B_FIRST..UTF8_3B_LAST) {
                if (i + 2 >= to) break
                val b1 = bytes[i + 1].toInt()
                val b2 = bytes[i + 2].toInt()
                if (((b1 xor 0x80) or (b2 xor 0x80)) and 0xC0 != 0) break
                cp = ((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F)
                if (cp < 0x0800 || (cp and 0xF800) == 0xD800) break
                seqLen = 3
            } else if (b0 in PRINTABLE_ASCII_FIRST..PRINTABLE_ASCII_LAST) {
                if (!allowAscii) break
                if (x < lastCol) {
                    val startX = x
                    if (startX < cleanFrom && codes[startX] == Line.WIDE_TAIL) {
                        line.breakWideRange(startX, 1, curStyle.erased(), sameClearStyle)
                    }
                    var lastAscii = b0
                    if (startX >= cleanFrom && sameClearStyle) {
                        while (i < to && x < lastCol) {
                            val c = bytes[i].toInt()
                            if (c !in PRINTABLE_ASCII_FIRST..PRINTABLE_ASCII_LAST) break
                            codes[x] = c
                            lastAscii = c
                            x++
                            i++
                        }
                        cleanFrom = x
                    } else {
                        while (i < to && x < lastCol) {
                            val c = bytes[i].toInt()
                            if (c !in PRINTABLE_ASCII_FIRST..PRINTABLE_ASCII_LAST) break
                            codes[x] = c
                            styles[x] = styleBits
                            lastAscii = c
                            x++
                            i++
                        }
                        if (x < cleanFrom && codes[x] == Line.WIDE_TAIL) {
                            line.breakWideRange(x - 1, 1, curStyle.erased(), sameClearStyle)
                        }
                        if (hasMeta && startX < cleanFrom) {
                            line.clearCellMetadataRange(startX, minOf(x, cleanFrom))
                        }
                        if (x > cleanFrom) cleanFrom = x
                    }
                    lineDirty = true
                    lastCp = lastAscii
                    continue
                }
                cp = b0
                seqLen = 1
            } else if (b0 in UTF8_4B_FIRST..UTF8_4B_LAST) {
                if (i + 3 >= to) break
                val b1 = bytes[i + 1].toInt()
                val b2 = bytes[i + 2].toInt()
                val b3 = bytes[i + 3].toInt()
                if (((b1 xor 0x80) or (b2 xor 0x80) or (b3 xor 0x80)) and 0xC0 != 0) break
                cp =
                    ((b0 and 0x07) shl 18) or
                        ((b1 and 0x3F) shl 12) or
                        ((b2 and 0x3F) shl 6) or
                        (b3 and 0x3F)
                if (cp !in 0x10000..0x10FFFF || cp == Placeholders.CODE_POINT) break
                if (
                    isRegionalIndicator(cp) &&
                        !pWrap &&
                        x > 0 &&
                        isRegionalIndicator(codes[x - 1]) &&
                        (!line.hasClusters || line.clusters?.get(x - 1) == null)
                ) {
                    if (lineDirty) {
                        line.finishBatchWrite(cleanFrom, sameClearStyle)
                        lineDirty = false
                    }
                    cursorX = x
                    pendingWrap = pWrap
                    if (pairRegionalIndicator(cp)) {
                        x = cursorX
                        pWrap = pendingWrap
                        cleanFrom = line.touchedEnd
                        hasMeta = true
                        lastCp = cp
                        i += 4
                        continue
                    }
                }
                seqLen = 4
            } else if (b0 in UTF8_2B_FIRST..UTF8_2B_LAST) {
                if (i + 1 >= to) break
                val b1 = bytes[i + 1].toInt()
                if (b1 and 0xC0 != 0x80) break
                cp = ((b0 and 0x1F) shl 6) or (b1 and 0x3F)
                if (cp < 0xA0) {
                    // C1 controls (U+0080 to U+009F) are ignored in the ground state.
                    i += 2
                    continue
                }
                seqLen = 2
            } else {
                break
            }

            val width = if (seqLen == 1) 1 else CharWidth.ofUnchecked(cp, ambig)
            if (width == 0) {
                var col = if (pWrap) x else x - 1
                if (col >= 0) {
                    if (codes[col] == Line.WIDE_TAIL) col--
                    if (col >= 0) {
                        line.combine(col, cp)
                        if (!hasMeta) hasMeta = line.hasCellMetadata
                    }
                }
            } else {
                // Pending wrap only occurs at lastCol, so a single comparison handles both cases.
                if (x == lastCol && (pWrap || width == 2)) {
                    if (!autoWrap) {
                        if (width == 2) {
                            lastCp = cp
                            i += seqLen
                            continue
                        }
                    } else {
                        if (lineDirty) {
                            line.finishBatchWrite(cleanFrom, sameClearStyle)
                            lineDirty = false
                        }
                        if (!pWrap) line.erase(x, cols, curStyle.erased())
                        wrap()
                        x = cursorX
                        pWrap = pendingWrap
                        line = screen[cursorY]
                        codes = line.codes
                        styles = line.styles
                        cleanFrom = line.touchedEnd
                        sameClearStyle = styleBits == line.clearStyleBits
                        hasMeta = line.hasCellMetadata
                    }
                }
                val endCol = x + width
                if (x >= cleanFrom) {
                    codes[x] = cp
                    if (width == 2) codes[x + 1] = Line.WIDE_TAIL
                    if (!sameClearStyle) {
                        styles[x] = styleBits
                        if (width == 2) styles[x + 1] = styleBits
                    }
                    cleanFrom = endCol
                } else {
                    if (
                        codes[x] == Line.WIDE_TAIL ||
                            (endCol < cols && codes[endCol] == Line.WIDE_TAIL)
                    ) {
                        line.breakWideRange(x, width, curStyle.erased(), sameClearStyle)
                    }
                    codes[x] = cp
                    styles[x] = styleBits
                    if (width == 2) {
                        codes[x + 1] = Line.WIDE_TAIL
                        styles[x + 1] = styleBits
                    }
                    if (hasMeta) line.clearCellMetadata(x, width)
                    if (endCol > cleanFrom) cleanFrom = endCol
                }
                lineDirty = true
                if (endCol >= cols) {
                    x = lastCol
                    pWrap = true
                } else {
                    x = endCol
                }
            }
            lastCp = cp
            i += seqLen
        }

        if (lineDirty) line.finishBatchWrite(cleanFrom, sameClearStyle)
        cursorX = x
        pendingWrap = pWrap
        if (lastCp >= 0) lastPrinted = lastCp
        return i
    }

    /**
     * Prints [codePoint], after the character set. With [insert], it first inserts the cells it
     * takes, shifting the rest of the line (IRM).
     */
    private fun printMapped(codePoint: Int, insert: Boolean) {
        if (isRegionalIndicator(codePoint) && pairRegionalIndicator(codePoint)) return
        val width = CharWidth.ofUnchecked(codePoint, ambiguousWidth)
        if (width == 0) {
            combine(codePoint)
            return
        }
        // A wide character does not fit on a screen of one column; it is dropped before a pending
        // wrap would scroll for it.
        if (width == 2 && columns < 2) return
        if (pendingWrap && autowrap) wrap()
        if (width == 2 && cursorX == columns - 1) {
            if (!autowrap) return
            screen[cursorY].erase(cursorX, columns, style.erased())
            wrap()
        }
        val line = screen[cursorY]
        if (insert) line.insertBlanks(cursorX, width, style.erased())
        // A placeholder of an image keeps the underline color without an underline: it is the
        // placement id (docs/decisions/0080).
        val underlineColor =
            if (codePoint == Placeholders.CODE_POINT) rendition.underlineColor.bits
            else rendition.cellUnderlineColor
        line.set(cursorX, codePoint, width, style, activeLink, underlineColor)
        advanceCursor(width)
    }

    /**
     * Moves the cursor past [cells] just written, stopping at the last column, where the next
     * character wraps first if autowrap is on ([pendingWrap]).
     */
    private fun advanceCursor(cells: Int) {
        val next = cursorX + cells
        if (next >= columns) {
            cursorX = columns - 1
            pendingWrap = true
        } else {
            cursorX = next
        }
    }

    /**
     * REP. In insert mode, each character would shift the rest of the line, so a few bytes would
     * shift lines count times; instead, the cells for the characters that fit on the cursor's row
     * are inserted at once, with the same result.
     */
    private fun repeatLastPrinted(count: Int) {
        val mapped = if (lastPrinted < 0x7F) charsets.map(lastPrinted) else lastPrinted
        val width = CharWidth.ofUnchecked(mapped, ambiguousWidth)
        // As printMapped drops it, without wrapping first.
        if (width == 2 && columns < 2) return
        if (!insertMode || width == 0) {
            repeat(count) { print(lastPrinted) }
            return
        }
        var left = count
        while (left > 0) {
            if (pendingWrap && autowrap) wrap()
            val run = minOf(left, (columns - cursorX) / width)
            if (run == 0) {
                if (!autowrap) return
                // A wide character at the last column, which print wraps.
                print(lastPrinted)
                left--
                continue
            }
            screen[cursorY].insertBlanks(cursorX, run * width, style.erased())
            repeat(run) { printMapped(mapped, insert = false) }
            left -= run
        }
    }

    /**
     * Joins [codePoint] to an unpaired regional indicator just before the cursor, making a flag
     * that occupies the two cells the pair takes anyway (docs/decisions/0079). Returns false if
     * there is no such indicator.
     */
    private fun pairRegionalIndicator(codePoint: Int): Boolean {
        if (pendingWrap || insertMode || cursorX == 0) return false
        val column = cursorX - 1
        val line = screen[cursorY]
        val previous = line.textAt(column) ?: return false
        if (
            previous.codePointCount(0, previous.length) != 1 ||
                !isRegionalIndicator(previous.codePointAt(0))
        )
            return false
        if (line.isWideHead(column) || line.linkAt(column) != activeLink) return false
        line.makeWide(column, codePoint)
        advanceCursor(1)
        return true
    }

    private fun isRegionalIndicator(codePoint: Int) = codePoint in 0x1F1E6..0x1F1FF

    private fun combine(codePoint: Int) {
        var column = if (pendingWrap) cursorX else cursorX - 1
        if (column < 0) return
        val line = screen[cursorY]
        if (line.codes[column] == Line.WIDE_TAIL) column--
        if (column >= 0) line.combine(column, codePoint)
    }

    /** Moves to the start of the next line, marking the current line as wrapped. */
    private fun wrap() {
        screen[cursorY].isWrapped = true
        cursorX = 0
        index()
    }

    // --- C0 controls ---

    override fun execute(control: Int) {
        when (control) {
            BEL -> listener.onEvent(TerminalEvent.Bell)
            BS ->
                if (cursorX > 0) {
                    cursorX--
                    pendingWrap = false
                }
            HT -> forwardTab(1)
            LF,
            VT,
            FF -> {
                index()
                if (modes.newLine) cursorX = 0
            }
            CR -> {
                cursorX = 0
                pendingWrap = false
            }
            SO -> charsets = charsets.withShiftOut(true)
            SI -> charsets = charsets.withShiftOut(false)
        }
    }

    /**
     * IND: moves down, scrolling the region up at the bottom margin. Either way, the cursor goes on
     * to the next line, which continues its line if [wrap] marked it.
     */
    private fun index() {
        pendingWrap = false
        if (cursorY == scrollBottom) {
            if (!screen[cursorY].isWrapped) lineChanges++
            screen.scrollUp(scrollTop, scrollBottom, 1, style, saveToScrollback = true)
        } else if (cursorY < rows - 1) {
            if (!screen[cursorY].isWrapped) lineChanges++
            cursorY++
        }
    }

    /** RI: moves up, scrolling the region down at the top margin. */
    private fun reverseIndex() {
        pendingWrap = false
        if (cursorY == scrollTop) {
            // The cursor is on the new blank line.
            lineChanges++
            screen.scrollDown(scrollTop, scrollBottom, 1, style)
        } else if (cursorY > 0) {
            if (!screen[cursorY - 1].isWrapped) lineChanges++
            cursorY--
        }
    }

    // The tab movements stop at the margin, so that the count (up to 65535) does no work beyond it.

    private fun forwardTab(count: Int) {
        var x = cursorX
        var remaining = count
        while (remaining > 0 && x < columns - 1) {
            x++
            while (x < columns - 1 && !tabStops[x]) x++
            remaining--
        }
        cursorX = minOf(x, columns - 1)
    }

    private fun backwardTab(count: Int) {
        var x = cursorX
        var remaining = count
        while (remaining > 0 && x > 0) {
            x--
            while (x > 0 && !tabStops[x]) x--
            remaining--
        }
        cursorX = maxOf(x, 0)
        pendingWrap = false
    }

    // --- Escape sequences ---

    override fun escDispatch(intermediates: Int, final: Int) {
        when (intermediates) {
            0 ->
                when (final.toChar()) {
                    '7' -> saveCursor()
                    '8' -> restoreCursor()
                    'D' -> index()
                    'E' -> {
                        index()
                        cursorX = 0
                    }
                    'H' -> tabStops[cursorX] = true
                    'M' -> reverseIndex()
                    'c' -> reset()
                    // DECID: an obsolete form of DA1.
                    'Z' -> reply(TerminalQuery.PrimaryDeviceAttributes)
                    '=' ->
                        if (!modes.applicationKeypad) modes = modes.copy(applicationKeypad = true)
                    '>' ->
                        if (modes.applicationKeypad) modes = modes.copy(applicationKeypad = false)
                }
            '#'.code -> if (final == '8'.code) screenAlignment()
            '('.code,
            ')'.code,
            '*'.code,
            '+'.code -> {
                val set = CharacterSet.forFinal(final)
                if (set != null) charsets = charsets.designate(intermediates - '('.code, set)
            }
        }
    }

    /** DECALN: fills the screen with 'E' and resets the margins. */
    private fun screenAlignment() {
        scrollTop = 0
        scrollBottom = rows - 1
        for (row in 0 until rows) {
            val line = screen[row]
            line.clear(CellStyle.Default)
            for (column in 0 until columns) line.set(column, 'E'.code, 1, CellStyle.Default)
        }
        moveTo(0, 0)
    }

    // --- Control sequences ---

    override fun csiDispatch(params: Params, prefix: Int, intermediates: Int, final: Int) {
        when (prefix) {
            0 ->
                when (intermediates) {
                    0 -> csiDispatch(params, final.toChar())
                    '!'.code -> if (final == 'p'.code) softReset()
                    ' '.code -> if (final == 'q'.code) setCursorStyle(params[0])
                    '$'.code -> if (final == 'p'.code) reportMode(params[0], isDecPrivate = false)
                }
            '?'.code ->
                if (intermediates == '$'.code) {
                    if (final == 'p'.code) reportMode(params[0], isDecPrivate = true)
                } else if (intermediates == 0) {
                    when (final.toChar()) {
                        'h' -> for (i in 0 until params.size) setDecMode(params[i], true)
                        'l' -> for (i in 0 until params.size) setDecMode(params[i], false)
                        'J' -> eraseInDisplay(params[0])
                        'K' -> eraseInLine(params[0])
                        'n' -> if (params[0] == 6) reportCursorPosition(isDecPrivate = true)
                        'u' -> reportKeyboardFlags()
                    }
                }
            '>'.code ->
                if (intermediates == 0) {
                    when (final.toChar()) {
                        'c' -> if (params[0] == 0) reply(TerminalQuery.SecondaryDeviceAttributes)
                        'q' -> if (params[0] == 0) reply(TerminalQuery.TerminalVersion)
                        'u' -> changeKeyboardFlags { it.push(params[0]) }
                    }
                }
            '='.code ->
                if (intermediates == 0 && final == 'u'.code) {
                    // An omitted mode is 1, and 0 is a mode that changes nothing, as in kitty.
                    val mode = if (params.size < 2) 1 else params[1]
                    changeKeyboardFlags { it.set(params[0], mode) }
                }
            '<'.code ->
                if (intermediates == 0 && final == 'u'.code) {
                    // An omitted count is 1, and 0 pops nothing, as in kitty.
                    val count = if (params.size == 0) 1 else params[0]
                    changeKeyboardFlags { it.pop(count) }
                }
        }
    }

    private fun csiDispatch(params: Params, final: Char) {
        val n = params.getOrDefault(0, 1)
        when (final) {
            '@' -> {
                pendingWrap = false
                screen[cursorY].insertBlanks(cursorX, n, style.erased())
            }
            'A' -> cursorUp(n)
            'B',
            'e' -> cursorDown(n)
            'C',
            'a' -> moveTo(cursorX + n, cursorY)
            'D' -> moveTo(cursorX - n, cursorY)
            'E' -> {
                cursorDown(n)
                cursorX = 0
            }
            'F' -> {
                cursorUp(n)
                cursorX = 0
            }
            'G',
            '`' -> moveTo(n - 1, cursorY)
            'H',
            'f' -> cursorPosition(params.getOrDefault(0, 1), params.getOrDefault(1, 1))
            'I' -> forwardTab(n)
            'J' -> eraseInDisplay(params[0])
            'K' -> eraseInLine(params[0])
            'L' -> insertLines(n)
            'M' -> deleteLines(n)
            'P' -> {
                pendingWrap = false
                screen[cursorY].deleteChars(cursorX, n, style.erased())
            }
            'S' -> {
                scrolledOverTheCursor()
                screen.scrollUp(scrollTop, scrollBottom, n, style, saveToScrollback = true)
            }
            // With more parameters, CSI T is mouse highlight tracking, which is not supported.
            'T' ->
                if (params.size <= 1) {
                    scrolledOverTheCursor()
                    screen.scrollDown(scrollTop, scrollBottom, n, style)
                }
            'X' -> {
                pendingWrap = false
                screen[cursorY].erase(cursorX, cursorX + n, style.erased())
            }
            'Z' -> backwardTab(n)
            // Repeating more than a screenful only scrolls, so the count is bounded to keep a few
            // bytes from costing unbounded work (docs/decisions/0081).
            'b' -> if (lastPrinted >= 0) repeatLastPrinted(minOf(n, columns * rows))
            'c' -> if (params[0] == 0) reply(TerminalQuery.PrimaryDeviceAttributes)
            'd' -> cursorPosition(n, cursorX + 1)
            'g' ->
                when (params[0]) {
                    0 -> tabStops[cursorX] = false
                    3 -> tabStops.fill(false)
                }
            'h' -> for (i in 0 until params.size) setAnsiMode(params[i], true)
            'l' -> for (i in 0 until params.size) setAnsiMode(params[i], false)
            'm' -> rendition.apply(params)
            'n' ->
                when (params[0]) {
                    5 -> reply(TerminalQuery.OperatingStatus)
                    6 -> reportCursorPosition(isDecPrivate = false)
                }
            'r' -> setScrollingRegion(params.getOrDefault(0, 1), params.getOrDefault(1, rows))
            's' -> saveCursor()
            't' ->
                when (params[0]) {
                    // XTWINOPS 14;2 asks for the window, which here is the text area too.
                    14 -> if (params[1] == 0 || params[1] == 2) reportPixelSize(cell = false)
                    16 -> reportPixelSize(cell = true)
                    18 -> reply(TerminalQuery.TextAreaSize(rows, columns))
                    22,
                    23 -> saveOrRestoreTitle(params)
                }
            'u' -> restoreCursor()
        }
    }

    /**
     * XTWINOPS 22 saves the window title and 23 restores it, for 0 (the title and the icon name)
     * and 2 (the title). vtfx has no icon name, so 1 (the icon name alone) does nothing, as in VTE;
     * xterm saves the icon name in its own entry (docs/decisions/0079). xterm's third parameter, an
     * index into the stack, is not supported: the sequence is ignored.
     */
    private fun saveOrRestoreTitle(params: Params) {
        if (params.size > 2 || (params[1] != 0 && params[1] != 2)) return
        if (params[0] == 22) {
            savedTitles.push(title)
        } else {
            savedTitles.pop()?.let { setTitle(it) }
        }
    }

    /**
     * The title in [data] from [start], without control and reordering characters, cut to
     * [MAX_TITLE_LENGTH] (docs/decisions/0081).
     */
    private fun cleanTitle(data: CharSequence, start: Int): String {
        val title = StringBuilder(minOf(data.length - start, MAX_TITLE_LENGTH))
        var i = start
        while (i < data.length) {
            val codePoint = Character.codePointAt(data, i)
            val length = Character.charCount(codePoint)
            if (!isRemovedFromTitle(codePoint)) {
                if (title.length + length > MAX_TITLE_LENGTH) break
                title.appendCodePoint(codePoint)
            }
            i += length
        }
        return title.toString()
    }

    /**
     * C0 and C1 controls, DEL, the line and paragraph separators, and the bidirectional formatting
     * characters.
     */
    private fun isRemovedFromTitle(codePoint: Int): Boolean =
        codePoint < 0x20 ||
            codePoint in 0x7F..0x9F ||
            codePoint == 0x061C ||
            codePoint == 0x200E ||
            codePoint == 0x200F ||
            codePoint in 0x2028..0x202E ||
            codePoint in 0x2066..0x2069

    private fun setTitle(newTitle: String) {
        title = newTitle
        listener.onEvent(TerminalEvent.TitleChanged(newTitle))
    }

    private fun reply(query: TerminalQuery) {
        listener.onEvent(TerminalEvent.ReplyRequested(query))
    }

    /**
     * XTWINOPS 14 and 16: the size of the text area or of a cell in pixels, which programs that
     * show images need. Not answered until the display gives the size of a cell
     * (docs/decisions/0080).
     */
    private fun reportPixelSize(cell: Boolean) {
        if (!graphics.isCellSizeKnown) return
        val width = graphics.cellWidth
        val height = graphics.cellHeight
        reply(
            if (cell) TerminalQuery.CellPixelSize(height, width)
            else TerminalQuery.TextAreaPixelSize(height * rows, width * columns)
        )
    }

    /**
     * DECSCUSR: 1 is a blinking block, then steady block, underline, and bar in pairs. 0 returns to
     * the app's default, as in VTE and Windows Terminal; xterm documents 0 as a blinking block
     * (docs/decisions/0079).
     */
    private fun setCursorStyle(ps: Int) {
        if (ps == 0) {
            hostCursorShape = null
            hostCursorBlinking = null
            if (
                modes.cursorShape != defaultCursorStyle.shape ||
                    modes.cursorBlinking != defaultCursorStyle.blinking
            ) {
                modes =
                    modes.copy(
                        cursorShape = defaultCursorStyle.shape,
                        cursorBlinking = defaultCursorStyle.blinking,
                    )
            }
            return
        }
        val shape =
            when (ps) {
                1,
                2 -> CursorShape.Block
                3,
                4 -> CursorShape.Underline
                5,
                6 -> CursorShape.Bar
                else -> return
            }
        val blinking = ps % 2 == 1
        hostCursorShape = shape
        hostCursorBlinking = blinking
        if (modes.cursorShape != shape || modes.cursorBlinking != blinking) {
            modes = modes.copy(cursorShape = shape, cursorBlinking = blinking)
        }
    }

    /**
     * Sets the app's color scheme, used where the host has not set colors. Returns whether the
     * scheme changed.
     */
    fun setDefaultColors(colors: TerminalColorScheme): Boolean {
        if (defaultColors == colors) return false
        defaultColors = colors
        return true
    }

    /**
     * Sets the app's default cursor style, applied to whichever of shape and blinking the host has
     * not set. Returns whether the app's default changed.
     */
    fun setDefaultCursorStyle(style: CursorStyle): Boolean {
        if (defaultCursorStyle == style) return false
        defaultCursorStyle = style
        val effectiveShape = hostCursorShape ?: style.shape
        val effectiveBlinking = hostCursorBlinking ?: style.blinking
        if (modes.cursorShape != effectiveShape || modes.cursorBlinking != effectiveBlinking) {
            modes = modes.copy(cursorShape = effectiveShape, cursorBlinking = effectiveBlinking)
        }
        return true
    }

    /**
     * DECRQM. The modes that vtfx implements report their state. Modes that vtfx recognizes but
     * keeps off report reset, or permanently reset, as xterm does (docs/decisions/0079).
     */
    private fun reportMode(mode: Int, isDecPrivate: Boolean) {
        val state =
            if (isDecPrivate) {
                when (mode) {
                    1 -> modeState(modes.applicationCursorKeys)
                    66 -> modeState(modes.applicationKeypad)
                    5 -> modeState(modes.reverseVideo)
                    6 -> modeState(originMode)
                    7 -> modeState(autowrap)
                    9 -> modeState(modes.mouseTracking == MouseTracking.X10)
                    12 -> modeState(modes.cursorBlinking)
                    25 -> modeState(modes.cursorVisible)
                    47,
                    1047,
                    1049 -> modeState(isAlternateScreen)
                    1000 -> modeState(modes.mouseTracking == MouseTracking.Normal)
                    1002 -> modeState(modes.mouseTracking == MouseTracking.ButtonEvent)
                    1003 -> modeState(modes.mouseTracking == MouseTracking.AnyEvent)
                    1004 -> modeState(modes.focusEvents)
                    1005 -> modeState(modes.mouseEncoding == MouseEncoding.Utf8)
                    1006 -> modeState(modes.mouseEncoding == MouseEncoding.Sgr)
                    1007 -> modeState(modes.alternateScroll)
                    1015 -> modeState(modes.mouseEncoding == MouseEncoding.Urxvt)
                    2004 -> modeState(modes.bracketedPaste)
                    2026 -> modeState(modes.synchronizedOutput)
                    // DEC modes that vtfx recognizes but never sets (docs/decisions/0079): DECCOLM,
                    // DECSCLM, DECPFF, DECPEX, DECHEBM, DECNRCM, DECBKM, DECLRMM.
                    3,
                    4,
                    18,
                    19,
                    35,
                    42,
                    67,
                    69 -> ModeState.Reset
                    60 -> ModeState.PermanentlyReset // DECHCCM
                    else -> ModeState.NotRecognized
                }
            } else {
                when (mode) {
                    4 -> modeState(insertMode)
                    20 -> modeState(modes.newLine)
                    // ANSI modes that vtfx recognizes but never sets, with their state as in xterm.
                    1,
                    5,
                    7,
                    10,
                    11,
                    13,
                    14,
                    15,
                    16,
                    17,
                    18,
                    19 -> ModeState.PermanentlyReset
                    2 -> ModeState.Reset // KAM
                    12 -> ModeState.Reset // SRM
                    else -> ModeState.NotRecognized
                }
            }
        reply(TerminalQuery.ModeStatus(mode, isDecPrivate, state))
    }

    private fun modeState(set: Boolean): ModeState = if (set) ModeState.Set else ModeState.Reset

    // --- The kitty keyboard protocol (docs/decisions/0083) ---

    /** Applies [change] to the stack of keyboard flags of the screen displayed. */
    private fun changeKeyboardFlags(change: (KeyboardFlagStack) -> KeyboardFlagStack) {
        if (isAlternateScreen) {
            alternateKeyboardFlags = change(alternateKeyboardFlags)
        } else {
            mainKeyboardFlags = change(mainKeyboardFlags)
        }
        applyKeyboardFlags()
    }

    /** Puts the keyboard flags of the screen displayed into [modes]. */
    private fun applyKeyboardFlags() {
        val flags = (if (isAlternateScreen) alternateKeyboardFlags else mainKeyboardFlags).flags
        val disambiguate = flags and KeyboardFlagStack.DISAMBIGUATE_ESCAPE_CODES != 0
        val reportAlternate = flags and KeyboardFlagStack.REPORT_ALTERNATE_KEYS != 0
        if (
            modes.disambiguateEscapeCodes != disambiguate ||
                modes.reportAlternateKeys != reportAlternate
        ) {
            modes =
                modes.copy(
                    disambiguateEscapeCodes = disambiguate,
                    reportAlternateKeys = reportAlternate,
                )
        }
    }

    private fun reportKeyboardFlags() {
        reply(TerminalQuery.KeyboardFlags(modes.disambiguateEscapeCodes, modes.reportAlternateKeys))
    }

    private fun cursorUp(n: Int) {
        val limit = if (cursorY >= scrollTop) scrollTop else 0
        moveTo(cursorX, maxOf(cursorY - n, limit))
    }

    private fun cursorDown(n: Int) {
        val limit = if (cursorY <= scrollBottom) scrollBottom else rows - 1
        moveTo(cursorX, minOf(cursorY + n, limit))
    }

    /** CUP: [row] and [column] are 1-based and relative to the top margin in origin mode. */
    private fun cursorPosition(row: Int, column: Int) {
        if (originMode) {
            moveTo(column - 1, (scrollTop + row - 1).coerceIn(scrollTop, scrollBottom))
        } else {
            moveTo(column - 1, row - 1)
        }
    }

    /** Moves the cursor, clamped to the screen, and cancels a pending wrap. */
    private fun moveTo(x: Int, y: Int) {
        val row = y.coerceIn(0, rows - 1)
        if (!isSameLogicalLine(cursorY, row)) lineChanges++
        cursorX = x.coerceIn(0, columns - 1)
        cursorY = row
        pendingWrap = false
    }

    /** Whether autowrap joined the rows from [a] to [b] into one line. */
    private fun isSameLogicalLine(a: Int, b: Int): Boolean {
        for (row in minOf(a, b) until maxOf(a, b)) {
            if (!screen[row].isWrapped) return false
        }
        return true
    }

    private fun eraseInDisplay(mode: Int) {
        val erased = style.erased()
        when (mode) {
            0 -> {
                pendingWrap = false
                screen[cursorY].erase(cursorX, columns, erased)
                for (row in cursorY + 1 until rows) screen[row].clear(erased)
            }
            1 -> {
                pendingWrap = false
                for (row in 0 until cursorY) screen[row].clear(erased)
                screen[cursorY].erase(0, cursorX + 1, erased)
            }
            2 -> {
                pendingWrap = false
                // Clearing the screen clears its images too, so that `clear` works, as the
                // protocol says (docs/decisions/0080).
                graphics.deleteVisible(layer, rows)
                screen.eraseAll(style)
            }
            3 -> scrollback.clear()
        }
    }

    private fun eraseInLine(mode: Int) {
        val erased = style.erased()
        val line = screen[cursorY]
        when (mode) {
            0 -> {
                pendingWrap = false
                line.erase(cursorX, columns, erased)
            }
            1 -> {
                pendingWrap = false
                line.erase(0, cursorX + 1, erased)
            }
            2 -> {
                pendingWrap = false
                line.erase(0, columns, erased)
            }
        }
    }

    /**
     * Counts a line change for SU or SD, which scroll the region: another line comes to the
     * cursor's row if the region has it.
     */
    private fun scrolledOverTheCursor() {
        if (cursorY in scrollTop..scrollBottom) lineChanges++
    }

    private fun insertLines(n: Int) {
        if (cursorY !in scrollTop..scrollBottom) return
        // The cursor's row gets a new blank line.
        lineChanges++
        screen.scrollDown(cursorY, scrollBottom, n, style)
        moveTo(0, cursorY)
    }

    private fun deleteLines(n: Int) {
        if (cursorY !in scrollTop..scrollBottom) return
        // The cursor's row gets the line below, or a blank one.
        lineChanges++
        screen.scrollUp(cursorY, scrollBottom, n, style, saveToScrollback = false)
        moveTo(0, cursorY)
    }

    /** DECSTBM: [top] and [bottom] are 1-based. An invalid region is ignored. */
    private fun setScrollingRegion(top: Int, bottom: Int) {
        val clampedBottom = minOf(bottom, rows)
        if (top >= clampedBottom) return
        scrollTop = top - 1
        scrollBottom = clampedBottom - 1
        cursorPosition(1, 1)
    }

    private fun reportCursorPosition(isDecPrivate: Boolean) {
        val row = if (originMode) cursorY - scrollTop + 1 else cursorY + 1
        reply(TerminalQuery.CursorPosition(row, cursorX + 1, isDecPrivate))
    }

    private fun setAnsiMode(mode: Int, enabled: Boolean) {
        when (mode) {
            4 -> insertMode = enabled
            20 -> if (modes.newLine != enabled) modes = modes.copy(newLine = enabled)
        }
    }

    private fun setDecMode(mode: Int, enabled: Boolean) {
        when (mode) {
            1 ->
                if (modes.applicationCursorKeys != enabled) {
                    modes = modes.copy(applicationCursorKeys = enabled)
                }
            5 -> if (modes.reverseVideo != enabled) modes = modes.copy(reverseVideo = enabled)
            6 -> {
                originMode = enabled
                cursorPosition(1, 1)
            }
            7 -> {
                // As in xterm, a character written at the last column while autowrap was off is
                // overwritten by the next one, rather than wrapped, after autowrap is set again.
                if (enabled && !autowrap) pendingWrap = false
                autowrap = enabled
            }
            9 -> setMouseTracking(MouseTracking.X10, enabled)
            12 -> {
                hostCursorBlinking = enabled
                if (modes.cursorBlinking != enabled) modes = modes.copy(cursorBlinking = enabled)
            }
            25 -> if (modes.cursorVisible != enabled) modes = modes.copy(cursorVisible = enabled)
            47 -> switchScreen(enabled, clearAlternate = false)
            66 ->
                if (modes.applicationKeypad != enabled) {
                    modes = modes.copy(applicationKeypad = enabled)
                }
            1000 -> setMouseTracking(MouseTracking.Normal, enabled)
            1002 -> setMouseTracking(MouseTracking.ButtonEvent, enabled)
            1003 -> setMouseTracking(MouseTracking.AnyEvent, enabled)
            1004 -> if (modes.focusEvents != enabled) modes = modes.copy(focusEvents = enabled)
            1005 -> setMouseEncoding(MouseEncoding.Utf8, enabled)
            1006 -> setMouseEncoding(MouseEncoding.Sgr, enabled)
            1007 ->
                if (modes.alternateScroll != enabled) {
                    modes = modes.copy(alternateScroll = enabled)
                }
            1015 -> setMouseEncoding(MouseEncoding.Urxvt, enabled)
            1047 -> {
                if (!enabled && isAlternateScreen) alternateScreen.eraseAll(style)
                switchScreen(enabled, clearAlternate = false)
            }
            1048 -> if (enabled) saveCursor() else restoreCursor()
            1049 ->
                if (enabled) {
                    saveCursor()
                    switchScreen(true, clearAlternate = true)
                } else {
                    switchScreen(false, clearAlternate = false)
                    restoreCursor()
                }
            2004 ->
                if (modes.bracketedPaste != enabled) modes = modes.copy(bracketedPaste = enabled)
            2026 ->
                if (modes.synchronizedOutput != enabled) {
                    modes = modes.copy(synchronizedOutput = enabled)
                }
        }
    }

    private fun setMouseTracking(tracking: MouseTracking, enabled: Boolean) {
        if (enabled) {
            if (modes.mouseTracking != tracking) modes = modes.copy(mouseTracking = tracking)
        } else if (modes.mouseTracking == tracking) {
            modes = modes.copy(mouseTracking = MouseTracking.None)
        }
    }

    private fun setMouseEncoding(encoding: MouseEncoding, enabled: Boolean) {
        if (enabled) {
            if (modes.mouseEncoding != encoding) modes = modes.copy(mouseEncoding = encoding)
        } else if (modes.mouseEncoding == encoding) {
            modes = modes.copy(mouseEncoding = MouseEncoding.Default)
        }
    }

    private fun switchScreen(alternate: Boolean, clearAlternate: Boolean) {
        if (alternate == isAlternateScreen) return
        // The cursor is now on a line of the other screen.
        lineChanges++
        // The images of the alternate screen go when it is left (docs/decisions/0080).
        if (!alternate) alternateLayer.clear()
        screen = if (alternate) alternateScreen else mainScreen
        if (alternate && clearAlternate) alternateScreen.eraseAll(CellStyle.Default)
        // Each screen has its own keyboard flags, as the kitty keyboard protocol requires.
        applyKeyboardFlags()
    }

    /**
     * Moves the cursor after an image placed at it, as kitty does: to the column after the image,
     * on its last row, wrapping to the next row at the right edge and scrolling at the bottom
     * margin (docs/decisions/0080).
     */
    private fun moveCursorAfterImage(columnsSpanned: Int, rowsSpanned: Int) {
        var x = cursorX + columnsSpanned
        var y = cursorY + rowsSpanned - 1
        if (x >= columns) {
            x = 0
            y++
        }
        if (cursorY in scrollTop..scrollBottom && y > scrollBottom) {
            // Every row past the bottom margin scrolls, as in kitty, also when the image is taller
            // than the region, so that its last row ends on the margin. A scroll takes at most the
            // region, so a taller image scrolls a region at a time; the rows of a placement are at
            // most TerminalLimits.MAX_DIMENSION, which bounds the work.
            val height = scrollBottom - scrollTop + 1
            var left = y - scrollBottom
            while (left > 0) {
                val count = minOf(left, height)
                screen.scrollUp(scrollTop, scrollBottom, count, style, saveToScrollback = true)
                left -= count
            }
            y = scrollBottom
            lineChanges++
        }
        moveTo(x, y)
    }

    // --- Saving the cursor ---

    private data class SavedCursor(
        val x: Int,
        val y: Int,
        val style: CellStyle,
        val underlineColor: TerminalColor,
        val pendingWrap: Boolean,
        val originMode: Boolean,
        val charsets: CharsetState,
    ) {
        companion object {
            val Default =
                SavedCursor(
                    x = 0,
                    y = 0,
                    style = CellStyle.Default,
                    underlineColor = TerminalColor.Default,
                    pendingWrap = false,
                    originMode = false,
                    charsets = CharsetState.Default,
                )
        }
    }

    /** DECSC. Each screen has its own saved cursor, as in xterm. */
    private fun saveCursor() {
        val saved =
            SavedCursor(
                cursorX,
                cursorY,
                rendition.style,
                rendition.underlineColor,
                pendingWrap,
                originMode,
                charsets,
            )
        if (isAlternateScreen) alternateSavedCursor = saved else mainSavedCursor = saved
    }

    /**
     * DECRC. Without a saved cursor, restores the defaults. In origin mode, the cursor is kept
     * inside the margins, which may have changed since it was saved, as xterm does.
     */
    private fun restoreCursor() {
        val saved = if (isAlternateScreen) alternateSavedCursor else mainSavedCursor
        moveTo(
            saved.x,
            if (saved.originMode) saved.y.coerceIn(scrollTop, scrollBottom) else saved.y,
        )
        rendition.set(saved.style, saved.underlineColor)
        originMode = saved.originMode
        charsets = saved.charsets
        // A pending wrap holds only at the last column, which a resize since DECSC may have moved.
        pendingWrap = saved.pendingWrap && autowrap && cursorX == columns - 1
    }

    // --- Strings ---

    override fun oscDispatch(data: CharSequence) {
        val separator = data.indexOf(';')
        if (separator < 0) {
            // The resets of colors are the only commands that take no arguments.
            when (data.toString()) {
                "104" -> resetPalette("")
                "110" -> resetColor(ColorTarget.Foreground)
                "111" -> resetColor(ColorTarget.Background)
                "112" -> resetColor(ColorTarget.Cursor)
            }
            return
        }
        when (data.substring(0, separator)) {
            "0",
            "2" -> setTitle(cleanTitle(data, separator + 1))
            "4" -> paletteColors(data.substring(separator + 1))
            "8" -> hyperlink(data.substring(separator + 1))
            "10" -> dynamicColors(data.substring(separator + 1), first = 0)
            "11" -> dynamicColors(data.substring(separator + 1), first = 1)
            "12" -> dynamicColors(data.substring(separator + 1), first = 2)
            "52" -> clipboard(data.substring(separator + 1))
            "104" -> resetPalette(data.substring(separator + 1))
            // As in xterm, the arguments of these are ignored.
            "110" -> resetColor(ColorTarget.Foreground)
            "111" -> resetColor(ColorTarget.Background)
            "112" -> resetColor(ColorTarget.Cursor)
            "133" -> shellIntegration(data.substring(separator + 1))
            "7501" -> programStatus(data.substring(separator + 1))
        }
    }

    /**
     * OSC 133: only `A`, the start of a shell prompt, matters here, which ends what programs were
     * doing (OSC 7501). It may have options after a `;`.
     */
    private fun shellIntegration(arguments: String) {
        if (arguments.substringBefore(';') == "A") programStatusTable?.promptStarted()
    }

    /** OSC 7501: the Program Status Protocol (docs/decisions/0116). */
    private fun programStatus(arguments: String) {
        val table = programStatusTable ?: return
        if (arguments == "?") {
            reply(TerminalQuery.ProgramStatusSupport)
            return
        }
        ProgramStatusReport.parse(arguments)?.let { table.handle(it) }
    }

    /**
     * OSC 10, 11, 12: colors or "?", separated by ";", for the dynamic colors from [first] of
     * foreground, background, and cursor on, as in xterm; an empty field skips a color. Those after
     * the cursor's (OSC 13 to 19 in xterm) are ignored, and so are colors that do not parse.
     */
    private fun dynamicColors(arguments: String, first: Int) {
        val fields = arguments.split(';')
        editHostColors { colors ->
            for ((i, field) in fields.withIndex()) {
                val target = DYNAMIC_COLORS.getOrNull(first + i) ?: break
                colorField(colors, target, field)
            }
        }
    }

    /**
     * OSC 4: pairs of an index from 0 to 255 and a color or "?". A pair with another index, or with
     * a color that does not parse, is skipped, and so is an index without a color at the end.
     */
    private fun paletteColors(arguments: String) {
        val parts = arguments.split(';')
        editHostColors { colors ->
            for (i in 0 until parts.size - 1 step 2) {
                val index = parts[i].toIntOrNull() ?: continue
                if (index in 0..255) colorField(colors, ColorTarget.Palette(index), parts[i + 1])
            }
        }
    }

    /** Sets [target] to the color of [field], or replies with it if [field] is "?". */
    private fun colorField(colors: HostColors.Editor, target: ColorTarget, field: String) {
        if (field == "?") {
            // With the colors set before the query in the same OSC, falling back to the app's
            // color scheme, as xterm replies.
            val rgb = colors.rgb(target) ?: defaultColors.rgb(target)
            reply(TerminalQuery.Color(target, rgb))
            return
        }
        val rgb = HostColors.parse(field)
        if (rgb != null) colors.set(target, rgb)
    }

    /**
     * OSC 104: returns the indexed colors listed, separated by ";", to the app's color scheme, or
     * all of them without a list. As in xterm, the list ends at the first item that is not a
     * number, and indexes beyond 255 are ignored.
     */
    private fun resetPalette(arguments: String) {
        editHostColors { colors ->
            if (arguments.isEmpty()) {
                colors.resetPalette()
            } else {
                for (item in arguments.split(';')) {
                    val index = item.toIntOrNull()?.takeIf { it >= 0 } ?: break
                    if (index <= 255) colors.reset(ColorTarget.Palette(index))
                }
            }
        }
    }

    /** OSC 110, 111, 112: returns [target] to the app's color scheme. */
    private fun resetColor(target: ColorTarget) {
        editHostColors { it.reset(target) }
    }

    private fun editHostColors(edit: (HostColors.Editor) -> Unit) {
        hostColors = hostColors.edit(edit)
    }

    /** OSC 8: `params ; URI`. An empty URI ends the link. */
    private fun hyperlink(arguments: String) {
        val separator = arguments.indexOf(';')
        if (separator < 0) return
        val uri = arguments.substring(separator + 1)
        if (uri.isEmpty() || uri.length > MAX_URI_LENGTH) {
            activeLink = 0
            return
        }
        val id =
            arguments
                .substring(0, separator)
                .split(':')
                .firstOrNull { it.startsWith("id=") }
                ?.removePrefix("id=")
                ?.takeIf { it.isNotEmpty() }
        // The table keeps the id with the link, so it is bounded like the URI.
        if (id != null && id.length > MAX_LINK_ID_LENGTH) {
            activeLink = 0
            return
        }
        activeLink = hyperlinks.intern(Hyperlink(uri, id)) { linksInUse() }
    }

    private fun linksInUse(): Set<Int> {
        val used = HashSet<Int>()
        val collect = { line: Line ->
            if (line.hasLinks()) for (column in 0 until line.columns) used += line.linkAt(column)
        }
        mainScreen.forEachLine(collect)
        alternateScreen.forEachLine(collect)
        scrollback.forEachLink { used += it }
        return used
    }

    /** Returns the hyperlink with [id], or null. */
    fun hyperlink(id: Int): Hyperlink? = hyperlinks[id]

    /**
     * OSC 52: `Pc ; Pd`, where Pd is base64 text, or `?` to read. Malformed requests are ignored.
     */
    private fun clipboard(arguments: String) {
        val separator = arguments.indexOf(';')
        if (separator < 0) return
        val selection = arguments.substring(0, separator).ifEmpty { "s0" }
        if (selection.any { it !in TerminalEvent.CLIPBOARD_SELECTION_CHARACTERS }) return
        val data = arguments.substring(separator + 1)
        if (data == "?") {
            listener.onEvent(TerminalEvent.ClipboardReadRequested(selection))
            return
        }
        val text =
            try {
                String(Base64.getDecoder().decode(data), Charsets.UTF_8)
            } catch (_: IllegalArgumentException) {
                // xterm clears the selection when the data is not base64. Ignoring is safer.
                return
            }
        listener.onEvent(TerminalEvent.ClipboardWriteRequested(selection, text))
    }

    override fun dcsDispatch(
        params: Params,
        prefix: Int,
        intermediates: Int,
        final: Int,
        data: CharSequence,
    ) {
        if (prefix == 0 && intermediates == '$'.code && final == 'q'.code)
            requestStatusString(data.toString())
    }

    /** APC: kitty graphics commands start with `G`; other APC strings are ignored. */
    override fun apcDispatch(data: CharSequence) {
        if (data.isNotEmpty() && data[0] == 'G') graphics.handle(data, graphicsScreen)
    }

    /** DECRQSS. The reply carries the setting's values from the state, never the request. */
    private fun requestStatusString(setting: String) {
        reply(
            when (setting) {
                "m" -> TerminalQuery.SgrStatus(style, rendition.underlineColor)
                "r" -> TerminalQuery.ScrollingRegionStatus(scrollTop + 1, scrollBottom + 1)
                " q" -> TerminalQuery.CursorStyleStatus(modes.cursorShape, modes.cursorBlinking)
                else -> TerminalQuery.UnsupportedStatus
            }
        )
    }

    // --- Resets and resizing ---

    /**
     * DECSTR. As in xterm, it returns the indexed colors to the app's color scheme, but not the
     * others.
     */
    private fun softReset() {
        insertMode = false
        originMode = false
        autowrap = true
        rendition.reset()
        scrollTop = 0
        scrollBottom = rows - 1
        if (!modes.cursorVisible || modes.applicationCursorKeys || modes.applicationKeypad) {
            modes =
                modes.copy(
                    cursorVisible = true,
                    applicationCursorKeys = false,
                    applicationKeypad = false,
                )
        }
        mainSavedCursor = SavedCursor.Default
        alternateSavedCursor = SavedCursor.Default
        // kitty empties the stacks of the keyboard flags on DECSTR too.
        mainKeyboardFlags = KeyboardFlagStack.Empty
        alternateKeyboardFlags = KeyboardFlagStack.Empty
        applyKeyboardFlags()
        charsets = CharsetState.Default
        pendingWrap = false
        editHostColors { it.resetPalette() }
    }

    /**
     * RIS. The scrollback, the window title, and the saved titles are kept, as in xterm. The images
     * on the screen go, as the protocol says, and those of the alternate screen. DECSTR empties the
     * stacks of the keyboard flags, as in kitty, and resets the indexed colors, as in xterm; the
     * dynamic colors that OSC 10, 11, and 12 set stay, as in xterm. The statuses of programs go, as
     * their protocol says.
     */
    fun reset() {
        // The line the cursor was on is gone, even if the cursor stays on its row.
        lineChanges++
        graphics.abort()
        graphics.deleteVisible(mainLayer, rows)
        alternateLayer.clear()
        screen = mainScreen
        mainScreen.eraseAll(CellStyle.Default)
        alternateScreen.eraseAll(CellStyle.Default)
        softReset()
        modes =
            TerminalModes(
                cursorShape = defaultCursorStyle.shape,
                cursorBlinking = defaultCursorStyle.blinking,
            )
        hostCursorShape = null
        hostCursorBlinking = null
        tabStops = defaultTabStops(columns)
        lastPrinted = -1
        activeLink = 0
        programStatusTable?.clear()
        moveTo(0, 0)
    }

    /**
     * Changes the size. The main screen and the scrollback are reflowed to the new width, and when
     * the height changes, lines move between the screen and the scrollback so that the cursor stays
     * on the screen (docs/decisions/0084). The alternate screen is cut or padded: the app on it
     * redraws after the host learns the new size.
     */
    fun resize(newColumns: Int, newRows: Int) {
        val mainCursor = if (isAlternateScreen) mainSavedCursor else null
        val cursorColumn = mainCursor?.x ?: cursorX
        val cursorRow = mainCursor?.y ?: cursorY
        val cursorPendingWrap = mainCursor?.pendingWrap ?: pendingWrap
        val allRows = scrollback.toList() + mainScreen.toList()
        val result =
            Reflow.reflow(
                allRows,
                scrollback.size + cursorRow,
                cursorColumn,
                cursorPendingWrap,
                newColumns,
            )
        // The screen shows the last rows, ending at the content or the cursor; the rest is the
        // scrollback. If more rows below the cursor than fit would push the cursor's row into the
        // scrollback, the screen starts at the cursor's row instead, and the rows below the screen
        // are dropped, as alacritty drops them, so that the cursor stays on its line.
        val screenStart = minOf(maxOf(0, result.rows.size - newRows), result.cursorRow)
        val screenEnd = minOf(result.rows.size, screenStart + newRows)
        for (row in screenEnd until result.rows.size) result.rows[row].killAnchors()
        val screenRows = result.rows.subList(screenStart, screenEnd).toMutableList()
        while (screenRows.size < newRows) screenRows += Line(newColumns)
        scrollback.replaceAll(result.rows.subList(0, screenStart), screenRows[0])
        mainScreen.replaceLines(screenRows, newColumns)
        val newCursorRow = (result.cursorRow - screenStart).coerceIn(0, newRows - 1)
        val newCursorColumn = result.cursorColumn.coerceIn(0, newColumns - 1)
        if (mainCursor != null) {
            mainSavedCursor =
                mainCursor.copy(
                    x = newCursorColumn,
                    y = newCursorRow,
                    pendingWrap = result.pendingWrap,
                )
            // The cursor on the alternate screen, which is not reflowed, is clamped. Unlike moveTo,
            // this does not count as going to another line.
            cursorX = cursorX.coerceIn(0, newColumns - 1)
            cursorY = cursorY.coerceIn(0, newRows - 1)
            pendingWrap = false
        } else {
            cursorX = newCursorColumn
            cursorY = newCursorRow
            pendingWrap = result.pendingWrap
        }
        alternateScreen.resize(newColumns, newRows)
        val oldColumns = columns
        columns = newColumns
        rows = newRows
        tabStops =
            tabStops.copyOf(newColumns).also { stops ->
                for (x in oldColumns until newColumns) stops[x] = x % TAB_WIDTH == 0
            }
        scrollTop = 0
        scrollBottom = newRows - 1
    }

    companion object {
        private const val BEL = 0x07
        private const val BS = 0x08
        private const val HT = 0x09
        private const val LF = 0x0A
        private const val VT = 0x0B
        private const val FF = 0x0C
        private const val CR = 0x0D
        private const val SO = 0x0E
        private const val SI = 0x0F
        private const val TAB_WIDTH = 8
        private const val PRINTABLE_ASCII_FIRST = 0x20
        private const val PRINTABLE_ASCII_LAST = 0x7E

        // Signed Byte.toInt() ranges for valid UTF-8 leading bytes (0xC2..0xDF, 0xE0..0xEF,
        // 0xF0..0xF4).
        private const val UTF8_2B_FIRST = -62 // 0xC2
        private const val UTF8_2B_LAST = -33 // 0xDF
        private const val UTF8_3B_FIRST = -32 // 0xE0
        private const val UTF8_3B_LAST = -17 // 0xEF
        private const val UTF8_4B_FIRST = -16 // 0xF0
        private const val UTF8_4B_LAST = -12 // 0xF4

        /** The dynamic colors in the order of OSC 10, 11, and 12. */
        private val DYNAMIC_COLORS =
            listOf(ColorTarget.Foreground, ColorTarget.Background, ColorTarget.Cursor)

        /** The longest OSC 8 URI kept, as the OSC 8 specification suggests for terminals. */
        const val MAX_URI_LENGTH = 2083

        /**
         * The longest OSC 8 id kept, in UTF-16 units, as VTE limits it (docs/decisions/0081). A
         * link with a longer id is not made.
         */
        const val MAX_LINK_ID_LENGTH = 250

        /** The number of distinct hyperlinks kept at a time (docs/decisions/0081). */
        const val MAX_HYPERLINKS = 4096

        /**
         * The number of window titles that XTWINOPS 22 saves, as in xterm (docs/decisions/0081).
         */
        const val MAX_SAVED_TITLES = 10

        /** The length of the window title, in UTF-16 units (docs/decisions/0081). */
        const val MAX_TITLE_LENGTH = 1024

        private fun defaultTabStops(columns: Int) =
            BooleanArray(columns) { it % TAB_WIDTH == 0 && it > 0 }
    }
}
