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

package com.google.vtfx.gate

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import org.junit.Test

class GatePolicyTest {
    @Test
    fun policiesWithSameValuesAreEqualAndHaveSameHashCode() {
        val first =
            GatePolicy(
                allowClipboardWrite = true,
                maxClipboardWriteLength = 1024,
                allowClipboardRead = true,
                maxClipboardReadLength = 512,
                urlSchemes = setOf("HTTPS", "http"),
            )
        val second =
            GatePolicy(
                allowClipboardWrite = true,
                maxClipboardWriteLength = 1024,
                allowClipboardRead = true,
                maxClipboardReadLength = 512,
                urlSchemes = setOf("http", "https"),
            )

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertEquals(GatePolicy(), GatePolicy())
        assertEquals(GatePolicy().hashCode(), GatePolicy().hashCode())
    }

    @Test
    fun policiesDifferingInAnyPropertyAreNotEqual() {
        val base =
            GatePolicy(
                allowClipboardWrite = true,
                maxClipboardWriteLength = 1024,
                allowClipboardRead = false,
                maxClipboardReadLength = 512,
                urlSchemes = setOf("https"),
            )

        assertNotEquals(
            base,
            GatePolicy(
                allowClipboardWrite = false,
                maxClipboardWriteLength = 1024,
                allowClipboardRead = false,
                maxClipboardReadLength = 512,
                urlSchemes = setOf("https"),
            ),
        )
        assertNotEquals(
            base,
            GatePolicy(
                allowClipboardWrite = true,
                maxClipboardWriteLength = 2048,
                allowClipboardRead = false,
                maxClipboardReadLength = 512,
                urlSchemes = setOf("https"),
            ),
        )
        assertNotEquals(
            base,
            GatePolicy(
                allowClipboardWrite = true,
                maxClipboardWriteLength = 1024,
                allowClipboardRead = true,
                maxClipboardReadLength = 512,
                urlSchemes = setOf("https"),
            ),
        )
        assertNotEquals(
            base,
            GatePolicy(
                allowClipboardWrite = true,
                maxClipboardWriteLength = 1024,
                allowClipboardRead = false,
                maxClipboardReadLength = 256,
                urlSchemes = setOf("https"),
            ),
        )
        assertNotEquals(
            base,
            GatePolicy(
                allowClipboardWrite = true,
                maxClipboardWriteLength = 1024,
                allowClipboardRead = false,
                maxClipboardReadLength = 512,
                urlSchemes = setOf("http", "https"),
            ),
        )
        assertFalse(base.equals(null))
        assertFalse(base.equals("not a policy"))
    }

    @Test
    fun toStringIncludesAllProperties() {
        val policy =
            GatePolicy(
                allowClipboardWrite = true,
                maxClipboardWriteLength = 100,
                allowClipboardRead = false,
                maxClipboardReadLength = 200,
                urlSchemes = setOf("https"),
            )

        assertEquals(
            "GatePolicy(allowClipboardWrite=true, maxClipboardWriteLength=100, " +
                "allowClipboardRead=false, maxClipboardReadLength=200, urlSchemes=[https])",
            policy.toString(),
        )
    }

    @Test
    fun invalidArgumentsAreRejected() {
        assertFailsWith<IllegalArgumentException> { GatePolicy(maxClipboardWriteLength = -1) }
        assertFailsWith<IllegalArgumentException> { GatePolicy(maxClipboardReadLength = -1) }
        assertFailsWith<IllegalArgumentException> { GatePolicy(urlSchemes = setOf("file")) }
        assertFailsWith<IllegalArgumentException> { GatePolicy(urlSchemes = setOf("https:")) }
    }
}
