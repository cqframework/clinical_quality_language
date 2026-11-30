package org.cqframework.cql.conformance.harness

import java.nio.file.Paths
import org.cqframework.cql.conformance.*
import org.cqframework.cql.cql2elm.CqlCompiler
import org.cqframework.cql.cql2elm.CqlCompilerException.ErrorSeverity
import org.cqframework.cql.cql2elm.CqlSyntaxException
import org.hl7.elm.r1.VersionedIdentifier
import org.hl7.fhirpath.TranslatorHelper
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.opencds.cqf.cql.engine.elm.executing.EqualEvaluator
import org.opencds.cqf.cql.engine.elm.executing.EquivalentEvaluator
import org.opencds.cqf.cql.engine.execution.CqlEngine
import org.opencds.cqf.cql.engine.runtime.Boolean as CqlBoolean
import org.opencds.cqf.cql.engine.runtime.List as CqlList
import org.opencds.cqf.cql.engine.runtime.Value

/**
 * Report-only run of the upstream cql-tests suite. Only executed by `:engine-fhir:cqlTests`
 * (excluded from jvmTest). Every applicable test is translated once with default compiler options
 * and evaluated once. `Actual` and `Expected` are separate defines; CQL `=` / `~` defines are added
 * in a second library when it translates, otherwise the values are compared in Kotlin.
 */
class CqlTestsConformanceTest {
    private class Failure(message: String) : RuntimeException(message)

    /** The expected output is broken, not the engine. Still fails the test. */
    private class HarnessFailure(message: String) : RuntimeException(message)

    @TestFactory
    fun cqlTests(): List<DynamicTest> {
        val cqlDir = CqlTestsDir.resolveCqlDir(System.getProperty(CQL_TESTS_DIR_PROPERTY))
        val known =
            System.getProperty(CQL_TESTS_KNOWN_FAILURES_PROPERTY)?.let {
                KnownFailures.load(Paths.get(it))
            } ?: emptyMap()
        val all = CqlTestsLoader.load(cqlDir)
        summary.recordStale(StaleKnownFailures.find(known, all))

        return all.mapNotNull { test ->
            if (!CqlVersions.applies(ENGINE_CQL_VERSION, test.version, test.versionTo)) {
                summary.recordNotApplicable(test)
                return@mapNotNull null
            }
            DynamicTest.dynamicTest(test.id) {
                val failure = runCatching { run(test) }.exceptionOrNull()
                val reason = known[test.id]
                when {
                    failure == null && reason == null -> summary.record(test, Outcome.PASSED)
                    failure == null -> summary.record(test, Outcome.NOW_PASSING, reason)
                    reason == null -> {
                        val outcome =
                            if (failure is HarnessFailure) Outcome.HARNESS_ERROR
                            else Outcome.UNEXPECTED_FAILURE
                        summary.record(test, outcome, oneLine(failure))
                        throw failure
                    }
                    else -> {
                        summary.record(test, Outcome.KNOWN_FAILURE, reason)
                        Assumptions.abort<Unit>("Known failure: $reason")
                    }
                }
            }
        }
    }

    private fun oneLine(t: Throwable): String =
        (t.message ?: t.javaClass.simpleName).lineSequence().first().take(200)

    private class Compiled(val engine: CqlEngine, val id: VersionedIdentifier)

    private class TranslationFailed(val syntax: kotlin.Boolean, message: String) :
        RuntimeException(message) {
        val kind: String
            get() = if (syntax) "syntax" else "semantic"
    }

    /**
     * Translates [cql] with the translator API and inspects its error list. Throws
     * [TranslationFailed] when the translator reports any error (or throws); otherwise registers
     * the compiled library and returns an engine ready to evaluate it.
     */
    private fun translate(cql: String, caching: kotlin.Boolean = false): Compiled {
        val environment = TranslatorHelper.environment
        val libraryManager = environment.libraryManager!!
        val compiler = CqlCompiler(libraryManager = libraryManager)
        val library =
            try {
                compiler.run(cql)
            } catch (e: Exception) {
                throw TranslationFailed(false, oneLine(e))
            }
        val errors = compiler.exceptions.filter { it.severity == ErrorSeverity.Error }
        if (errors.isNotEmpty()) {
            throw TranslationFailed(
                errors.any { it is CqlSyntaxException },
                (errors.first().message ?: errors.first().javaClass.simpleName)
                    .lineSequence()
                    .first()
                    .take(200),
            )
        }
        val id = library.identifier!!
        // The engine binary-searches statements by name; LibraryManager sorts them when it loads
        // a library itself, so do the same for a library registered directly.
        library.statements?.def?.sortBy { it.name }
        libraryManager.compiledLibraries[id] = compiler.compiledLibrary!!
        val engine =
            if (caching) {
                // Expression caching makes `Actual` evaluate once when `Eq`/`Eqv` also reference
                // it.
                CqlEngine(
                    environment,
                    mutableSetOf(
                        CqlEngine.Options.EnableTypeChecking,
                        CqlEngine.Options.EnableExpressionCaching,
                    ),
                )
            } else TranslatorHelper.getEngine(environment)
        return Compiled(engine, id)
    }

