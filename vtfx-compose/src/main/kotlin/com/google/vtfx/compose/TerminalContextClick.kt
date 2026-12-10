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

package com.google.vtfx.compose

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset

// Not a data class, so that properties can be added without changing what apps compiled earlier
// call (docs/decisions/0087). Only vtfx makes it.
/**
 * A secondary-button click on [Terminal], passed to its `onContextClick` when the host does not get
 * the click: [position][TerminalContextClick.position]. Immutable, and equal to a click with the
 * same values.
 */
@Immutable
public class TerminalContextClick
internal constructor(
    /**
     * The position of the click in pixels from the top left of the [Terminal] composable (within
     * the padding that its `modifier` may add).
     */
    public val position: Offset
) {
    override fun equals(other: Any?): Boolean =
        other is TerminalContextClick && other.position == position

    override fun hashCode(): Int = position.hashCode()

    override fun toString(): String = "TerminalContextClick(position=$position)"
}
