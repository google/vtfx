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

import java.util.Random
import org.junit.Test

/**
 * Checks that [Emulator.printAscii], which writes plain text directly into the cells
 * (docs/decisions/0089), leaves the same state as printing each character with [Emulator.print].
 */
class PrintAsciiTest {
    @Test
    fun bulkPrintingMatchesPrintingEachCharacter() {
        val random = Random(SEED)
        repeat(ITERATIONS) { iteration ->
            val columns = 1 + random.nextInt(12)
            val rows = 1 + random.nextInt(4)
            val pair =
                PrintFastPathPair(
                    columns,
                    rows,
                    TerminalLimits(scrollbackLines = 8),
                    AmbiguousWidth.Narrow,
                )

            repeat(8) { pair.write(chunk(random)) }

            pair.checkSameState("iteration $iteration")
        }
    }

    private fun chunk(random: Random): ByteArray {
        val text = StringBuilder()
        repeat(1 + random.nextInt(6)) {
            text.append(PIECES[random.nextInt(PIECES.size)])
            if (random.nextBoolean()) {
                repeat(random.nextInt(20)) { text.append(('!' + random.nextInt(94))) }
            }
        }
        return text.toString().toByteArray(Charsets.UTF_8)
    }

    private companion object {
        const val SEED = 20261012L
        const val ITERATIONS = 2000

        /** Output that interacts with plain text: wrapping, wide characters, modes, and styles. */
        val PIECES =
            listOf(
                "",
                "\r",
                "\n",
                "\b",
                "\t",
                "あ",
                "e\u0301",
                "\uD83C\uDDEF",
                "\u001b[1;31m",
                "\u001b[0m",
                "\u001b[4:3;58;5;3m",
                "\u001b[59m",
                "\u001b[4h",
                "\u001b[4l",
                "\u001b[?7l",
                "\u001b[?7h",
                "\u001b(0",
                "\u001b(B",
                "\u000e",
                "\u000f",
                "\u001b[2b",
                "\u001b[H",
                "\u001b[3G",
                "\u001b]8;;http://a\u0007",
                "\u001b]8;;\u0007",
                "\u001b[1;2r",
                "\u001b[r",
                "\u001b[?1049h",
                "\u001b[?1049l",
                "\u001b[2J",
                "\u001b[K",
            )
    }
}
