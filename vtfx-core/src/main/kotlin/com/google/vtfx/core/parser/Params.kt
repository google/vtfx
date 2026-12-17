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

package com.google.vtfx.core.parser

import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.core.ProtocolLimits

/**
 * The numeric parameters of a control sequence.
 *
 * An omitted parameter is 0, which the control functions treat as their default, as ECMA-48
 * specifies. Parameters separated by ':' are sub-parameters of the preceding parameter (ITU T.416,
 * used by SGR). Values are clamped to [ProtocolLimits.MAX_PARAMETER], and parameters beyond
 * [MAX_COUNT] are dropped, so that a hostile sequence cannot overflow or grow without bound.
 */
internal class Params {
    private val values = IntArray(MAX_COUNT)
    // Cached from ProtocolLimits (a plain val for cross-module compatibility, docs/decisions/0087)
    // so hot parameter loops do not call the getter on every digit.
    private val maxParameter = ProtocolLimits.MAX_PARAMETER
    // Bit i is set iff parameter i was separated from the preceding one by ':'. Fits in an Int
    // because MAX_COUNT is 32.
    private var subParameterBits = 0
    private var started = false
    private var index = 0

    /** The number of parameters. */
    var size: Int = 0
        private set

    /** Whether any parameter in this sequence was separated by ':'. */
    val hasSubParameters: Boolean
        get() = subParameterBits != 0

    /** Returns the parameter at [i], or 0 if it is absent. */
    operator fun get(i: Int): Int = if (i < size) values[i] else 0

    /** Returns the parameter at [i], or [default] if it is absent or 0. */
    fun getOrDefault(i: Int, default: Int): Int {
        val value = get(i)
        return if (value == 0) default else value
    }

    /** Returns whether the parameter at [i] was separated from the previous one by ':'. */
    fun isSubParameter(i: Int): Boolean =
        subParameterBits != 0 && i >= 0 && i < size && (subParameterBits and (1 shl i)) != 0

    internal fun clear() {
        // Each entry is reset when the sequence reaches it, so that clearing, which every escape
        // sequence does, takes constant time.
        values[0] = 0
        subParameterBits = 0
        started = false
        index = 0
        size = 0
    }

    /**
     * Marks the parameter list empty for immediate dispatch of a parameterless sequence that stays
     * in the ground state. Subsequent incremental parsing must still start with [clear] or [accept]
     * with `fresh = true`.
     */
    internal fun clearEmpty() {
        subParameterBits = 0
        size = 0
    }

    internal fun addDigit(digit: Int) {
        started = true
        if (index >= MAX_COUNT) return
        val max = maxParameter
        val value = values[index] * 10 + digit
        values[index] = if (value > max) max else value
    }

    internal fun nextParameter(isSubParameter: Boolean) {
        started = true
        // Saturates rather than counts every separator, so that a sequence of 2^31 separators
        // cannot overflow the index.
        if (index >= MAX_COUNT) return
        index++
        if (index < MAX_COUNT) {
            values[index] = 0
            if (isSubParameter) subParameterBits = subParameterBits or (1 shl index)
        }
    }

    /**
     * Takes the parameter bytes ('0' to '9', ';', and ':') of [bytes] from [from], up to [to] or
     * the first other byte, as [addDigit] and [nextParameter] do for each, and returns the index
     * after them. When [fresh] is true, starts a new parameter list without requiring a prior
     * [clear]; otherwise continues the sequence already in progress. In both cases, leaves [Params]
     * ready for immediate dispatch (with [size] set) and for further incremental parsing.
     */
    internal fun accept(bytes: ByteArray, from: Int, to: Int, fresh: Boolean): Int {
        val values = values
        val maxParameter = maxParameter
        var index: Int
        var current: Int
        var subBits: Int
        if (fresh) {
            index = 0
            current = 0
            subBits = 0
        } else {
            index = this.index
            current = if (index < MAX_COUNT) values[index] else 0
            subBits = subParameterBits
        }
        var i = from
        while (i < to) {
            val byte = bytes[i].toInt()
            val digit = byte - '0'.code
            if (digit <= 9 && digit >= 0) {
                val next = current * 10 + digit
                current = if (next > maxParameter) maxParameter else next
            } else if (byte == ';'.code) {
                if (index < MAX_COUNT) {
                    values[index] = current
                    index++
                    current = 0
                }
            } else if (byte == ':'.code) {
                if (index < MAX_COUNT) {
                    values[index] = current
                    index++
                    current = 0
                    if (index < MAX_COUNT) subBits = subBits or (1 shl index)
                }
            } else {
                break
            }
            i++
        }
        if (i > from) {
            if (index < MAX_COUNT) values[index] = current
            started = true
            this.index = index
            subParameterBits = subBits
            size = if (index < MAX_COUNT) index + 1 else MAX_COUNT
        } else if (fresh) {
            clear()
        }
        return i
    }

    /** Fixes [size] once the sequence is complete. */
    internal fun finish() {
        size = if (started) minOf(index + 1, MAX_COUNT) else 0
    }

    override fun toString(): String =
        (0 until size).joinToString("") { i ->
            (if (i == 0) "" else if (isSubParameter(i)) ":" else ";") + values[i]
        }

    companion object {
        const val MAX_COUNT: Int = 32

        init {
            // subParameterBits packs one bit per parameter into a 32-bit Int.
            check(MAX_COUNT in 1..Int.SIZE_BITS)
        }
    }
}
