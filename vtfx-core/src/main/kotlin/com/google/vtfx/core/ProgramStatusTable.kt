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
 * The records of the Program Status Protocol (OSC 7501) of a terminal, at most [MAX_RECORDS]
 * (docs/decisions/0116).
 */
internal class ProgramStatusTable {
    /** The records by id, in the order in which their ids appeared. */
    private val records = LinkedHashMap<String, Record>()

    /** The number of reports so far, which orders the updates of the records. */
    private var reports = 0L

    private var statusesCache: List<ProgramStatus>? = emptyList()

    /**
     * The statuses, in the order in which their ids appeared. The same list until they change, so
     * that comparing references tells whether they did.
     */
    val statuses: List<ProgramStatus>
        get() = statusesCache ?: records.values.map(::status).also { statusesCache = it }

    fun handle(report: ProgramStatusReport) {
        when (report) {
            is ProgramStatusReport.Update -> update(report)
            is ProgramStatusReport.Clear -> removeAll { isWithin(it.report.id, report.id) }
        }
    }

    /** A shell prompt began: the program that worked or waited is gone, whatever it said last. */
    fun promptStarted() = removeAll {
        it.report.state == ProgramStatus.State.Working ||
            it.report.state == ProgramStatus.State.Blocked
    }

    fun clear() = removeAll { true }

    private fun update(report: ProgramStatusReport.Update) {
        reports++
        val current = records[report.id]
        if (current != null && current.report == report) {
            // Not a change, but it keeps the record from being removed as the oldest.
            current.lastUpdate = reports
            return
        }
        if (current == null && records.size >= MAX_RECORDS) {
            records.remove(records.values.minBy { it.lastUpdate }.report.id)
        }
        records[report.id] = Record(report, revision = reports, lastUpdate = reports)
        statusesCache = null
    }

    private fun removeAll(predicate: (Record) -> Boolean) {
        if (records.values.removeAll(predicate)) statusesCache = null
    }

    private fun status(record: Record): ProgramStatus {
        val report = record.report
        return ProgramStatus(
            id = report.id,
            state = report.state,
            kind = report.kind,
            app = report.app ?: inheritedApp(report.id),
            title = report.title,
            message = report.message,
            revision = record.revision,
        )
    }

    private fun inheritedApp(id: String): String? =
        generateSequence(id) { if (it.isEmpty()) null else it.substringBeforeLast('/', "") }
            .firstNotNullOfOrNull { records[it]?.report?.app }

    /** Whether [id] is [ancestor] or beneath it. Every id is beneath the root, the empty id. */
    private fun isWithin(id: String, ancestor: String): Boolean =
        ancestor.isEmpty() || id == ancestor || id.startsWith("$ancestor/")

    /**
     * @property revision the number of the report that set the contents
     * @property lastUpdate the number of the last report for the record, even one that repeated it
     */
    private class Record(
        val report: ProgramStatusReport.Update,
        val revision: Long,
        var lastUpdate: Long,
    )

    companion object {
        /** The number of records kept, the limit that the protocol suggests. */
        const val MAX_RECORDS = 256
    }
}
