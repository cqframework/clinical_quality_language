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
}
