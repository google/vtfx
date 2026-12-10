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

package com.google.vtfx.gate

import java.util.Collections

/**
 * Access to the system clipboard, implemented by vtfx-gate-android. Only vtfx-gate calls it: for
 * OSC 52 after the [GatePolicy] allowed the request, and for the user's copy and paste, to which
 * the policy does not apply.
 *
 * Called on any thread: with `TerminalSession`, the thread that triggers the user's copy or paste
 * (the main thread with a Compose `Terminal`), without a lock of vtfx held; and the thread that
 * feeds the host's output for OSC 52, holding only the lock that serializes the effects of host
 * output (no lock that guards the state of vtfx is held).
 *
 * Implementations must be thread-safe, must not throw, and must not call back into vtfx: with
 * `TerminalSession`, feeding output or sending input during an OSC 52 call throws
 * [IllegalStateException].
 */
public interface ClipboardAccess {
    /** Replaces the clipboard with [text]. */
    public fun write(text: String)

    /** Returns the text on the clipboard, or null if there is none or it cannot be read. */
    public fun read(): String?
}

// How "must not throw" applies to the failures of opening a URL is in docs/decisions/0083.
/**
 * Opens URLs in another app, implemented by vtfx-gate-android. vtfx calls it only after the
 * [GatePolicy] allowed the URL.
 *
 * Called on the thread that asked to open the URL (the main thread with a Compose `Terminal`),
 * without a lock of vtfx held. Implementations must be thread-safe, must not call back into vtfx,
 * and must not throw: they return the failures that the platform documents for opening a URL, such
 * as no app to open it, as a result.
 */
public fun interface UrlOpener {
    /**
     * Opens [url], which vtfx has checked against the [GatePolicy], and returns what came of it.
     */
    public fun open(url: String): UrlOpenerResult
}

// Closed: a new kind of result is added only in a major version, so that apps can match it
// exhaustively (docs/decisions/0083).
/**
 * What came of asking vtfx to open a URL: [NotAllowed] if vtfx did not try, or what the [UrlOpener]
 * reported ([UrlOpenerResult]). Immutable. The set is closed: a result is added only in a major
 * version.
 */
public sealed interface OpenUrlResult {
    /**
     * vtfx did not try to open the URL: vtfx does not allow it (see [GatePolicy.urlSchemes]), or
     * there is no [UrlOpener].
     */
    public data object NotAllowed : OpenUrlResult

    /** An app was started to open the URL. */
    public data object Opened : UrlOpenerResult

    /** No app opens the URL. */
    public data object NoApp : UrlOpenerResult

    /**
     * The system refused to start the app that opens the URL, for example because that app requires
     * a permission.
     */
    public data object Refused : UrlOpenerResult
}

/**
 * What a [UrlOpener] did with a URL that vtfx allowed: [OpenUrlResult.Opened],
 * [OpenUrlResult.NoApp], or [OpenUrlResult.Refused]. Immutable. The set is closed: a result is
 * added only in a major version.
 */
public sealed interface UrlOpenerResult : OpenUrlResult

// The defaults are chosen in docs/decisions/0083.
/**
 * Which requests from the host with external effects are allowed. The defaults refuse setting and
 * reading the clipboard, and allow opening http and https URLs. Immutable, and equal to a policy
 * with the same values.
 *
 * @param urlSchemes The URL schemes that may be opened, in any case (stored in lower case on
 *   [GatePolicy.urlSchemes]).
 * @throws IllegalArgumentException if [maxClipboardWriteLength][GatePolicy.maxClipboardWriteLength]
 *   or [maxClipboardReadLength][GatePolicy.maxClipboardReadLength] is negative, or if
 *   [urlSchemes][GatePolicy.urlSchemes] contains `file` (in any case) or a string that is not a URL
 *   scheme.
 */
