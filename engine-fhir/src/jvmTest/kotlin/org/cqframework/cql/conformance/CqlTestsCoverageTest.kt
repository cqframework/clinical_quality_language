package org.cqframework.cql.conformance

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class CqlTestsCoverageTest {
    private fun row(id: String, state: String, up: String = "", detail: String = "d") =
        ReconciliationRow(id, state, up, detail, "")

    @Test
    fun manifestSkipsCommentsAndBlankLines() {
        val ids = CoverageFiles.parseManifest(listOf("# header", "", "cql/A/g/t1", "cql/A/g/t2\r"))
        assertEquals(listOf("cql/A/g/t1", "cql/A/g/t2"), ids)
    }

    @Test
    fun csvQuotesCommasAndNewlines() {
        val rows = CoverageFiles.parseCsv("a,\"b,c\",\"d\"\"e\"\n\"x\ny\",,z\n")
        assertEquals(listOf(listOf("a", "b,c", "d\"e"), listOf("x\ny", "", "z")), rows)
    }

    @Test
    fun csvWithoutTrailingNewlineAndWindowsLineEndings() {
        assertEquals(
            listOf(listOf("a", "b"), listOf("c", "d")),
            CoverageFiles.parseCsv("a,b\r\nc,d"),
        )
    }

    @Test
    fun csvUnterminatedQuoteFails() {
        assertFailsWith<CoverageFormatException> { CoverageFiles.parseCsv("a,\"b") }
    }

    @Test
    fun reconciliationParsesHeaderAndRows() {
        val text =
            "baseline_id,state,upstream_id,detail,source\n" +
                "cql/A/g/t,renamed,cql/A/g/u,\"moved, same output\",CQL #1\n"
        val rows = CoverageFiles.parseReconciliation(text)
        assertEquals(
            ReconciliationRow("cql/A/g/t", "renamed", "cql/A/g/u", "moved, same output", "CQL #1"),
            rows.single(),
        )
    }

    @Test
    fun reconciliationRejectsBadHeaderAndShortRows() {
        assertFailsWith<CoverageFormatException> { CoverageFiles.parseReconciliation("a,b\n") }
        assertFailsWith<CoverageFormatException> {
            CoverageFiles.parseReconciliation(
                "baseline_id,state,upstream_id,detail,source\nx,upstream\n"
            )
        }
    }

    @Test
    fun completeAccountingHasNoProblems() {
        val rows =
            listOf(
                row("a", "upstream", "a"),
                row("b", "renamed", "b2"),
                row("c", "retired"),
                row("d", "copy_only"),
            )
        assertTrue(
            CoverageFiles.check(listOf("a", "b", "c", "d"), rows, setOf("a", "b2")).isEmpty()
        )
    }

    @Test
    fun reportsEveryKindOfProblem() {
        val rows =
            listOf(
                row("a", "upstream", "missing"),
                row("a", "upstream", "a"),
                row("b", "bogus"),
                row("c", "copy_only", detail = " "),
                row("e", "retired", detail = ""),
                row("z", "upstream", "a"),
            )
        val problems = CoverageFiles.check(listOf("a", "b", "c", "d", "e"), rows, setOf("a"))
        fun has(s: String) =
            assertTrue(problems.any { it.contains(s) }, "missing '$s' in $problems")
        has("upstream_id not in the submodule (missing): a")
        has("duplicate row: a")
        has("unknown state 'bogus': b")
        has("empty detail for copy_only row: c")
        has("empty detail for retired row: e")
        has("row not in manifest: z")
        has("no row for baseline ID: d")
    }

    @Test
    fun renamedRowNeedsUpstreamId() {
        val problems = CoverageFiles.check(listOf("a"), listOf(row("a", "renamed", "")), setOf("x"))
        assertEquals(1, problems.size)
    }

    @Test
    fun notApplicableTargetNeedsMatchingDetail() {
        val na = setOf("a", "b2")
        val rows =
            listOf(
                row("a", "upstream", "a", detail = "identical"),
                row("b", "renamed", "b2", detail = "not applicable to 1.5.3: version=2.0"),
                row("c", "upstream", "c", detail = "identical"),
            )
        val problems = CoverageFiles.check(listOf("a", "b", "c"), rows, setOf("a", "b2", "c"), na)
        assertEquals(1, problems.size, problems.toString())
        assertTrue(problems.single().contains("does not apply to $ENGINE_CQL_VERSION"))
        assertTrue(problems.single().endsWith(": a"))
    }

    @Test
    fun notApplicableCheckIsIgnoredWithoutApplicabilityData() {
        val rows = listOf(row("a", "upstream", "a", detail = "identical"))
        assertTrue(CoverageFiles.check(listOf("a"), rows, setOf("a")).isEmpty())
    }
}
