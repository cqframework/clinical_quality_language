package org.cqframework.cql.conformance

import java.nio.file.Files
import java.nio.file.Path

/** System property holding the path of conformance/coverage/baseline-manifest.txt. */
const val CQL_TESTS_MANIFEST_PROPERTY = "cqlTests.manifest"

/** System property holding the path of conformance/coverage/reconciliation.csv. */
const val CQL_TESTS_RECONCILIATION_PROPERTY = "cqlTests.reconciliation"

/** One row of reconciliation.csv. */
data class ReconciliationRow(
    val baselineId: String,
    val state: String,
    val upstreamId: String,
    val detail: String,
    val source: String,
)

class CoverageFormatException(message: String) : RuntimeException(message)

/** Parsers for the coverage bookkeeping files (no dependency on the cql-tests submodule). */
object CoverageFiles {
    val STATES = setOf("upstream", "renamed", "retired", "copy_only")
    const val NOT_APPLICABLE = "not applicable"
    val COLUMNS = listOf("baseline_id", "state", "upstream_id", "detail", "source")

    /** One ID per line; `#` comment lines and blank lines are ignored. */
    fun parseManifest(lines: List<String>): List<String> =
        lines.map { it.trimEnd('\r') }.filter { it.isNotBlank() && !it.startsWith("#") }

    /** Minimal RFC 4180 parser: quoted fields, doubled quotes, embedded commas and newlines. */
    fun parseCsv(text: String): List<List<String>> {
        val parser = CsvParser()
        var i = 0
        while (i < text.length) {
            val escapedQuote = text.getOrNull(i + 1) == '"'
            if (parser.accept(text[i], escapedQuote)) i++
            i++
        }
        return parser.finish()
    }

    /** Character-at-a-time state machine behind [parseCsv]. */
    private class CsvParser {
        private val records = mutableListOf<List<String>>()
        private var fields = mutableListOf<String>()
        private val field = StringBuilder()
        private var inQuotes = false

        /** Consumes [c]; returns true when it also consumed the next character (`""`). */
        fun accept(c: Char, nextIsQuote: kotlin.Boolean): kotlin.Boolean {
            var skipNext = false
            when {
                inQuotes && c == '"' && nextIsQuote -> {
                    field.append('"')
                    skipNext = true
                }
                inQuotes && c == '"' -> inQuotes = false
                inQuotes -> field.append(c)
                else -> acceptUnquoted(c)
            }
            return skipNext
        }

        private fun acceptUnquoted(c: Char) {
            when (c) {
                '"' -> inQuotes = true
                ',' -> endField()
                '\r' -> {}
                '\n' -> endRecord()
                else -> field.append(c)
            }
        }

        fun finish(): List<List<String>> {
            if (inQuotes) throw CoverageFormatException("unterminated quoted field")
            if (field.isNotEmpty() || fields.isNotEmpty()) endRecord()
            return records
        }

        private fun endField() {
            fields.add(field.toString())
            field.setLength(0)
        }

        private fun endRecord() {
            endField()
            if (!(fields.size == 1 && fields[0].isEmpty())) records.add(fields)
            fields = mutableListOf()
        }
    }

    fun parseReconciliation(text: String): List<ReconciliationRow> {
        val records = parseCsv(text)
        if (records.isEmpty() || records[0] != COLUMNS) {
            throw CoverageFormatException("expected header $COLUMNS, got ${records.firstOrNull()}")
        }
        return records.drop(1).mapIndexed { index, r ->
            if (r.size != COLUMNS.size) {
                throw CoverageFormatException(
                    "row ${index + 2}: expected ${COLUMNS.size} columns, got ${r.size}"
                )
            }
            ReconciliationRow(r[0], r[1], r[2], r[3], r[4])
        }
    }

    fun loadManifest(path: Path): List<String> = parseManifest(Files.readAllLines(path))

    fun loadReconciliation(path: Path): List<ReconciliationRow> =
        parseReconciliation(String(Files.readAllBytes(path), Charsets.UTF_8))

    /**
     * Returns every coverage problem (empty when the accounting is complete):
     * - a baseline ID without a row, a row for an ID outside the baseline, duplicate rows,
     * - an unknown state,
     * - an `upstream`/`renamed` row whose upstream ID is not in [upstreamIds],
     * - an `upstream`/`renamed` row whose upstream ID is in [notApplicableIds] (the test exists but
     *   does not apply to [ENGINE_CQL_VERSION], so it never runs) unless its detail contains "not
     *   applicable",
     * - a `copy_only`/`retired` row with an empty detail.
     */
    fun check(
        baseline: List<String>,
        rows: List<ReconciliationRow>,
        upstreamIds: Set<String>,
        notApplicableIds: Set<String> = emptySet(),
    ): List<String> {
        val problems = mutableListOf<String>()
        val seen = HashSet<String>()
        val baselineSet = baseline.toSet()
        if (baselineSet.size != baseline.size) problems += "duplicate IDs in the baseline manifest"
        for (row in rows) {
            if (!seen.add(row.baselineId)) problems += "duplicate row: ${row.baselineId}"
            if (row.baselineId !in baselineSet) problems += "row not in manifest: ${row.baselineId}"
            if (row.state in STATES) {
                problems += checkRow(row, upstreamIds, notApplicableIds)
            } else {
                problems += "unknown state '${row.state}': ${row.baselineId}"
            }
        }
        for (id in baseline) if (id !in seen) problems += "no row for baseline ID: $id"
        return problems
    }

    /** Problems specific to one row whose state is known. */
    private fun checkRow(
        row: ReconciliationRow,
        upstreamIds: Set<String>,
        notApplicableIds: Set<String>,
    ): List<String> {
        val problems = mutableListOf<String>()
        val pointsUpstream = row.state == "upstream" || row.state == "renamed"
        if (pointsUpstream && row.upstreamId !in upstreamIds) {
            problems += "upstream_id not in the submodule (${row.upstreamId}): ${row.baselineId}"
        }
        if (pointsUpstream && isUndeclaredNotApplicable(row, notApplicableIds)) {
            problems +=
                "upstream test does not apply to $ENGINE_CQL_VERSION and the detail does not " +
                    "say '$NOT_APPLICABLE' (${row.upstreamId}): ${row.baselineId}"
        }
        if ((row.state == "copy_only" || row.state == "retired") && row.detail.isBlank()) {
            problems += "empty detail for ${row.state} row: ${row.baselineId}"
        }
        return problems
    }

    private fun isUndeclaredNotApplicable(
        row: ReconciliationRow,
        notApplicableIds: Set<String>,
    ): kotlin.Boolean =
        row.upstreamId in notApplicableIds &&
            !row.detail.contains(NOT_APPLICABLE, ignoreCase = true)
}
