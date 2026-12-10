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

package com.google.vtfx.font.gate

import java.nio.Buffer
import java.nio.ByteBuffer
import java.security.MessageDigest

// The canonical form and why only it is drawn are in docs/decisions/0086.
/**
 * A font that vtfx wrote itself from a font file, in a simple form that it has checked, and that
 * the platform's font code can therefore read without trusting the original file.
 *
 * The only way to get one is [fromCanonical], which checks the bytes; `FontFile.sanitize` of
 * vtfx-font, which reads a font file, ends in it too. So holding a `SanitizedFont` proves that its
 * bytes passed the check.
 *
 * What the original font had beyond outlines, metrics, and characters is gone: hinting, ligatures
 * and other OpenType layout, color and bitmap glyphs, variations (a variable font becomes its
 * default instance), and its names. Variation sequences, such as the forms of CJK ideographs that
 * names use, are kept.
 *
 * Immutable and thread-safe. Two are equal when their bytes are.
 */
public class SanitizedFont
private constructor(
    private val buffer: ByteBuffer,
    private val digest: ByteArray,
    /** How the advance widths of the font's characters compare. */
    public val widthClass: WidthClass,
) {
    /** The size of the font in bytes. */
    public val sizeBytes: Int
        get() = buffer.capacity()

    /**
     * A copy of the bytes of the font, for an app to save and load later with [fromCanonical].
     *
     * A newer version of vtfx may reject bytes saved by an earlier one with [InvalidFontException]
     * (for example after tightening the checks), so apps should keep a way to recover, such as
     * asking the user to import the font again.
     */
    public fun toByteArray(): ByteArray {
        val bytes = ByteArray(buffer.capacity())
        buffer.duplicate().get(bytes)
        return bytes
    }

    /**
     * Returns the bytes of the font as a read-only direct [ByteBuffer], as the platform's font code
     * takes them. Each call returns an independent duplicate over the same bytes, with its own
     * position (starting at 0) and limit ([sizeBytes]).
     */
    public fun toByteBuffer(): ByteBuffer = buffer.duplicate()

    override fun equals(other: Any?): Boolean =
        other is SanitizedFont && other.digest.contentEquals(digest)

    override fun hashCode(): Int = digest.contentHashCode()

    override fun toString(): String =
        "SanitizedFont(sizeBytes=$sizeBytes, sha256=${digest.joinToString("") { "%02x".format(it) }})"

    public companion object {
        /**
         * Checks bytes in the canonical form and makes a font of them: the bytes that
         * `FontFile.sanitize` of vtfx-font wrote, or those of a font saved with [toByteArray]. The
         * bytes are checked every time, so they may come from storage that the app does not fully
         * trust. This takes one blocking pass over the bytes without checking thread interruption
         * (call it on a background thread for large fonts), much less time than sanitizing a font
         * file.
         *
         * A newer version of vtfx may reject bytes saved by an earlier one with
         * [InvalidFontException] (for example after tightening the checks), so apps should keep a
         * way to recover, such as asking the user to import the font again.
         *
         * @throws InvalidFontException if the bytes are not a sanitized font
         *   ([InvalidFontException.Kind.Malformed]), are larger than [FontLimits.maxOutputBytes]
         *   ([InvalidFontException.Kind.TooLarge]), or exceed [FontLimits.maxGlyphPoints] or the
         *   total point limit ([InvalidFontException.Kind.TooComplex]).
         */
        @Throws(InvalidFontException::class)
        public fun fromCanonical(canonical: ByteArray, limits: FontLimits): SanitizedFont {
            // Checked before the copy, so that bytes over the limit take no more memory.
            if (canonical.size > limits.maxOutputBytes) {
                throw InvalidFontException(
                    InvalidFontException.Kind.TooLarge,
                    "font of ${canonical.size} bytes",
                )
            }
            // Copied first, so that the caller cannot change the bytes after they are checked.
            return verified(canonical.copyOf(), limits)
        }

        /** A font of [bytes], which no one else holds, if they pass [CanonicalVerifier]. */
        private fun verified(bytes: ByteArray, limits: FontLimits): SanitizedFont {
            val verified = CanonicalVerifier.verify(bytes, limits)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val buffer = ByteBuffer.allocateDirect(bytes.size).put(bytes)
            // Through Buffer: ByteBuffer's own flip, which returns a ByteBuffer, came with Java 9
            // and is missing from older Android versions.
            val plain: Buffer = buffer
            plain.flip()
            return SanitizedFont(buffer.asReadOnlyBuffer(), digest, verified.widthClass)
        }
    }
}
