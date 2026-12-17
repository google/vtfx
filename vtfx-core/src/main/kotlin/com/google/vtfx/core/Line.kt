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

import com.google.vtfx.core.graphics.Placement

/**
 * One row of cells.
 *
 * A cell holds a code point, or [BLANK] if nothing was written, or [WIDE_TAIL] if it is the right
 * half of a wide character. A cell with combining characters keeps the whole cluster in [clusters].
 * Every operation keeps wide characters whole: overwriting either half erases the other.
 */
internal class Line(columns: Int, style: CellStyle = CellStyle.Default) {
    var codes: IntArray = IntArray(columns)
        private set

    var styles: LongArray = LongArray(columns).also { if (style.bits != 0L) it.fill(style.bits) }
        private set

    /**
     * The style bits held by every cell from [touchedEnd] to the end of the line. Every cell in
     * `[touchedEnd, codes.size)` has [BLANK] in [codes], [clearStyleBits] in [styles], and no
     * cluster, hyperlink, or underline color.
     */
    var clearStyleBits: Long = style.bits
        private set

    /**
     * Whether every cell in `[0, codes.size)` holds [clearStyleBits] in [styles]. While true,
     * writes with [clearStyleBits] skip writing [styles], [clear] with [clearStyleBits] skips
     * refilling [styles], and [compact] returns [CompactLine.EMPTY_STYLES] without scanning.
     */
    var allClearStyle: Boolean = true
        private set

    /**
     * Exclusive upper bound on columns modified since the line was created or last cleared. Every
     * cell at or after this column is an untouched blank with [clearStyleBits], so [compact],
     * [clear], and [contentEnd] do not scan or fill past it.
     */
    var touchedEnd: Int = 0
        private set

    var clusters: Array<String?>? = null
        private set

    /** Whether [clusters] may hold any non-null entry since the line was created or cleared. */
    var hasClusters: Boolean = false
        private set

    /**
     * Reusable UTF-16 buffer for building clusters in [combine] and [makeWide] and joining them in
     * [compact], avoiding per-operation [Character.toChars] and [StringBuilder] allocations. Kept
     * only on lines that have used clusters (never copied to snapshots) and capped at
     * [MAX_SCRATCH_CHARS].
     */
    private var clusterScratch: CharArray? = null

    /** The hyperlink id of each cell (0 for none), allocated when the first link is written. */
    var links: IntArray? = null
        private set

    /**
     * The underline color of each cell (SGR 58) as [TerminalColor.bits], 0 for the text's color,
     * allocated when the first color is written (docs/decisions/0079).
     */
    var underlineColors: IntArray? = null
        private set

    /**
     * The image placements whose top left cell is on this line (docs/decisions/0080), or whose top
     * rows went away with the lines above (`Placement.rowsAbove`), allocated when the first is
     * placed. They move with the line object: scrolling, the scrollback, and reflow take them
     * along, and only [killAnchors] deletes them. Copies made for snapshots do not have them.
     */
    var anchors: ArrayList<Placement>? = null
        private set

    /**
     * Incremented whenever the cells or [isWrapped] of this line change, so that [Terminal] can
     * reuse a [LineSnapshot] when the line has not changed since the previous snapshot.
     */
    var version: Long = 0L
        private set

    /** The snapshot made for [cachedSnapshotVersion], or null if none or invalidated. */
    private var cachedSnapshot: LineSnapshot? = null
    private var cachedSnapshotVersion: Long = -1L

