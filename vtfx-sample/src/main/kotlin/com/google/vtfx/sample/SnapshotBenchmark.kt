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

import android.util.Log
import com.google.vtfx.session.TerminalSession
import java.util.Locale

/**
 * Measures on the device how long [TerminalSession.snapshot] takes on a 120 × 40 screen of colored
 * text: when nothing changed (`unchanged`), when one line changed in place (`oneLine`), when one
 * log line scrolled the screen (`scroll`), and when every row changed (`allLines`). Started with
 * the "snapshot" extra; the results are logged with [TAG].
 */
class SnapshotBenchmark(private val seconds: Double) {
    /** Keeps the compiler from dropping the snapshots taken during measurement. */
    @Volatile private var sink = 0

    fun start() {
        Thread(::run, "vtfx-benchmark-snapshot").start()
    }

    private fun run() {
        val warmup = seconds / 3
        val screens = Array(2) { coloredScreen(it).toByteArray() }
        val oneLines = Array(2) { "\u001b[1;1H${coloredRow(it, 0)}\u001b[0m".toByteArray() }
        val logLines = Array(64) { logLine(it).toByteArray() }

        report("unchanged", measureUnchanged(screens[0], warmup, seconds))
        report("oneLine", measureAfterFeed(screens[0], oneLines, warmup, seconds))
        report("scroll", measureAfterFeed(screens[0], logLines, warmup, seconds))
        report("allLines", measureAfterFeed(screens[0], screens, warmup, seconds))
        Log.i(TAG, "{\"done\":true}")
    }

    private class Measurement(val microsPerSnapshot: Double, val count: Long)

    private fun report(scenario: String, result: Measurement) {
        Log.i(
            TAG,
            String.format(
                Locale.ROOT,
                "{\"scenario\":\"%s\",\"us\":%.3f,\"count\":%d,\"seconds\":%.1f}",
                scenario,
                result.microsPerSnapshot,
                result.count,
                seconds,
            ),
        )
    }

    private fun newSession(initialScreen: ByteArray): TerminalSession =
        TerminalSession(connection = {}).apply {
            resize(COLUMNS, ROWS)
            feed(initialScreen)
        }

    /** Calls [TerminalSession.snapshot] in a loop with no changes to the screen. */
    private fun measureUnchanged(
        initialScreen: ByteArray,
        warmupSeconds: Double,
        measureSeconds: Double,
    ): Measurement {
        val session = newSession(initialScreen)
        val unused = loopUnchanged(session, warmupSeconds)
        return loopUnchanged(session, measureSeconds)
    }

    private fun loopUnchanged(session: TerminalSession, durationSeconds: Double): Measurement {
        var localSink = 0
        var count = 0L
        val start = System.nanoTime()
        val deadline = start + (durationSeconds * 1e9).toLong()
        while (System.nanoTime() < deadline) {
            // Batch between clock checks so System.nanoTime() does not dominate sub-microsecond
            // snapshots.
            repeat(UNCHANGED_BATCH) {
                val snapshot = session.snapshot()
                localSink += snapshot.line(0).columns
                count++
            }
        }
        val elapsedNanos = System.nanoTime() - start
        sink = localSink
        return Measurement(elapsedNanos / 1e3 / count, count)
    }

    /**
     * Feeds one update from [updates] before each [TerminalSession.snapshot], timing only the
     * snapshot.
     */
    private fun measureAfterFeed(
        initialScreen: ByteArray,
        updates: Array<ByteArray>,
        warmupSeconds: Double,
        measureSeconds: Double,
    ): Measurement {
        val session = newSession(initialScreen)
        val unused = loopAfterFeed(session, updates, warmupSeconds)
        return loopAfterFeed(session, updates, measureSeconds)
    }

    private fun loopAfterFeed(
        session: TerminalSession,
        updates: Array<ByteArray>,
        durationSeconds: Double,
    ): Measurement {
        var localSink = 0
        var count = 0L
        var snapshotNanos = 0L
        val deadline = System.nanoTime() + (durationSeconds * 1e9).toLong()
        var index = 0
        while (System.nanoTime() < deadline) {
            session.feed(updates[index])
            index = (index + 1) % updates.size
            val before = System.nanoTime()
            val snapshot = session.snapshot()
            snapshotNanos += System.nanoTime() - before
            localSink += snapshot.line(0).columns
            count++
        }
        sink = localSink
        return Measurement(snapshotNanos / 1e3 / count, count)
    }

    private fun coloredScreen(seed: Int): String = buildString {
        append("\u001b[H")
        for (row in 0 until ROWS) {
            append("\u001b[${row + 1};1H")
            append(coloredRow(seed, row))
        }
        append("\u001b[0m")
    }

    private fun coloredRow(seed: Int, row: Int): String = buildString {
        for (column in 0 until COLUMNS step 8) {
            append("\u001b[38;5;${(seed + row + column) % 256}m")
            append(String.format(Locale.ROOT, "%-8s", "v${(seed * 7 + row * 3 + column) % 100000}"))
        }
    }

    private fun logLine(index: Int): String =
        "\r\n\u001b[32m2026-10-12 12:00:${index % 60}\u001b[0m \u001b[1mINFO\u001b[0m request $index took ${index % 97} ms"

    companion object {
        const val TAG = "VtfxSnapshotBenchmark"
        private const val COLUMNS = 120
        private const val ROWS = 40
        private const val UNCHANGED_BATCH = 64
    }
}
