package org.cqframework.cql.modelinfo.fhir

import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.cql2elm.StringLibrarySourceProvider
import org.cqframework.cql.cql2elm.quick.FhirLibrarySourceProvider
import org.hl7.fhir.r4.model.BooleanType
import org.hl7.fhir.r4.model.CodeType
import org.hl7.fhir.r4.model.CodeableConcept
import org.hl7.fhir.r4.model.Coding
import org.hl7.fhir.r4.model.DecimalType
import org.hl7.fhir.r4.model.Extension
import org.hl7.fhir.r4.model.FamilyMemberHistory
import org.hl7.fhir.r4.model.Observation
import org.hl7.fhir.r4.model.Patient
import org.hl7.fhir.r4.model.ServiceRequest
import org.hl7.fhir.r4.model.StringType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.opencds.cqf.cql.engine.data.CompositeDataProvider
import org.opencds.cqf.cql.engine.execution.CqlEngine
import org.opencds.cqf.cql.engine.execution.Environment
import org.opencds.cqf.cql.engine.fhir.model.R4FhirModelResolver
import org.opencds.cqf.cql.engine.retrieve.RetrieveProvider
import org.opencds.cqf.cql.engine.runtime.Code
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.Value

/**
 * Evaluates the generated US Core and QI-Core Common libraries, as the golden files hold them, on
 * R4 resources: the url match on `E.url.value`, sub-extension tuples, choice casts,
 * `modifierExtension`, and where a function returns a single value or a list.
 */
internal class CommonLibraryEvaluationTests {
    private val modelResolver = R4FhirModelResolver()

    private val patient =
        Patient().apply {
            id = "p1"
            addExtension(Extension(USCORE + "us-core-birthsex", CodeType("F")))
            addExtension(
                Extension(USCORE + "us-core-race").apply {
                    addExtension(Extension("ombCategory", coding("2106-3")))
                    addExtension(Extension("ombCategory", coding("2028-9")))
                    addExtension(Extension("text", StringType("Mixed")))
                }
            )
            addExtension(tribalAffiliation(true))
            addExtension(tribalAffiliation(false))
        }

    private val familyMemberHistory =
        FamilyMemberHistory().apply {
            id = "f1"
            addExtension(
                Extension(USCORE + "us-core-race").apply {
                    addExtension(Extension("text", StringType("A")))
                }
            )
            addExtension(
                Extension(USCORE + "us-core-race").apply {
                    addExtension(Extension("text", StringType("B")))
                }
            )
        }

    private val serviceRequest =
        ServiceRequest().apply {
            id = "s1"
            addModifierExtension(Extension(QICORE + "qicore-isElective", BooleanType(true)))
            addExtension(
                Extension(QICORE + "qicore-doNotPerformReason", CodeableConcept(coding("refused")))
            )
            addExtension(
                Extension(QICORE + "qicore-servicerequest-appropriatenessScore", DecimalType("7.5"))
            )
            addExtension(
                Extension(QICORE + "qicore-servicerequest-appropriatenessScore", CodeType("high"))
            )
        }

    private val observation =
        Observation().apply {
            id = "o1"
            addExtension(
                Extension(QICORE + "qicore-doNotPerformReason", CodeableConcept(coding("a")))
            )
            addExtension(
                Extension(QICORE + "qicore-doNotPerformReason", CodeableConcept(coding("b")))
            )
        }

