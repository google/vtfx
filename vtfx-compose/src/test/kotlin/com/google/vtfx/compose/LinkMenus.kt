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

import android.app.Activity
import android.view.ActionMode
import android.view.View
import android.view.Window

/** Records the floating toolbars that show in the window of [view]'s activity: menus of links. */
internal class LinkMenus(view: View) {
    private val modes = mutableListOf<ActionMode>()

    /** How many toolbars were shown so far. */
    val shown: Int
        get() = modes.size

    /** Whether the last toolbar still shows. */
    var isShowing = false
        private set

    /** The items of the last toolbar. */
    val titles: List<String>
        get() = modes.last().menu.let { menu -> List(menu.size()) { "${menu.getItem(it).title}" } }

    init {
        val window = (view.context as Activity).window
        window.callback =
            object : Window.Callback by window.callback {
                override fun onActionModeStarted(mode: ActionMode) {
                    modes += mode
                    isShowing = true
                }

                override fun onActionModeFinished(mode: ActionMode) {
                    if (mode === modes.last()) isShowing = false
                }
            }
    }

    /** Clicks the item called [title] of the last toolbar. */
    fun click(title: String) {
        val menu = modes.last().menu
        check(menu.performIdentifierAction(menu.getItem(titles.indexOf(title)).itemId, 0))
    }
}
