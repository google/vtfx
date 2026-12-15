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

import android.view.View
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.AnnotatedString
import com.google.vtfx.session.TerminalSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [TerminalPreview] accessibility behavior that depends on [ShadowToolAccessibilityManager]
 * (separated from [TerminalPreviewTest] so downstream builds without custom Robolectric shadows can
 * keep running the rest of [TerminalPreviewTest]).
 */
@RunWith(RobolectricTestRunner::class)
// Requests from TalkBack, an accessibility tool, unless a test says otherwise.
@Config(sdk = [SDK], shadows = [ShadowToolAccessibilityManager::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalPreviewSemanticsTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun modifierCanMarkPreviewAsSensitiveData() {
        val snapshot =
            TerminalSession({}, columns = 20, rows = 3)
                .apply { feed("top secret".toByteArray(Charsets.UTF_8)) }
                .snapshot()
        lateinit var view: View

        composeRule.setContent {
            view = LocalView.current
            TerminalPreview(
                snapshot,
                Modifier.testTag("preview").semantics { isSensitiveData = true },
            )
        }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithTag("preview").fetchSemanticsNode()
        assertEquals(emptyList<SemanticsNode>(), node.children)
        assertTrue(SemanticsProperties.IsSensitiveData in node.config)
        assertEquals(listOf(AnnotatedString("top secret")), node.config[SemanticsProperties.Text])

        val provider = view.accessibilityNodeProvider
        assertTrue(provider.createAccessibilityNodeInfo(node.id)!!.isAccessibilityDataSensitive)
        ShadowToolAccessibilityManager.requestsFromTool = false
        try {
            assertNull(provider.createAccessibilityNodeInfo(node.id))
        } finally {
            ShadowToolAccessibilityManager.requestsFromTool = true
        }
    }
}
