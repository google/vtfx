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

@file:OptIn(InternalVtfxApi::class)

package com.google.vtfx.core

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The Program Status Protocol, OSC 7501 (docs/decisions/0116). */
class ProgramStatusTest {
    private val events = mutableListOf<TerminalEvent>()
    private val terminal = terminal(acceptsProgramStatuses = true)

    @Test
    fun aReportSetsTheRootStatus() {
        terminal.report("state=blocked:kind=permission:app=terraform:msg=QXBwbHk/:title=VEY=")

        assertEquals(
            listOf(
                ProgramStatus(
                    id = "",
                    state = ProgramStatus.State.Blocked,
                    kind = ProgramStatus.Kind.Permission,
                    app = "terraform",
                    title = "TF",
                    message = "Apply?",
                    revision = 1,
                )
            ),
            terminal.programStatuses,
        )
    }

    @Test
    fun everyStateIsAccepted() {
        terminal.report("state=idle:id=1")
        terminal.report("state=working:id=2")
        terminal.report("state=blocked:id=3")
        terminal.report("state=done:id=4")
        terminal.report("state=error:id=5")

        assertEquals(
            listOf(
                ProgramStatus.State.Idle,
                ProgramStatus.State.Working,
                ProgramStatus.State.Blocked,
                ProgramStatus.State.Done,
                ProgramStatus.State.Error,
            ),
            terminal.programStatuses.map { it.state },
        )
    }

    @Test
    fun everyKindIsAccepted() {
        terminal.report("state=blocked:kind=permission:id=1")
        terminal.report("state=blocked:kind=question:id=2")
        terminal.report("state=blocked:kind=auth:id=3")

        assertEquals(
            listOf(
                ProgramStatus.Kind.Permission,
                ProgramStatus.Kind.Question,
                ProgramStatus.Kind.Auth,
            ),
            terminal.programStatuses.map { it.kind },
        )
    }

    @Test
    fun belEndsAReport() {
        terminal.write("\u001b]7501;state=done\u0007")

        assertEquals(ProgramStatus.State.Done, terminal.programStatuses.single().state)
    }

    @Test
    fun aTerminalThatDoesNotAcceptStatusesIgnoresReports() {
        val terminal = terminal(acceptsProgramStatuses = false)

        terminal.report("state=done")

        assertEquals(emptyList(), terminal.programStatuses)
    }

    @Test
    fun theQueryForSupportAsksForAReply() {
        terminal.report("?")

        assertEquals(
            listOf<TerminalEvent>(TerminalEvent.ReplyRequested(TerminalQuery.ProgramStatusSupport)),
            events,
        )
    }

    @Test
    fun aTerminalThatDoesNotAcceptStatusesDoesNotAnswerTheQueryForSupport() {
        val terminal = terminal(acceptsProgramStatuses = false)

        terminal.report("?")

        assertEquals(emptyList(), events)
    }

    // --- Grammar ---

    @Test
    fun unknownKeysAndMalformedPairsAreSkipped() {
        terminal.report("future=1:novalue:=x:KEY=1:app=a b:app=<b>::state=done")

        assertEquals(ProgramStatus.State.Done, terminal.programStatuses.single().state)
        assertNull(terminal.programStatuses.single().app)
    }

    @Test
    fun spacesAroundKeysAndValuesAreRemoved() {
        terminal.report(" state = done : app = make ")

        assertEquals("make", terminal.programStatuses.single().app)
    }

    @Test
    fun theLastValueOfAKeyWins() {
        terminal.report("state=working:state=done")

        assertEquals(ProgramStatus.State.Done, terminal.programStatuses.single().state)
    }

    @Test
    fun aReportWithAnUnknownStateIsIgnored() {
        terminal.report("state=working")

        terminal.report("state=paused")

        assertEquals(ProgramStatus.State.Working, terminal.programStatuses.single().state)
    }

    @Test
    fun aReportWithoutAStateIsIgnored() {
        terminal.report("app=make")

        assertEquals(emptyList(), terminal.programStatuses)
    }

    @Test
    fun anUnknownKindIsAbsent() {
        terminal.report("state=blocked:kind=payment")

        assertNull(terminal.programStatuses.single().kind)
    }

    @Test
    fun aKindWithoutBlockedIsAbsent() {
        terminal.report("state=working:kind=auth")

        assertNull(terminal.programStatuses.single().kind)
    }

