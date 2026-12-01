package org.cqframework.cql.conformance

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** System property (set by the `cqlTests` Gradle task) holding the cql-tests `tests` directory. */
const val CQL_TESTS_DIR_PROPERTY = "cqlTests.dir"

/** System property holding the path of the known-failures file. */
const val CQL_TESTS_KNOWN_FAILURES_PROPERTY = "cqlTests.knownFailures"

/** System property holding the path the markdown summary is written to. */
const val CQL_TESTS_SUMMARY_PROPERTY = "cqlTests.summary"

/** CQL version the engine targets; tests are gated against it. */
const val ENGINE_CQL_VERSION = "1.5.3"

const val SUBMODULE_HINT =
    "Run `git submodule update --init conformance/cql-tests` and re-run `./gradlew :engine-fhir:cqlTests`."

/** A single cql-tests test, independent of the generated JAXB classes. */
data class ConformanceTest(
    /** `cql/<FileWithoutExtension>/<group name>/<test name>` */
    val id: String,
    val file: String,
    val version: String?,
    val versionTo: String?,
    val expression: String,
    /** One of `false` (or null), `true`, `syntax`, `semantic`, `execution`. */
    val invalid: String?,
    /** The single untyped expected output, if any. */
    val output: String?,
    /** Non-null when the test uses a schema feature this harness does not implement. */
    val unsupported: String? = null,
)

/**
 * Version rule copied from cql-tests-runner (`run-test-core.ts`): only the test element's own
 * `version`/`versionTo` count, comparison is numeric and dotted with zero padding.
 */
object CqlVersions {
    fun compare(a: String, b: String): Int {
        val x = a.trim().split('.').map { it.trim().toIntOrNull() ?: 0 }
        val y = b.trim().split('.').map { it.trim().toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    /** Applies to [engine] unless engine < [version] or engine > [versionTo]. */
    fun applies(engine: String, version: String?, versionTo: String?): Boolean =
        (version.isNullOrBlank() || compare(engine, version) >= 0) &&
            (versionTo.isNullOrBlank() || compare(engine, versionTo) <= 0)

    /** Tests introduced in CQL 2.0 or later (version >= 2.0). */
    fun isTwoOnly(version: String?): Boolean =
        !version.isNullOrBlank() && compare(version, "2.0") >= 0
}

object TestIds {
    fun build(file: String, group: String, test: String): String =
        "cql/${file.removeSuffix(".xml")}/$group/$test"
}

class KnownFailuresException(message: String) : RuntimeException(message)

/** Parses `<test id> | <reason>` lines; `#` comments and blank lines are ignored. */
object KnownFailures {
    fun parse(lines: List<String>, source: String = "known-failures"): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        lines.forEachIndexed { index, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val sep = line.indexOf(" | ")
            val id = if (sep < 0) "" else line.substring(0, sep).trim()
            val reason = if (sep < 0) "" else line.substring(sep + 3).trim()
            if (id.isEmpty() || reason.isEmpty()) {
                throw KnownFailuresException(
                    "$source:${index + 1}: malformed entry, expected '<test id> | <reason>': $line"
                )
            }
            if (result.put(id, reason) != null) {
                throw KnownFailuresException("$source:${index + 1}: duplicate entry for '$id'")
            }
        }
        return result
    }

    fun load(path: Path): Map<String, String> =
        if (Files.isRegularFile(path)) parse(Files.readAllLines(path), path.toString())
        else emptyMap()
}

object CqlTestsDir {
    /** Converts the raw system property into a [Path]. Never goes through a URI. */
    fun parse(raw: String?): Path {
        if (raw.isNullOrBlank()) {
            throw IllegalStateException(
                "System property '$CQL_TESTS_DIR_PROPERTY' is not set; run these tests through the " +
                    "Gradle task `:engine-fhir:cqlTests`. $SUBMODULE_HINT"
            )
        }
        return Paths.get(raw)
    }

    /** Returns the `cql` directory that holds the test XML files, failing fast when absent. */
    fun resolveCqlDir(raw: String?): Path {
        val dir = parse(raw)
        val cqlDir = dir.resolve("cql")
        val hasXml =
            Files.isDirectory(cqlDir) &&
                Files.list(cqlDir).use { s ->
                    s.anyMatch { it.fileName.toString().endsWith(".xml") }
                }
        if (!hasXml) {
            throw IllegalStateException(
                "cql-tests directory '$dir' does not contain cql/*.xml (submodule not checked out?). " +
                    SUBMODULE_HINT
            )
        }
        return cqlDir
    }
}

enum class Outcome {
    PASSED,
    KNOWN_FAILURE,
    NOW_PASSING,
    UNEXPECTED_FAILURE,
    /** The expected output itself did not compile or evaluate; the test fails, not the engine. */
    HARNESS_ERROR,
}

/** How the harness expects a test to behave, derived from `invalid`. */
enum class Expectation {
    RESULT,
    /** compile-time error (syntax or semantic) */
    COMPILE_ERROR,
    /** runtime error only */
    RUNTIME_ERROR,
    /** any error: compile or runtime */
    ANY_ERROR;

