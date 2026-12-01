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

package com.google.vtfx.compose

import android.view.KeyCharacterMap
import android.view.KeyEvent
import com.google.vtfx.core.InternalVtfxApi
import com.google.vtfx.core.KeyModifiers
import com.google.vtfx.core.KeyStroke
import com.google.vtfx.core.TerminalKey
import com.google.vtfx.session.TerminalSession

/**
 * Handles Android key events, from the IME (`sendKeyEvent`) and from hardware keyboards alike
 * (docs/design/ime-contract.md section 6.3, docs/design/compose-input.md section 7.1).
 *
 * One instance belongs to each [TerminalInputView] and keeps the pending accent of dead-key
 * composition (docs/decisions/0104).
 */
internal class KeyEventHandler {
    /**
     * The spacing accent of a dead key pressed without Ctrl, Alt, or Meta, waiting to compose with
     * the next character, or 0 if none is pending.
     */
    private var pendingAccent: Int = 0

    /** Drops any pending dead-key accent. */
    fun reset() {
        pendingAccent = 0
    }

    /**
     * Handles [event] on [session] and returns whether it is a terminal key or a dead key. Releases
     * have no effect and keep any pending dead-key accent, but are consumed for the keys whose
     * presses are.
     */
    fun handle(session: TerminalSession, event: KeyEvent): Boolean {
        if (isModifierKey(event.keyCode)) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        val modifiers = modifiersOf(event)
        val special = specialKey(event)
        if (special != null) {
            if (down) {
                pendingAccent = 0
                session.edit { it.onKeyDown(KeyStroke.Special(special, modifiers)) }
            }
            return true
        }
        val hasNonShiftModifier = modifiers.ctrl || modifiers.alt || modifiers.meta
        val unicode = unicodeOf(event)
        if (unicode == 0) {
            if (down && hasNonShiftModifier) pendingAccent = 0
            return false
        }
        if (unicode and KeyCharacterMap.COMBINING_ACCENT != 0) {
            if (hasNonShiftModifier) {
                if (down) pendingAccent = 0
                return false
            }
            val accent = unicode and KeyCharacterMap.COMBINING_ACCENT_MASK
            if (accent == 0 || !Character.isValidCodePoint(accent)) return false
            if (down) handleDeadKey(session, accent, event.repeatCount)
            return true
        }
        if (down) {
            if (hasNonShiftModifier) {
                pendingAccent = 0
                session.edit { it.onKeyDown(characterStroke(event, unicode, modifiers)) }
            } else {
                handleCharacter(session, event, unicode, modifiers)
            }
        }
        return true
    }

    private fun handleDeadKey(session: TerminalSession, accent: Int, repeatCount: Int) {
        val previous = pendingAccent
        when {
            previous == 0 -> pendingAccent = accent
            previous == accent -> {
                if (repeatCount > 0) return
                pendingAccent = 0
                session.edit { it.onKeyDown(composedStroke(accent)) }
            }
            else -> {
                pendingAccent = accent
                session.edit { it.onKeyDown(composedStroke(previous)) }
            }
        }
    }

    private fun handleCharacter(
        session: TerminalSession,
        event: KeyEvent,
        unicode: Int,
        modifiers: KeyModifiers,
    ) {
        val accent = pendingAccent
        if (accent == 0) {
            session.edit { it.onKeyDown(characterStroke(event, unicode, modifiers)) }
            return
        }
        pendingAccent = 0
        // KeyEvent.getDeadChar delegates to KeyCharacterMap.getDeadChar, which casts its second
        // argument to a UTF-16 char; supplementary-plane code points never compose.
        val composed = if (unicode <= 0xFFFF) KeyEvent.getDeadChar(accent, unicode) else 0
        if (composed != 0) {
            session.edit { it.onKeyDown(composedStroke(composed)) }
        } else {
            val next = characterStroke(event, unicode, modifiers)
            session.edit { editor ->
                editor.onKeyDown(composedStroke(accent))
                editor.onKeyDown(next)
            }
        }
    }

