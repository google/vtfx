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

package com.google.vtfx.session

import com.google.vtfx.core.ProgramStatus
import kotlin.test.Test
import kotlin.test.assertEquals

/** The statuses that programs report by OSC 7501 (docs/decisions/0116). */
class ProgramStatusSessionTest {
    private val sent = StringBuilder()
    private val changes = mutableListOf<List<ProgramStatus>>()
    private val session = session()

    @Test
    fun aReportIsToldToTheListener() {
        session.feed("\u001b]7501;state=blocked:kind=question:msg=T0s=\u0007")

        val status = changes.single().single()
        assertEquals(ProgramStatus.State.Blocked, status.state)
        assertEquals(ProgramStatus.Kind.Question, status.kind)
        assertEquals("OK", status.message)
        assertEquals(listOf(status), session.programStatuses)
    }

    @Test
    fun theReportsOfOneFeedAreToldOnce() {
        session.feed("\u001b]7501;state=working\u0007\u001b]7501;state=done\u0007")

        assertEquals(
            listOf(listOf(ProgramStatus.State.Done)),
            changes.map { statuses -> statuses.map { it.state } },
        )
    }

    @Test
    fun aRepeatedReportIsNotTold() {
        session.feed("\u001b]7501;state=done\u0007")
        changes.clear()

        session.feed("\u001b]7501;state=done\u0007")

        assertEquals(emptyList(), changes)
    }

    @Test
    fun aStatusThatEndsInTheFeedThatReportedItIsNotTold() {
        session.feed("\u001b]7501;state=working\u0007\u001b]133;A\u0007")

        assertEquals(emptyList(), changes)
    }

    @Test
    fun outputWithoutReportsTellsNothing() {
        session.feed("hello\u0007\u001b]2;title\u0007")

        assertEquals(emptyList(), changes)
    }

    @Test
    fun theEndOfAStatusAtAShellPromptIsTold() {
        session.feed("\u001b]7501;state=working\u0007")
        changes.clear()

        session.feed("\u001b]133;A\u0007")

        assertEquals(listOf(emptyList()), changes)
    }

    @Test
    fun theQueryForSupportIsAnsweredBeforeALaterQuery() {
        // Programs send DA1 after the query, and take its reply alone for no support.
        session.feed("\u001b]7501;?\u0007\u001b[c")

        assertEquals("\u001b]7501;?\u001b\\\u001b[?62;22c", sent.toString())
    }

    @Test
    fun aSessionDoesNotAcceptStatusesByDefault() {
        val session = TerminalSession({ sent.append(String(it, Charsets.UTF_8)) })

        session.feed("\u001b]7501;?\u0007\u001b]7501;state=done\u0007")

        assertEquals("", sent.toString())
        assertEquals(emptyList(), session.programStatuses)
    }

    private fun session() =
        TerminalSession(
            { sent.append(String(it, Charsets.UTF_8)) },
            acceptsProgramStatuses = true,
            listener =
                object : TerminalSessionListener {
                    override fun onProgramStatusesChanged(statuses: List<ProgramStatus>) {
                        changes += statuses
                    }
                },
        )

    private fun TerminalSession.feed(text: String) = feed(text.toByteArray(Charsets.UTF_8))
}
