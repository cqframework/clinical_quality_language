package org.cqframework.cql.cql2elm

import kotlinx.io.asSource
import kotlinx.io.buffered
import org.hl7.cql.model.ModelIdentifier
import org.hl7.cql.model.ModelInfoProvider
import org.hl7.elm.r1.Equal
import org.hl7.elm.r1.ExpressionDef
import org.hl7.elm.r1.FunctionRef
import org.hl7.elm.r1.Retrieve
import org.hl7.elm_modelinfo.r1.ConversionInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.serializing.parseModelInfoXml
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Layered (Derived) models: a model that declares no conversions of its own and builds on other
 * models through `requiredModelInfo`. These tests use the model infos published by us-cql-ig (US
 * Core 6.1.0-derived, which requires FHIR 4.0.1) and FHIR/us-quality-core (US Quality Core 0.5.0,
 * which requires US Core 6.1.0-derived and FHIR 4.0.1). A library that says only `using
 * USQualityCore` must still get the FHIR model's conversions and be able to use US Core's labels.
 * See #842.
 */
internal class LayeredModelTests {
    /**
     * Serves the layered model infos, with [usCoreConversions] added to US Core's, which declares
     * none as published.
     */
    private class LayeredModelInfoProvider(
        private val usCoreConversions: List<ConversionInfo> = emptyList()
    ) : ModelInfoProvider {
        override fun load(modelIdentifier: ModelIdentifier): ModelInfo? {
            val resource =
                when (modelIdentifier.id) {
                    "USCore" ->
                        if (
                            modelIdentifier.version == null ||
                                modelIdentifier.version == "6.1.0-derived"
                        ) {
                            "uscore-modelinfo-6.1.0-derived.xml"
                        } else null
                    "USQualityCore" -> "usqualitycore-modelinfo-0.5.0.xml"
                    else -> null
                } ?: return null
            val stream =
                LayeredModelInfoProvider::class
                    .java
                    .getResourceAsStream("LayeredModelTests/$resource")!!
            val modelInfo = parseModelInfoXml(stream.asSource().buffered())
            if (modelIdentifier.id == "USCore") {
                modelInfo.conversionInfo.addAll(usCoreConversions)
            }
            return modelInfo
        }
    }

    private fun translate(
        cql: String,
        usCoreConversions: List<ConversionInfo> = emptyList(),
    ): CqlTranslator {
        val modelManager = ModelManager()
        // Ahead of the bundled providers, which serve a flattened US Core 6.1.0
        modelManager.modelInfoLoader.registerModelInfoProvider(
            LayeredModelInfoProvider(usCoreConversions),
            true,
        )
        return CqlTranslator.fromText(cql, LibraryManager(modelManager))
    }

    private fun CqlTranslator.def(name: String): ExpressionDef =
        toELM()!!.statements!!.def.single { it.name == name }

    private fun CqlTranslator.assertNoErrors() {
        assertTrue(errors.isEmpty(), errors.joinToString("\n") { it.message ?: it.toString() })
    }

    @Test
    fun usingOnlyTheLayeredModelAppliesConversionsFromRequiredModels() {
        val translator =
            translate(
                """
                library Test version '1.0.0'

                using USQualityCore version '0.5.0'

                include FHIRHelpers version '4.0.1'

                context Patient

                define "Active": Patient.active = true
                """
                    .trimIndent()
            )
        translator.assertNoErrors()

        val equal = assertInstanceOf(Equal::class.java, translator.def("Active").expression)
        val conversion = assertInstanceOf(FunctionRef::class.java, equal.operand[0])
        assertEquals("FHIRHelpers", conversion.libraryName)
        assertEquals("ToBoolean", conversion.name)
    }

    @Test
    fun usingTheRequiredModelToo() {
        // FHIR is reached both through the `using` and through USQualityCore and USCore's
        // requiredModelInfo; its conversions must be loaded only once.
        val translator =
            translate(
                """
                library Test version '1.0.0'

                using FHIR version '4.0.1'
                using USQualityCore version '0.5.0'

                include FHIRHelpers version '4.0.1'

                context Patient

                define "Active": Patient.active = true
                """
                    .trimIndent()
            )
        translator.assertNoErrors()
    }

    /** A library with [usings] (one per line) that defines each of [retrieves] by name. */
    private fun retrieveLibrary(usings: List<String>, retrieves: Map<String, String>): String =
        buildString {
            appendLine("library Test version '1.0.0'")
            usings.forEach { appendLine("using $it") }
            appendLine("include FHIRHelpers version '4.0.1'")
            appendLine("context Patient")
            retrieves.forEach { (name, retrieve) -> appendLine("define \"$name\": $retrieve") }
        }

    private fun CqlTranslator.assertTemplateId(name: String, templateId: String) {
        assertEquals(
            templateId,
            assertInstanceOf(Retrieve::class.java, def(name).expression).templateId,
        )
    }