    companion object {
        /**
         * Returns whether [keyCode] is a modifier or lock key, which keeps a pending dead-key
         * accent and is not consumed.
         */
        fun isModifierKey(keyCode: Int): Boolean =
            KeyEvent.isModifierKey(keyCode) ||
                keyCode == KeyEvent.KEYCODE_CAPS_LOCK ||
                keyCode == KeyEvent.KEYCODE_NUM_LOCK ||
                keyCode == KeyEvent.KEYCODE_SCROLL_LOCK

        /** Returns the key stroke for [event], or null if it is not a terminal key (e.g. Back). */
        fun toKeyStroke(event: KeyEvent): KeyStroke? {
            val modifiers = modifiersOf(event)
            specialKey(event)?.let {
                return KeyStroke.Special(it, modifiers)
            }
            val unicode = unicodeOf(event)
            if (unicode == 0 || unicode and KeyCharacterMap.COMBINING_ACCENT != 0) return null
            return characterStroke(event, unicode, modifiers)
        }

        private fun modifiersOf(event: KeyEvent): KeyModifiers =
            KeyModifiers.of(
                shift = event.isShiftPressed,
                alt = event.isAltPressed,
                ctrl = event.isCtrlPressed,
                meta = event.isMetaPressed,
            )

        private fun specialKey(event: KeyEvent): TerminalKey? {
            if (!event.isNumLockOn) {
                KEYPAD_KEYS_WITHOUT_NUM_LOCK[event.keyCode]?.let {
                    return it
                }
            }
            return SPECIAL_KEYS[event.keyCode]
        }

        /**
         * Returns the character (or combining accent) of [event] with Shift applied and Ctrl, Alt,
         * and Meta removed (docs/decisions/0083).
         */
        private fun unicodeOf(event: KeyEvent): Int =
            event.getUnicodeChar(event.metaState and NON_SHIFT_MODIFIERS.inv())

        private fun characterStroke(
            event: KeyEvent,
            unicode: Int,
            modifiers: KeyModifiers,
        ): KeyStroke.Character {
            // The key without modifiers may be a dead key, whose accent is the unshifted key, or
            // produce nothing, leaving the character in lower case, as for a key with no place.
            val unshifted = event.getUnicodeChar(0) and KeyCharacterMap.COMBINING_ACCENT_MASK
            return KeyStroke.Character(
                unicode,
                modifiers,
                if (unshifted != 0) unshifted else Character.toLowerCase(unicode),
                BASE_LAYOUT_KEYS[event.scanCode]?.code,
            )
        }

        /**
         * A character produced by dead-key composition, which comes from a sequence of keys rather
         * than a single physical key (docs/decisions/0104).
         */
        private fun composedStroke(codePoint: Int): KeyStroke.Character =
            KeyStroke.Character(
                codePoint,
                KeyModifiers.None,
                Character.toLowerCase(codePoint),
                null,
            )

        private const val NON_SHIFT_MODIFIERS =
            KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK

        /**
         * The keys of a US PC-101 keyboard without modifiers, by the Linux scan codes that Android
         * reports for them. The key code would not do: the key character maps of some layouts map
         * scan codes to other key codes (docs/decisions/0083).
         */
        private val BASE_LAYOUT_KEYS: Map<Int, Char> = buildMap {
            "1234567890-=".forEachIndexed { i, c -> put(2 + i, c) }
            "qwertyuiop[]".forEachIndexed { i, c -> put(16 + i, c) }
            "asdfghjkl;'`".forEachIndexed { i, c -> put(30 + i, c) }
            put(43, '\\')
            "zxcvbnm,./".forEachIndexed { i, c -> put(44 + i, c) }
            put(57, ' ')
        }

        /**
         * The digits and the decimal point of the keypad with NumLock off (docs/decisions/0083).
         */
        private val KEYPAD_KEYS_WITHOUT_NUM_LOCK =
            mapOf(
                KeyEvent.KEYCODE_NUMPAD_0 to TerminalKey.KeypadInsert,
                KeyEvent.KEYCODE_NUMPAD_1 to TerminalKey.KeypadEnd,
                KeyEvent.KEYCODE_NUMPAD_2 to TerminalKey.KeypadDown,
                KeyEvent.KEYCODE_NUMPAD_3 to TerminalKey.KeypadPageDown,
                KeyEvent.KEYCODE_NUMPAD_4 to TerminalKey.KeypadLeft,
                KeyEvent.KEYCODE_NUMPAD_5 to TerminalKey.KeypadBegin,
                KeyEvent.KEYCODE_NUMPAD_6 to TerminalKey.KeypadRight,
                KeyEvent.KEYCODE_NUMPAD_7 to TerminalKey.KeypadHome,
                KeyEvent.KEYCODE_NUMPAD_8 to TerminalKey.KeypadUp,
                KeyEvent.KEYCODE_NUMPAD_9 to TerminalKey.KeypadPageUp,
                KeyEvent.KEYCODE_NUMPAD_DOT to TerminalKey.KeypadDelete,
            )

        private val SPECIAL_KEYS =
            mapOf(
                KeyEvent.KEYCODE_ESCAPE to TerminalKey.Escape,
                KeyEvent.KEYCODE_TAB to TerminalKey.Tab,
                KeyEvent.KEYCODE_ENTER to TerminalKey.Enter,
                KeyEvent.KEYCODE_NUMPAD_ENTER to TerminalKey.KeypadEnter,
                KeyEvent.KEYCODE_NUMPAD_0 to TerminalKey.Keypad0,
                KeyEvent.KEYCODE_NUMPAD_1 to TerminalKey.Keypad1,
                KeyEvent.KEYCODE_NUMPAD_2 to TerminalKey.Keypad2,
                KeyEvent.KEYCODE_NUMPAD_3 to TerminalKey.Keypad3,
                KeyEvent.KEYCODE_NUMPAD_4 to TerminalKey.Keypad4,
                KeyEvent.KEYCODE_NUMPAD_5 to TerminalKey.Keypad5,
                KeyEvent.KEYCODE_NUMPAD_6 to TerminalKey.Keypad6,
                KeyEvent.KEYCODE_NUMPAD_7 to TerminalKey.Keypad7,
                KeyEvent.KEYCODE_NUMPAD_8 to TerminalKey.Keypad8,
                KeyEvent.KEYCODE_NUMPAD_9 to TerminalKey.Keypad9,
                KeyEvent.KEYCODE_NUMPAD_DOT to TerminalKey.KeypadDecimal,
                KeyEvent.KEYCODE_NUMPAD_ADD to TerminalKey.KeypadPlus,
                KeyEvent.KEYCODE_NUMPAD_SUBTRACT to TerminalKey.KeypadMinus,
                KeyEvent.KEYCODE_NUMPAD_MULTIPLY to TerminalKey.KeypadMultiply,
                KeyEvent.KEYCODE_NUMPAD_DIVIDE to TerminalKey.KeypadDivide,
                KeyEvent.KEYCODE_NUMPAD_EQUALS to TerminalKey.KeypadEquals,
                KeyEvent.KEYCODE_DEL to TerminalKey.Backspace,
                KeyEvent.KEYCODE_INSERT to TerminalKey.Insert,
                KeyEvent.KEYCODE_FORWARD_DEL to TerminalKey.Delete,
                KeyEvent.KEYCODE_MOVE_HOME to TerminalKey.Home,
                KeyEvent.KEYCODE_MOVE_END to TerminalKey.End,
                KeyEvent.KEYCODE_PAGE_UP to TerminalKey.PageUp,
                KeyEvent.KEYCODE_PAGE_DOWN to TerminalKey.PageDown,
                KeyEvent.KEYCODE_DPAD_UP to TerminalKey.Up,
                KeyEvent.KEYCODE_DPAD_DOWN to TerminalKey.Down,
                KeyEvent.KEYCODE_DPAD_LEFT to TerminalKey.Left,
                KeyEvent.KEYCODE_DPAD_RIGHT to TerminalKey.Right,
                KeyEvent.KEYCODE_F1 to TerminalKey.F1,
                KeyEvent.KEYCODE_F2 to TerminalKey.F2,
                KeyEvent.KEYCODE_F3 to TerminalKey.F3,
                KeyEvent.KEYCODE_F4 to TerminalKey.F4,
                KeyEvent.KEYCODE_F5 to TerminalKey.F5,
                KeyEvent.KEYCODE_F6 to TerminalKey.F6,
                KeyEvent.KEYCODE_F7 to TerminalKey.F7,
                KeyEvent.KEYCODE_F8 to TerminalKey.F8,
                KeyEvent.KEYCODE_F9 to TerminalKey.F9,
                KeyEvent.KEYCODE_F10 to TerminalKey.F10,
                KeyEvent.KEYCODE_F11 to TerminalKey.F11,
                KeyEvent.KEYCODE_F12 to TerminalKey.F12,
            )
    }
}
