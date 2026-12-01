package org.cqframework.cql.conformance

/** Collects per-test results and renders the markdown summary. */
class CqlTestsSummary(private val engineVersion: String = ENGINE_CQL_VERSION) {
    data class Result(val test: ConformanceTest, val outcome: Outcome, val detail: String?)

    private val results = mutableListOf<Result>()
    private val versionExcluded = mutableListOf<ConformanceTest>()
    private val twoOnly = mutableListOf<ConformanceTest>()
    private val fallback = mutableListOf<String>()
    private var typed = 0
    private val stale = mutableListOf<StaleEntry>()

    @Synchronized
    fun record(test: ConformanceTest, outcome: Outcome, detail: String? = null) {
        results += Result(test, outcome, detail)
    }

    @Synchronized
    fun recordPath(test: ConformanceTest, path: ComparisonPath) {
        if (path == ComparisonPath.TYPED) typed++ else fallback += test.id
    }

    @Synchronized
    fun recordNotApplicable(test: ConformanceTest) {
        if (CqlVersions.isTwoOnly(test.version)) twoOnly += test else versionExcluded += test
    }

    @Synchronized
    fun recordStale(entries: List<StaleEntry>) {
        stale += entries
    }

    private fun count(o: Outcome) = results.count { it.outcome == o }

    @Synchronized
    fun render(): String {
        val sb = StringBuilder()
        sb.appendLine("# cql-tests conformance (report-only)")
        sb.appendLine()
        sb.appendLine("## CQL $engineVersion")
        sb.appendLine()
        renderMetrics(sb)
        renderPerFile(sb)
        renderSections(sb)
        renderTwoOnly(sb)
        section(sb, "Excluded by version rule (not 2.0-only)", versionExcluded.sortedBy { it.id }) {
            "`${it.id}` (version=${it.version}, versionTo=${it.versionTo})"
        }
        return sb.toString()
    }

    private fun renderMetrics(sb: StringBuilder) {
        val now = count(Outcome.NOW_PASSING)
        sb.appendLine("| Metric | Count |")
        sb.appendLine("| --- | ---: |")
        sb.appendLine("| Applicable to $engineVersion | ${results.size} |")
        sb.appendLine("| Passed | ${count(Outcome.PASSED) + now} |")
        sb.appendLine("| Known failures | ${count(Outcome.KNOWN_FAILURE)} |")
        sb.appendLine("| Unexpected failures | ${count(Outcome.UNEXPECTED_FAILURE)} |")
        sb.appendLine(
            "| Harness errors (expected output did not compile/evaluate) | " +
                "${count(Outcome.HARNESS_ERROR)} |"
        )
        sb.appendLine("| Compared with CQL `=` / `~` (typed) | $typed |")
        sb.appendLine("| Compared by runtime fallback | ${fallback.size} |")
        sb.appendLine("| Known failures now passing | $now |")
        sb.appendLine("| Stale known-failure entries | ${stale.size} |")
        sb.appendLine("| Excluded by version rule (not 2.0-only) | ${versionExcluded.size} |")
        sb.appendLine("| CQL 2.0 only (not supported) | ${twoOnly.size} |")
    }

    private fun renderPerFile(sb: StringBuilder) {
        sb.appendLine()
        sb.appendLine("## Per file")
        sb.appendLine()
        sb.appendLine(
            "| File | Applicable | Passed | Known failures | Unexpected | Harness errors | " +
                "Now passing |"
        )
        sb.appendLine("| --- | ---: | ---: | ---: | ---: | ---: | ---: |")
        results
            .groupBy { it.test.file }
            .toSortedMap()
            .forEach { (file, rs) ->
                fun c(o: Outcome) = rs.count { it.outcome == o }
                sb.appendLine(
                    "| $file | ${rs.size} | ${c(Outcome.PASSED) + c(Outcome.NOW_PASSING)} | " +
                        "${c(Outcome.KNOWN_FAILURE)} | ${c(Outcome.UNEXPECTED_FAILURE)} | " +
                        "${c(Outcome.HARNESS_ERROR)} | ${c(Outcome.NOW_PASSING)} |"
                )
            }
    }

    private fun renderSections(sb: StringBuilder) {
        section(
            sb,
            "Unexpected failures",
            results.filter { it.outcome == Outcome.UNEXPECTED_FAILURE },
        ) {
            "`${it.test.id}` - ${it.detail}"
        }
        section(
            sb,
            "Harness errors (expected output did not compile/evaluate)",
            results.filter { it.outcome == Outcome.HARNESS_ERROR },
        ) {
            "`${it.test.id}` - ${it.detail}"
        }
        section(
            sb,
            "Known failures now passing (remove from known-failures.txt)",
            results.filter { it.outcome == Outcome.NOW_PASSING },
        ) {
            "`${it.test.id}` - was: ${it.detail}"
        }
        section(sb, "Stale known-failure entries", stale) {
            "`${it.id}` - ${it.why} (was: ${it.knownReason})"
        }
        section(sb, "Compared by runtime fallback", fallback.sorted()) { "`$it`" }
        section(sb, "Known failures", results.filter { it.outcome == Outcome.KNOWN_FAILURE }) {
            "`${it.test.id}` - ${it.detail}"
        }
    }

    private fun renderTwoOnly(sb: StringBuilder) {
        sb.appendLine()
        sb.appendLine("## CQL 2.0 — not supported")
        sb.appendLine()
        sb.appendLine(
            "Tests with `version=\"2.0\"`; they do not apply to $engineVersion, are not " +
                "executed, and never fail the task (${twoOnly.size})."
        )
        sb.appendLine()
        twoOnly.sortedBy { it.id }.forEach { sb.appendLine("- `${it.id}`") }
    }

    private fun <T> section(sb: StringBuilder, title: String, items: List<T>, line: (T) -> String) {
        sb.appendLine()
        sb.appendLine("## $title (${items.size})")
        sb.appendLine()
        items.forEach { sb.appendLine("- ${line(it)}") }
    }
}
