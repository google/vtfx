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

import java.lang.reflect.Modifier
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import org.junit.Test

class KeyStrokeTest {
    @Test
    fun specialComparesByValue() {
        val a = KeyStroke.Special(TerminalKey.Up, KeyModifiers.of(ctrl = true))
        val same = KeyStroke.Special(TerminalKey.Up, KeyModifiers.of(ctrl = true))
        val defaultMod = KeyStroke.Special(TerminalKey.Up)
        val explicitNone = KeyStroke.Special(TerminalKey.Up, KeyModifiers.None)

        assertEquals(a, same)
        assertEquals(a.hashCode(), same.hashCode())
        assertEquals(defaultMod, explicitNone)
        assertEquals(defaultMod.hashCode(), explicitNone.hashCode())
        assertNotEquals(a, KeyStroke.Special(TerminalKey.Down, KeyModifiers.of(ctrl = true)))
        assertNotEquals(a, defaultMod)
        assertNotEquals<Any>(a, "not a stroke")
        assertNotEquals<KeyStroke>(
            a,
            KeyStroke.Character('a'.code, KeyModifiers.None, 'a'.code, null),
        )
    }

    @Test
    fun specialToStringIncludesKeyAndModifiers() {
        assertEquals(
            "Special(key=Up, modifiers=KeyModifiers(Ctrl))",
            KeyStroke.Special(TerminalKey.Up, KeyModifiers.of(ctrl = true)).toString(),
        )
        assertEquals(
            "Special(key=Escape, modifiers=KeyModifiers())",
            KeyStroke.Special(TerminalKey.Escape).toString(),
        )
    }

    @Test
    fun characterComparesByValue() {
        val shift = KeyModifiers.of(shift = true)
        val a = KeyStroke.Character('!'.code, shift, '1'.code, '1'.code)
        val same = KeyStroke.Character('!'.code, shift, '1'.code, '1'.code)
        val nullBase = KeyStroke.Character('!'.code, shift, '1'.code, null)
        val nullBaseSame = KeyStroke.Character('!'.code, shift, '1'.code, null)

        assertEquals(a, same)
        assertEquals(a.hashCode(), same.hashCode())
        assertEquals(nullBase, nullBaseSame)
        assertEquals(nullBase.hashCode(), nullBaseSame.hashCode())
        assertNotEquals(a, KeyStroke.Character('1'.code, shift, '1'.code, '1'.code))
        assertNotEquals(a, KeyStroke.Character('!'.code, KeyModifiers.None, '1'.code, '1'.code))
        assertNotEquals(a, KeyStroke.Character('!'.code, shift, '2'.code, '1'.code))
        assertNotEquals(a, KeyStroke.Character('!'.code, shift, '1'.code, '2'.code))
        assertNotEquals(a, nullBase)
        assertNotEquals<Any>(a, "not a stroke")
    }

    @Test
    fun characterToStringFormatsCharacters() {
        assertEquals(
            "Character(!, KeyModifiers(Shift), unshifted=1, base=1)",
            KeyStroke.Character('!'.code, KeyModifiers.of(shift = true), '1'.code, '1'.code)
                .toString(),
        )
        assertEquals(
            "Character(a, KeyModifiers(), unshifted=a, base=null)",
            KeyStroke.Character('a'.code, KeyModifiers.None, 'a'.code, null).toString(),
        )
    }

    @Test
    fun terminalKeyAllCoversEveryConstantAndToStringReturnsName() {
        val companion = TerminalKey.Companion
        val constants =
            companion.javaClass.declaredMethods
                .filter { method ->
                    Modifier.isPublic(method.modifiers) &&
                        method.parameterCount == 0 &&
                        method.returnType == Int::class.javaPrimitiveType &&
                        method.name.startsWith("get")
                }
                .associate { method ->
                    val name = method.name.removePrefix("get").substringBefore('-')
                    val raw = method.invoke(companion) as Int
                    name to TerminalKey(raw)
                }

        assertEquals(54, constants.size)
        assertEquals(constants.size, TerminalKey.all.size)
        assertEquals(constants.values.toSet(), TerminalKey.all.toSet())
        for ((name, key) in constants) {
            assertEquals(name, key.toString())
        }
        assertEquals("TerminalKey(-1)", TerminalKey(-1).toString())
    }

    @Test
    fun characterRejectsInvalidCodePoints() {
        assertFailsWith<IllegalArgumentException> {
            KeyStroke.Character(-1, KeyModifiers.None, 'a'.code, null)
        }
        assertFailsWith<IllegalArgumentException> {
            KeyStroke.Character('a'.code, KeyModifiers.None, 0x110000, null)
        }
        assertFailsWith<IllegalArgumentException> {
            KeyStroke.Character('a'.code, KeyModifiers.None, 'a'.code, -1)
        }
    }
}
