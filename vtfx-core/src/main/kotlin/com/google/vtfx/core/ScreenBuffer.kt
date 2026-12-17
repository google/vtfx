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
 * Lines that scrolled off the top of the main screen, oldest first, bounded by [capacity] and by a
 * memory budget for [capacity] lines of the current width: [BYTES_PER_LINE] for each line and
 * [BYTES_PER_CELL] for each of its cells. Lines whose cells take more, such as cells full of
 * combining characters, make the oldest lines go before the scrollback has [capacity] of them
 * (docs/decisions/0081).
 */
internal class Scrollback(val capacity: Int) {
    // Structure-of-arrays ring of scrollback lines (head..head+size mod ringCap). Core metadata
    // lives in primitive arrays; rare per-line fields are allocated lazily on first use. Code
    // points and styles are packed into rings of fixed-size primitive chunks so pushing a line
    // never allocates a per-line wrapper object or a per-line IntArray/LongArray.
    private var ringCap = 0
    private var head = 0

    var size: Int = 0
        private set

    /** The sum of the estimated byte sizes of all lines currently kept. */
    private var bytes = 0L

    /** Packed `(columns shl 16) or codeLen` for each ring slot. */
    private var colAndLen: IntArray = EMPTY_INTS

    /** Packed `(chunkId shl CODE_CHUNK_SHIFT) or offset` for slots with `codeLen > 0`. */
    private var codeLoc: IntArray = EMPTY_INTS

    /**
     * Conservative per-line memory estimate for each ring slot, fixed on insertion so [bytes] stays
     * exact as [unanchor] removes placements.
     */
    private var lineBytes: IntArray = EMPTY_INTS

    /** Per-slot bitmask of [FLAG_WRAPPED] and presence flags for lazy side arrays. */
    private var flags: ByteArray = EMPTY_BYTES

    // Lazy side arrays: either null or length ringCap. Reference slots are nulled on eviction.
    private var trailingStyles: LongArray? = null
    private var styleLoc: IntArray? = null
    private var styledCells: IntArray? = null
    private var clusterText: Array<String?>? = null
    private var clusterIndex: Array<IntArray?>? = null
    private var links: Array<IntArray?>? = null
    private var underlineColors: Array<IntArray?>? = null
    private var anchors: Array<Array<Placement>?>? = null

    // Ring of IntArray chunks holding code points of non-empty lines in FIFO order.
    private var chunks: Array<IntArray?> = EMPTY_CHUNKS
    private var chunkCounts: IntArray = EMPTY_INTS
    private var chunkHead = 0
    private var chunkCount = 0
    private var firstChunkId = 0
    private var activeChunk: IntArray? = null
    private var activeChunkIdx = 0
    private var writeOffset = 0
    private var recycledChunk: IntArray? = null

    // Lazy ring of LongArray chunks holding per-line styles in FIFO order.
    private var styleChunks: Array<LongArray?> = EMPTY_STYLE_CHUNKS
    private var styleChunkCounts: IntArray = EMPTY_INTS
    private var styleChunkHead = 0
    private var styleChunkCount = 0
    private var firstStyleChunkId = 0
    private var activeStyleChunk: LongArray? = null
    private var activeStyleChunkIdx = 0
    private var styleWriteOffset = 0
    private var recycledStyleChunk: LongArray? = null

    /**
     * The number of lines pushed, including ones dropped since because of the capacity or the
     * budget.
     */
    var pushes: Long = 0L
        private set