    /** Whether the text continues on the next line because of autowrap. */
    var isWrapped: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                markChanged()
            }
        }

    val columns: Int
        get() = codes.size

    /** Returns the cached snapshot if this line has not changed since it was made, or null. */
    fun cachedSnapshot(): LineSnapshot? = cachedSnapshot?.takeIf {
        cachedSnapshotVersion == version
    }

    /** Stores [snapshot] as the snapshot for the current [version]. */
    fun cacheSnapshot(snapshot: LineSnapshot) {
        cachedSnapshot = snapshot
        cachedSnapshotVersion = version
    }

    private fun markChanged() {
        version++
        if (cachedSnapshot != null) cachedSnapshot = null
    }

    fun isWideHead(column: Int): Boolean = column + 1 < codes.size && codes[column + 1] == WIDE_TAIL

    /** Returns the text of the cell at [column], or null if it is blank or a wide tail. */
    fun textAt(column: Int): String? {
        val code = codes[column]
        if (code == BLANK || code == WIDE_TAIL) return null
        clusters?.get(column)?.let {
            return it
        }
        return if (code in ' '.code..'~'.code) ASCII_TEXT[code - ' '.code]
        else String(Character.toChars(code))
    }

    /** Returns the hyperlink id of the cell at [column], or 0. */
    fun linkAt(column: Int): Int = links?.get(column) ?: 0

    /** Whether any cell has a hyperlink. */
    fun hasLinks(): Boolean = links?.any { it != 0 } ?: false

    /** Returns the underline color of the cell at [column] as [TerminalColor.bits], or 0. */
    fun underlineColorAt(column: Int): Int = underlineColors?.get(column) ?: 0

    /** Anchors [placement] to this line at [column]. */
    fun anchor(placement: Placement, column: Int) {
        placement.line = this
        placement.column = column
        (anchors ?: ArrayList<Placement>(1).also { anchors = it }) += placement
    }

    /** Forgets [placement], which was deleted. */
    fun unanchor(placement: Placement) {
        anchors?.let {
            it.remove(placement)
            if (it.isEmpty()) anchors = null
        }
    }

    /** Deletes the placements anchored to this line, which is going away. */
    fun killAnchors() {
        val placements = anchors ?: return
        anchors = null
        for (placement in placements.toTypedArray()) placement.kill()
    }

    /** Removes the anchors and returns them, to move them to another line, or returns null. */
    fun takeAnchors(): Array<Placement>? {
        val placements = anchors ?: return null
        anchors = null
        return placements.toTypedArray()
    }

    /**
     * Moves the anchors to [target], which takes this line's place, deleting those beyond its
     * width.
     */
    fun moveAnchorsTo(target: Line) {
        val placements = takeAnchors() ?: return
        for (placement in placements) {
            if (placement.column < target.columns) {
                target.anchor(placement, placement.column)
            } else {
                placement.kill()
            }
        }
    }

    /**
     * Writes a character of [width] 1 or 2 at [column], with hyperlink [link] or 0, and
     * [underlineColor] as [TerminalColor.bits] or 0. The caller ensures that it fits.
     */
    fun set(
        column: Int,
        codePoint: Int,
        width: Int,
        style: CellStyle,
        link: Int = 0,
        underlineColor: Int = 0,
    ) {
        val end = column + width
        val codes = codes
        val touched = touchedEnd
        // Only a wide character across either edge of the cells written keeps a half outside them;
        // one inside them is overwritten whole.
        if (column < touched) {
            if (codes[column] == WIDE_TAIL || (end < touched && codes[end] == WIDE_TAIL)) {
                val erased = style.erased()
                breakWide(column, erased)
                if (width == 2) breakWide(column + 1, erased)
            }
            if (hasClusters) {
                clusters?.let {
                    it[column] = null
                    if (width == 2) it[column + 1] = null
                }
            }
        }
        codes[column] = codePoint
        if (width == 2) codes[column + 1] = WIDE_TAIL
        val styleBits = style.bits
        if (!allClearStyle || styleBits != clearStyleBits) {
            val styles = styles
            styles[column] = styleBits
            if (width == 2) styles[column + 1] = styleBits
            allClearStyle = false
        }
        if ((link or underlineColor) != 0 || links != null || underlineColors != null) {
            setExtras(column, width, link, underlineColor)
        }
        if (end > touched) touchedEnd = end
        markChanged()
    }

    /** Writes a narrow [codePoint] at [column]: the same as [set] with width 1, for plain text. */
    fun setNarrow(column: Int, codePoint: Int, style: Long, link: Int, underlineColor: Int) {
        val codes = codes
        val touched = touchedEnd
        if (column < touched) {
            if (
                codes[column] == WIDE_TAIL ||
                    (column + 1 < touched && codes[column + 1] == WIDE_TAIL)
            ) {
                breakWide(column, CellStyle(style).erased())
            }
            if (hasClusters) clusters?.set(column, null)
        }
        codes[column] = codePoint
        if (!allClearStyle || style != clearStyleBits) {
            styles[column] = style
            allClearStyle = false
        }
        if ((link or underlineColor) != 0 || links != null || underlineColors != null) {
            setNarrowExtras(column, link, underlineColor)
        }
        if (column + 1 > touched) touchedEnd = column + 1
        markChanged()
    }

    /**
     * Writes the printable ASCII characters in [from, to) of [bytes] from [column]: the same as
     * [setNarrow] for each, for runs of plain text. The caller ensures that they fit.
     */
    fun setAscii(
        column: Int,
        bytes: ByteArray,
        from: Int,
        to: Int,
        style: Long,
        link: Int,
        underlineColor: Int,
    ) {
        val run = to - from
        if (run <= 0) return
        if (run == 1) {
            setNarrow(column, bytes[from].toInt(), style, link, underlineColor)
            return
        }
        val end = column + run
        val codes = codes
        val touched = touchedEnd
        // Only a wide character across either edge of the run keeps a half outside it; one inside
        // is overwritten whole.
        if (column < touched) {
            if (codes[column] == WIDE_TAIL || (end < touched && codes[end] == WIDE_TAIL)) {
                val erased = CellStyle(style).erased()
                breakWide(column, erased)
                breakWide(end - 1, erased)
            }
            if (hasClusters) clusters?.fill(null, column, minOf(end, touched))
        }
        var dst = column
        var src = from
        while (src < to) {
            codes[dst++] = bytes[src++].toInt()
        }
        if (!allClearStyle || style != clearStyleBits) {
            styles.fill(style, column, end)
            allClearStyle = false
        }
        if ((link or underlineColor) != 0 || links != null || underlineColors != null) {
            fillExtras(column, end, link, underlineColor)
        }
        if (end > touched) touchedEnd = end
        markChanged()
    }

    private fun setExtras(column: Int, width: Int, link: Int, underlineColor: Int) {
        if (link != 0 || links != null) {
            val array = links ?: IntArray(codes.size).also { links = it }
            array[column] = link
            if (width == 2) array[column + 1] = link
        }
        if (underlineColor != 0 || underlineColors != null) {
            val array = underlineColors ?: IntArray(codes.size).also { underlineColors = it }
            array[column] = underlineColor
            if (width == 2) array[column + 1] = underlineColor
        }
    }

    private fun setNarrowExtras(column: Int, link: Int, underlineColor: Int) {
        if (link != 0 || links != null) {
            (links ?: IntArray(codes.size).also { links = it })[column] = link
        }
        if (underlineColor != 0 || underlineColors != null) {
            (underlineColors ?: IntArray(codes.size).also { underlineColors = it })[column] =
                underlineColor
        }
    }

    private fun fillExtras(column: Int, end: Int, link: Int, underlineColor: Int) {
        if (link != 0 || links != null) {
            (links ?: IntArray(codes.size).also { links = it }).fill(link, column, end)
        }
        if (underlineColor != 0 || underlineColors != null) {
            (underlineColors ?: IntArray(codes.size).also { underlineColors = it }).fill(
                underlineColor,
                column,
                end,
            )
        }
    }

    /**
     * Appends a combining [codePoint] to the character at [column]. Does nothing if there is no
     * character or the cluster would be longer than [MAX_CLUSTER_LENGTH].
     */
    fun combine(column: Int, codePoint: Int) {
        if (!appendCluster(column, codePoint, enforceMaxLength = true)) return
        markChanged()
    }

    /**
     * Appends [codePoint] to the narrow character at [column] and makes it wide, taking the cell
     * after it, which the caller ensures exists.
     */
    fun makeWide(column: Int, codePoint: Int) {
        breakWide(column + 1, CellStyle(styles[column]).erased())
        markChanged()
        if (!appendCluster(column, codePoint, enforceMaxLength = false)) return
        codes[column + 1] = WIDE_TAIL
        if (!allClearStyle) styles[column + 1] = styles[column]
        clusters?.set(column + 1, null)
        links?.let { it[column + 1] = it[column] }
        underlineColors?.let { it[column + 1] = it[column] }
        if (column + 2 > touchedEnd) touchedEnd = column + 2
    }

    private fun appendCluster(column: Int, codePoint: Int, enforceMaxLength: Boolean): Boolean {
        val code = codes[column]
        if (code == BLANK || code == WIDE_TAIL) return false
        val existing = if (hasClusters) clusters?.get(column) else null
        val baseLen = existing?.length ?: Character.charCount(code)
        val newLen = baseLen + Character.charCount(codePoint)
        if (enforceMaxLength && newLen > MAX_CLUSTER_LENGTH) return false
        val buf = scratchBuffer(newLen)
        val pos =
            if (existing != null) {
                existing.toCharArray(buf, 0, 0, baseLen)
                baseLen
            } else {
                Character.toChars(code, buf, 0)
            }
        Character.toChars(codePoint, buf, pos)
        val array = clusters ?: arrayOfNulls<String>(codes.size).also { clusters = it }
        array[column] = String(buf, 0, newLen)
        hasClusters = true
        return true
    }

    fun scratchBuffer(minSize: Int): CharArray {
        val current = clusterScratch
        if (current != null && current.size >= minSize) return current
        val size = maxOf(MAX_CLUSTER_LENGTH, minSize)
        val buf = CharArray(size)
        if (size <= MAX_SCRATCH_CHARS) clusterScratch = buf
        return buf
    }

    /** Whether [other] shows the same cells: characters, styles, hyperlinks, underline colors. */
    fun contentEquals(other: Line): Boolean =
        codes.contentEquals(other.codes) &&
            styles.contentEquals(other.styles) &&
            sameClusters(other) &&
            sameLinks(other) &&
            sameUnderlineColors(other)

    private fun sameClusters(other: Line): Boolean {
        val mine = clusters
        val theirs = other.clusters
        if (mine == null || theirs == null)
            return (mine?.all { it == null } ?: true) && (theirs?.all { it == null } ?: true)
        return mine.contentEquals(theirs)
    }

    private fun sameLinks(other: Line): Boolean = sameIds(links, other.links)

    private fun sameUnderlineColors(other: Line): Boolean =
        sameIds(underlineColors, other.underlineColors)

    /** Whether two side arrays, where null means all 0, hold the same values. */
    private fun sameIds(mine: IntArray?, theirs: IntArray?): Boolean {
        if (mine == null || theirs == null)
            return (mine?.all { it == 0 } ?: true) && (theirs?.all { it == 0 } ?: true)
        return mine.contentEquals(theirs)
    }

    /** A hash of the cells, consistent with [contentEquals]. */
    fun contentHashCode(): Int = 31 * codes.contentHashCode() + styles.contentHashCode()

    /** The column after the last cell that is not blank, or 0 if the line is blank. */
    fun contentEnd(): Int {
        var end = touchedEnd
        while (end > 0 && codes[end - 1] == BLANK) end--
        return end
    }

    /**
     * Whether the last cell is the blank that autowrap leaves when a wide character does not fit at
     * the end of the row: this row wraps onto [next], which starts with a wide character. That cell
     * is not text. A cell that the host erased there looks the same and is taken as one too; a
     * space that it wrote there is text.
     */
    fun endsWithWidePadding(next: Line): Boolean =
        isWrapped && codes.isNotEmpty() && codes[codes.size - 1] == BLANK && next.isWideHead(0)

    /**
     * Copies the character at [column], with its right half if it is wide, to [targetColumn] of
     * [target], whose cells there the caller ensures exist and are blank. The right half of a wide
     * character has the style, hyperlink, and underline color of its left half and no cluster, so
     * only the left half is read.
     */
    fun copyCellTo(column: Int, target: Line, targetColumn: Int) {
        val width = if (isWideHead(column)) 2 else 1
        target.set(
            targetColumn,
            codes[column],
            width,
            CellStyle(styles[column]),
            linkAt(column),
            underlineColorAt(column),
        )
        if (hasClusters) {
            clusters?.get(column)?.let { cluster ->
                (target.clusters
                    ?: arrayOfNulls<String>(target.codes.size).also { target.clusters = it })[
                    targetColumn] = cluster
                target.hasClusters = true
            }
        }
    }

    /** Erases the cells in [from, to). */
    fun erase(from: Int, to: Int, style: CellStyle) {
        val end = minOf(to, codes.size)
        if (from >= end) return
        val styleBits = style.bits
        if (styleBits == clearStyleBits) {
            if (from < touchedEnd) {
                val fillEnd = minOf(end, touchedEnd)
                breakWide(from, style)
                breakWide(fillEnd - 1, style)
                fillBlank(from, fillEnd, style)
                if (end >= touchedEnd) {
                    touchedEnd = from
                    if (from == 0) allClearStyle = true
                }
            }
        } else {
            breakWide(from, style)
            breakWide(end - 1, style)
            fillBlank(from, end, style)
            if (from == 0 && end == codes.size) {
                clearStyleBits = styleBits
                touchedEnd = 0
                allClearStyle = true
            } else if (end > touchedEnd) {
                touchedEnd = end
            }
        }
        markChanged()
    }

    /**
     * Inserts [count] blank cells at [column], shifting the cells right and dropping overflow. A
     * wide character starting at [column] shifts whole; one that [column] splits is erased.
     */
    fun insertBlanks(column: Int, count: Int, style: CellStyle) {
        val n = minOf(count, codes.size - column)
        if (n <= 0) return
        if (codes[column] == WIDE_TAIL) {
            // Both halves, so that the right half does not shift alone.
            breakWide(column, style)
            fillBlank(column, column + 1, style)
        }
        // A wide character split by the right edge is dropped.
        val lastKept = codes.size - n - 1
        if (lastKept >= column && isWideHead(lastKept)) erase(lastKept, lastKept + 2, style)
        shift(column, column + n, codes.size - column - n)
        // The cells to fill still hold their values from before the shift, so they are filled
        // without breakWide, which would erase half of a character that has moved.
        fillBlank(column, column + n, style)
        if (style.bits != clearStyleBits) {
            touchedEnd = minOf(codes.size, maxOf(touchedEnd + n, column + n))
        } else if (column < touchedEnd) {
            touchedEnd = minOf(codes.size, touchedEnd + n)
        }
        markChanged()
    }

    /**
     * Deletes [count] cells at [column], shifting the cells left and filling the end with blanks.
     */
    fun deleteChars(column: Int, count: Int, style: CellStyle) {
        val n = minOf(count, codes.size - column)
        if (n <= 0) return
        breakWide(column, style)
        breakWide(column + n - 1, style)
        shift(column + n, column, codes.size - column - n)
        // As in insertBlanks: the cells to fill still hold their values from before the shift.
        fillBlank(codes.size - n, codes.size, style)
        if (style.bits != clearStyleBits) {
            touchedEnd = codes.size
        }
        markChanged()
    }

    /**
     * Sets the clusters, links, underline colors, and [touchedEnd] of the first cells, and the
     * anchored [placements], when expanding a [CompactLine] into this new line. [clusters], unlike
     * the others, must be a new array of [columns] cells, which this line takes. The placements do
     * not learn of it, so this line must only be read or laid out again, as reflow does.
     */
    fun restore(
        clusters: Array<String?>?,
        links: IntArray?,
        underlineColors: IntArray?,
        placements: ArrayList<Placement>?,
        touchedEnd: Int,
        allClearStyle: Boolean,
    ) {
        this.clusters = clusters
        this.hasClusters = clusters != null
        this.links = links?.copyOf(codes.size)
        this.underlineColors = underlineColors?.copyOf(codes.size)
        anchors = placements
        this.touchedEnd = touchedEnd
        this.allClearStyle = allClearStyle
        markChanged()
    }

    fun clear(style: CellStyle) {
        val styleBits = style.bits
        val prevTouched = touchedEnd
        if (hasClusters) {
            if (prevTouched > 0) clusters?.fill(null, 0, prevTouched)
            hasClusters = false
        }
        if (styleBits == clearStyleBits) {
            if (prevTouched > 0) {
                codes.fill(BLANK, 0, prevTouched)
                if (!allClearStyle) {
                    styles.fill(styleBits, 0, prevTouched)
                    allClearStyle = true
                }
                touchedEnd = 0
            }
        } else {
            if (prevTouched > 0) codes.fill(BLANK, 0, prevTouched)
            styles.fill(styleBits)
            clearStyleBits = styleBits
            allClearStyle = true
            touchedEnd = 0
        }
        links = null
        underlineColors = null
        isWrapped = false
        markChanged()
    }

    fun copy(): Line {
        val line = Line(0)
        line.codes = codes.copyOf()
        line.styles = styles.copyOf()
        if (hasClusters) {
            line.clusters = clusters?.copyOf()
            line.hasClusters = line.clusters != null
        }
        line.links = links?.copyOf()
        line.underlineColors = underlineColors?.copyOf()
        line.isWrapped = isWrapped
        line.clearStyleBits = clearStyleBits
        line.touchedEnd = touchedEnd
        line.allClearStyle = allClearStyle
        return line
    }

    /**
     * Returns a compact, immutable copy for the scrollback: without the blank cells at the end,
     * except for the styles of those that differ from the last cell's, with one style if all cells
     * have the same, and with the clusters joined into one string (docs/decisions/0089). It keeps
     * [anchors], which the caller took from this line.
     */
    fun compact(anchors: Array<Placement>? = null): CompactLine {
        // The arrays in locals, so that the loops do not load the fields on every cell.
        val codes = codes
        val size = codes.size
        val bound = touchedEnd
        var end = bound
        while (end > 0 && codes[end - 1] == BLANK) end--
        val trailingStyle: Long
        val compactStyles: LongArray
        val compactStyledCells: Int
        if (allClearStyle) {
            trailingStyle = if (size == 0) 0L else clearStyleBits
            compactStyles = CompactLine.EMPTY_STYLES
            compactStyledCells = 0
        } else {
            val styles = styles
            trailingStyle =
                if (size == 0) 0L else if (bound < size) clearStyleBits else styles[size - 1]
            // Blank cells erased with another background than the last cell's keep their styles.
            var styleEnd = bound
            while (styleEnd > end && styles[styleEnd - 1] == trailingStyle) styleEnd--
            val firstStyle = if (size == 0) 0L else styles[0]
            var sameStyles = 1
            while (sameStyles < styleEnd && styles[sameStyles] == firstStyle) sameStyles++
            if (sameStyles >= styleEnd) {
                if (styleEnd == 0 || firstStyle == trailingStyle) {
                    compactStyles = CompactLine.EMPTY_STYLES
                    compactStyledCells = 0
                } else {
                    compactStyles = LongArray(1) { firstStyle }
                    compactStyledCells = styleEnd
                }
            } else {
                compactStyles = styles.copyOf(styleEnd)
                compactStyledCells = styleEnd
            }
        }
        var clusterText: String? = null
        var clusterIndex: IntArray? = null
        if (hasClusters) {
            val array = clusters
            if (array != null) {
                var count = 0
                var totalChars = 0
                for (column in 0 until end) {
                    val cluster = array[column]
                    if (cluster != null) {
                        count++
                        totalChars += cluster.length
                    }
                }
                if (count > 0) {
                    val buf = scratchBuffer(totalChars)
                    val index = IntArray(count)
                    var pos = 0
                    var i = 0
                    for (column in 0 until end) {
                        val cluster = array[column] ?: continue
                        val len = cluster.length
                        cluster.toCharArray(buf, pos, 0, len)
                        pos += len
                        index[i++] = CompactLine.clusterEntry(column, pos)
                    }
                    clusterText = String(buf, 0, pos)
                    clusterIndex = index
                }
            }
        }
        val compactCodes = if (end == 0) CompactLine.EMPTY_CODES else codes.copyOf(end)
        return CompactLine(
            columns = codes.size,
            codes = compactCodes,
            styles = compactStyles,
            styledCells = compactStyledCells,
            trailingStyle = trailingStyle,
            clusterText = clusterText,
            clusterIndex = clusterIndex,
            links = links?.copyOf(end)?.takeIf { array -> array.any { it != 0 } },
            underlineColors =
                underlineColors?.copyOf(end)?.takeIf { array -> array.any { it != 0 } },
            isWrapped = isWrapped,
            anchors = anchors,
        )
    }

    /** Returns a copy with [newColumns] cells, truncating or padding with blanks. */
    fun resized(newColumns: Int): Line {
        val line = Line(newColumns)
        val n = minOf(newColumns, codes.size)
        codes.copyInto(line.codes, 0, 0, n)
        val sameClearStyle = clearStyleBits == line.clearStyleBits
        if (!allClearStyle || !sameClearStyle) {
            styles.copyInto(line.styles, 0, 0, n)
            if (n > 0) line.allClearStyle = false
        }
        if (hasClusters) {
            clusters?.let {
                line.clusters = it.copyOf(newColumns)
                line.hasClusters = true
            }
        }
        links?.let { line.links = it.copyOf(newColumns) }
        underlineColors?.let { line.underlineColors = it.copyOf(newColumns) }
        // A wide character cut in half by the new right edge is dropped.
        if (newColumns in 1 until codes.size && isWideHead(newColumns - 1)) {
            line.codes[newColumns - 1] = BLANK
            line.clusters?.set(newColumns - 1, null)
            line.links?.set(newColumns - 1, 0)
            line.underlineColors?.set(newColumns - 1, 0)
        }
        line.isWrapped = isWrapped
        line.touchedEnd = if (sameClearStyle) minOf(touchedEnd, n) else n
        return line
    }

    /** Fills [from, to) with blanks, without looking at the characters around it. */
    private fun fillBlank(from: Int, to: Int, style: CellStyle) {
        if (from >= to) return
        codes.fill(BLANK, from, to)
        val styleBits = style.bits
        if (!allClearStyle || styleBits != clearStyleBits) {
            styles.fill(styleBits, from, to)
            allClearStyle = false
        }
        if (hasClusters) clusters?.fill(null, from, to)
        links?.fill(0, from, to)
        underlineColors?.fill(0, from, to)
    }

    private fun shift(from: Int, to: Int, length: Int) {
        if (length <= 0) return
        codes.copyInto(codes, to, from, from + length)
        if (!allClearStyle) styles.copyInto(styles, to, from, from + length)
        if (hasClusters) clusters?.let { it.copyInto(it, to, from, from + length) }
        links?.let { it.copyInto(it, to, from, from + length) }
        underlineColors?.let { it.copyInto(it, to, from, from + length) }
    }

    /**
     * If [column] is half of a wide character, erases the other half with [style] so that it is not
     * orphaned: without its character, hyperlink, or underline color, as erasing leaves a cell.
     */
    private fun breakWide(column: Int, style: CellStyle) {
        if (column < 0 || column >= codes.size) return
        if (codes[column] == WIDE_TAIL && column > 0) {
            fillBlank(column - 1, column, style)
        } else if (isWideHead(column)) {
            fillBlank(column + 1, column + 2, style)
        }
    }

    companion object {
        const val BLANK: Int = 0
        const val WIDE_TAIL: Int = -1

        /** The maximum number of UTF-16 units in a cell, which bounds the memory per cell. */
        const val MAX_CLUSTER_LENGTH: Int = 32

        /** Cap on the per-line reusable cluster scratch buffer, in UTF-16 units (8 KiB). */
        private const val MAX_SCRATCH_CHARS: Int = 4096

        /**
         * The text of each printable ASCII character, so that the display does not allocate it per
         * cell.
         */
        private val ASCII_TEXT = Array('~' - ' ' + 1) { (' ' + it).toString() }
    }
}

