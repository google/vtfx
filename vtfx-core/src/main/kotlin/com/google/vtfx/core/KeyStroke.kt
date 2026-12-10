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

// A value class rather than an enum, so that keys can be added in minor versions without breaking
// exhaustive whens or entries of apps (docs/decisions/0087).
/**
 * A key that does not produce a character by itself. Immutable. A later version may add keys, so a
 * `when` over keys needs an `else` branch.
 *
 * [Keypad0] through [KeypadEnter] are the keys of the numeric keypad, which DECKPAM switches to
 * application sequences. [KeypadInsert] through [KeypadDelete] are the keys of the numeric keypad
 * with NumLock off, which the digits and the decimal point become: Insert for 0, End for 1, Down
 * for 2, Page Down for 3, Left for 4, Begin for 5, Right for 6, Home for 7, Up for 8, Page Up for
 * 9, and Delete for the decimal point. The kitty keyboard protocol tells them from the digits;
 * xterm's encoding sends them as the digits at their places.
 */
@JvmInline
public value class TerminalKey internal constructor(private val value: Int) {
    override fun toString(): String =
        if (value in NAMES.indices) NAMES[value] else "TerminalKey($value)"

    public companion object {
        /** The Escape key. */
        public val Escape: TerminalKey = TerminalKey(0)

        /** The Tab key. */
        public val Tab: TerminalKey = TerminalKey(1)

        /** The Enter (Return) key. */
        public val Enter: TerminalKey = TerminalKey(2)

        /** The Backspace key. */
        public val Backspace: TerminalKey = TerminalKey(3)

        /** The Insert key. */
        public val Insert: TerminalKey = TerminalKey(4)

        /** The Delete (Forward Delete) key. */
        public val Delete: TerminalKey = TerminalKey(5)

        /** The Home key. */
        public val Home: TerminalKey = TerminalKey(6)

        /** The End key. */
        public val End: TerminalKey = TerminalKey(7)

        /** The Page Up key. */
        public val PageUp: TerminalKey = TerminalKey(8)

        /** The Page Down key. */
        public val PageDown: TerminalKey = TerminalKey(9)

        /** The Up arrow key. */
        public val Up: TerminalKey = TerminalKey(10)

        /** The Down arrow key. */
        public val Down: TerminalKey = TerminalKey(11)

        /** The Left arrow key. */
        public val Left: TerminalKey = TerminalKey(12)

        /** The Right arrow key. */
        public val Right: TerminalKey = TerminalKey(13)

        /** Function key F1. */
        public val F1: TerminalKey = TerminalKey(14)

        /** Function key F2. */
        public val F2: TerminalKey = TerminalKey(15)

        /** Function key F3. */
        public val F3: TerminalKey = TerminalKey(16)

        /** Function key F4. */
        public val F4: TerminalKey = TerminalKey(17)

        /** Function key F5. */
        public val F5: TerminalKey = TerminalKey(18)

        /** Function key F6. */
        public val F6: TerminalKey = TerminalKey(19)

        /** Function key F7. */
        public val F7: TerminalKey = TerminalKey(20)

        /** Function key F8. */
        public val F8: TerminalKey = TerminalKey(21)

        /** Function key F9. */
        public val F9: TerminalKey = TerminalKey(22)

        /** Function key F10. */
        public val F10: TerminalKey = TerminalKey(23)

        /** Function key F11. */
        public val F11: TerminalKey = TerminalKey(24)

        /** Function key F12. */
        public val F12: TerminalKey = TerminalKey(25)

        // Numeric keypad keys (switched to application sequences by DECKPAM).
        /** Numeric keypad `0`. */
        public val Keypad0: TerminalKey = TerminalKey(26)

        /** Numeric keypad `1`. */
        public val Keypad1: TerminalKey = TerminalKey(27)

        /** Numeric keypad `2`. */
        public val Keypad2: TerminalKey = TerminalKey(28)

        /** Numeric keypad `3`. */
        public val Keypad3: TerminalKey = TerminalKey(29)

        /** Numeric keypad `4`. */
        public val Keypad4: TerminalKey = TerminalKey(30)

        /** Numeric keypad `5`. */
        public val Keypad5: TerminalKey = TerminalKey(31)

        /** Numeric keypad `6`. */
        public val Keypad6: TerminalKey = TerminalKey(32)

        /** Numeric keypad `7`. */
        public val Keypad7: TerminalKey = TerminalKey(33)

        /** Numeric keypad `8`. */
        public val Keypad8: TerminalKey = TerminalKey(34)

        /** Numeric keypad `9`. */
        public val Keypad9: TerminalKey = TerminalKey(35)

        /** Numeric keypad decimal point (`.`). */
        public val KeypadDecimal: TerminalKey = TerminalKey(36)

        /** Numeric keypad `+`. */
        public val KeypadPlus: TerminalKey = TerminalKey(37)

        /** Numeric keypad `-`. */
        public val KeypadMinus: TerminalKey = TerminalKey(38)

        /** Numeric keypad `*`. */
        public val KeypadMultiply: TerminalKey = TerminalKey(39)

        /** Numeric keypad `/`. */
        public val KeypadDivide: TerminalKey = TerminalKey(40)

        /** Numeric keypad `=`. */
        public val KeypadEquals: TerminalKey = TerminalKey(41)

        /** Numeric keypad Enter. */
        public val KeypadEnter: TerminalKey = TerminalKey(42)

        // Numeric keypad keys with NumLock off.
        /** Numeric keypad `0` with NumLock off (Insert). */
        public val KeypadInsert: TerminalKey = TerminalKey(43)

        /** Numeric keypad `1` with NumLock off (End). */
        public val KeypadEnd: TerminalKey = TerminalKey(44)

        /** Numeric keypad `2` with NumLock off (Down). */
        public val KeypadDown: TerminalKey = TerminalKey(45)

        /** Numeric keypad `3` with NumLock off (Page Down). */
        public val KeypadPageDown: TerminalKey = TerminalKey(46)

        /** Numeric keypad `4` with NumLock off (Left). */
        public val KeypadLeft: TerminalKey = TerminalKey(47)

        /** Numeric keypad `5` with NumLock off (Begin). */
        public val KeypadBegin: TerminalKey = TerminalKey(48)

        /** Numeric keypad `6` with NumLock off (Right). */
        public val KeypadRight: TerminalKey = TerminalKey(49)

        /** Numeric keypad `7` with NumLock off (Home). */
        public val KeypadHome: TerminalKey = TerminalKey(50)

        /** Numeric keypad `8` with NumLock off (Up). */
        public val KeypadUp: TerminalKey = TerminalKey(51)

        /** Numeric keypad `9` with NumLock off (Page Up). */
        public val KeypadPageUp: TerminalKey = TerminalKey(52)

        /** Numeric keypad decimal point with NumLock off (Delete). */
        public val KeypadDelete: TerminalKey = TerminalKey(53)

        private val NAMES: Array<String> =
            arrayOf(
                "Escape",
                "Tab",
                "Enter",
                "Backspace",
                "Insert",
                "Delete",
                "Home",
                "End",
                "PageUp",
                "PageDown",
                "Up",
                "Down",
                "Left",
                "Right",
                "F1",
                "F2",
                "F3",
                "F4",
                "F5",
                "F6",
                "F7",
                "F8",
                "F9",
                "F10",
                "F11",
                "F12",
                "Keypad0",
                "Keypad1",
                "Keypad2",
                "Keypad3",
                "Keypad4",
                "Keypad5",
                "Keypad6",
                "Keypad7",
                "Keypad8",
                "Keypad9",
                "KeypadDecimal",
                "KeypadPlus",
                "KeypadMinus",
                "KeypadMultiply",
                "KeypadDivide",
                "KeypadEquals",
                "KeypadEnter",
                "KeypadInsert",
                "KeypadEnd",
                "KeypadDown",
                "KeypadPageDown",
                "KeypadLeft",
                "KeypadBegin",
                "KeypadRight",
                "KeypadHome",
                "KeypadUp",
                "KeypadPageUp",
                "KeypadDelete",
            )

        /**
         * Every key defined by [TerminalKey], for internal exhaustive checks and tests.
         *
         * @suppress
         */
        @InternalVtfxApi public val all: List<TerminalKey> = List(NAMES.size) { TerminalKey(it) }
    }
}