    @Test
    fun aReportWithAMalformedIdDoesNotChangeTheRoot() {
        terminal.report("state=working")

        terminal.report("state=done:id=")
        terminal.report("state=done:id=/a")
        terminal.report("state=done:id=a//b")
        terminal.report("state=done:id=a,b")

        assertEquals(listOf(""), terminal.programStatuses.map { it.id })
        assertEquals(ProgramStatus.State.Working, terminal.programStatuses.single().state)
    }

    // --- Text ---

    @Test
    fun textMayLeaveOutThePadding() {
        terminal.report("state=done:msg=T0s")

        assertEquals("OK", terminal.programStatuses.single().message)
    }

    @Test
    fun aReportWithTextThatIsNotBase64IsDiscarded() {
        terminal.report("state=done:msg=a_b-")

        assertEquals(emptyList(), terminal.programStatuses)
    }

    @Test
    fun aReportWithTextThatIsNotUtf8IsDiscarded() {
        // The byte 0xFF.
        terminal.report("state=done:msg=/w==")

        assertEquals(emptyList(), terminal.programStatuses)
    }

    @Test
    fun aReportWithAControlCharacterInItsTextIsDiscarded() {
        terminal.report("state=done:id=c0:msg=${base64("a\nb")}")
        terminal.report("state=done:id=del:msg=${base64("a\u007fb")}")
        terminal.report("state=done:id=c1:title=${base64("a\u009bb")}")

        assertEquals(emptyList(), terminal.programStatuses)
    }

    @Test
    fun charactersThatReorderOrHideTextAreRemoved() {
        val text = "a\u202eb\u2066c\u200bd\u2028e\u3164f\uDB40\uDC41g"

        terminal.report("state=done:msg=${base64(text)}:title=${base64(text)}")

        assertEquals("abcdefg", terminal.programStatuses.single().message)
        assertEquals("abcdefg", terminal.programStatuses.single().title)
    }

    @Test
    fun emojiSequencesStay() {
        // A family joined by ZWJ, and a heart with a variation selector.
        val text = "\uD83D\uDC68\u200D\uD83D\uDC67 \u2764\uFE0F"

        terminal.report("state=done:msg=${base64(text)}")

        assertEquals(text, terminal.programStatuses.single().message)
    }

    @Test
    fun textWithOnlyHiddenCharactersIsAbsent() {
        terminal.report("state=done:msg=${base64("\u200b")}:title=")

        assertNull(terminal.programStatuses.single().message)
        assertNull(terminal.programStatuses.single().title)
    }

    @Test
    fun toStringLeavesTheTextOut() {
        terminal.report(
            "state=done:id=a:app=make:msg=${base64("secret")}:title=${base64("secret")}"
        )

        assertEquals(
            "ProgramStatus(id=a, state=Done, kind=null, app=make, revision=1)",
            terminal.programStatuses.single().toString(),
        )
    }

    // --- Limits ---

    @Test
    fun theLongestTextsAreAccepted() {
        val message = "m".repeat(2048)
        val title = "t".repeat(192)

        terminal.report("state=done:msg=${base64(message)}:title=${base64(title)}")

        assertEquals(message, terminal.programStatuses.single().message)
        assertEquals(title, terminal.programStatuses.single().title)
    }

    @Test
    fun aReportOverALimitIsDiscarded() {
        terminal.report("state=done:id=message:msg=${base64("m".repeat(2049))}")
        terminal.report("state=done:id=title:title=${base64("t".repeat(193))}")
        terminal.report("state=done:id=app:app=${"a".repeat(33)}")
        terminal.report("state=done:id=key:${"k".repeat(17)}=1")
        terminal.report("state=done:id=${"s".repeat(33)}")
        terminal.report("state=done:id=1/2/3/4/5/6/7/8/9")
        terminal.report("state=done:id=whole:x=${"x".repeat(4096)}")

        assertEquals(emptyList(), terminal.programStatuses)
    }

    @Test
    fun aValueOverALimitDiscardsTheReportEvenIfALaterOneReplacesIt() {
        terminal.report("app=${"a".repeat(33)}:app=make:state=done")

        assertEquals(emptyList(), terminal.programStatuses)
    }

    @Test
    fun theDeepestIdIsAccepted() {
        terminal.report("state=done:id=1/2/3/4/5/6/7/8")

        assertEquals("1/2/3/4/5/6/7/8", terminal.programStatuses.single().id)
    }

    @Test
    fun theStatusUpdatedLeastRecentlyMakesRoomForANewOne() {
        reportWorking(ids = 1..256)
        // The same report again also counts as an update.
        terminal.report("state=working:id=1")

        terminal.report("state=working:id=new")

        val ids = terminal.programStatuses.map { it.id }
        assertEquals(256, ids.size)
        assertEquals(listOf("1", "3"), ids.take(2))
        assertEquals("new", ids.last())
    }

