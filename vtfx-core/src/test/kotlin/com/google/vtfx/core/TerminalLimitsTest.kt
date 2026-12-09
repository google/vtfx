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

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import org.junit.Test

class TerminalLimitsTest {
    @Test
    fun limitsWithSameValuesAreEqualAndHaveSameHashCode() {
        val first = TerminalLimits(scrollbackLines = 500, maxStringLength = 1024, maxImageBytes = 0)
        val second =
            TerminalLimits(scrollbackLines = 500, maxStringLength = 1024, maxImageBytes = 0)

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertEquals(TerminalLimits(), TerminalLimits())
        assertEquals(TerminalLimits().hashCode(), TerminalLimits().hashCode())
    }

    @Test
    fun limitsDifferingInAnyPropertyAreNotEqual() {
        val base =
            TerminalLimits(scrollbackLines = 500, maxStringLength = 1024, maxImageBytes = 4096)

        assertNotEquals(
            base,
            TerminalLimits(scrollbackLines = 501, maxStringLength = 1024, maxImageBytes = 4096),
        )
        assertNotEquals(
            base,
            TerminalLimits(scrollbackLines = 500, maxStringLength = 2048, maxImageBytes = 4096),
        )
        assertNotEquals(
            base,
            TerminalLimits(scrollbackLines = 500, maxStringLength = 1024, maxImageBytes = 0),
        )
        assertFalse(base.equals(null))
        assertFalse(base.equals("not limits"))
    }

    @Test
    fun toStringIncludesAllProperties() {
        val limits =
            TerminalLimits(scrollbackLines = 100, maxStringLength = 200, maxImageBytes = 300)

        assertEquals(
            "TerminalLimits(scrollbackLines=100, maxStringLength=200, maxImageBytes=300)",
            limits.toString(),
        )
    }

    @Test
    fun outOfRangeArgumentsAreRejected() {
        assertFailsWith<IllegalArgumentException> { TerminalLimits(scrollbackLines = -1) }
        assertFailsWith<IllegalArgumentException> {
            TerminalLimits(scrollbackLines = TerminalLimits.MAX_SCROLLBACK_LINES + 1)
        }
        assertFailsWith<IllegalArgumentException> { TerminalLimits(maxStringLength = -1) }
        assertFailsWith<IllegalArgumentException> {
            TerminalLimits(maxStringLength = TerminalLimits.MAX_STRING_LENGTH + 1)
        }
        assertFailsWith<IllegalArgumentException> { TerminalLimits(maxImageBytes = -1) }
        assertFailsWith<IllegalArgumentException> {
            TerminalLimits(maxImageBytes = TerminalLimits.MAX_IMAGE_BYTES + 1)
        }
    }
}
