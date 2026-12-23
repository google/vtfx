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
 * the click: [position][TerminalContextClick.position] and [link][TerminalContextClick.link].
 * Immutable, and equal to a click with the same values.
 */
@Immutable
public class TerminalContextClick
internal constructor(
    /**
     * The position of the click in pixels from the top left of the [Terminal] composable (within
     * the padding that its `modifier` may add).
     */
    public val position: Offset,
    /**
     * The link that the user clicked, or null off links and without an `onLinkClick`. The terminal
     * selected it before the call, unless the user had selected other text, so that the app's menu
     * can offer to copy its text with [TerminalState.copySelection], to copy its URL with
     * [TerminalState.copyLink], and to open it as `onLinkClick` does.
     */
    public val link: TerminalLink?,
) {
    override fun equals(other: Any?): Boolean =
        other is TerminalContextClick && other.position == position && other.link == link

    override fun hashCode(): Int = 31 * position.hashCode() + link.hashCode()

    override fun toString(): String = "TerminalContextClick(position=$position, link=$link)"
}