/**
 * A line in the scrollback, stored compactly, since there may be many thousands of them. Expanded
 * to a [Line] of its original width when read.
 */
internal class CompactLine(
    private val columns: Int,
    private val codes: IntArray,
    /**
     * One style for each of the first [styledCells] cells, one style for all of them when uniform
     * and different from [trailingStyle], or [EMPTY_STYLES] when every cell has [trailingStyle].
     */
    private val styles: LongArray,
    /** The number of cells, from the first, whose style [styles] gives. */
    private val styledCells: Int,
    /** The style of the blank cells after [styledCells]: the background they were erased with. */
    private val trailingStyle: Long,
    /**
     * The clusters of the cells that have one, joined in column order, or null if none: one string
     * for the line rather than one per cell, whose overhead would exceed the text.
     */
    private val clusterText: String?,
    /** For each cluster in [clusterText], its column and its end there, as [clusterEntry] packs. */
    private val clusterIndex: IntArray?,
    private val links: IntArray?,
    /** The underline colors of the cells of [codes], or null if all are 0. */
    private val underlineColors: IntArray?,
    val isWrapped: Boolean,
    anchors: Array<Placement>?,
) {
    /**
     * The image placements anchored to this line, which moved here with it from the screen or from
     * the line before it as that line left the scrollback ([addAnchors]), or null. The scrollback
     * removes those deleted since ([unanchor]), so that deleted placements do not pile up beyond
     * the limit on placements.
     */
    var anchors: Array<Placement>? = anchors
        private set

    /** Forgets [placement], which was deleted, if it is anchored to this line. */
    fun unanchor(placement: Placement) {
        val placements = anchors ?: return
        val index = placements.indexOfFirst { it === placement }
        if (index < 0) return
        anchors =
            if (placements.size == 1) null
            else Array(placements.size - 1) { placements[if (it < index) it else it + 1] }
    }

    /**
     * Anchors [placements] to this line too, which moved down to it from a line that left the
     * scrollback. [estimatedBytes] does not count them: the limit on placements bounds them.
     */
    fun addAnchors(placements: List<Placement>) {
        if (placements.isEmpty()) return
        anchors = anchors?.plus(placements) ?: placements.toTypedArray()
    }

    fun expand(): Line {
        val line = Line(columns, CellStyle(trailingStyle))
        if (codes.isNotEmpty()) codes.copyInto(line.codes)
        val allClearStyle = styledCells == 0
        if (styles.size == styledCells) {
            if (styles.isNotEmpty()) styles.copyInto(line.styles)
        } else {
            line.styles.fill(styles[0], 0, styledCells)
        }
        line.restore(
            expandClusters(),
            links,
            underlineColors,
            anchors?.filterTo(ArrayList()) { it.isAlive }?.takeIf { it.isNotEmpty() },
            maxOf(codes.size, styledCells),
            allClearStyle,
        )
        line.isWrapped = isWrapped
        return line
    }

    private fun expandClusters(): Array<String?>? {
        val text = clusterText ?: return null
        val index = clusterIndex ?: return null
        return expandClusters(columns, text, index)
    }

    /** Calls [action] with every hyperlink id that a cell refers to. */
    fun forEachLink(action: (Int) -> Unit) {
        links?.forEach { if (it != 0) action(it) }
    }

    /**
     * An estimate of the memory this line takes, for the scrollback's budget and benchmarks. It is
     * fixed when the line is made, so that the scrollback's sum stays right as [unanchor] removes
     * placements.
     */
    val estimatedBytes: Int =
        OBJECT +
            (if (codes.isEmpty()) 0 else ARRAY + codes.size * 4) +
            (if (styles.isEmpty()) 0 else ARRAY + styles.size * 8) +
            (clusterText?.let { OBJECT + ARRAY + it.length * 2 } ?: 0) +
            (clusterIndex?.let { ARRAY + it.size * 4 } ?: 0) +
            (links?.let { ARRAY + it.size * 4 } ?: 0) +
            (underlineColors?.let { ARRAY + it.size * 4 } ?: 0) +
            (anchors?.let { ARRAY + it.size * 4 } ?: 0)

    companion object {
        const val OBJECT = 16
        const val ARRAY = 16

        /** Shared empty arrays for blank lines and lines whose style matches [trailingStyle]. */
        val EMPTY_CODES: IntArray = IntArray(0)
        val EMPTY_STYLES: LongArray = LongArray(0)

        /**
         * The bits of an entry of [clusterIndex] below the column: enough for the end of the
         * clusters of a whole line, at most [TerminalLimits.MAX_DIMENSION] ×
         * [Line.MAX_CLUSTER_LENGTH] = 65536 units.
         */
        const val COLUMN_SHIFT = 17
        const val END_MASK = (1 shl COLUMN_SHIFT) - 1

        /** Packs the [column] of a cluster and its [end] in the joined text into one int. */
        fun clusterEntry(column: Int, end: Int): Int = (column shl COLUMN_SHIFT) or end

        /** Unpacks joined clusters into a per-column array of length [columns]. */
        fun expandClusters(columns: Int, text: String, index: IntArray): Array<String?> {
            val clusters = arrayOfNulls<String>(columns)
            var start = 0
            for (entry in index) {
                val end = entry and END_MASK
                clusters[entry ushr COLUMN_SHIFT] = text.substring(start, end)
                start = end
            }
            return clusters
        }
    }
}
