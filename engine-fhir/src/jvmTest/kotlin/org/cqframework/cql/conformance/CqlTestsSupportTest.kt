package org.cqframework.cql.conformance

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir

class CqlTestsSupportTest {
    // ---- version rule -----------------------------------------------------------------------

    @Test
    fun versionRule() {
        val e = "1.5"
        assertTrue(CqlVersions.applies(e, null, null))
        assertTrue(CqlVersions.applies(e, "1.0", null))
        assertTrue(CqlVersions.applies(e, "1.5", null))
        assertTrue(CqlVersions.applies(e, "1.5.0", null)) // zero padding
        assertFalse(CqlVersions.applies(e, "1.5.3", null)) // 1.5 < 1.5.3
        assertFalse(CqlVersions.applies(e, "2.0", null))
        assertTrue(CqlVersions.applies(e, null, "1.5"))
        assertTrue(CqlVersions.applies(e, null, "1.5.3"))
        assertFalse(CqlVersions.applies(e, null, "1.3"))
        assertFalse(CqlVersions.applies(e, "1.0", "1.4"))
        assertTrue(CqlVersions.applies("2.0", "1.0", "2.0"))
        assertFalse(CqlVersions.applies("2.0", "1.0", "1.5.3"))
        assertTrue(CqlVersions.applies("1.5.3", "1.5", "1.5.3"))
        assertTrue(CqlVersions.applies(e, "", "")) // blank means absent
    }

    @Test
    fun versionComparison() {
        assertEquals(0, CqlVersions.compare("1.5", "1.5.0"))
        assertTrue(CqlVersions.compare("1.10", "1.9") > 0) // numeric, not lexical
        assertTrue(CqlVersions.compare("1.5", "1.5.3") < 0)
        assertTrue(CqlVersions.compare("2.0", "1.5.3") > 0)
        assertEquals(0, CqlVersions.compare("1.x", "1.0")) // non-numeric segment counts as 0
    }

    @Test
    fun twoOnly() {
        assertTrue(CqlVersions.isTwoOnly("2.0"))
        assertFalse(CqlVersions.isTwoOnly("1.5"))
        assertFalse(CqlVersions.isTwoOnly("1.5.3"))
        assertFalse(CqlVersions.isTwoOnly(null))
    }

    // ---- ids --------------------------------------------------------------------------------

    @Test
    fun ids() {
        assertEquals(
            "cql/CqlAggregateTest/AggregateTests/RolledOutIntervals",
            TestIds.build("CqlAggregateTest", "AggregateTests", "RolledOutIntervals"),
        )
        assertEquals(
            "cql/CqlDateTimeOperatorsTest/Uncertainty tests/DurationInDaysA",
            TestIds.build("CqlDateTimeOperatorsTest.xml", "Uncertainty tests", "DurationInDaysA"),
        )
    }

    // ---- known failures ---------------------------------------------------------------------

    @Test
    fun knownFailuresParse() {
        val parsed =
            KnownFailures.parse(
                listOf(
                    "# header",
                    "",
                    "   ",
                    "cql/A/B/C | expected true, got null",
                    "  cql/A/Uncertainty tests/D | runtime error: x | y  ",
                )
            )
        assertEquals(
            mapOf(
                "cql/A/B/C" to "expected true, got null",
                "cql/A/Uncertainty tests/D" to "runtime error: x | y",
            ),
            parsed,
        )
    }

    @Test
    fun knownFailuresMalformed() {
        assertFailsWith<KnownFailuresException> { KnownFailures.parse(listOf("cql/A/B/C")) }
        assertFailsWith<KnownFailuresException> { KnownFailures.parse(listOf("cql/A/B/C | ")) }
        assertFailsWith<KnownFailuresException> { KnownFailures.parse(listOf(" | reason")) }
    }

    @Test
    fun knownFailuresDuplicate() {
        val e =
            assertFailsWith<KnownFailuresException> {
                KnownFailures.parse(listOf("cql/A/B/C | one", "cql/A/B/C | two"), "f.txt")
            }
        assertTrue(e.message!!.contains("f.txt:2"))
    }

