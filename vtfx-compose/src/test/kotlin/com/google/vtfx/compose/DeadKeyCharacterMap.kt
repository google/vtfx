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

import android.view.KeyCharacterMap
import android.view.KeyEvent
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowKeyCharacterMap

/**
 * A Robolectric `KeyCharacterMap` shadow with German-like dead keys (`KEYCODE_EQUALS` for dead
 * acute `´` and shifted dead grave `ˋ`, and `KEYCODE_GRAVE` for dead circumflex `ˆ` and shifted
 * `°`). `KeyEvent.getDeadChar` stays unshadowed and composes them with Android's real dead-key
 * table.
 */
@Implements(KeyCharacterMap::class)
class DeadKeyCharacterMap : ShadowKeyCharacterMap() {
    @Implementation
    protected fun get(keyCode: Int, metaState: Int): Int {
        val normalized = KeyEvent.normalizeMetaState(metaState)
        val shifted = normalized and KeyEvent.META_SHIFT_ON != 0
        return DEAD_KEYS[keyCode to shifted] ?: nativeGetCharacter(0L, keyCode, normalized).code
    }

    companion object {
        private val DEAD_KEYS =
            mapOf(
                (KeyEvent.KEYCODE_EQUALS to false) to
                    (KeyCharacterMap.COMBINING_ACCENT or '´'.code),
                (KeyEvent.KEYCODE_EQUALS to true) to (KeyCharacterMap.COMBINING_ACCENT or 'ˋ'.code),
                (KeyEvent.KEYCODE_GRAVE to false) to (KeyCharacterMap.COMBINING_ACCENT or 'ˆ'.code),
                (KeyEvent.KEYCODE_GRAVE to true) to '°'.code,
            )
    }
}
