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
 * composition (docs/decisions/0104, docs/decisions/0105), the character key held down, whose
 * auto-repeats follow its press (docs/decisions/0111), and the Ctrl chord sent before the IME,
 * whose auto-repeats and release follow its press (docs/decisions/0115).
 */
internal class KeyEventHandler {
    /**
     * The spacing accent of a dead key pressed without Ctrl, Alt, or Meta, waiting to compose with
     * the next character, or 0 if none is pending.
     */
    private var pendingAccent: Int = 0

    /**
     * The character key held down, whose auto-repeats follow where its press went, or null
     * (docs/decisions/0111).
     */
    private var heldKey: HeldKey? = null

    /**
     * The press of the Ctrl chord last sent before the IME, whose auto-repeats and release follow
     * it there, or null (docs/decisions/0115).
     */
    private var ctrlChordBeforeIme: KeyPress? = null

    /** Drops any pending dead-key accent and forgets the held key and the Ctrl chord. */
    fun reset() {
        pendingAccent = 0
        heldKey = null
        ctrlChordBeforeIme = null
    }

    /**
     * Returns whether a hardware key event that the window dispatches before the IME is a Ctrl
     * chord that goes to [handle] there instead of to the IME (docs/decisions/0115): the press of a
     * key that the session gets with Ctrl, while there is no composing text, and the auto-repeats
     * and the release of such a press, even if Ctrl is released first. While the IME composes, its
     * Ctrl chords edit the composing text, as Gboard's Japanese converts it to katakana with
     * Ctrl+I, so the press and everything that follows it go to the IME. Without composing text,
     * the IME has nothing to edit, and Gboard would take Ctrl+Space and Ctrl+Shift+Space to switch
     * its language and Ctrl+Shift+U to start Unicode input. If [passCtrlSpaceToIme], Ctrl+Space and
     * Ctrl+Shift+Space go to the IME all the same, for it to switch its language.
     */
    fun sendsCtrlBeforeIme(
        session: TerminalSession,
        event: KeyEvent,
        passCtrlSpaceToIme: Boolean,
    ): Boolean {
        if (isModifierKey(event.keyCode)) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val beforeIme =
                toKeyStroke(event)?.modifiers?.ctrl == true &&
                    !(passCtrlSpaceToIme && event.keyCode == KeyEvent.KEYCODE_SPACE) &&
                    session.edit { it.composing.text.isEmpty() }
            ctrlChordBeforeIme = if (beforeIme) KeyPress(event.downTime, event.keyCode) else null
            return beforeIme
        }
        val press = ctrlChordBeforeIme
        if (press == null || !press.isPressOf(event)) return false
        if (event.action == KeyEvent.ACTION_UP) ctrlChordBeforeIme = null
        return true
    }

    /** A press of a key, known by its down time and key code. */
    private data class KeyPress(val downTime: Long, val keyCode: Int) {
        fun isPressOf(event: KeyEvent): Boolean =
            event.downTime == downTime && event.keyCode == keyCode
    }

    /**
     * Watches a hardware key event that the window dispatches before the IME, and returns whether
     * it handled it there: the auto-repeats of a character key without Ctrl, Alt, or Meta, pressed
     * while there was no composing text, follow its press, since Gboard drops them
     * (docs/decisions/0111). If the IME took the press and committed text for it, each repeat
     * commits that text again, while there is still no composing text; if the IME passed the press
     * on to [handle], [handle] takes the repeats too. Every other event goes to the IME.
     */
    fun handleRepeatBeforeIme(session: TerminalSession, event: KeyEvent): Boolean {
        if (isModifierKey(event.keyCode)) return false
        val held = heldKey
        if (event.action != KeyEvent.ACTION_DOWN) {
            if (held != null && held.isPressOf(event)) heldKey = null
            return false
        }
        if (event.repeatCount == 0) {
            heldKey =
                if (isPlainCharacter(event)) {
                    session.edit { editor ->
                        if (editor.composing.text.isEmpty()) {
                            HeldKey(
                                event.downTime,
                                event.keyCode,
                                Press.TakenByIme(editor.text, replay = null),
                            )
                        } else {
                            null
                        }
                    }
                } else {
                    null
                }
            return false
        }
        if (held == null || !held.isPressOf(event)) return false
        return when (val press = held.press) {
            Press.PassedOn -> handle(session, event)
            is Press.TakenByIme -> replay(session, held, press)
        }
    }

    private fun replay(session: TerminalSession, held: HeldKey, press: Press.TakenByIme): Boolean =
        session.edit { editor ->
            if (editor.composing.text.isNotEmpty()) return@edit false
            val replay = press.replay ?: press.committedBy(editor.text)
            if (replay.isEmpty()) {
                heldKey = null
                return@edit false
            }
            heldKey = held.copy(press = press.copy(replay = replay))
            editor.commitText(replay)
            true
        }

    /** A character key held down, known by the down time and key code of its press. */
    private data class HeldKey(val downTime: Long, val keyCode: Int, val press: Press) {
        fun isPressOf(event: KeyEvent): Boolean =
            event.downTime == downTime && event.keyCode == keyCode
    }

    /** Where the press of the held key went. */
    private sealed interface Press {
        /**
         * The IME took the press. [historyBefore] is the edit buffer at the press, which had no
         * composing text, and [replay] the text that the IME committed for the press, fixed at the
         * first auto-repeat so that the replays themselves do not count.
         */
        data class TakenByIme(val historyBefore: String, val replay: String?) : Press {
            /**
             * What the IME added after [historyBefore] to make [text], or "" if it did anything
             * else, such as deleting text or resetting the input history: then the repeats stay
             * with the IME.
             */
            fun committedBy(text: String): String =
                if (text.startsWith(historyBefore)) text.substring(historyBefore.length) else ""
        }

        /** The IME passed the press on to [handle]. */
        data object PassedOn : Press
    }

    /**
     * Handles [event] on [session] and returns whether it is a terminal key or a dead key. Releases
     * have no effect and keep any pending dead-key accent, but are consumed for the keys whose
     * presses are.
     */
    fun handle(session: TerminalSession, event: KeyEvent): Boolean {
        if (isModifierKey(event.keyCode)) return false
        val held = heldKey
        if (held != null && event.action == KeyEvent.ACTION_DOWN && held.isPressOf(event)) {
            heldKey = held.copy(press = Press.PassedOn)
        }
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
        val resolved = resolveCharacter(event, modifiers)
        val hasNonShiftModifier =
            resolved.modifiers.ctrl || resolved.modifiers.alt || resolved.modifiers.meta
        val unicode = resolved.unicode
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
                session.edit { it.onKeyDown(strokeFor(event, resolved)) }
            } else {
                handleCharacter(session, event, resolved)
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
                session.edit { it.onKeyDown(textStroke(accent)) }
            }
            else -> {
                pendingAccent = accent
                session.edit { it.onKeyDown(textStroke(previous)) }
            }
        }
    }

    private fun handleCharacter(
        session: TerminalSession,
        event: KeyEvent,
        resolved: ResolvedCharacter,
    ) {
        val accent = pendingAccent
        if (accent == 0) {
            session.edit { it.onKeyDown(strokeFor(event, resolved)) }
            return
        }
        pendingAccent = 0
        // KeyEvent.getDeadChar delegates to KeyCharacterMap.getDeadChar, which casts its second
        // argument to a UTF-16 char; supplementary-plane code points never compose.
        val composed =
            if (resolved.unicode <= 0xFFFF) KeyEvent.getDeadChar(accent, resolved.unicode) else 0
        if (composed != 0) {
            session.edit { it.onKeyDown(textStroke(composed)) }
        } else {
            val next = strokeFor(event, resolved)
            session.edit { editor ->
                editor.onKeyDown(textStroke(accent))
                editor.onKeyDown(next)
            }
        }
    }

    private class ResolvedCharacter(
        val unicode: Int,
        val modifiers: KeyModifiers,
        val fromAltGr: Boolean,
    )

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

        /**
         * Returns whether [event] is a terminal key that the session gets with Alt as a modifier.
         * [TerminalInputView] hands such keys to the session before the IME, which would otherwise
         * take some of them for its own shortcuts (docs/decisions/0106). An AltGr character is not
         * one: it is sent without Alt (docs/decisions/0105).
         */
        fun sendsAlt(event: KeyEvent): Boolean = toKeyStroke(event)?.modifiers?.alt == true

        /**
         * Returns whether [event] is a character key without Ctrl, Alt, or Meta (an AltGr character
         * counts), whose press an IME may take and commit as text. Dead keys do not count.
         */
        private fun isPlainCharacter(event: KeyEvent): Boolean {
            val stroke = toKeyStroke(event) as? KeyStroke.Character ?: return false
            return !stroke.modifiers.ctrl && !stroke.modifiers.alt && !stroke.modifiers.meta
        }

        /** Returns the key stroke for [event], or null if it is not a terminal key (e.g. Back). */
        fun toKeyStroke(event: KeyEvent): KeyStroke? {
            val modifiers = modifiersOf(event)
            specialKey(event)?.let {
                return KeyStroke.Special(it, modifiers)
            }
            val resolved = resolveCharacter(event, modifiers)
            val unicode = resolved.unicode
            if (unicode == 0 || unicode and KeyCharacterMap.COMBINING_ACCENT != 0) return null
            return strokeFor(event, resolved)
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
         * Resolves the character (or combining accent) of [event] with Shift applied. When right
         * Alt (AltGr) is held without left Alt, Ctrl, or Meta and produces a different character in
         * the layout's key character map, that character is taken without Alt
         * (docs/decisions/0105); otherwise Ctrl, Alt, and Meta are removed from the character
         * lookup and kept as modifiers (docs/decisions/0083).
         */
        private fun resolveCharacter(event: KeyEvent, modifiers: KeyModifiers): ResolvedCharacter {
            val baseMeta = event.metaState and NON_SHIFT_MODIFIERS.inv()
            val baseUnicode = event.getUnicodeChar(baseMeta)
            val altGrOnly =
                event.metaState and KeyEvent.META_ALT_RIGHT_ON != 0 &&
                    event.metaState and KeyEvent.META_ALT_LEFT_ON == 0 &&
                    !modifiers.ctrl &&
                    !modifiers.meta
            if (altGrOnly) {
                val altGrUnicode = event.getUnicodeChar(baseMeta or ALT_GR_META)
                if (altGrUnicode != 0 && altGrUnicode != baseUnicode) {
                    return ResolvedCharacter(
                        unicode = altGrUnicode,
                        modifiers = KeyModifiers.None,
                        fromAltGr = true,
                    )
                }
            }
            return ResolvedCharacter(
                unicode = baseUnicode,
                modifiers = modifiers,
                fromAltGr = false,
            )
        }

        private fun strokeFor(event: KeyEvent, resolved: ResolvedCharacter): KeyStroke.Character =
            if (resolved.fromAltGr) {
                textStroke(resolved.unicode)
            } else {
                characterStroke(event, resolved.unicode, resolved.modifiers)
            }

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
         * A character sent as plain text without modifiers or a base-layout key, used for dead-key
         * composition (docs/decisions/0104) and AltGr characters (docs/decisions/0105).
         */
        private fun textStroke(codePoint: Int): KeyStroke.Character =
            KeyStroke.Character(
                codePoint,
                KeyModifiers.None,
                Character.toLowerCase(codePoint),
                null,
            )

        private const val NON_SHIFT_MODIFIERS =
            KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK

        private const val ALT_GR_META = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON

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