    @Test
    fun knownFailuresMissingFileIsEmpty(@TempDir tmp: Path) {
        assertTrue(KnownFailures.load(tmp.resolve("nope.txt")).isEmpty())
    }

    // ---- test directory resolution ----------------------------------------------------------
    //
    // Path form                | Any OS                              | Windows only
    // -------------------------+-------------------------------------+------------------------
    // /path/to/x               | parsed as given (absolute on Unix)  | n/a
    // C:\path\to\x             | parsed without throwing (no URI)    | absolute, 3 name parts
    // C:/path/to/x             | parsed without throwing (no URI)    | absolute, 3 name parts
    // (unset/blank)            | IllegalStateException + hint        | same
    // non-existent dir         | IllegalStateException + submodule   | same
    //                          | hint, never a crash in the build    |
    //
    // "3 name parts" = path, to, x (the drive root `C:\` is not a name element). The Windows-only
    // assertions run in the existing `Check PR` workflow's windows-latest jvmTest leg.

    @Test
    fun parseUnixPath() {
        assertEquals(Paths.get("/path/to/x"), CqlTestsDir.parse("/path/to/x"))
    }

    @Test
    fun parseWindowsBackslashPathDoesNotThrow() {
        // URI.create would throw on the backslashes; Paths.get must not.
        CqlTestsDir.parse("C:\\path\\to\\x")
    }