    /** Returns the line at [index], 0 being the oldest, as a new [Line] of its original width. */
    operator fun get(index: Int): Line {
        if (index !in 0 until size) throw IndexOutOfBoundsException("index=$index, size=$size")
        val slot = physical(index)
        val packed = colAndLen[slot]
        val cols = packed ushr 16
        val len = packed and LEN_MASK
        val f = flags[slot].toInt()
        val trailingStyle = if ((f and FLAG_TRAILING_STYLE) != 0) trailingStyles!![slot] else 0L
        val line = Line(cols, CellStyle(trailingStyle))
        if (len > 0) {
            val loc = codeLoc[slot]
            val offset = loc and OFFSET_MASK
            val chunkRel = ((loc ushr CODE_CHUNK_SHIFT) - firstChunkId) and CHUNK_ID_MASK
            var chunkSlot = chunkHead + chunkRel
            if (chunkSlot >= chunks.size) chunkSlot -= chunks.size
            chunks[chunkSlot]!!.copyInto(line.codes, 0, offset, offset + len)
        }
        var sCells = 0
        if ((f and FLAG_STYLES) != 0) {
            sCells = styledCells!![slot]
            val sLoc = styleLoc!![slot]
            val sOff = sLoc and STYLE_OFFSET_MASK
            val sChunkRel =
                ((sLoc ushr STYLE_CHUNK_SHIFT) - firstStyleChunkId) and STYLE_CHUNK_ID_MASK
            var sChunkSlot = styleChunkHead + sChunkRel
            if (sChunkSlot >= styleChunks.size) sChunkSlot -= styleChunks.size
            val sChunk = styleChunks[sChunkSlot]!!
            if ((f and FLAG_STYLES_UNIFORM) != 0) {
                line.styles.fill(sChunk[sOff], 0, sCells)
            } else {
                sChunk.copyInto(line.styles, 0, sOff, sOff + sCells)
            }
        }
        val expandedClusters =
            if ((f and FLAG_CLUSTERS) != 0) {
                expandClusters(cols, clusterText!![slot]!!, clusterIndex!![slot]!!)
            } else {
                null
            }
        val lineLinks = if ((f and FLAG_LINKS) != 0) links!![slot] else null
        val lineUnderlineColors =
            if ((f and FLAG_UNDERLINE_COLORS) != 0) underlineColors!![slot] else null
        val lineAnchors =
            if ((f and FLAG_ANCHORS) != 0) {
                anchors!![slot]?.filterTo(ArrayList()) { it.isAlive }?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
        line.restore(
            expandedClusters,
            lineLinks,
            lineUnderlineColors,
            lineAnchors,
            maxOf(len, sCells),
            sCells == 0,
        )
        line.isWrapped = (f and FLAG_WRAPPED) != 0
        return line
    }

    /** Whether the line at [index] continues onto the next line by autowrap. */
    fun isWrapped(index: Int): Boolean {
        if (index !in 0 until size) throw IndexOutOfBoundsException("index=$index, size=$size")
        return (flags[physical(index)].toInt() and FLAG_WRAPPED) != 0
    }

    /**
     * The value of [pushes] when the oldest line was pushed: the line pushed when [pushes] was `n`
     * is at index `n - firstSerial`. Image placements in the scrollback keep that number.
     */
    val firstSerial: Long
        get() = pushes - size

    /**
     * Incremented each time the lines are replaced or removed other than by dropping the oldest, so
     * that the serials of the lines no longer name the lines they named.
     */
    var generation: Long = 0L
        private set

    /**
     * Keeps a compact copy of [line], with its image placements. The caller may reuse [line], which
     * no longer has them. Requires a [capacity] above 0.
     */
    fun push(line: Line) {
        require(capacity > 0) { "a scrollback without capacity keeps no lines" }
        val lineAnchors = line.takeAnchors()
        if (lineAnchors != null) {
            val serial = pushes
            for (placement in lineAnchors) placement.moveToScrollback(serial)
        }
        addLine(line, lineAnchors, incrementPushes = true)
    }

    /**
     * Compacts [line] directly into the SoA ring and drops the oldest lines beyond [capacity] or
     * the memory budget for [line]'s width. The newest line is kept even if it alone is over the
     * budget. Image placements of a dropped line move down to the line after it, unless none of
     * their rows are left there (docs/decisions/0080).
     */
    private fun addLine(line: Line, lineAnchors: Array<Placement>?, incrementPushes: Boolean) {
        val codes = line.codes
        val cols = codes.size
        val bound = line.touchedEnd
        var end = bound
        while (end > 0 && codes[end - 1] == Line.BLANK) end--
        val trailingStyle: Long
        val styleEnd: Int
        val uniform: Boolean
        val firstStyle: Long
        val hasStyleData: Boolean
        if (line.allClearStyle) {
            trailingStyle = if (cols == 0) 0L else line.clearStyleBits
            if (
                trailingStyle == 0L &&
                    !line.hasClusters &&
                    line.links == null &&
                    line.underlineColors == null &&
                    lineAnchors == null &&
                    cols <= MAX_PACKED_COLUMNS
            ) {
                addPlainLine(codes, cols, end, line.isWrapped, incrementPushes)
                return
            }
            styleEnd = 0
            uniform = true
            firstStyle = trailingStyle
            hasStyleData = false
        } else {
            val lineStyles = line.styles
            trailingStyle =
                if (cols == 0) 0L
                else if (bound < cols) line.clearStyleBits else lineStyles[cols - 1]
            // Blank cells erased with another background than the last cell's keep their styles.
            var se = bound
            while (se > end && lineStyles[se - 1] == trailingStyle) se--
            styleEnd = se
            firstStyle = if (cols == 0) 0L else lineStyles[0]
            var sameStyles = 1
            while (sameStyles < styleEnd && lineStyles[sameStyles] == firstStyle) sameStyles++
            uniform = sameStyles >= styleEnd
            hasStyleData = !uniform || (styleEnd > 0 && firstStyle != trailingStyle)
            if (
                !hasStyleData &&
                    trailingStyle == 0L &&
                    !line.hasClusters &&
                    line.links == null &&
                    line.underlineColors == null &&
                    lineAnchors == null &&
                    cols <= MAX_PACKED_COLUMNS
            ) {
                addPlainLine(codes, cols, end, line.isWrapped, incrementPushes)
                return
            }
        }
        addGeneralLine(
            line,
            codes,
            line.styles,
            cols,
            end,
            trailingStyle,
            styleEnd,
            uniform,
            firstStyle,
            hasStyleData,
            lineAnchors,
            incrementPushes,
        )
    }

    /**
     * Fast path for uniform default-style lines without clusters, links, underline colors, or
     * anchors.
     */
    private fun addPlainLine(
        codes: IntArray,
        cols: Int,
        end: Int,
        isWrapped: Boolean,
        incrementPushes: Boolean,
    ) {
        val estBytes = if (end == 0) OBJECT else OBJECT + ARRAY + end * 4
        val slotFlags = if (isWrapped) FLAG_WRAPPED.toByte() else 0
        if (size == capacity) {
            val h = head
            if ((flags[h].toInt() and MASK_DROP_SLOW) == 0) {
                bytes = bytes - lineBytes[h] + estBytes
                if ((colAndLen[h] and LEN_MASK) > 0) {
                    val ch = chunkHead
                    val remaining = chunkCounts[ch] - 1
                    chunkCounts[ch] = remaining
                    if (remaining == 0) retireOldestChunk()
                }
                colAndLen[h] = (cols shl 16) or end
                if (end > 0) codeLoc[h] = appendCodes(codes, end)
                lineBytes[h] = estBytes
                flags[h] = slotFlags
                val nextHead = h + 1
                head = if (nextHead == ringCap) 0 else nextHead
                if (incrementPushes) pushes++
                val budget = capacity * (BYTES_PER_LINE + cols * BYTES_PER_CELL)
                if (bytes > budget && size > 1) evictToBudget(budget)
                return
            }
            addPlainAfterSlowDrop(codes, cols, end, estBytes, slotFlags, incrementPushes)
            return
        }
        addPlainNotFull(codes, cols, end, estBytes, slotFlags, incrementPushes)
    }

    private fun addPlainNotFull(
        codes: IntArray,
        cols: Int,
        end: Int,
        estBytes: Int,
        slotFlags: Byte,
        incrementPushes: Boolean,
    ) {
        if (size == ringCap) growRing()
        val tail = physical(size)
        colAndLen[tail] = (cols shl 16) or end
        if (end > 0) codeLoc[tail] = appendCodes(codes, end)
        lineBytes[tail] = estBytes
        flags[tail] = slotFlags
        size++
        bytes += estBytes
        if (incrementPushes) pushes++
        val budget = capacity * (BYTES_PER_LINE + cols * BYTES_PER_CELL)
        if (bytes > budget && size > 1) evictToBudget(budget)
    }

    private fun addPlainAfterSlowDrop(
        codes: IntArray,
        cols: Int,
        end: Int,
        estBytes: Int,
        baseFlags: Byte,
        incrementPushes: Boolean,
    ) {
        val carriedAnchors = dropOldest(allowEmpty = true)
        val tail = physical(size)
        colAndLen[tail] = (cols shl 16) or end
        if (end > 0) codeLoc[tail] = appendCodes(codes, end)
        lineBytes[tail] = estBytes
        var slotFlags = baseFlags.toInt()
        if (carriedAnchors != null) {
            slotFlags = slotFlags or FLAG_ANCHORS
            val arr = anchors ?: arrayOfNulls<Array<Placement>>(ringCap).also { anchors = it }
            arr[tail] = carriedAnchors.toTypedArray()
        }
        flags[tail] = slotFlags.toByte()
        size++
        bytes += estBytes
        if (incrementPushes) pushes++
        val budget = capacity * (BYTES_PER_LINE + cols * BYTES_PER_CELL)
        if (bytes > budget && size > 1) evictToBudget(budget)
    }

    private fun addGeneralLine(
        line: Line,
        codes: IntArray,
        lineStyles: LongArray,
        cols: Int,
        end: Int,
        trailingStyle: Long,
        styleEnd: Int,
        uniform: Boolean,
        firstStyle: Long,
        hasStyleData: Boolean,
        lineAnchors: Array<Placement>?,
        incrementPushes: Boolean,
    ) {
        check(cols <= MAX_PACKED_COLUMNS) { "line width out of range: $cols" }
        val compactLinks = copyNonZero(line.links, end)
        val compactUnderlineColors = copyNonZero(line.underlineColors, end)

        var carriedAnchors: List<Placement>? = null
        if (size == capacity) {
            carriedAnchors = dropOldest(allowEmpty = true)
        } else if (size == ringCap) {
            growRing()
        }

        val tail = physical(size)
        colAndLen[tail] = (cols shl 16) or end
        var estBytes = OBJECT
        if (end > 0) {
            codeLoc[tail] = appendCodes(codes, end)
            estBytes += ARRAY + end * 4
        }

        var slotFlags = if (line.isWrapped) FLAG_WRAPPED else 0
        if (trailingStyle != 0L) {
            slotFlags = slotFlags or FLAG_TRAILING_STYLE
            val arr = trailingStyles ?: LongArray(ringCap).also { trailingStyles = it }
            arr[tail] = trailingStyle
        }
        if (hasStyleData) {
            val sLoc =
                if (uniform) {
                    slotFlags = slotFlags or FLAG_STYLES or FLAG_STYLES_UNIFORM
                    estBytes += ARRAY + 8
                    appendUniformStyle(firstStyle)
                } else {
                    slotFlags = slotFlags or FLAG_STYLES
                    estBytes += ARRAY + styleEnd * 8
                    appendStyles(lineStyles, styleEnd)
                }
            val locs = styleLoc ?: IntArray(ringCap).also { styleLoc = it }
            val cells = styledCells ?: IntArray(ringCap).also { styledCells = it }
            locs[tail] = sLoc
            cells[tail] = styleEnd
        }
        if (line.hasClusters) {
            val clusterBytes = storeClusters(tail, line, end)
            if (clusterBytes > 0) {
                slotFlags = slotFlags or FLAG_CLUSTERS
                estBytes += clusterBytes
            }
        }
        if (compactLinks != null) {
            slotFlags = slotFlags or FLAG_LINKS
            val arr = links ?: arrayOfNulls<IntArray>(ringCap).also { links = it }
            arr[tail] = compactLinks
            estBytes += ARRAY + compactLinks.size * 4
        }
        if (compactUnderlineColors != null) {
            slotFlags = slotFlags or FLAG_UNDERLINE_COLORS
            val arr =
                underlineColors ?: arrayOfNulls<IntArray>(ringCap).also { underlineColors = it }
            arr[tail] = compactUnderlineColors
            estBytes += ARRAY + compactUnderlineColors.size * 4
        }
        if (lineAnchors != null) {
            estBytes += ARRAY + lineAnchors.size * 4
        }
        val slotAnchors =
            if (carriedAnchors == null) {
                lineAnchors
            } else if (lineAnchors != null) {
                lineAnchors + carriedAnchors
            } else {
                carriedAnchors.toTypedArray()
            }
        if (slotAnchors != null) {
            slotFlags = slotFlags or FLAG_ANCHORS
            val arr = anchors ?: arrayOfNulls<Array<Placement>>(ringCap).also { anchors = it }
            arr[tail] = slotAnchors
        }

        lineBytes[tail] = estBytes
        flags[tail] = slotFlags.toByte()
        size++
        bytes += estBytes
        if (incrementPushes) pushes++

        val budget = capacity * (BYTES_PER_LINE + cols * BYTES_PER_CELL)
        if (bytes > budget && size > 1) evictToBudget(budget)
    }

    private fun storeClusters(slot: Int, line: Line, end: Int): Int {
        val array = line.clusters ?: return 0
        var count = 0
        var totalChars = 0
        for (column in 0 until end) {
            val cluster = array[column]
            if (cluster != null) {
                count++
                totalChars += cluster.length
            }
        }
        if (count == 0) return 0
        val buf = line.scratchBuffer(totalChars)
        val index = IntArray(count)
        var pos = 0
        var i = 0
        for (column in 0 until end) {
            val cluster = array[column] ?: continue
            val len = cluster.length
            cluster.toCharArray(buf, pos, 0, len)
            pos += len
            index[i++] = clusterEntry(column, pos)
        }
        val text = String(buf, 0, pos)
        val texts = clusterText ?: arrayOfNulls<String>(ringCap).also { clusterText = it }
        val indices = clusterIndex ?: arrayOfNulls<IntArray>(ringCap).also { clusterIndex = it }
        texts[slot] = text
        indices[slot] = index
        return OBJECT + ARRAY + pos * 2 + ARRAY + count * 4
    }

    private fun evictToBudget(budget: Long) {
        while (bytes > budget && size > 1) {
            val moved = dropOldest(allowEmpty = false)
            check(moved == null)
        }
    }

    private fun dropOldest(allowEmpty: Boolean): List<Placement>? {
        val h = head
        bytes -= lineBytes[h]
        if ((colAndLen[h] and LEN_MASK) > 0) {
            val ch = chunkHead
            val remaining = chunkCounts[ch] - 1
            chunkCounts[ch] = remaining
            if (remaining == 0) retireOldestChunk()
        }
        val f = flags[h].toInt()
        val droppedAnchors = if ((f and MASK_DROP_SLOW) != 0) clearDroppedSlot(h, f) else null
        val nextHead = h + 1
        head = if (nextHead == ringCap) 0 else nextHead
        size--
        if (droppedAnchors == null) return null
        return moveDroppedAnchors(droppedAnchors, allowEmpty)
    }

    private fun clearDroppedSlot(slot: Int, f: Int): Array<Placement>? {
        if ((f and FLAG_STYLES) != 0) {
            val sh = styleChunkHead
            val remaining = styleChunkCounts[sh] - 1
            styleChunkCounts[sh] = remaining
            if (remaining == 0) retireOldestStyleChunk()
        }
        if ((f and FLAG_CLUSTERS) != 0) {
            clusterText!![slot] = null
            clusterIndex!![slot] = null
        }
        if ((f and FLAG_LINKS) != 0) links!![slot] = null
        if ((f and FLAG_UNDERLINE_COLORS) != 0) underlineColors!![slot] = null
        if ((f and FLAG_ANCHORS) != 0) {
            val dropped = anchors!![slot]
            anchors!![slot] = null
            return dropped
        }
        return null
    }

    private fun moveDroppedAnchors(
        droppedAnchors: Array<Placement>,
        allowEmpty: Boolean,
    ): List<Placement>? {
        val moved = droppedAnchors.filter { it.isAlive && it.moveDown(1) }
        if (moved.isEmpty()) return null
        val targetSerial = firstSerial
        moved.forEach { it.moveToScrollback(targetSerial) }
        if (size > 0) {
            addAnchorsToSlot(head, moved)
            return null
        }
        check(allowEmpty)
        return moved
    }

    private fun addAnchorsToSlot(slot: Int, moved: List<Placement>) {
        if (moved.isEmpty()) return
        val anchorsArray = anchors ?: arrayOfNulls<Array<Placement>>(ringCap).also { anchors = it }
        val existing = if ((flags[slot].toInt() and FLAG_ANCHORS) != 0) anchorsArray[slot] else null
        anchorsArray[slot] = existing?.plus(moved) ?: moved.toTypedArray()
        flags[slot] = (flags[slot].toInt() or FLAG_ANCHORS).toByte()
    }

    private fun appendCodes(src: IntArray, len: Int): Int {
        var cur = activeChunk
        var off = writeOffset
        if (cur == null || off + len > cur.size) {
            cur = allocNewChunk(len)
            off = 0
        }
        if (len <= SHORT_COPY_LIMIT) {
            var dst = off
            for (i in 0 until len) cur[dst++] = src[i]
        } else {
            src.copyInto(cur, off, 0, len)
        }
        writeOffset = off + len
        chunkCounts[activeChunkIdx]++
        return ((firstChunkId + chunkCount - 1) shl CODE_CHUNK_SHIFT) or off
    }

    private fun allocNewChunk(minSize: Int): IntArray {
        check(chunkCount <= CHUNK_ID_MASK) { "too many live code chunks: $chunkCount" }
        if (chunkCount == chunks.size) growChunkRing()
        val cap = chunks.size
        var tailIdx = chunkHead + chunkCount
        if (tailIdx >= cap) tailIdx -= cap
        val chunk =
            if (minSize <= CODE_CHUNK_SIZE) {
                val reused = recycledChunk
                if (reused != null) {
                    recycledChunk = null
                    reused
                } else {
                    IntArray(CODE_CHUNK_SIZE)
                }
            } else {
                IntArray(minSize)
            }
        chunks[tailIdx] = chunk
        chunkCounts[tailIdx] = 0
        chunkCount++
        activeChunk = chunk
        activeChunkIdx = tailIdx
        writeOffset = 0
        return chunk
    }

    private fun retireOldestChunk() {
        val h = chunkHead
        val retired = chunks[h]
        chunks[h] = null
        if (retired != null && retired.size == CODE_CHUNK_SIZE && recycledChunk == null) {
            recycledChunk = retired
        }
        chunkCount--
        firstChunkId++
        if (chunkCount == 0) {
            chunkHead = 0
            activeChunk = null
            activeChunkIdx = 0
            writeOffset = 0
        } else {
            val next = h + 1
            chunkHead = if (next == chunks.size) 0 else next
        }
    }

    private fun growChunkRing() {
        val oldCap = chunks.size
        val newCap = if (oldCap == 0) 4 else oldCap * 2
        val newChunks = arrayOfNulls<IntArray>(newCap)
        val newCounts = IntArray(newCap)
        if (oldCap > 0) {
            val firstPart = oldCap - chunkHead
            chunks.copyInto(newChunks, 0, chunkHead, oldCap)
            chunkCounts.copyInto(newCounts, 0, chunkHead, oldCap)
            if (chunkHead > 0) {
                chunks.copyInto(newChunks, firstPart, 0, chunkHead)
                chunkCounts.copyInto(newCounts, firstPart, 0, chunkHead)
            }
        }
        chunks = newChunks
        chunkCounts = newCounts
        chunkHead = 0
    }

    private fun appendUniformStyle(style: Long): Int {
        var cur = activeStyleChunk
        var off = styleWriteOffset
        if (cur == null || off + 1 > cur.size) {
            cur = allocNewStyleChunk(1)
            off = 0
        }
        cur[off] = style
        styleWriteOffset = off + 1
        styleChunkCounts[activeStyleChunkIdx]++
        return ((firstStyleChunkId + styleChunkCount - 1) shl STYLE_CHUNK_SHIFT) or off
    }

    private fun appendStyles(src: LongArray, len: Int): Int {
        var cur = activeStyleChunk
        var off = styleWriteOffset
        if (cur == null || off + len > cur.size) {
            cur = allocNewStyleChunk(len)
            off = 0
        }
        if (len <= SHORT_COPY_LIMIT) {
            var dst = off
            for (i in 0 until len) cur[dst++] = src[i]
        } else {
            src.copyInto(cur, off, 0, len)
        }
        styleWriteOffset = off + len
        styleChunkCounts[activeStyleChunkIdx]++
        return ((firstStyleChunkId + styleChunkCount - 1) shl STYLE_CHUNK_SHIFT) or off
    }

    private fun allocNewStyleChunk(minSize: Int): LongArray {
        check(styleChunkCount <= STYLE_CHUNK_ID_MASK) {
            "too many live style chunks: $styleChunkCount"
        }
        if (styleChunkCount == styleChunks.size) growStyleChunkRing()
        val cap = styleChunks.size
        var tailIdx = styleChunkHead + styleChunkCount
        if (tailIdx >= cap) tailIdx -= cap
        val chunk =
            if (minSize <= STYLE_CHUNK_SIZE) {
                val reused = recycledStyleChunk
                if (reused != null) {
                    recycledStyleChunk = null
                    reused
                } else {
                    LongArray(STYLE_CHUNK_SIZE)
                }
            } else {
                LongArray(minSize)
            }
        styleChunks[tailIdx] = chunk
        styleChunkCounts[tailIdx] = 0
        styleChunkCount++
        activeStyleChunk = chunk
        activeStyleChunkIdx = tailIdx
        styleWriteOffset = 0
        return chunk
    }

    private fun retireOldestStyleChunk() {
        val h = styleChunkHead
        val retired = styleChunks[h]
        styleChunks[h] = null
        if (retired != null && retired.size == STYLE_CHUNK_SIZE && recycledStyleChunk == null) {
            recycledStyleChunk = retired
        }
        styleChunkCount--
        firstStyleChunkId++
        if (styleChunkCount == 0) {
            styleChunkHead = 0
            activeStyleChunk = null
            activeStyleChunkIdx = 0
            styleWriteOffset = 0
        } else {
            val next = h + 1
            styleChunkHead = if (next == styleChunks.size) 0 else next
        }
    }

    private fun growStyleChunkRing() {
        val oldCap = styleChunks.size
        val newCap = if (oldCap == 0) 4 else oldCap * 2
        val newChunks = arrayOfNulls<LongArray>(newCap)
        val newCounts = IntArray(newCap)
        if (oldCap > 0) {
            val firstPart = oldCap - styleChunkHead
            styleChunks.copyInto(newChunks, 0, styleChunkHead, oldCap)
            styleChunkCounts.copyInto(newCounts, 0, styleChunkHead, oldCap)
            if (styleChunkHead > 0) {
                styleChunks.copyInto(newChunks, firstPart, 0, styleChunkHead)
                styleChunkCounts.copyInto(newCounts, firstPart, 0, styleChunkHead)
            }
        }
        styleChunks = newChunks
        styleChunkCounts = newCounts
        styleChunkHead = 0
    }

    private fun growRing() {
        val oldCap = ringCap
        val newCap =
            if (oldCap == 0) minOf(capacity, INITIAL_RING_CAPACITY) else minOf(capacity, oldCap * 2)
        if (oldCap == 0) {
            colAndLen = IntArray(newCap)
            codeLoc = IntArray(newCap)
            lineBytes = IntArray(newCap)
            flags = ByteArray(newCap)
            ringCap = newCap
            head = 0
            return
        }
        colAndLen = unwrapIntArray(colAndLen, newCap)
        codeLoc = unwrapIntArray(codeLoc, newCap)
        lineBytes = unwrapIntArray(lineBytes, newCap)
        flags = unwrapByteArray(flags, newCap)
        trailingStyles = trailingStyles?.let { unwrapLongArray(it, newCap) }
        styleLoc = styleLoc?.let { unwrapIntArray(it, newCap) }
        styledCells = styledCells?.let { unwrapIntArray(it, newCap) }
        clusterText = clusterText?.let { unwrapObjectArray(it, arrayOfNulls(newCap)) }
        clusterIndex = clusterIndex?.let { unwrapObjectArray(it, arrayOfNulls(newCap)) }
        links = links?.let { unwrapObjectArray(it, arrayOfNulls(newCap)) }
        underlineColors = underlineColors?.let { unwrapObjectArray(it, arrayOfNulls(newCap)) }
        anchors = anchors?.let { unwrapObjectArray(it, arrayOfNulls(newCap)) }
        ringCap = newCap
        head = 0
    }

    private fun unwrapIntArray(old: IntArray, newCap: Int): IntArray {
        val next = IntArray(newCap)
        val firstPart = ringCap - head
        old.copyInto(next, 0, head, ringCap)
        if (head > 0) old.copyInto(next, firstPart, 0, head)
        return next
    }

    private fun unwrapLongArray(old: LongArray, newCap: Int): LongArray {
        val next = LongArray(newCap)
        val firstPart = ringCap - head
        old.copyInto(next, 0, head, ringCap)
        if (head > 0) old.copyInto(next, firstPart, 0, head)
        return next
    }

    private fun unwrapByteArray(old: ByteArray, newCap: Int): ByteArray {
        val next = ByteArray(newCap)
        val firstPart = ringCap - head
        old.copyInto(next, 0, head, ringCap)
        if (head > 0) old.copyInto(next, firstPart, 0, head)
        return next
    }

    private fun <T> unwrapObjectArray(old: Array<T?>, next: Array<T?>): Array<T?> {
        val firstPart = ringCap - head
        old.copyInto(next, 0, head, ringCap)
        if (head > 0) old.copyInto(next, firstPart, 0, head)
        return next
    }

    private fun physical(index: Int): Int {
        val slot = head + index
        return if (slot >= ringCap) slot - ringCap else slot
    }

    private fun resetStorage() {
        ringCap = 0
        head = 0
        size = 0
        bytes = 0L
        colAndLen = EMPTY_INTS
        codeLoc = EMPTY_INTS
        lineBytes = EMPTY_INTS
        flags = EMPTY_BYTES
        trailingStyles = null
        styleLoc = null
        styledCells = null
        clusterText = null
        clusterIndex = null
        links = null
        underlineColors = null
        anchors = null
        chunks = EMPTY_CHUNKS
        chunkCounts = EMPTY_INTS
        chunkHead = 0
        chunkCount = 0
        firstChunkId = 0
        activeChunk = null
        activeChunkIdx = 0
        writeOffset = 0
        recycledChunk = null
        styleChunks = EMPTY_STYLE_CHUNKS
        styleChunkCounts = EMPTY_INTS
        styleChunkHead = 0
        styleChunkCount = 0
        firstStyleChunkId = 0
        activeStyleChunk = null
        activeStyleChunkIdx = 0
        styleWriteOffset = 0
        recycledStyleChunk = null
    }

    /** Removes every line, deleting their image placements. */
    fun clear() {
        generation++
        val oldAnchors = anchors
        val oldFlags = flags
        val oldHead = head
        val oldSize = size
        val oldCap = ringCap
        resetStorage()
        if (oldAnchors != null) {
            var slot = oldHead
            for (i in 0 until oldSize) {
                if ((oldFlags[slot].toInt() and FLAG_ANCHORS) != 0) {
                    oldAnchors[slot]?.forEach { it.kill() }
                }
                if (++slot == oldCap) slot = 0
            }
        }
    }

    /**
     * Forgets [placement], which was deleted while its line was here, so that the line does not
     * keep it.
     */
    fun unanchor(placement: Placement) {
        val index = placement.scrollbackSerial - firstSerial
        if (index !in 0 until size) return
        val slot = physical(index.toInt())
        if ((flags[slot].toInt() and FLAG_ANCHORS) == 0) return
        val anchorsArray = anchors ?: return
        val placements = anchorsArray[slot] ?: return
        val pos = placements.indexOfFirst { it === placement }
        if (pos < 0) return
        if (placements.size == 1) {
            anchorsArray[slot] = null
            flags[slot] = (flags[slot].toInt() and FLAG_ANCHORS.inv()).toByte()
        } else {
            anchorsArray[slot] =
                Array(placements.size - 1) { placements[if (it < pos) it else it + 1] }
        }
    }

    fun forEachLink(action: (Int) -> Unit) {
        val linksArray = links ?: return
        var slot = head
        for (i in 0 until size) {
            if ((flags[slot].toInt() and FLAG_LINKS) != 0) {
                linksArray[slot]?.forEach { if (it != 0) action(it) }
            }
            if (++slot == ringCap) slot = 0
        }
    }

    /**
     * Replaces the lines with [newLines], oldest first, keeping the newest that fit. Their image
     * placements move here; the placements of the lines replaced must already have moved to
     * [newLines] (reflow takes them along). The placements of the lines that do not fit move down
     * to the first line kept, or to [nextLine], the line after [newLines] on the screen, if none is
     * kept, unless none of their rows are left there (docs/decisions/0080).
     */
    fun replaceAll(newLines: List<Line>, nextLine: Line) {
        generation++
        resetStorage()
        val dropped = newLines.size - minOf(newLines.size, capacity)
        val target = newLines.getOrElse(dropped) { nextLine }
        for (index in 0 until dropped) {
            newLines[index].takeAnchors()?.forEach {
                if (it.moveDown(dropped - index)) target.anchor(it, it.column)
            }
        }
        for (line in newLines.subList(dropped, newLines.size)) {
            addLine(line, line.takeAnchors(), incrementPushes = false)
        }
        // The serials are given once the budget has dropped what it drops.
        val anchorsArray = anchors ?: return
        val baseSerial = firstSerial
        var slot = head
        for (index in 0 until size) {
            if ((flags[slot].toInt() and FLAG_ANCHORS) != 0) {
                anchorsArray[slot]?.forEach { it.moveToScrollback(baseSerial + index) }
            }
            if (++slot == ringCap) slot = 0
        }
    }

    fun toList(): List<Line> = List(size) { this[it] }

    /** The number of placements that the scrollback holds, for tests. */
    fun anchorCount(): Int {
        val anchorsArray = anchors ?: return 0
        var count = 0
        var slot = head
        for (i in 0 until size) {
            if ((flags[slot].toInt() and FLAG_ANCHORS) != 0) {
                count += anchorsArray[slot]?.size ?: 0
            }
            if (++slot == ringCap) slot = 0
        }
        return count
    }

    /** An estimate of the memory the lines take. */
    fun estimatedBytes(): Long = bytes

    private fun copyNonZero(array: IntArray?, end: Int): IntArray? {
        if (array == null || end == 0) return null
        for (i in 0 until end) {
            if (array[i] != 0) return array.copyOf(end)
        }
        return null
    }

    companion object {
        /**
         * The memory budget per line and per cell, by [estimatedBytes]: 15.8 MiB for the default
         * 10,000 lines of 120 columns, within the worst-case target of 16 MiB of
         * docs/decisions/0089. Lines with a different color in every cell take about 1490 bytes at
         * 120 columns, and text with a two-unit cluster in every cell about 1540, within the 1656
         * of the budget, so only lines with more (long clusters, or hyperlinks and colors in every
         * cell) make the scrollback keep fewer lines.
         */
        const val BYTES_PER_LINE = 96L
        const val BYTES_PER_CELL = 13L

        // Per-object and per-array overhead used in the conservative per-line memory estimate.
        private const val OBJECT = 16
        private const val ARRAY = 16

        /**
         * The bits of an entry of [clusterIndex] below the column: enough for the end of the
         * clusters of a whole line, at most [TerminalLimits.MAX_DIMENSION] ×
         * [Line.MAX_CLUSTER_LENGTH] = 65536 units.
         */
        private const val CLUSTER_COLUMN_SHIFT = 17
        private const val CLUSTER_END_MASK = (1 shl CLUSTER_COLUMN_SHIFT) - 1

        /** Packs the [column] of a cluster and its [end] in the joined text into one int. */
        private fun clusterEntry(column: Int, end: Int): Int =
            (column shl CLUSTER_COLUMN_SHIFT) or end

        /** Unpacks joined clusters into a per-column array of length [columns]. */
        private fun expandClusters(columns: Int, text: String, index: IntArray): Array<String?> {
            val clusters = arrayOfNulls<String>(columns)
            var start = 0
            for (entry in index) {
                val end = entry and CLUSTER_END_MASK
                clusters[entry ushr CLUSTER_COLUMN_SHIFT] = text.substring(start, end)
                start = end
            }
            return clusters
        }

        private const val INITIAL_RING_CAPACITY = 16
        private const val MAX_PACKED_COLUMNS = 0xFFFF
        private const val LEN_MASK = 0xFFFF
        private const val SHORT_COPY_LIMIT = 32

        private const val CODE_CHUNK_SHIFT = 12
        private const val CODE_CHUNK_SIZE = 1 shl CODE_CHUNK_SHIFT
        private const val OFFSET_MASK = CODE_CHUNK_SIZE - 1
        private const val CHUNK_ID_MASK = (1 shl (32 - CODE_CHUNK_SHIFT)) - 1

        private const val STYLE_CHUNK_SHIFT = 11
        private const val STYLE_CHUNK_SIZE = 1 shl STYLE_CHUNK_SHIFT
        private const val STYLE_OFFSET_MASK = STYLE_CHUNK_SIZE - 1
        private const val STYLE_CHUNK_ID_MASK = (1 shl (32 - STYLE_CHUNK_SHIFT)) - 1

        private const val FLAG_WRAPPED = 1 shl 0
        private const val FLAG_STYLES = 1 shl 1
        private const val FLAG_CLUSTERS = 1 shl 2
        private const val FLAG_LINKS = 1 shl 3
        private const val FLAG_UNDERLINE_COLORS = 1 shl 4
        private const val FLAG_ANCHORS = 1 shl 5
        private const val FLAG_TRAILING_STYLE = 1 shl 6
        private const val FLAG_STYLES_UNIFORM = 1 shl 7
        private const val MASK_DROP_SLOW =
            FLAG_STYLES or FLAG_CLUSTERS or FLAG_LINKS or FLAG_UNDERLINE_COLORS or FLAG_ANCHORS

        private val EMPTY_INTS = IntArray(0)
        private val EMPTY_BYTES = ByteArray(0)
        private val EMPTY_CHUNKS = emptyArray<IntArray?>()
        private val EMPTY_STYLE_CHUNKS = emptyArray<LongArray?>()
    }
}

/** The grid of one screen (main or alternate). Rows are numbered from 0 at the top. */
internal class ScreenBuffer(
    columns: Int,
    rows: Int,
    /** Where lines scrolled off the top go, or null for the alternate screen. */
    private val scrollback: Scrollback?,
) {
    var columns: Int = columns
        private set

    /**
     * The rows as a ring: row 0 is at [start]. Scrolling the whole screen, which output does on
     * every line at the bottom, only moves [start].
     */
    private var lines: Array<Line> = Array(rows) { Line(columns) }
    private var start = 0

    val rows: Int
        get() = lines.size

    operator fun get(row: Int): Line = lines[physical(row)]

    private operator fun set(row: Int, line: Line) {
        lines[physical(row)] = line
    }

    private fun physical(row: Int): Int {
        val index = start + row
        return if (index >= lines.size) index - lines.size else index
    }

    fun forEachLine(action: (Line) -> Unit) {
        for (row in 0 until rows) action(this[row])
    }

    /**
     * Scrolls rows [top, bottom] up by [count], filling the bottom with blank lines. If
     * [saveToScrollback] and the region starts at the top of the screen, the lines that leave the
     * screen are kept in the scrollback, with their image placements; without a scrollback to keep
     * them, the placements that still have rows on the screen move down to the new top row. In
     * other cases (deleting lines, a region below the top) their placements are deleted.
     */
    fun scrollUp(top: Int, bottom: Int, count: Int, style: CellStyle, saveToScrollback: Boolean) {
        val height = bottom - top + 1
        val n = minOf(count, height)
        if (n <= 0) return
        val scrollOffTheTop = saveToScrollback && top == 0
        val scrollback = scrollback?.takeIf { scrollOffTheTop && it.capacity > 0 }
        // Placements whose lines leave the top of the screen without going to the scrollback, and
        // which still have rows on the screen (docs/decisions/0080).
        var moved: ArrayList<Placement>? = null
        for (i in 0 until n) {
            val line = this[top + i]
            // The scrollback keeps a compact copy, so the line is reused for the new row.
            when {
                scrollback != null -> scrollback.push(line)
                scrollOffTheTop -> {
                    val anchors = line.takeAnchors()
                    if (anchors != null) {
                        moved = anchors.filterTo(moved ?: ArrayList()) { it.moveDown(n - i) }
                    }
                }
                else -> line.killAnchors()
            }
            line.clear(style.erased())
        }
        rotate(top, bottom, n)
        // Row 0 is the line that was row n, or a new blank line if all of them scrolled off.
        moved?.forEach { this[0].anchor(it, it.column) }
    }

    /** Scrolls rows [top, bottom] down by [count], filling the top with blank lines. */
    fun scrollDown(top: Int, bottom: Int, count: Int, style: CellStyle) {
        val height = bottom - top + 1
        val n = minOf(count, height)
        if (n <= 0) return
        for (i in 0 until n) {
            val line = this[bottom - i]
            line.killAnchors()
            line.clear(style.erased())
        }
        rotate(top, bottom, height - n)
    }

    /** Erases every row, deleting the image placements anchored to them. */
    fun eraseAll(style: CellStyle) {
        for (line in lines) {
            line.killAnchors()
            line.clear(style.erased())
        }
    }

    /**
     * Replaces the rows with [newLines], which have [newColumns] cells each. The image placements
     * of the rows replaced must already have moved to [newLines].
     */
    fun replaceLines(newLines: List<Line>, newColumns: Int) {
        lines = newLines.toTypedArray()
        start = 0
        columns = newColumns
    }

    fun toList(): List<Line> = List(rows) { this[it] }

    /**
     * Resizes without reflow. Rows are added and removed at the bottom. Image placements stay on
     * their rows, unless their row or column is gone.
     */
    fun resize(newColumns: Int, newRows: Int) {
        val old = toList()
        lines =
            Array(newRows) { row ->
                if (row < old.size) {
                    old[row].resized(newColumns).also { old[row].moveAnchorsTo(it) }
                } else {
                    Line(newColumns)
                }
            }
        for (row in newRows until old.size) old[row].killAnchors()
        start = 0
        columns = newColumns
    }

    /** Rotates rows [top, bottom] so that row top + [n] becomes row top. */
    private fun rotate(top: Int, bottom: Int, n: Int) {
        val height = bottom - top + 1
        val shift = n % height
        if (shift == 0) return
        if (height == rows) {
            start = physical(shift)
            return
        }
        // A scrolling region: rotate in place by three reversals.
        reverse(top, top + shift - 1)
        reverse(top + shift, bottom)
        reverse(top, bottom)
    }

    private fun reverse(from: Int, to: Int) {
        var i = from
        var j = to
        while (i < j) {
            val line = this[i]
            this[i] = this[j]
            this[j] = line
            i++
            j--
        }
    }
}
