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
import com.google.vtfx.core.Hyperlink
import com.google.vtfx.core.LinkPattern

// See docs/decisions/0087. The links and clicks are not data classes, so that properties can be
// added without changing what apps compiled earlier call; only vtfx makes them. TerminalLink is an
// abstract class with an internal constructor rather than a sealed interface, so that apps cannot
// match the kinds exhaustively, and a new kind does not make code compiled earlier throw
// NoWhenBranchMatchedException (docs/decisions/0087).
/**
 * A link on the display that the user clicked, passed to the `onLinkClick` of [Terminal] in a
 * [TerminalLinkClick]. Show [url] to the user and, when they confirm, open it with
 * [TerminalSession.openUrl][com.google.vtfx.session.TerminalSession.openUrl], which refuses the
 * URLs that the session's policy does not allow. This holds for every kind of link: what the user
 * sees may differ from where the link goes.
 *
 * Immutable. New kinds of links may be added in a minor version, so a `when` over the kinds needs
 * an `else` branch.
 */
@Immutable
public abstract class TerminalLink internal constructor() {
    /**
     * The text of the link on the display, which may go on beyond the display. Untrusted: it comes
     * from the host.
     */
    public abstract val text: String

    /** The URL that the link goes to. Untrusted: it comes from the host, wholly or in part. */
    public abstract val url: String

    /**
     * An OSC 8 hyperlink. The host chose its URL apart from [text][TerminalLink.Explicit.text],
     * which may name another site: show [url] to the user, apart from the text, and open it only
     * when they confirm. Immutable, and equal to a link with the same values.
     */
    @Immutable
    public class Explicit
    internal constructor(
        /**
         * The text of the cells around the clicked one that have the same hyperlink, joined across
         * rows that autowrap joins. Concealed cells (SGR 8), which are not drawn, are blanks.
         */
        override val text: String,
        /** The hyperlink of the clicked cell. */
        public val hyperlink: Hyperlink,
    ) : TerminalLink() {
        override val url: String
            get() = hyperlink.uri

        override fun equals(other: Any?): Boolean =
            other is Explicit && other.text == text && other.hyperlink == hyperlink

        override fun hashCode(): Int = 31 * text.hashCode() + hyperlink.hashCode()

        override fun toString(): String = "Explicit(text=$text, hyperlink=$hyperlink)"
    }

    /**
     * Text on the display that matched [pattern][TerminalLink.Matched.pattern];
     * [url][TerminalLink.Matched.url] is what the pattern made of the matched text. Matches over
     * concealed text are not links, but the text can still differ from what the user sees, for
     * example where the host drew part of it in the background's color: show
     * [url][TerminalLink.Matched.url] as for any link. Immutable, and equal to a link with the same
     * values.
     */
    @Immutable
    public class Matched
    internal constructor(
        /** The matched text, which may go on beyond the display. */
        override val text: String,
        override val url: String,
        /** The pattern that matched, one of the `linkPatterns` of [Terminal]. */
        public val pattern: LinkPattern,
    ) : TerminalLink() {
        override fun equals(other: Any?): Boolean =
            other is Matched && other.text == text && other.url == url && other.pattern == pattern

        override fun hashCode(): Int =
            (31 * text.hashCode() + url.hashCode()) * 31 + pattern.hashCode()

        override fun toString(): String = "Matched(text=$text, url=$url, pattern=$pattern)"
    }
}

/**
 * A click on a link, passed to the `onLinkClick` of [Terminal]: [link][TerminalLinkClick.link]. The
 * terminal decides which gestures open a link, the same in every app. Immutable, and equal to a
 * click with the same values.
 */
@Immutable
public class TerminalLinkClick
internal constructor(
    /** The link that the user clicked. */
    public val link: TerminalLink
) {
    override fun equals(other: Any?): Boolean = other is TerminalLinkClick && other.link == link

    override fun hashCode(): Int = link.hashCode()

    override fun toString(): String = "TerminalLinkClick(link=$link)"
}

/**
 * A link at a cell of the display.
 *
 * @property selection The selection of the link's text, which a press on the link makes, by words,
 *   so that moving the finger on extends it as a selection of a word (docs/decisions/0085).
 */
internal class LinkHit(val link: TerminalLink, val selection: TerminalSelection)
