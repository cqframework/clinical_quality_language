package org.opencds.cqf.cql.engine.fhir.data

import kotlin.test.Test
import kotlin.test.assertEquals
import org.hl7.fhir.r4.model.AllergyIntolerance
import org.hl7.fhir.r4.model.Condition
import org.hl7.fhir.r4.model.Patient
import org.hl7.fhirpath.TranslatorHelper
import org.opencds.cqf.cql.engine.data.CompositeDataProvider
import org.opencds.cqf.cql.engine.fhir.model.CachedR4FhirModelResolver
import org.opencds.cqf.cql.engine.retrieve.RetrieveProvider
import org.opencds.cqf.cql.engine.runtime.Code
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.List
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.String
import org.opencds.cqf.cql.engine.runtime.Value

/** A call on a choice argument runs, for each value, the overload for that value's type. */
class Issue1872 {
    @Test
    fun choiceArgumentCallsEachTypesOverload() {
        // Dispatch is a 2.0 feature (FHIR-60112)
        val environment =
            TranslatorHelper.getEnvironment(
                """
                library Issue1872
                using FHIR version '4.0.1'
                include FHIRHelpers version '4.0.1'
                context Patient
                define fluent function kind(a AllergyIntolerance): 'allergy ' + a.id
                define fluent function kind(c Condition): 'condition ' + c.id
                define function kindOf(e Choice<AllergyIntolerance, Condition>): e.kind()
                define Kinds: ([AllergyIntolerance] union [Condition]) E return kindOf(E)
                """
                    .trimIndent()
            )
        environment.libraryManager!!.cqlCompilerOptions.compatibilityLevel = "2.0"
        val engine = TranslatorHelper.getEngine(environment)

        val r4ModelResolver = CachedR4FhirModelResolver()
        val retrieveProvider =
            object : RetrieveProvider {
                override fun retrieve(
                    context: kotlin.String?,
                    contextPath: kotlin.String?,
                    contextValue: kotlin.String?,
                    dataType: kotlin.String,
                    templateId: kotlin.String?,
                    codePath: kotlin.String?,
                    codes: Iterable<Code>?,
                    valueSet: kotlin.String?,
                    datePath: kotlin.String?,
                    dateLowPath: kotlin.String?,
                    dateHighPath: kotlin.String?,
                    dateRange: Interval?,
                ): Iterable<Value?> =
                    when (dataType) {
                        "Patient" -> listOf(r4ModelResolver.toCqlValue(Patient().setId("pat1")))
                        "Condition" -> listOf(r4ModelResolver.toCqlValue(Condition().setId("c1")))
                        "AllergyIntolerance" ->
                            listOf(r4ModelResolver.toCqlValue(AllergyIntolerance().setId("a1")))
                        else -> listOf()
                    }
            }
        engine.state.environment.registerDataProvider(
            "http://hl7.org/fhir",
            CompositeDataProvider(r4ModelResolver, retrieveProvider),
        )
        val kinds = engine.evaluate { library("Issue1872") }.onlyResultOrThrow["Kinds"]!!.value

        assertEquals(
            setOf("allergy a1", "condition c1"),
            (kinds as List).map { (it as String).value }.toSet(),
        )
    }

    @Test
    fun aSupertypeOverloadDoesNotCompeteBefore20() {
        // At 1.5, as before dispatch, h(Choice<Period, Ratio>) takes the Period
        val results =
            evaluate(
                "1.5",
                """
                define function h(x Choice<FHIR.Period, FHIR.Ratio>): if x is null then 'h-choice-null' else 'h-choice'
                define function h(q FHIR.Quantity): 'h-quantity'
                define function viaC(c Choice<FHIR.Age, FHIR.Period, FHIR.Range>): h(c)
                define C1: viaC(FHIR.Period { start: FHIR.dateTime { value: @2020-01-01T00:00:00 } })
                """,
            )
        assertEquals("h-choice", (results["C1"] as String).value)
    }

    @Test
    fun aNullArgumentReachesTheOverloadItDidWithoutDispatch() {
        val cql =
            """
            define function q(x Integer): if x is null then 'q-int-null' else 'q-int'
            define function q(x Choice<String, Boolean>): if x is null then 'q-choice-null' else 'q-choice'
            define function viaChoice3(c Choice<Integer, String>): q(c)
            define SNull: viaChoice3(null)
            define SInteger: viaChoice3(1)
            define SString: viaChoice3('a')
            """
        for (level in listOf("1.5", "2.0")) {
            val results = evaluate(level, cql)
            assertEquals("q-int-null", (results["SNull"] as String).value, level)
            assertEquals("q-int", (results["SInteger"] as String).value, level)
        }
        // Only dispatch takes a String to q(Choice<String, Boolean>)
        assertEquals("q-int-null", (evaluate("1.5", cql)["SString"] as String).value)
        assertEquals("q-choice", (evaluate("2.0", cql)["SString"] as String).value)
    }

    @Test
    fun aConversionDeclaredOnASupertypeTakesTheSubtype() {
        val cql =
            """
            define function f(q System.Quantity): q
            define function g(c Choice<FHIR.Age, FHIR.Quantity>): f(c)
            define A1: g(FHIR.Age { value: FHIR.decimal { value: 5.0 } })
            """
        for (level in listOf("1.5", "2.0")) {
            val a1 = evaluate(level, cql)["A1"] as Quantity
            assertEquals(0, a1.value!!.compareTo(java.math.BigDecimal("5.0")), level)
        }
    }

    @Test
    fun aNarrowerChoiceParameterIsDispatchedAt20() {
        val cql =
            """
            define function k(x Choice<FHIR.dateTime, FHIR.Period>): if x is null then 'k-choice-null' else 'k-choice'
            define function k(q FHIR.Quantity): 'k-quantity'
            define function viaB(c Choice<FHIR.dateTime, FHIR.Age, FHIR.Period>): k(c)
            define B1: viaB(FHIR.Age { value: FHIR.decimal { value: 5.0 } })
            define B2: viaB(FHIR.Period { start: FHIR.dateTime { value: @2020-01-01T00:00:00 } })
            """
        // At 1.5 the Age is null in k(Choice<dateTime, Period>), as CQL 1.5.3 specifies
        assertEquals("k-choice-null", (evaluate("1.5", cql)["B1"] as String).value)
        val results = evaluate("2.0", cql)
        assertEquals("k-quantity", (results["B1"] as String).value)
        assertEquals("k-choice", (results["B2"] as String).value)
    }

    /** The values of the definitions of a library of [definitions], at [compatibilityLevel]. */
    private fun evaluate(compatibilityLevel: kotlin.String, definitions: kotlin.String) =
        TranslatorHelper.getEnvironment(
                "library Issue1872Cases\nusing FHIR version '4.0.1'\n" +
                    "include FHIRHelpers version '4.0.1'\n" +
                    definitions.trimIndent()
            )
            .let { environment ->
                environment.libraryManager!!.cqlCompilerOptions.compatibilityLevel =
                    compatibilityLevel
                val engine = TranslatorHelper.getEngine(environment)
                engine.state.environment.registerDataProvider(
                    "http://hl7.org/fhir",
                    CompositeDataProvider(CachedR4FhirModelResolver(), null),
                )
                engine
                    .evaluate { library("Issue1872Cases") }
                    .onlyResultOrThrow
                    .expressionResults
                    .mapValues { it.value.value }
            }
}