/** The modifier keys held with a key. Immutable. */
@JvmInline
public value class KeyModifiers private constructor(private val bits: Int) {
    /** Whether Shift is held. */
    public val shift: Boolean
        get() = bits and SHIFT != 0

    /** Whether Alt is held. */
    public val alt: Boolean
        get() = bits and ALT != 0

    /** Whether Ctrl is held. */
    public val ctrl: Boolean
        get() = bits and CTRL != 0

    /** Whether Meta is held. */
    public val meta: Boolean
        get() = bits and META != 0

    /** Whether no modifier is held. */
    public val isEmpty: Boolean
        get() = bits == 0

    /** Returns the modifiers held in this or [other]. */
    public fun union(other: KeyModifiers): KeyModifiers = KeyModifiers(bits or other.bits)

    override fun toString(): String = buildList {
        if (shift) add("Shift")
        if (alt) add("Alt")
        if (ctrl) add("Ctrl")
        if (meta) add("Meta")
    }
        .joinToString("+", prefix = "KeyModifiers(", postfix = ")")

    public companion object {
        private const val SHIFT = 1
        private const val ALT = 2
        private const val CTRL = 4
        private const val META = 8

        /** No modifier held. */
        public val None: KeyModifiers = KeyModifiers(0)

        /** Returns the modifiers with the given keys held. */
        public fun of(
            shift: Boolean = false,
            alt: Boolean = false,
            ctrl: Boolean = false,
            meta: Boolean = false,
        ): KeyModifiers =
            KeyModifiers(
                (if (shift) SHIFT else 0) or
                    (if (alt) ALT else 0) or
                    (if (ctrl) CTRL else 0) or
                    (if (meta) META else 0)
            )
    }
}

