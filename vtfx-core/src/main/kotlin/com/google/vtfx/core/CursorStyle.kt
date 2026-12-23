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

// Not a data class, so that apps cannot destructure it and depend on the order of its properties
// (docs/decisions/0087).
/**
 * The app's default cursor style, applied to whichever of shape and blinking the host has not set
 * with DECSCUSR or mode 12, and returned to on DECSCUSR 0 or RIS. Immutable, and equal to a style
 * with the same values.
 *
 * @param shape The default cursor shape.
 * @param blinking Whether the cursor blinks by default.
 */
public class CursorStyle(
    /** The shape of the cursor until the host sets one with DECSCUSR. */
    public val shape: CursorShape,
    /** Whether the cursor blinks until the host sets the cursor style (DECSCUSR, mode 12). */
    public val blinking: Boolean,
) {
    /** Returns this cursor style with the given values replaced. */
    public fun copy(
        shape: CursorShape = this.shape,
        blinking: Boolean = this.blinking,
    ): CursorStyle = CursorStyle(shape, blinking)

    override fun equals(other: Any?): Boolean =
        other is CursorStyle && other.shape == shape && other.blinking == blinking

    override fun hashCode(): Int = 31 * shape.hashCode() + blinking.hashCode()

    override fun toString(): String = "CursorStyle(shape=$shape, blinking=$blinking)"

    public companion object {
        /** A steady block cursor. */
        public val Default: CursorStyle = CursorStyle(CursorShape.Block, blinking = false)
    }
}