    companion object {
        fun of(invalid: String?): Expectation =
            when (invalid) {
                null,
                "",
                "false" -> RESULT
                "syntax",
                "semantic" -> COMPILE_ERROR
                "execution" -> RUNTIME_ERROR
                "true" -> ANY_ERROR
                else -> throw IllegalArgumentException("Unsupported invalid kind '$invalid'")
            }
    }
}

object CqlBuilder {
    const val LIBRARY_NAME = "CqlTestsConformance"
    const val ACTUAL = "Actual"
    const val EXPECTED = "Expected"
    const val EQ = "Eq"
    const val EQV = "Eqv"

    /**
     * Builds a library with a `define "Actual"` holding the test expression and, when [output] is
     * given, a separate `define "Expected"` holding the expected output. The two are never combined
     * into one expression, so a static-type mismatch between them cannot cause a compile error; the
     * harness compares the runtime values.
     */
    fun build(expression: String, output: String?, withComparison: kotlin.Boolean = false): String {
        val sb = StringBuilder("library $LIBRARY_NAME\n\ndefine \"$ACTUAL\":\n(\n$expression\n)\n")
        if (output != null) sb.append("\ndefine \"$EXPECTED\":\n(\n$output\n)\n")
        if (output != null && withComparison) {
            sb.append("\ndefine \"$EQ\":\n\"$ACTUAL\" = \"$EXPECTED\"\n")
            sb.append("\ndefine \"$EQV\":\n\"$ACTUAL\" ~ \"$EXPECTED\"\n")
        }
        return sb.toString()
    }
}

/** How a result was compared. */
enum class ComparisonPath {
    /** CQL `=` / `~` evaluated by the engine, via the `Eq` and `Eqv` defines. */
    TYPED,
    /**
     * The library with `Eq`/`Eqv` did not translate or its evaluation threw; the engine's Equal and
     * Equivalent evaluators are called directly on the separately evaluated values.
     */
    RUNTIME_FALLBACK,
}

/** Result of comparing an expected and an actual runtime value. */
sealed class Verdict {
    object Pass : Verdict()

    data class Fail(val reason: String) : Verdict()
}

/** The values being compared: [expectedText] is the expected output as written in the test. */
class ComparisonInput(
    val expectedText: String,
    val expected: Any?,
    val actual: Any?,
    val isEmptyList: (Any?) -> kotlin.Boolean,
)

object Comparison {
    /**
     * Typed path: [eq] and [eqv] are the values of the CQL defines `Eq` and `Eqv` (null stays
     * null). Same rules as [classify] for null and empty-list expectations.
     */
    fun classifyTyped(input: ComparisonInput, eq: kotlin.Boolean?, eqv: kotlin.Boolean?): Verdict =
        classify(input, { eq }, { eqv == true })

    /**
     * Classifies already-computed runtime values. [equal] and [equivalent] are the engine's Equal
     * and Equivalent evaluators applied to (expected, actual); they are only called when needed.
     * - expected null: the actual value must be null.
     * - expected an empty list: the actual value must be a non-null empty list.
     * - otherwise Equal decides; when Equal returns null (nulls inside tuples, lists, intervals)
     *   Equivalent decides.
     */
    fun classify(
        input: ComparisonInput,
        equal: () -> kotlin.Boolean?,
        equivalent: () -> kotlin.Boolean,
    ): Verdict =
        when {
            input.expected == null ->
                if (input.actual == null) Verdict.Pass
                else Verdict.Fail("expected null: actual value was not null")
            input.isEmptyList(input.expected) ->
                if (input.actual != null && input.isEmptyList(input.actual)) Verdict.Pass
                else
                    Verdict.Fail(
                        "expected ${input.expectedText}: actual value was not an empty list"
                    )
            else -> classifyByEquality(input.expectedText, equal(), equivalent)
        }

    private fun classifyByEquality(
        expectedText: String,
        eq: kotlin.Boolean?,
        equivalent: () -> kotlin.Boolean,
    ): Verdict =
        when {
            eq == true -> Verdict.Pass
            eq == false -> Verdict.Fail("expected $expectedText: comparison returned false")
            equivalent() -> Verdict.Pass
            else ->
                Verdict.Fail("expected $expectedText: comparison returned null (equivalence false)")
        }
}

/** A known-failures entry that no longer matches a test that runs. */
data class StaleEntry(val id: String, val knownReason: String, val why: String)

object StaleKnownFailures {
    /**
     * Entries whose test does not exist ("no matching test") or exists but is not run for
     * [engineVersion] ("not run: ..."): excluded by the version rule, or CQL 2.0 only.
     */
    fun find(
        known: Map<String, String>,
        tests: List<ConformanceTest>,
        engineVersion: String = ENGINE_CQL_VERSION,
    ): List<StaleEntry> {
        val byId = tests.associateBy { it.id }
        return known.mapNotNull { (id, reason) ->
            val test = byId[id]
            when {
                test == null -> StaleEntry(id, reason, "no matching test")
                CqlVersions.applies(engineVersion, test.version, test.versionTo) -> null
                CqlVersions.isTwoOnly(test.version) ->
                    StaleEntry(id, reason, "not run: CQL 2.0 only (version=${test.version})")
                else ->
                    StaleEntry(
                        id,
                        reason,
                        "not run: excluded by version rule " +
                            "(version=${test.version}, versionTo=${test.versionTo})",
                    )
            }
        }
    }
}
