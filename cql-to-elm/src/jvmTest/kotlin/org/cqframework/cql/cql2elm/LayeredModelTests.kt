package org.cqframework.cql.cql2elm

import kotlinx.io.asSource
import kotlinx.io.buffered
import org.hl7.cql.model.ModelIdentifier
import org.hl7.cql.model.ModelInfoProvider
import org.hl7.elm.r1.Equal
import org.hl7.elm.r1.ExpressionDef
import org.hl7.elm.r1.FunctionRef
import org.hl7.elm.r1.Retrieve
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
    private class LayeredModelInfoProvider : ModelInfoProvider {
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
            return parseModelInfoXml(stream.asSource().buffered())
        }
    }

    private fun translate(cql: String): CqlTranslator {
        val modelManager = ModelManager()
        // Ahead of the bundled providers, which serve a flattened US Core 6.1.0
        modelManager.modelInfoLoader.registerModelInfoProvider(LayeredModelInfoProvider(), true)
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

    @Test
    fun labelFromARequiredModelResolves() {
        val translator =
            translate(
                """
                library Test version '1.0.0'

                using USQualityCore version '0.5.0'

                include FHIRHelpers version '4.0.1'

                context Patient

                define "US Core Patients": ["Patient Profile"]
                define "US Quality Core Patients": ["US Quality Core Patient"]
                """
                    .trimIndent()
            )
        translator.assertNoErrors()

        val usCore =
            assertInstanceOf(Retrieve::class.java, translator.def("US Core Patients").expression)
        assertEquals(
            "http://hl7.org/fhir/us/core/StructureDefinition/us-core-patient",
            usCore.templateId,
        )

        val usQualityCore =
            assertInstanceOf(
                Retrieve::class.java,
                translator.def("US Quality Core Patients").expression,
            )
        assertEquals(
            "http://fhir.org/guides/onc/us-quality-core/StructureDefinition/us-quality-core-patient",
            usQualityCore.templateId,
        )
    }
}
