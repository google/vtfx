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

import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.ui.geometry.Rect
import kotlin.math.ceil
import kotlin.math.floor

/** A command of a [LinkMenu]: the string resource [title] names it, and [onClick] runs it. */
internal class LinkMenuItem(val title: Int, val onClick: () -> Unit)

/**
 * The menu of a link: the platform's floating toolbar, which Compose's text toolbar shows too. The
 * text toolbar takes no commands but its own, and Compose's text context menu, which does, is shown
 * only by Compose's text fields and selection containers (docs/decisions/0085).
 */
internal class LinkMenu {
    private var mode: ActionMode? = null

    /**
     * Shows [items] beside [bounds] of [view], in its pixels, in place of the menu shown before. A
     * click on an item hides the menu and then runs the item.
     */
    fun show(view: View, bounds: Rect, items: List<LinkMenuItem>) {
        hide()
        mode = view.startActionMode(Callback(bounds, items), ActionMode.TYPE_FLOATING)
    }

    /** Hides the menu, if it shows. */
    fun hide() {
        mode?.finish()
    }

    private inner class Callback(
        private val bounds: Rect,
        private val items: List<LinkMenuItem>,
    ) : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            items.forEachIndexed { index, item ->
                menu
                    .add(Menu.NONE, index, index, item.title)
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            // First, as the item may show another menu.
            mode.finish()
            items[item.itemId].onClick()
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            if (this@LinkMenu.mode === mode) this@LinkMenu.mode = null
        }

        override fun onGetContentRect(
            mode: ActionMode,
            view: View?,
            outRect: android.graphics.Rect,
        ) {
            outRect.set(
                floor(bounds.left).toInt(),
                floor(bounds.top).toInt(),
                ceil(bounds.right).toInt(),
                ceil(bounds.bottom).toInt(),
            )
        }
    }
}