    /** Evaluates the named defines in one call; exceptions (incl. StackOverflowError) propagate. */
    private fun evaluateAll(compiled: Compiled, vararg names: String): Map<String, Value?> =
        try {
            val result =
                compiled.engine
                    .evaluate { library(compiled.id) { expressions(*names) } }
                    .onlyResultOrThrow
            names.associateWith { result[it]?.value }
        } catch (e: StackOverflowError) {
            throw RuntimeException("StackOverflowError", e)
        }

    private fun evaluate(compiled: Compiled, name: String): Value? =
        evaluateAll(compiled, name)[name]

    private fun isEmptyList(v: Any?): kotlin.Boolean = v is CqlList && !v.iterator().hasNext()

    private fun run(test: ConformanceTest) {
        test.unsupported?.let { throw Failure("unsupported test feature: $it") }
        val expectation = Expectation.of(test.invalid)
        if (expectation == Expectation.RESULT) runResultTest(test)
        else runInvalidTest(test, expectation)
    }

    private fun runResultTest(test: ConformanceTest) {
        val compiled =
            try {
                translate(CqlBuilder.build(test.expression, test.output))
            } catch (e: TranslationFailed) {
                // Attribute the error: if "Actual" alone translates, the error is in "Expected".
                try {
                    translate(CqlBuilder.build(test.expression, null))
                } catch (actual: TranslationFailed) {
                    throw Failure("translation error (${actual.kind}): ${actual.message}")
                }
                throw HarnessFailure(
                    "harness: expected output did not compile/evaluate: ${e.message}"
                )
            }
        // Stage 2: library B adds CQL `=` and `~`. It may fail to translate (static type mismatch).
        val typed =
            try {
                translate(
                    CqlBuilder.build(test.expression, test.output, withComparison = true),
                    caching = true,
                )
            } catch (e: TranslationFailed) {
                null
            }
        if (typed != null) {
            val values =
                try {
                    evaluateAll(
                        typed,
                        CqlBuilder.ACTUAL,
                        CqlBuilder.EXPECTED,
                        CqlBuilder.EQ,
                        CqlBuilder.EQV,
                    )
                } catch (e: Exception) {
                    null // which define threw is not known here; the fallback re-evaluates Actual
                }
            if (values != null) {
                summary.recordPath(test, ComparisonPath.TYPED)
                val verdict =
                    Comparison.classifyTyped(
                        test.output!!.trim(),
                        values[CqlBuilder.EXPECTED],
                        values[CqlBuilder.ACTUAL],
                        ::isEmptyList,
                        (values[CqlBuilder.EQ] as? CqlBoolean)?.value,
                        (values[CqlBuilder.EQV] as? CqlBoolean)?.value,
                    )
                if (verdict is Verdict.Fail) throw Failure(verdict.reason)
                return
            }
        }
        summary.recordPath(test, ComparisonPath.RUNTIME_FALLBACK)
        runtimeComparison(test, compiled)
    }

    private fun runtimeComparison(test: ConformanceTest, compiled: Compiled) {
        val actual =
            try {
                evaluate(compiled, CqlBuilder.ACTUAL)
            } catch (e: Exception) {
                throw Failure("runtime error: ${oneLine(e)}")
            }
        val expected =
            try {
                evaluate(compiled, CqlBuilder.EXPECTED)
            } catch (e: Exception) {
                throw HarnessFailure(
                    "harness: expected output did not compile/evaluate: ${oneLine(e)}"
                )
            }
        val state = compiled.engine.state
        val verdict =
            try {
                Comparison.classify(
                    test.output!!.trim(),
                    expected,
                    actual,
                    ::isEmptyList,
                    { EqualEvaluator.equal(expected, actual, state)?.value },
                    { EquivalentEvaluator.equivalent(expected, actual, state).value },
                )
            } catch (e: Exception) {
                throw Failure("comparison error: ${oneLine(e)}")
            }
        if (verdict is Verdict.Fail) throw Failure(verdict.reason)
    }

    private fun runInvalidTest(test: ConformanceTest, expectation: Expectation) {
        val compiled =
            try {
                translate(CqlBuilder.build(test.expression, null))
            } catch (e: TranslationFailed) {
                if (expectation == Expectation.RUNTIME_ERROR) {
                    throw Failure("expected runtime error, got translation error: ${e.message}")
                }
                return
            }
        try {
            evaluate(compiled, CqlBuilder.ACTUAL)
        } catch (e: Exception) {
            if (expectation == Expectation.COMPILE_ERROR) {
                throw Failure(
                    "expected translation error (${test.invalid}), got runtime error: ${oneLine(e)}"
                )
            }
            return
        }
        throw Failure("expected invalid=${test.invalid} error, but got a result")
    }

    companion object {
        private val summary = CqlTestsSummary()

        @JvmStatic
        @AfterAll
        fun writeSummary() {
            val target = System.getProperty(CQL_TESTS_SUMMARY_PROPERTY) ?: return
            val path = Paths.get(target)
            java.nio.file.Files.createDirectories(path.parent)
            java.nio.file.Files.writeString(path, summary.render())
        }
    }
}
