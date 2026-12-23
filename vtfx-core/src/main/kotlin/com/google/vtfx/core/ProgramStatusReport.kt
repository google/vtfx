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

import java.util.Base64

/**
 * A report of the Program Status Protocol (OSC 7501), checked against its grammar and limits
 * (docs/decisions/0116).
 */
internal sealed interface ProgramStatusReport {
    /** Replaces the record of [id]; empty for the root record. */
    data class Update(
        val id: String,
        val state: ProgramStatus.State,
        val kind: ProgramStatus.Kind?,
        val app: String?,
        val title: String?,
        val message: String?,
    ) : ProgramStatusReport

    /** Removes the record of [id] and those beneath it, or all of them if [id] is empty. */
    data class Clear(val id: String) : ProgramStatusReport

    companion object {
        // The limits of the protocol, in bytes.
        private const val MAX_SEQUENCE_LENGTH = 4096
        private const val MAX_KEY_LENGTH = 16
        private const val MAX_APP_LENGTH = 32
        private const val MAX_ID_LENGTH = 128
        private const val MAX_ID_LEVELS = 8
        private val MESSAGE_LIMITS = TextLimits(encoded = 2732, decoded = 2048)
        private val TITLE_LIMITS = TextLimits(encoded = 256, decoded = 192)

        /** OSC, the command number with its `;`, and ST, around the body of a report. */
        private const val FRAME_LENGTH = 9

        private val ID = Regex("[A-Za-z0-9_.+-]{1,32}(?:/[A-Za-z0-9_.+-]{1,32})*")

        /**
         * The code points that [cleaned] removes, as pairs of the first and the last of a range.
         */
        private val HIDDEN_CODE_POINTS =
            intArrayOf(
                0x00AD,
                0x00AD, // SOFT HYPHEN
                0x034F,
                0x034F, // COMBINING GRAPHEME JOINER
                0x061C,
                0x061C, // ARABIC LETTER MARK
                0x115F,
                0x1160, // Hangul fillers
                0x17B4,
                0x17B5, // Khmer inherent vowels
                0x180E,
                0x180E, // MONGOLIAN VOWEL SEPARATOR
                0x200B,
                0x200B, // ZERO WIDTH SPACE
                0x200E,
                0x200F, // Directional marks
                0x2028,
                0x202E, // Line separators, directional embeddings and overrides
                0x2060,
                0x206F, // Invisible operators, directional isolates
                0x3164,
                0x3164, // HANGUL FILLER
                0xFEFF,
                0xFEFF, // ZERO WIDTH NO-BREAK SPACE
                0xFFA0,
                0xFFA0, // HALFWIDTH HANGUL FILLER
                0xFFF0,
                0xFFFB, // Interlinear annotations and unassigned
                0x1BCA0,
                0x1BCA3, // Shorthand format controls
                0x1D173,
                0x1D17A, // Musical format controls
                0xE0000,
                0xE00FF, // Tags
                0xE01F0,
                0xE0FFF, // Unassigned
            )

        /**
         * Parses [body], the part of the OSC after `7501;`. Returns null if the protocol says to
         * ignore the report: it exceeds a limit, its text is not base64 of UTF-8 or has a control
         * character, its id is malformed, or its state is missing or not known.
         */
        fun parse(body: String): ProgramStatusReport? {
            if (utf8Length(body) + FRAME_LENGTH > MAX_SEQUENCE_LENGTH) return null
            val pairs = parsePairs(body) ?: return null
            val message = pairs["msg"]?.let { decodeText(it, MESSAGE_LIMITS) ?: return null }
            val title = pairs["title"]?.let { decodeText(it, TITLE_LIMITS) ?: return null }
            val id = pairs["id"]?.also { if (!isValidId(it)) return null }.orEmpty()
            val state =
                when (pairs["state"]) {
                    "idle" -> ProgramStatus.State.Idle
                    "working" -> ProgramStatus.State.Working
                    "blocked" -> ProgramStatus.State.Blocked
                    "done" -> ProgramStatus.State.Done
                    "error" -> ProgramStatus.State.Error
                    "clear" -> return Clear(id)
                    else -> return null
                }
            return Update(
                id = id,
                state = state,
                kind = if (state == ProgramStatus.State.Blocked) kind(pairs["kind"]) else null,
                app =
                    pairs["app"]?.takeIf { app -> app.isNotEmpty() && app.all(::isNameCharacter) },
                title = title?.cleaned(),
                message = message?.cleaned(),
            )
        }

        /**
         * The well-formed pairs of [body] by key, the last one of each key, or null if one of them,
         * even one that a later pair replaces, exceeds a limit.
         */
        private fun parsePairs(body: String): Map<String, String>? {
            val pairs = HashMap<String, String>()
            for (pair in body.split(':')) {
                val separator = pair.indexOf('=')
                if (separator < 0) continue
                // Only spaces: the parser has dropped the other white space of ASCII.
                val key = pair.substring(0, separator).trim { it == ' ' }
                val value = pair.substring(separator + 1).trim { it == ' ' }
                if (key.isEmpty() || key.any { it !in 'a'..'z' }) continue
                if (!value.all(::isValueCharacter)) continue
                if (key.length > MAX_KEY_LENGTH || value.length > maxValueLength(key)) return null
                pairs[key] = value
            }
            return pairs
        }

        private fun maxValueLength(key: String): Int =
            when (key) {
                "msg" -> MESSAGE_LIMITS.encoded
                "title" -> TITLE_LIMITS.encoded
                "app" -> MAX_APP_LENGTH
                "id" -> MAX_ID_LENGTH
                else -> MAX_SEQUENCE_LENGTH
            }

        private fun kind(value: String?): ProgramStatus.Kind? =
            when (value) {
                "permission" -> ProgramStatus.Kind.Permission
                "question" -> ProgramStatus.Kind.Question
                "auth" -> ProgramStatus.Kind.Auth
                else -> null
            }

        private fun isValidId(id: String): Boolean =
            ID.matches(id) && id.count { it == '/' } < MAX_ID_LEVELS

        private fun isNameCharacter(c: Char): Boolean =
            c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "_.+-"

        private fun isValueCharacter(c: Char): Boolean = isNameCharacter(c) || c in ",/="

        /**
         * The text of [value], base64 of UTF-8 with optional padding, or null if it is malformed,
         * longer than [limits], or has a control character. The caller has checked the encoded
         * length.
         */
        private fun decodeText(value: String, limits: TextLimits): String? {
            val bytes =
                try {
                    Base64.getDecoder().decode(value)
                } catch (_: IllegalArgumentException) {
                    return null
                }
            if (bytes.size > limits.decoded) return null
            // Malformed UTF-8 becomes U+FFFD, and so does not encode to the same bytes again.
            val text = String(bytes, Charsets.UTF_8)
            if (!text.toByteArray(Charsets.UTF_8).contentEquals(bytes)) return null
            return text.takeIf { it.none(Char::isISOControl) }
        }

        /**
         * This text without line separators, characters that reorder the text, and other invisible
         * ones, or null if nothing is left. The joiners and the variation selectors stay: emoji and
         * some scripts need them.
         */
        private fun String.cleaned(): String? {
            val cleaned = StringBuilder(length)
            var i = 0
            while (i < length) {
                val codePoint = codePointAt(i)
                if (!isHidden(codePoint)) cleaned.appendCodePoint(codePoint)
                i += Character.charCount(codePoint)
            }
            return cleaned.toString().ifEmpty { null }
        }

        private fun isHidden(codePoint: Int): Boolean {
            for (i in HIDDEN_CODE_POINTS.indices step 2) {
                if (codePoint < HIDDEN_CODE_POINTS[i]) return false
                if (codePoint <= HIDDEN_CODE_POINTS[i + 1]) return true
            }
            return false
        }

        private fun utf8Length(text: String): Int = text.toByteArray(Charsets.UTF_8).size
    }

    /** The longest text of a key, in bytes of base64 and of the UTF-8 in it. */
    private class TextLimits(val encoded: Int, val decoded: Int)
}
