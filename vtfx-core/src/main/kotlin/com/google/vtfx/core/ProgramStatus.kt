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

/**
 * What a program on the host says it is doing, by the Program Status Protocol (OSC 7501): the last
 * report for one [id][ProgramStatus.id]. Immutable.
 *
 * Everything here is untrusted: a program can claim any [app][ProgramStatus.app] and say anything
 * in [title][ProgramStatus.title] and [message][ProgramStatus.message]. Show them as plain text,
 * together with the host that the app connected to, and decide nothing from their contents. They
 * may hold confidential text of the user, such as the arguments of a command, so [toString] leaves
 * the title and the message out.
 */
public class ProgramStatus
internal constructor(
    /**
     * Which of the statuses of the terminal this is, or empty for the root status, that of a
     * program that reports only one. A path of names separated by `/`: `build/test` is a child of
     * `build`, which is a child of the root. The parent of a status may be missing.
     */
    public val id: String,
    /** What the program is doing. */
    public val state: State,
    /** What a [blocked][State.Blocked] program waits for, or null if it is not known. */
    public val kind: Kind?,
    /**
     * A short name of the program in ASCII, such as `cargo`, to group statuses by, or null. Taken
     * from the nearest ancestor that has one if the program did not report it for this status.
     */
    public val app: String?,
    /**
     * A label for this status, or null. Up to the length that the protocol allows, without control,
     * line separator, bidirectional formatting, and other invisible characters, except the joiners
     * and the variation selectors that emoji and some scripts need.
     */
    public val title: String?,
    /**
     * One line about what the program is doing, waits for, or finished, or null. Up to the length
     * that the protocol allows, without the characters that [title][ProgramStatus.title] does not
     * have.
     */
    public val message: String?,
    /**
     * A number that is larger than those of all earlier reports of the terminal, and that stays the
     * same while the program only repeats the same report. An app that stops showing a finished
     * status once the user has seen it can compare the revision to show a new one.
     */
    public val revision: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is ProgramStatus &&
            id == other.id &&
            state == other.state &&
            kind == other.kind &&
            app == other.app &&
            title == other.title &&
            message == other.message &&
            revision == other.revision

    override fun hashCode(): Int = 31 * id.hashCode() + revision.hashCode()

    override fun toString(): String =
        "ProgramStatus(id=$id, state=$state, kind=$kind, app=$app, revision=$revision)"

    // Value classes rather than enums, since the protocol may add states and kinds
    // (docs/decisions/0087).
    /** What a program is doing. A later version may add states: a `when` needs an `else` branch. */
    @JvmInline
    public value class State private constructor(private val name: String) {
        override fun toString(): String = name

        public companion object {
            /** At rest, waiting for the user's next instruction. */
            public val Idle: State = State("Idle")

            /** Running. */
            public val Working: State = State("Working")

            /** Cannot continue until the user does something. */
            public val Blocked: State = State("Blocked")

            /** Finished a piece of work, which the user has not seen yet. */
            public val Done: State = State("Done")

            /** Failed and stopped. */
            public val Error: State = State("Error")
        }
    }

    /**
     * What a blocked program waits for. A later version may add kinds: a `when` needs an `else`
     * branch.
     */
    @JvmInline
    public value class Kind private constructor(private val name: String) {
        override fun toString(): String = name

        public companion object {
            /** The user's approval to do something. */
            public val Permission: Kind = Kind("Permission")

            /** An answer that the user types. */
            public val Question: Kind = Kind("Question")

            /** A login, a token, or another credential. */
            public val Auth: Kind = Kind("Auth")
        }
    }
}