/**
 * A key pressed by the user, independent of the platform's key events. Immutable; subtypes compare
 * by value. The set is closed: a subtype is added only in a major version, while new properties may
 * be added to existing subtypes in minor versions.
 */
public sealed interface KeyStroke {
    /** The modifier keys held with the key. */
    public val modifiers: KeyModifiers

    // Not a data class, so that properties can be added without changing what apps compiled earlier
    // call (docs/decisions/0087).
    /**
     * A key that does not produce a character, such as an arrow key. Immutable, and equal to a
     * stroke with the same values; new properties may be added in minor versions.
     *
     * @property key The key.
     */
    public class Special(
        public val key: TerminalKey,
        override val modifiers: KeyModifiers,
    ) : KeyStroke {
        // A secondary constructor rather than a default value on modifiers, so that adding a
        // trailing Int or Int-backed value-class parameter later with a hidden overload does not
        // clash with the synthetic default constructor (docs/decisions/0087).
        /** Creates a key stroke for `key` with no modifiers. */
        public constructor(key: TerminalKey) : this(key, KeyModifiers.None)

        override fun equals(other: Any?): Boolean =
            other is Special && other.key == key && other.modifiers == modifiers

        override fun hashCode(): Int = 31 * key.hashCode() + modifiers.hashCode()

        override fun toString(): String = "Special(key=$key, modifiers=$modifiers)"
    }

    // Not a data class, so that properties can be added without changing what apps compiled earlier
    // call (docs/decisions/0087).
    /**
     * A key that produces a character. Shift and Caps Lock are already applied to
     * [codePoint][KeyStroke.Character.codePoint]. [modifiers][KeyStroke.Character.modifiers]
     * include Shift if it was held, which xterm's encoding ignores for characters.
     *
     * The kitty keyboard protocol identifies the key by
     * [unshiftedCodePoint][KeyStroke.Character.unshiftedCodePoint], so that Ctrl+Shift+1 is the `1`
     * key with Shift and Ctrl, and reports
     * [baseLayoutCodePoint][KeyStroke.Character.baseLayoutCodePoint] for programs that match
     * shortcuts by the place of the key. A key that has no place on a keyboard, such as a button
     * that sends a character, has its character in lower case as the unshifted key and no key of
     * the base layout.
     *
     * Immutable, and equal to a stroke with the same values; new properties may be added in minor
     * versions.
     *
     * @property codePoint The Unicode code point of the character.
     * @property unshiftedCodePoint The code point of the character that the key produces without
     *   modifiers, in the current layout: `1` for `!` from Shift+1, and `a` for `A` from Caps Lock.
     * @property baseLayoutCodePoint The code point of the key at the same place on a US PC-101
     *   keyboard without modifiers, or null if the key has no such place or it is unknown.
     * @throws IllegalArgumentException if [codePoint][KeyStroke.Character.codePoint],
     *   [unshiftedCodePoint][KeyStroke.Character.unshiftedCodePoint], or a non-null
     *   [baseLayoutCodePoint][KeyStroke.Character.baseLayoutCodePoint] is not a valid Unicode code
     *   point (`0..0x10FFFF`).
     */
    public class Character(
        public val codePoint: Int,
        override val modifiers: KeyModifiers,
        public val unshiftedCodePoint: Int,
        public val baseLayoutCodePoint: Int?,
    ) : KeyStroke {
        init {
            require(java.lang.Character.isValidCodePoint(codePoint)) {
                "invalid code point: $codePoint"
            }
            require(java.lang.Character.isValidCodePoint(unshiftedCodePoint)) {
                "invalid unshifted code point: $unshiftedCodePoint"
            }
            require(
                baseLayoutCodePoint == null ||
                    java.lang.Character.isValidCodePoint(baseLayoutCodePoint)
            ) {
                "invalid code point of the base layout: $baseLayoutCodePoint"
            }
        }

        override fun equals(other: Any?): Boolean =
            other is Character &&
                other.codePoint == codePoint &&
                other.modifiers == modifiers &&
                other.unshiftedCodePoint == unshiftedCodePoint &&
                other.baseLayoutCodePoint == baseLayoutCodePoint

        override fun hashCode(): Int {
            var hash = codePoint
            hash = 31 * hash + modifiers.hashCode()
            hash = 31 * hash + unshiftedCodePoint
            hash = 31 * hash + baseLayoutCodePoint.hashCode()
            return hash
        }

        override fun toString(): String =
            "Character(${string(codePoint)}, $modifiers, unshifted=${string(unshiftedCodePoint)}" +
                ", base=${baseLayoutCodePoint?.let(::string)})"

        private fun string(codePoint: Int): String = String(java.lang.Character.toChars(codePoint))
    }
}