    // --- Records ---

    @Test
    fun aReportReplacesItsStatusCompletely() {
        terminal.report("state=blocked:kind=auth:app=make:msg=T0s=:title=T0s=")

        terminal.report("state=blocked")

        assertEquals(
            ProgramStatus(
                id = "",
                state = ProgramStatus.State.Blocked,
                kind = null,
                app = null,
                title = null,
                message = null,
                revision = 2,
            ),
            terminal.programStatuses.single(),
        )
    }

    @Test
    fun theAppComesFromTheNearestAncestorThatHasOne() {
        terminal.report("state=working:app=root")
        terminal.report("state=working:id=a:app=outer")
        terminal.report("state=working:id=a/b/c")
        terminal.report("state=working:id=x/y")

        assertEquals(
            listOf("root", "outer", "outer", "root"),
            terminal.programStatuses.map { it.app },
        )
    }

    @Test
    fun clearRemovesTheStatusAndThoseBeneathIt() {
        terminal.report("state=done")
        terminal.report("state=done:id=build")
        terminal.report("state=done:id=build/test")
        terminal.report("state=done:id=builder")

        terminal.report("state=clear:id=build")

        assertEquals(listOf("", "builder"), terminal.programStatuses.map { it.id })
    }

    @Test
    fun clearWithoutAnIdRemovesEveryStatus() {
        terminal.report("state=done")
        terminal.report("state=done:id=build")

        terminal.report("state=clear")

        assertEquals(emptyList(), terminal.programStatuses)
    }

    @Test
    fun aRepeatedReportIsNotAChange() {
        terminal.report("state=done:msg=T0s=")
        val before = terminal.programStatuses

        terminal.report("state=done:msg=T0s=")

        assertSame(before, terminal.programStatuses)
    }

    @Test
    fun theSameContentsAfterAnotherStateHaveANewRevision() {
        terminal.report("state=done")
        val before = terminal.programStatuses.single().revision

        terminal.report("state=working")
        terminal.report("state=done")

        assertNotEquals(before, terminal.programStatuses.single().revision)
    }

    // --- Lifetime ---

    @Test
    fun aShellPromptRemovesWorkingAndBlocked() {
        reportEveryState()

        terminal.write("\u001b]133;A\u0007")

        assertEquals(
            listOf("idle", "done", "error"),
            terminal.programStatuses.map { it.id },
        )
    }

    @Test
    fun aShellPromptWithOptionsRemovesWorking() {
        terminal.report("state=working")

        terminal.write("\u001b]133;A;cl=m;aid=1\u0007")

        assertEquals(emptyList(), terminal.programStatuses)
    }

    @Test
    fun otherShellMarksRemoveNothing() {
        terminal.report("state=working")

        terminal.write("\u001b]133;B\u0007\u001b]133;C\u0007\u001b]133;D;0\u0007")

        assertEquals(ProgramStatus.State.Working, terminal.programStatuses.single().state)
    }

    @Test
    fun theAlternateScreenAndASoftResetRemoveNothing() {
        reportEveryState()
        val before = terminal.programStatuses

        terminal.write("\u001b[?1049h\u001b[?1049l\u001b[!p")

        assertSame(before, terminal.programStatuses)
    }

    @Test
    fun aFullResetRemovesEveryStatus() {
        reportEveryState()

        terminal.write("\u001bc")

        assertEquals(emptyList(), terminal.programStatuses)
    }

    private fun terminal(acceptsProgramStatuses: Boolean) =
        Terminal(
            columns = 20,
            rows = 3,
            colors = TerminalColorScheme.Dark,
            cursorStyle = CursorStyle.Default,
            acceptsProgramStatuses = acceptsProgramStatuses,
        ) {
            events += it
        }

    private fun reportEveryState() {
        terminal.report("state=idle:id=idle")
        terminal.report("state=working:id=working")
        terminal.report("state=blocked:id=blocked")
        terminal.report("state=done:id=done")
        terminal.report("state=error:id=error")
    }

    private fun reportWorking(ids: IntRange) {
        for (id in ids) terminal.report("state=working:id=$id")
    }

    private fun Terminal.report(pairs: String) = write("\u001b]7501;$pairs\u001b\\")

    private fun Terminal.write(text: String) = write(text.toByteArray(Charsets.UTF_8))

    private fun base64(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
}
