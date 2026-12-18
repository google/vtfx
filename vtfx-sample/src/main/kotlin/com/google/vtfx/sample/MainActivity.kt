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

package com.google.vtfx.sample

import android.app.AlertDialog
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import com.google.vtfx.compose.Terminal
import com.google.vtfx.compose.TerminalFont
import com.google.vtfx.compose.TerminalState
import com.google.vtfx.compose.TerminalStyle
import com.google.vtfx.compose.rememberTerminalState
import com.google.vtfx.core.LinkPattern
import com.google.vtfx.font.gate.SanitizedFamily
import com.google.vtfx.gate.OpenUrlResult
import com.google.vtfx.session.TerminalSession
import java.io.File

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val viewModel = ViewModelProvider(this)[SampleViewModel::class.java]
        val options =
            LaunchOptions.read(
                debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
                profileable = applicationInfo.isProfileableByShell,
                booleanExtra = { intent.getBooleanExtra(it, false) },
                stringExtra = { intent.getStringExtra(it) },
            )
        if (options.logHostInput) viewModel.logHostInput = true
        if (options.benchmark && savedInstanceState == null) {
            RenderBenchmark(this, viewModel.session).start()
        }
        if (options.throughput && savedInstanceState == null) {
            val directory = File(getExternalFilesDir(null), ThroughputBenchmark.DIRECTORY)
            ThroughputBenchmark(directory, options.workload, options.seconds).start()
        }
        if (options.snapshot && savedInstanceState == null) {
            SnapshotBenchmark(options.seconds).start()
        }
        // The locale of Han glyphs, such as "ja", for checking them on a device in another
        // language.
        val localeList = options.locale?.let { LocaleList(it) }
        setContent {
            val state = rememberTerminalState()
            var searching by rememberSaveable { mutableStateOf(false) }
            val fontRequest = viewModel.fontRequest
            val pickFont =
                rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    viewModel.onFontPicked(uri)
                }
            LaunchedEffect(fontRequest) {
                if (fontRequest != null) {
                    viewModel.onFontPickerShown(fontRequest)
                    pickFont.launch(arrayOf("*/*"))
                }
            }
            val fonts = viewModel.fonts
            val font =
                when {
                    options.font != null -> TerminalFont.System(options.font)
                    fonts.isEmpty() -> TerminalFont.System()
                    else -> TerminalFont.Sanitized(fonts.map { SanitizedFamily(it) })
                }
            Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                if (searching) SearchBar(state, onClose = { searching = false })
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    Terminal(
                        viewModel.session,
                        Modifier.fillMaxSize(),
                        state = state,
                        style =
                            TerminalStyle(
                                font = font,
                                fontSize = viewModel.fontSize.sp,
                                localeList = localeList,
                            ),
                        linkPatterns = LINK_PATTERNS,
                        onLinkClick = { click ->
                            confirmOpening(viewModel.session, click.link.url)
                        },
                        onPreImeKeyEvent = {
                            interceptShortcut(
                                it,
                                viewModel.session,
                                state,
                                onFind = { searching = true },
                            )
                        },
                        passCtrlSpaceToIme = options.passCtrlSpaceToIme,
                    )
                    ViewButtons(state, Modifier.align(Alignment.BottomEnd))
                }
                // The keys a software keyboard lacks, only while it is shown.
                if (WindowInsets.isImeVisible) {
                    KeyBar(
                        viewModel.session,
                        viewModel.stickyModifiers,
                        onFind = { searching = true },
                    )
                }
            }
        }
    }

    /**
     * Takes Ctrl+Shift+K before the IME and the terminal, as an app's own shortcut would
     * (docs/usage.md), Ctrl+Shift+C to copy the selection of [state], Ctrl+Shift+F to call
     * [onFind], Ctrl+Shift+L to clear the scrollback of [session], and Shift+Page Up and Shift+Page
     * Down to scroll by pages, as desktop terminals do. A release is consumed with its press, so
     * that the session sees neither.
     */
    private fun interceptShortcut(
        event: KeyEvent,
        session: TerminalSession,
        state: TerminalState,
        onFind: () -> Unit,
    ): Boolean {
        val press = event.type == KeyEventType.KeyDown
        if (event.isShiftPressed && !event.isCtrlPressed) {
            when (event.key) {
                Key.PageUp -> if (press) state.scrollByPages(-1)
                Key.PageDown -> if (press) state.scrollByPages(1)
                else -> return false
            }
            return true
        }
        if (!event.isCtrlPressed || !event.isShiftPressed) return false
        when (event.key) {
            Key.L -> if (press) session.clearScrollback()
            Key.K ->
                if (press) Toast.makeText(this, R.string.shortcut_taken, Toast.LENGTH_SHORT).show()
            Key.C ->
                if (press) {
                    // Nothing to tell the user when there is no selection.
                    val unused = state.copySelection()
                }
            Key.F -> if (press) onFind()
            else -> return false
        }
        return true
    }

    /**
     * Shows [url] and opens it only if the user confirms. The text of a link comes from the host
     * and may name another site than [url] (requirement 6.1: spoofed links).
     */
    private fun confirmOpening(session: TerminalSession, url: String) {
        if (!session.canOpenUrl(url)) {
            Toast.makeText(this, R.string.link_refused, Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.open_link_title)
            .setMessage(url)
            .setPositiveButton(R.string.open_link) { _, _ ->
                val failure =
                    when (session.openUrl(url)) {
                        OpenUrlResult.Opened -> null
                        OpenUrlResult.NotAllowed -> R.string.link_refused
                        OpenUrlResult.NoApp -> R.string.link_no_app
                        OpenUrlResult.Refused -> R.string.link_refused_by_system
                    }
                if (failure != null) Toast.makeText(this, failure, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    companion object {
        /** The URLs in the text, and Chromium's short bug links as an example of an app's own. */
        private val LINK_PATTERNS =
            listOf(
                LinkPattern.Urls,
                LinkPattern(Regex("""\bcrbug/(\d+)"""), "https://crbug.com/{1}"),
            )
    }
}
