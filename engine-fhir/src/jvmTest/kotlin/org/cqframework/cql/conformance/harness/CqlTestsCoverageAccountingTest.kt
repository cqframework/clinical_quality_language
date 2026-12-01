package org.cqframework.cql.conformance.harness

import java.nio.file.Paths
import kotlin.test.assertTrue
import org.cqframework.cql.conformance.*
import org.junit.jupiter.api.Test

/**
 * Coverage accounting: every test of the old in-repo copy must be accounted for in
 * conformance/coverage/reconciliation.csv. Needs the submodule, so it only runs under `cqlTests`.
 */
class CqlTestsCoverageAccountingTest {
    private fun path(property: String) =
        Paths.get(
            System.getProperty(property)
                ?: error("System property '$property' is not set; run `:engine-fhir:cqlTests`")
        )

    @Test
    fun everyBaselineTestIsAccountedFor() {
        val cqlDir = CqlTestsDir.resolveCqlDir(System.getProperty(CQL_TESTS_DIR_PROPERTY))
        val upstream = CqlTestsLoader.load(cqlDir)
        val upstreamIds = upstream.map { it.id }.toSet()
        val notApplicable =
            upstream
                .filter { !CqlVersions.applies(ENGINE_CQL_VERSION, it.version, it.versionTo) }
                .map { it.id }
                .toSet()
        val baseline = CoverageFiles.loadManifest(path(CQL_TESTS_MANIFEST_PROPERTY))
        val rows = CoverageFiles.loadReconciliation(path(CQL_TESTS_RECONCILIATION_PROPERTY))
        val problems = CoverageFiles.check(baseline, rows, upstreamIds, notApplicable)
        assertTrue(
            problems.isEmpty(),
            "Coverage accounting is incomplete (${problems.size} problems):\n" +
                problems.take(50).joinToString("\n"),
        )
    }
}
