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

import com.google.vtfx.core.parser.Parser
import com.google.vtfx.core.parser.ParserHandler

/**
 * Runs the same input through an [Emulator] using the bulk printing fast paths and a reference
 * [Emulator] whose [ParserHandler] routes bulk printing through [Emulator.print] one character at a
 * time, and checks that both stay in the exact same state.
 *
 * Shared by [com.google.vtfx.core.fuzz.TerminalFuzzer] and unit tests (docs/design/testing.md
 * section 7).
 */
internal class PrintFastPathPair(
    columns: Int,
    rows: Int,
    limits: TerminalLimits,
    ambiguousWidth: AmbiguousWidth,
) {
    val fast: Emulator =
        Emulator(
            columns,
            rows,
            limits,
            ambiguousWidth,
            TerminalColorScheme.Dark,
            CursorStyle.Default,
            acceptsProgramStatuses = true,
        ) {}
    val reference: Emulator =
        Emulator(
            columns,
            rows,
            limits,
            ambiguousWidth,
            TerminalColorScheme.Dark,
            CursorStyle.Default,
            acceptsProgramStatuses = true,
        ) {}
    private val fastParser = Parser(fast, limits.maxStringLength)
    private val referenceParser = Parser(CharacterByCharacter(reference), limits.maxStringLength)

    fun write(bytes: ByteArray) {
        fastParser.parse(bytes, 0, bytes.size)
        referenceParser.parse(bytes, 0, bytes.size)
    }

    fun write(bytes: ByteArray, offset: Int, length: Int) {
        fastParser.parse(bytes, offset, length)
        referenceParser.parse(bytes, offset, length)
    }

    fun write(text: String) {
        write(text.toByteArray(Charsets.UTF_8))
    }

    fun resize(columns: Int, rows: Int) {
        fast.resize(columns, rows)
        reference.resize(columns, rows)
    }

    fun checkSameState(context: String) {
        checkSameEmulatorState(fast, reference, context)
    }

    /** Passes everything to [emulator], but prints ASCII and UTF-8 one character at a time. */
    private class CharacterByCharacter(private val emulator: Emulator) : ParserHandler by emulator {
        override fun printAscii(bytes: ByteArray, from: Int, to: Int) {
            for (i in from until to) emulator.print(bytes[i].toInt())
        }

        override fun printUtf8(bytes: ByteArray, from: Int, to: Int): Int = from
    }

    companion object {
        fun checkSameEmulatorState(actual: Emulator, expected: Emulator, context: String) {
            check(actual.columns == expected.columns) {
                "$context: columns actual=${actual.columns} expected=${expected.columns}"
            }
            check(actual.rows == expected.rows) {
                "$context: rows actual=${actual.rows} expected=${expected.rows}"
            }
            check(actual.isAlternateScreen == expected.isAlternateScreen) {
                "$context: isAlternateScreen actual=${actual.isAlternateScreen} expected=${expected.isAlternateScreen}"
            }
            check(actual.cursorX == expected.cursorX) {
                "$context: cursorX actual=${actual.cursorX} expected=${expected.cursorX}"
            }
            check(actual.cursorY == expected.cursorY) {
                "$context: cursorY actual=${actual.cursorY} expected=${expected.cursorY}"
            }
            check(actual.pendingWrap == expected.pendingWrap) {
                "$context: pendingWrap actual=${actual.pendingWrap} expected=${expected.pendingWrap}"
            }
            check(actual.lineChanges == expected.lineChanges) {
                "$context: lineChanges actual=${actual.lineChanges} expected=${expected.lineChanges}"
            }
            check(actual.lastPrinted == expected.lastPrinted) {
                "$context: lastPrinted actual=${actual.lastPrinted} expected=${expected.lastPrinted}"
            }
            for (row in 0 until expected.rows) {
                checkSameLine(
                    actual.screen[row],
                    expected.screen[row],
                    "$context: screen row $row",
                )
            }
            check(actual.scrollback.size == expected.scrollback.size) {
                "$context: scrollback size actual=${actual.scrollback.size} expected=${expected.scrollback.size}"
            }
            check(actual.scrollback.estimatedBytes() == expected.scrollback.estimatedBytes()) {
                "$context: scrollback estimatedBytes actual=${actual.scrollback.estimatedBytes()} expected=${expected.scrollback.estimatedBytes()}"
            }
            for (i in 0 until expected.scrollback.size) {
                check(actual.scrollback.isWrapped(i) == expected.scrollback.isWrapped(i)) {
                    "$context: scrollback row $i isWrapped actual=${actual.scrollback.isWrapped(i)} expected=${expected.scrollback.isWrapped(i)}"
                }
                checkSameLine(
                    actual.scrollback[i],
                    expected.scrollback[i],
                    "$context: scrollback row $i",
                )
            }
        }

        private fun checkSameLine(actual: Line, expected: Line, location: String) {
            check(actual.contentEquals(expected)) { "$location: content differs" }
            check(actual.isWrapped == expected.isWrapped) {
                "$location: isWrapped actual=${actual.isWrapped} expected=${expected.isWrapped}"
            }
            check(actual.touchedEnd == expected.touchedEnd) {
                "$location: touchedEnd actual=${actual.touchedEnd} expected=${expected.touchedEnd}"
            }
            check(actual.allClearStyle == expected.allClearStyle) {
                "$location: allClearStyle actual=${actual.allClearStyle} expected=${expected.allClearStyle}"
            }
            check(actual.clearStyleBits == expected.clearStyleBits) {
                "$location: clearStyleBits actual=${actual.clearStyleBits} expected=${expected.clearStyleBits}"
            }
        }
    }
}