public class GatePolicy(
    /**
     * Whether the host may set the clipboard with OSC 52, within
     * [maxClipboardWriteLength][GatePolicy.maxClipboardWriteLength]. Writes containing control
     * characters other than HT, LF, and CR or bidirectional formatting controls are dropped as a
     * whole. Off by default: before Android 13 the system shows no preview when the clipboard
     * changes, so the host could replace what the user copied without the user noticing. Apps that
     * want remote copy, as tmux and vim do, turn it on.
     */
    public val allowClipboardWrite: Boolean = false,
    /**
     * The longest text, in UTF-16 code units, that the host may put on the clipboard. A longer
     * write is dropped as a whole.
     */
    public val maxClipboardWriteLength: Int = DEFAULT_MAX_CLIPBOARD_WRITE_LENGTH,
    /**
     * Whether the host may read the clipboard with OSC 52. Off by default: the clipboard may hold
     * secrets copied from other apps.
     */
    public val allowClipboardRead: Boolean = false,
    /**
     * The longest clipboard text, in UTF-16 code units, that an OSC 52 read replies with. A longer
     * text is replied to as empty.
     */
    public val maxClipboardReadLength: Int = DEFAULT_MAX_CLIPBOARD_READ_LENGTH,
    urlSchemes: Set<String> = DEFAULT_URL_SCHEMES,
) {
    /**
     * The URL schemes that may be opened, in lower case; given in any case, since schemes are
     * case-insensitive. They apply to every link that the app opens through vtfx: OSC 8 hyperlinks,
     * URLs found in the text, and URLs that the app's link patterns build. Which text becomes a
     * link is decided by the link patterns, not by this set. Even with an allowed scheme, vtfx also
     * refuses malformed URLs and URLs that could make the URL shown to the user differ from where
     * it goes.
     *
     * Each must be a scheme as URLs spell it, without `:`: an ASCII letter followed by ASCII
     * letters, digits, `+`, `-`, or `.`. `file` may not be given: Android throws
     * `FileUriExposedException` when an app that targets API 24 or later starts an activity for a
     * `file:` URL, so a link from the host would crash the app.
     *
     * Unmodifiable, also from Java, so that the policy cannot change after it is built.
     */
    public val urlSchemes: Set<String> =
        Collections.unmodifiableSet(urlSchemes.mapTo(LinkedHashSet()) { it.lowercase() })

    init {
        require(maxClipboardWriteLength >= 0) { "maxClipboardWriteLength must not be negative" }
        require(maxClipboardReadLength >= 0) { "maxClipboardReadLength must not be negative" }
        // A scheme outside the grammar of URLs would match no URL, so every link would be refused.
        for (scheme in this.urlSchemes) require(isUrlScheme(scheme)) { "not a URL scheme: $scheme" }
        // docs/decisions/0083.
        require("file" !in this.urlSchemes) { "file URLs cannot be opened in another app" }
    }

    override fun equals(other: Any?): Boolean =
        other is GatePolicy &&
            other.allowClipboardWrite == allowClipboardWrite &&
            other.maxClipboardWriteLength == maxClipboardWriteLength &&
            other.allowClipboardRead == allowClipboardRead &&
            other.maxClipboardReadLength == maxClipboardReadLength &&
            other.urlSchemes == urlSchemes

    override fun hashCode(): Int =
        listOf(
                allowClipboardWrite,
                maxClipboardWriteLength,
                allowClipboardRead,
                maxClipboardReadLength,
                urlSchemes,
            )
            .hashCode()

    override fun toString(): String =
        "GatePolicy(allowClipboardWrite=$allowClipboardWrite, " +
            "maxClipboardWriteLength=$maxClipboardWriteLength, " +
            "allowClipboardRead=$allowClipboardRead, " +
            "maxClipboardReadLength=$maxClipboardReadLength, " +
            "urlSchemes=$urlSchemes)"

    public companion object {
        // Plain vals rather than consts, so that apps read the values of the vtfx they run with,
        // not
        // those they were compiled with (docs/decisions/0087).
        /**
         * The default of [maxClipboardWriteLength][GatePolicy.maxClipboardWriteLength]: 64 Ki
         * UTF-16 code units.
         */
        public val DEFAULT_MAX_CLIPBOARD_WRITE_LENGTH: Int = 64 * 1024

        /**
         * The default of [maxClipboardReadLength][GatePolicy.maxClipboardReadLength]: 64 Ki UTF-16
         * code units.
         */
        public val DEFAULT_MAX_CLIPBOARD_READ_LENGTH: Int = 64 * 1024

        /**
         * The default of [urlSchemes][GatePolicy.urlSchemes]: http and https. Unmodifiable, also
         * from Java, since every policy built without schemes uses it.
         */
        public val DEFAULT_URL_SCHEMES: Set<String> =
            Collections.unmodifiableSet(setOf("http", "https"))
    }
}

/**
 * Returns whether [s] is a URL scheme: an ASCII letter followed by ASCII letters, digits, `+`, `-`,
 * or `.` (RFC 3986), in either case.
 */
internal fun isUrlScheme(s: String): Boolean =
    s.isNotEmpty() &&
        s[0].isAsciiLetter() &&
        s.all { it.isAsciiLetter() || it in '0'..'9' || it in "+-." }

private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'