    @Test
    fun parseWindowsForwardSlashPathDoesNotThrow() {
        // URI.create would read "C:" as a scheme; Paths.get must not.
        CqlTestsDir.parse("C:/path/to/x")
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun windowsBackslashPath() {
        val p = CqlTestsDir.parse("C:\\path\\to\\x")
        assertTrue(p.isAbsolute)
        assertEquals("x", p.fileName.toString())
        assertEquals(3, p.nameCount)
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun windowsForwardSlashPath() {
        val p = CqlTestsDir.parse("C:/path/to/x")
        assertTrue(p.isAbsolute)
        assertEquals("x", p.fileName.toString())
        assertEquals(3, p.nameCount)
        assertEquals(CqlTestsDir.parse("C:\\path\\to\\x"), p)
    }

    @Test
    fun unsetOrBlankProperty() {
        for (raw in listOf(null, "", "  ")) {
            val e = assertFailsWith<IllegalStateException> { CqlTestsDir.parse(raw) }
            assertTrue(e.message!!.contains("cqlTests.dir"))
        }
    }

    @Test
    fun missingSubmoduleFailsFastWithHint() {
        val e =
            assertFailsWith<IllegalStateException> {
                CqlTestsDir.resolveCqlDir("/definitely/not/there/cql-tests/tests")
            }
        assertTrue(e.message!!.contains("git submodule update --init conformance/cql-tests"))
    }

    @Test
    fun emptyDirectoryFailsFast(@TempDir tmp: Path) {
        Files.createDirectories(tmp.resolve("cql"))
        assertFailsWith<IllegalStateException> { CqlTestsDir.resolveCqlDir(tmp.toString()) }
    }

    @Test
    fun resolvesCqlDir(@TempDir tmp: Path) {
        Files.createDirectories(tmp.resolve("cql"))
        Files.writeString(tmp.resolve("cql").resolve("A.xml"), "<tests/>")
        assertEquals(tmp.resolve("cql"), CqlTestsDir.resolveCqlDir(tmp.toString()))
    }

    // ---- expectations and CQL building ------------------------------------------------------

    @Test
    fun invalidKinds() {
        assertEquals(Expectation.RESULT, Expectation.of(null))
        assertEquals(Expectation.RESULT, Expectation.of("false"))
        assertEquals(Expectation.COMPILE_ERROR, Expectation.of("syntax"))
        assertEquals(Expectation.COMPILE_ERROR, Expectation.of("semantic"))
        assertEquals(Expectation.RUNTIME_ERROR, Expectation.of("execution"))
        assertEquals(Expectation.ANY_ERROR, Expectation.of("true"))
        assertFailsWith<IllegalArgumentException> { Expectation.of("bogus") }
    }

    @Test
    fun cqlBuildingUsesSeparateDefines() {
        val cql = CqlBuilder.build("1 + 1", "2")
        assertTrue(cql.startsWith("library ${CqlBuilder.LIBRARY_NAME}\n"))
        assertTrue(cql.contains("define \"Actual\":\n(\n1 + 1\n)\n"))
        assertTrue(cql.contains("define \"Expected\":\n(\n2\n)\n"))
        assertFalse(cql.contains(" = "))
        assertFalse(cql.contains("~"))
    }

    @Test
    fun cqlBuildingWithComparisonAddsEqAndEqv() {
        val a = CqlBuilder.build("1", "2")
        val b = CqlBuilder.build("1", "2", withComparison = true)
        assertTrue(b.startsWith(a))
        assertTrue(b.contains("define \"Eq\":\n\"Actual\" = \"Expected\"\n"))
        assertTrue(b.contains("define \"Eqv\":\n\"Actual\" ~ \"Expected\"\n"))
        assertFalse(a.contains("Eq"))
        // Without an output there is nothing to compare.
        assertFalse(CqlBuilder.build("1", null, withComparison = true).contains("Eq"))
    }

    @Test
    fun typedClassification() {
        fun typed(expected: Any?, actual: Any?, eq: Boolean?, eqv: Boolean?) =
            Comparison.classifyTyped(
                "exp",
                expected,
                actual,
                { it is List<*> && it.isEmpty() },
                eq,
                eqv,
            )
        assertEquals(Verdict.Pass, typed(1, 1, true, false))
        assertEquals(Verdict.Pass, typed(1, 1, null, true))
        assertFail(typed(1, 2, false, true), "comparison returned false")
        assertFail(typed(1, 2, null, false), "equivalence false")
        assertFail(typed(1, 2, null, null), "equivalence false")
        assertEquals(Verdict.Pass, typed(null, null, null, true))
        assertFail(typed(null, 1, true, true), "expected null")
        assertEquals(Verdict.Pass, typed(emptyList<Int>(), emptyList<Int>(), true, true))
        assertFail(typed(emptyList<Int>(), null, null, true), "empty list")
    }

    @Test
    fun summaryCountsComparisonPaths() {
        val s = CqlTestsSummary()
        fun t(id: String) = ConformanceTest(id, "F", null, null, "1", null, "1")
        s.recordPath(t("cql/F/G/a"), ComparisonPath.TYPED)
        s.recordPath(t("cql/F/G/b"), ComparisonPath.TYPED)
        s.recordPath(t("cql/F/G/c"), ComparisonPath.RUNTIME_FALLBACK)
        val md = s.render()
        assertTrue(md.contains("| Compared with CQL `=` / `~` (typed) | 2 |"))
        assertTrue(md.contains("| Compared by runtime fallback | 1 |"))
        assertTrue(md.contains("- `cql/F/G/c`"))
    }

    @Test
    fun cqlBuildingWithoutOutputHasOnlyActual() {
        val cql = CqlBuilder.build("1/0", null)
        assertTrue(cql.contains("define \"Actual\":\n(\n1/0\n)\n"))
        assertFalse(cql.contains("Expected"))
    }

    @Test
    fun cqlBuildingKeepsLineCommentsContained() {
        val cql = CqlBuilder.build("1 // c", "null // d")
        assertTrue(cql.contains("1 // c\n)"))
        assertTrue(cql.contains("null // d\n)"))
    }

    // ---- comparison classification ----------------------------------------------------------

    private fun classify(
        expected: Any?,
        actual: Any?,
        equal: Boolean?,
        equivalent: Boolean = false,
        text: String = "exp",
    ): Verdict =
        Comparison.classify(
            text,
            expected,
            actual,
            { it is List<*> && it.isEmpty() },
            { equal },
            { equivalent },
        )

    private fun assertFail(v: Verdict, contains: String) {
        assertTrue(v is Verdict.Fail && v.reason.contains(contains), "got $v")
    }

    @Test
    fun nullExpectedRequiresNullActual() {
        assertEquals(Verdict.Pass, classify(null, null, null))
        assertFail(classify(null, 1, true), "expected null")
    }

    @Test
    fun emptyListExpectedRequiresNonNullEmptyList() {
        assertEquals(Verdict.Pass, classify(emptyList<Int>(), emptyList<Int>(), true))
        assertFail(classify(emptyList<Int>(), null, null, equivalent = true), "empty list")
        assertFail(classify(emptyList<Int>(), listOf(1), false), "empty list")
    }

    @Test
    fun equalDecidesWhenNotNull() {
        assertEquals(Verdict.Pass, classify(1, 1, true, equivalent = false))
        assertFail(classify(1, 2, false, equivalent = true), "comparison returned false")
    }

    @Test
    fun equivalentIsUsedOnlyWhenEqualIsNull() {
        assertEquals(Verdict.Pass, classify(1, 1, null, equivalent = true))
        assertFail(classify(1, 2, null, equivalent = false), "equivalence false")
    }

    @Test
    fun equivalentIsNotEvaluatedWhenEqualDecides() {
        var called = false
        val v =
            Comparison.classify(
                "e",
                1,
                1,
                { false },
                { true },
                {
                    called = true
                    true
                },
            )
        assertEquals(Verdict.Pass, v)
        assertFalse(called)
    }

    // ---- stale known-failure entries --------------------------------------------------------

    @Test
    fun staleEntriesCoverMissingAndNotRunTests() {
        fun t(id: String, v: String? = null, vTo: String? = null) =
            ConformanceTest(id, "F", v, vTo, "1", null, "1")
        val tests =
            listOf(
                t("cql/F/G/runs"),
                t("cql/F/G/two", "2.0"),
                t("cql/F/G/old", null, "1.3"),
                t("cql/F/G/edge", null, "1.5.3"),
            )
        val known =
            linkedMapOf(
                "cql/F/G/runs" to "r1",
                "cql/F/G/two" to "r2",
                "cql/F/G/old" to "r3",
                "cql/F/G/edge" to "r4",
                "cql/F/G/gone" to "r5",
            )
        val stale = StaleKnownFailures.find(known, tests, "1.5.3").associateBy { it.id }
        assertEquals(setOf("cql/F/G/two", "cql/F/G/old", "cql/F/G/gone"), stale.keys)
        assertEquals("no matching test", stale.getValue("cql/F/G/gone").why)
        assertTrue(stale.getValue("cql/F/G/two").why.startsWith("not run: CQL 2.0 only"))
        assertTrue(
            stale.getValue("cql/F/G/old").why.startsWith("not run: excluded by version rule")
        )
        assertEquals("r2", stale.getValue("cql/F/G/two").knownReason)
    }

    @Test
    fun summaryRendersSections() {
        val s = CqlTestsSummary()
        fun t(id: String, v: String? = null) =
            ConformanceTest(id, id.split('/')[1], v, null, "1", null, "1")
        s.record(t("cql/F/G/pass"), Outcome.PASSED)
        s.record(t("cql/F/G/known"), Outcome.KNOWN_FAILURE, "why")
        s.record(t("cql/F/G/now"), Outcome.NOW_PASSING, "old")
        s.record(t("cql/F/G/bad"), Outcome.UNEXPECTED_FAILURE, "boom")
        s.recordNotApplicable(t("cql/F/G/two", "2.0"))
        s.recordStale(listOf(StaleEntry("cql/F/G/gone", "r", "no matching test")))
        s.record(t("cql/F/G/harness"), Outcome.HARNESS_ERROR, "harness: expected output broke")
        val md = s.render()
        assertTrue(md.contains("| Applicable to $ENGINE_CQL_VERSION | 5 |"))
        assertTrue(md.contains("| Passed | 2 |"))
        assertTrue(md.contains("| Stale known-failure entries | 1 |"))
        assertTrue(md.contains("| CQL 2.0 only (not supported) | 1 |"))
        assertTrue(md.contains("| Harness errors (expected output did not compile/evaluate) | 1 |"))
        assertTrue(md.contains("`cql/F/G/gone` - no matching test"))
        assertTrue(md.contains("## CQL 2.0 — not supported"))
    }
}