    @Test
    fun evaluatesTheGeneratedFunctions() {
        val results =
            evaluate(
                """
                library Test version '1.0.0'

                using FHIR version '4.0.1'

                include USCoreCommon version '6.1.0'
                include QICoreCommon version '6.0.0'

                context Patient

                define BirthSex: Patient.birthSex().value
                define RaceCodes: (Patient.race().ombCategory) C return C.code.value
                define RaceText: Patient.race().text.value
                define Enrolled: (Patient.tribalAffiliation()) T return T.isEnrolled.value
                define FamilyRaceTexts:
                  flatten ([FamilyMemberHistory] F return ((F.race()) R return R.text.value))
                define Elective:
                  flatten ([ServiceRequest] S return ((S.isElective()) E return E.value))
                define ServiceReason:
                  [ServiceRequest] S return S.doNotPerformReason().coding[0].code.value
                define ObservationReasons:
                  flatten (
                    [Observation] O return ((O.doNotPerformReason()) R return R.coding[0].code.value)
                  )
                define Scores:
                  flatten (
                    [ServiceRequest] S
                      return ((S.serviceRequestAppropriatenessScore()) V
                        return if V is FHIR.decimal then ToString((V as FHIR.decimal).value)
                          else (V as FHIR.code).value)
                  )
                """
                    .trimIndent()
            )
        assertEquals("F", results["BirthSex"])
        assertEquals(listOf("2106-3", "2028-9"), results["RaceCodes"])
        assertEquals("Mixed", results["RaceText"])
        assertEquals(listOf(true, false), results["Enrolled"])
        assertEquals(listOf("A", "B"), results["FamilyRaceTexts"])
        assertEquals(listOf(true), results["Elective"])
        assertEquals(listOf("refused"), results["ServiceReason"])
        assertEquals(listOf("a", "b"), results["ObservationReasons"])
        assertEquals(listOf("7.5", "high"), results["Scores"])
    }

    private fun evaluate(source: String): Map<String, Any?> {
        val libraryManager = LibraryManager(ModelManager())
        libraryManager.librarySourceLoader.registerProvider(FhirLibrarySourceProvider())
        libraryManager.librarySourceLoader.registerProvider(
            StringLibrarySourceProvider(
                listOf(
                    source,
                    resourceText("uscore-6.1.0-common.cql"),
                    resourceText("qicore-6.0.0-common.cql"),
                )
            )
        )
        val engine = CqlEngine(Environment(libraryManager))
        engine.state.environment.registerDataProvider(
            "http://hl7.org/fhir",
            CompositeDataProvider(modelResolver, retrieveProvider()),
        )
        val result = engine.evaluate { library("Test") }.onlyResultOrThrow
        return result.expressionResults.mapValues { (_, value) -> toKotlin(value.value) }
    }

    private fun retrieveProvider(): RetrieveProvider =
        object : RetrieveProvider {
            override fun retrieve(
                context: String?,
                contextPath: String?,
                contextValue: String?,
                dataType: String,
                templateId: String?,
                codePath: String?,
                codes: Iterable<Code>?,
                valueSet: String?,
                datePath: String?,
                dateLowPath: String?,
                dateHighPath: String?,
                dateRange: Interval?,
            ): Iterable<Value?> =
                when (dataType) {
                    "Patient" -> listOf(patient)
                    "FamilyMemberHistory" -> listOf(familyMemberHistory)
                    "ServiceRequest" -> listOf(serviceRequest)
                    "Observation" -> listOf(observation)
                    else -> emptyList()
                }.map { modelResolver.toCqlValue(it) }
        }

    companion object {
        private const val USCORE = "http://hl7.org/fhir/us/core/StructureDefinition/"
        private const val QICORE = "http://hl7.org/fhir/us/qicore/StructureDefinition/"

        /** Strings, booleans and lists as Kotlin values, to compare with expected results. */
        private fun toKotlin(value: Value?): Any? =
            when (value) {
                is org.opencds.cqf.cql.engine.runtime.String -> value.value
                is org.opencds.cqf.cql.engine.runtime.Boolean -> value.value
                is org.opencds.cqf.cql.engine.runtime.List -> value.map { toKotlin(it) }
                else -> value
            }

        private fun coding(code: String) = Coding("urn:oid:2.16.840.1.113883.6.238", code, null)

        private fun tribalAffiliation(isEnrolled: Boolean) =
            Extension(USCORE + "us-core-tribal-affiliation").apply {
                addExtension(Extension("tribalAffiliation", CodeableConcept(coding("91"))))
                addExtension(Extension("isEnrolled", BooleanType(isEnrolled)))
            }
    }
}
