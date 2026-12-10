package org.hl7.cql.ast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The Builder must never throw, whatever the input: malformed source produces [Problem]s and error
 * nodes instead. Each input here once made it throw. None of the problems may be
 * [internal][Problem.internal], which would mean the Builder met a parse tree it has no case for.
 */
class BuilderMalformedInputTest {

    /**
     * When the parser cannot complete a rule it leaves out the remaining children, and the
     * generated accessor for a required child asserts that it is present.
     */
    @Test
    fun reportsIncompleteDeclarations() {
        assertReportedWithoutThrowing(
            "library",
            "context",
            "include Common.",
            "codesystem \"X\" = 'http://loinc.org'",
            "valueset \"X\" = '1.2.3'",
            "valueset \"V\": '1' codesystems { \"X\",",
            "valueset \"V\": '1' codesystems {",
            "code \"C\": '1' from",
            "code \"C\": 'c' from \"S\" display ty'",
        )
    }

    @Test
    fun reportsIncompleteExpressions() {
        assertReportedWithoutThrowing(
            "define \"A\": if true then 1",
            "define \"A\": case when",
            "define \"A\": case when then 5 else null end",
            "define \"A\": Tuple { a",
            "define \"A\": Tuple { a: 1, b",
            "define \"A\": Tuple { type: Code '1' from \"S\" display 'Scr",
            "define \"A\": FHIR.Patient { a",
            "define \"A\": X properly between 1",
            "define \"A\": difference in days between X",
            // No part of it before the error parses cleanly either
            "define \"A\": (1 +\n2",
        )
    }

    @Test
    fun reportsIncompleteQueryClauses() {
        assertReportedWithoutThrowing(
            "define \"A\": [Encounter] E with [Condition] C",
            "define \"A\": [Encounter] E without [Condition] C",
            "define \"A\": [Encounter] E let",
            "define \"A\": [Encounter] E aggregate",
            "define \"A\": [Encounter] E aggregate R starting",
        )
    }

    /**
     * When the parser repairs the input by inserting a missing token, it records no exception on
     * the context, which then holds an error node in place of the token.
     */
    @Test
    fun reportsARepairedExpressionAsASyntaxErrorOnly() {
        val result = Builder().parseLibrary("define A: X on or Y")
        assertEquals(
            listOf("missing {'before', 'after'} at 'Y'"),
            result.problems.map { it.message },
        )
        assertTrue(result.problems.none { it.internal })
        assertReportedWithoutThrowing("define A: X on or Y", "define A: X starts on or Y")
    }

    @Test
    fun reportsInputAfterAnExpression() {
        assertEquals(
            listOf("Unexpected input after expression: '2'"),
            Builder().parseExpression("1 2").problems.map { it.message },
        )
    }

    @Test
    fun reportsAMalformedVersion() {
        assertReportedWithoutThrowing("include L version ''1' called M")
    }

    @Test
    fun acceptsAnEmptyIdentifierAndVersion() {
        val result = Builder().parseLibrary("include L version '' called M\ndefine \"\": ''")
        assertTrue(result.problems.isEmpty(), result.problems.joinToString { it.message })
        val include = result.library.definitions.single() as IncludeDefinition
        assertEquals(VersionSpecifier(""), include.version)
        assertEquals("", (result.library.statements.single() as ExpressionDefinition).name.value)
    }

    @Test
    fun serializesBooleanTests() {
        // A property of `BooleanTestExpression` once clashed with the `kind` class discriminator.
        val json = inspectCqlAst("define \"A\": X is null\ndefine \"B\": X is not true")
        assertTrue("\"booleanTestKind\":\"null\"" in json, json)
        assertTrue("\"booleanTestKind\":\"true\"" in json, json)
    }

    /** Asserts that each input reports a problem, and that its result serializes. */
    private fun assertReportedWithoutThrowing(vararg inputs: String) {
        val failures =
            inputs.mapNotNull { input ->
                try {
                    val result = Builder().parseLibrary(input)
                    inspectCqlAst(input)
                    when {
                        result.problems.isEmpty() -> "`$input` reported no problems"
                        result.problems.any { it.internal } ->
                            "`$input` reported internal errors: ${result.problems}"
                        else -> null
                    }
                } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                    "`$input` threw $e"
                }
            }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }
}