    @Test
    fun retrievesResolveInTheUsedModel() {
        // FHIR's classes are labelled with their names. FHIR is only required, not used, so
        // its labels must not win over the used model's class names.
        val usQualityCore =
            translate(
                retrieveLibrary(
                    listOf("USQualityCore version '0.5.0'"),
                    mapOf(
                        "Patients" to "[Patient]",
                        "Encounters" to "[Encounter]",
                        "Patients By Label" to "[\"US Quality Core Patient\"]",
                    ),
                )
            )
        usQualityCore.assertNoErrors()
        val usqc = "http://fhir.org/guides/onc/us-quality-core/StructureDefinition"
        usQualityCore.assertTemplateId("Patients", "$usqc/us-quality-core-patient")
        usQualityCore.assertTemplateId("Encounters", "$usqc/us-quality-core-encounter")
        usQualityCore.assertTemplateId("Patients By Label", "$usqc/us-quality-core-patient")

        val usCore =
            translate(
                retrieveLibrary(
                    listOf("USCore version '6.1.0-derived'"),
                    mapOf(
                        "Allergies" to "[AllergyIntolerance]",
                        "Locations" to "[Location]",
                        "Care Teams" to "[CareTeam]",
                    ),
                )
            )
        usCore.assertNoErrors()
        val usc = "http://hl7.org/fhir/us/core/StructureDefinition"
        usCore.assertTemplateId("Allergies", "$usc/us-core-allergyintolerance")
        usCore.assertTemplateId("Locations", "$usc/us-core-location")
        usCore.assertTemplateId("Care Teams", "$usc/us-core-careteam")
    }

    @Test
    fun aRequiredModelsTypesDoNotResolveWithoutAUsing() {
        // As with libraries, which must be included to be used, a type identifier resolves only in
        // a model the library uses directly: US Quality Core requires US Core, but a library that
        // says only `using USQualityCore` cannot name US Core's types or labels.
        for (retrieve in
            listOf("[\"Patient Profile\"]", "[USCore.PatientProfile]", "[PatientProfile]")) {
            val translator =
                translate(
                    retrieveLibrary(
                        listOf("USQualityCore version '0.5.0'"),
                        mapOf("Profiles" to retrieve),
                    )
                )
            assertTrue(
                translator.errors.any { it.message?.startsWith("Could not resolve") == true },
                "Expected $retrieve not to resolve, got: " + translator.errors.map { it.message },
            )
        }

        // With US Core used too, they do
        val translator =
            translate(
                retrieveLibrary(
                    listOf("USQualityCore version '0.5.0'", "USCore version '6.1.0-derived'"),
                    mapOf("Profiles" to "[\"Patient Profile\"]"),
                )
            )
        translator.assertNoErrors()
        translator.assertTemplateId(
            "Profiles",
            "http://hl7.org/fhir/us/core/StructureDefinition/us-core-patient",
        )
    }

    private fun toConcept(functionName: String) =
        ConversionInfo()
            .withFunctionName(functionName)
            .withFromType("FHIR.CodeableConcept")
            .withToType("System.Concept")

    private val conceptLibrary =
        """
        library Test version '1.0.0'

        using %s

        include FHIRHelpers version '4.0.1'

        context Patient

        define function "Concept Of"(c Concept): c

        define "Marital Status": "Concept Of"(Patient.maritalStatus)
        """
            .trimIndent()

    private fun CqlTranslator.assertConceptConversion(libraryName: String) {
        val call = assertInstanceOf(FunctionRef::class.java, def("Marital Status").expression)
        val conversion = assertInstanceOf(FunctionRef::class.java, call.operand[0])
        assertEquals(libraryName, conversion.libraryName)
        assertEquals("ToConcept", conversion.name)
    }

    @Test
    fun conversionRestatedInARequiredModelLoads() {
        // US Core restates FHIR's FHIRHelpers.ToConcept. US Quality Core reaches both US Core and
        // FHIR through requiredModelInfo, so the same conversion is found twice.
        val translator =
            translate(
                conceptLibrary.format("USQualityCore version '0.5.0'"),
                listOf(toConcept("FHIRHelpers.ToConcept")),
            )
        translator.assertNoErrors()
        translator.assertConceptConversion("FHIRHelpers")
    }

    @Test
    fun conversionRestatedInAUsedModelLoads() {
        // US Core is used directly and restates a conversion of FHIR, which it requires
        val translator =
            translate(
                conceptLibrary.format("USCore version '6.1.0-derived'"),
                listOf(toConcept("FHIRHelpers.ToConcept")),
            )
        translator.assertNoErrors()
        translator.assertConceptConversion("FHIRHelpers")
    }

    @Test
    fun conversionRestatedInTwoUsedModelsLoads() {
        val translator =
            translate(
                conceptLibrary.format("FHIR version '4.0.1'\nusing USCore version '6.1.0-derived'"),
                listOf(toConcept("FHIRHelpers.ToConcept")),
            )
        translator.assertNoErrors()
    }

    @Test
    fun conflictingConversionInARequiredModelIsAnError() {
        // US Core defines a different conversion from FHIR.CodeableConcept to System.Concept than
        // FHIR, which it requires. That is a mistake in the model info, so it is reported rather
        // than resolved by picking one.
        val translator =
            translate(
                conceptLibrary.format("USQualityCore version '0.5.0'"),
                listOf(toConcept("USCoreHelpers.ToConcept")),
            )
        assertTrue(
            translator.errors.any {
                it.message ==
                    "Conversion from FHIR.CodeableConcept to System.Concept is already defined."
            },
            translator.errors.joinToString("\n") { it.message ?: it.toString() },
        )
    }
}
