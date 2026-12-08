package org.cqframework.cql.modelinfo.fhir

import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.cql2elm.model.Model
import org.hl7.cql.model.ClassType
import org.hl7.cql.model.DataType
import org.hl7.cql.model.ListType
import org.hl7.cql.model.ModelIdentifier
import org.hl7.cql.model.ModelInfoProvider
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Loads generated models through the translator's [ModelManager], which checks every redeclared
 * element against the one it inherits, and checks that `emitChangedOnly` leaves every class with
 * the same elements.
 */
internal class GeneratedModelLoadingTests {
    private fun modelManager(vararg models: ModelInfo): ModelManager {
        val modelManager = ModelManager()
        modelManager.modelInfoLoader.registerModelInfoProvider(
            object : ModelInfoProvider {
                override fun load(modelIdentifier: ModelIdentifier): ModelInfo? =
                    models.firstOrNull {
                        it.name == modelIdentifier.id &&
                            (modelIdentifier.version == null ||
                                it.version == modelIdentifier.version)
                    }
            },
            true,
        )
        return modelManager
    }

    private fun profiles(model: ModelInfo): List<ClassInfo> =
        model.typeInfo.filterIsInstance<ClassInfo>().filter { it.identifier != null }

    @Test
    fun generatedUsCoreLoads() {
        val usCore = usCoreBuilder().build()
        val model = modelManager(usCore).resolveModel("USCore", "6.1.0")
        for (profile in profiles(usCore)) {
            val type = model.resolveTypeName(profile.name!!)
            assertTrue(type is ClassType, "${profile.name} did not resolve to a class")
        }
        assertEquals("USCore.PatientProfile", model.resolveLabel("Patient Profile")?.name)
    }

    @Test
    fun usQualityCoreBuiltOnGeneratedUsCoreLoads() {
        val usCore = usCoreBuilder().build()
        val usQualityCore =
            ModelInfoBuilder(
                    usQualityCoreIg,
                    structureDefinitions("usqualitycore-0.5.0-structuredefinitions.json"),
                    ModelInfoClassResolver(listOf(fhirModel, usCore)),
                )
                .build()
        assertEquals(
            listOf("System 1.0.0", "FHIR 4.0.1", "USCore 6.1.0"),
            usQualityCore.requiredModelInfo.map { "${it.name} ${it.version}" },
        )
        val model = modelManager(usCore, usQualityCore).resolveModel("USQualityCore", "0.5.0")
        val patient = model.resolveTypeName("Patient") as ClassType
        assertEquals("USCore.PatientProfile", (patient.baseType as ClassType).name)
        for (profile in profiles(usQualityCore)) {
            assertTrue(
                model.resolveTypeName(profile.name!!) is ClassType,
                "${profile.name} did not resolve to a class",
            )
        }
    }

    /**
     * The published USCore 6.1.0-derived declares some list-valued elements singular, such as
     * `CareTeam.participant.role`; US Quality Core's profiles keep them singular, so the model
     * loads.
     */
    @Test
    fun usQualityCoreBuiltOnPublishedUsCoreLoads() {
        val published = modelInfoResource("uscore-modelinfo-6.1.0-derived.xml")
        val usQualityCore =
            ModelInfoBuilder(
                    usQualityCoreIg,
                    structureDefinitions("usqualitycore-0.5.0-structuredefinitions.json"),
                    ModelInfoClassResolver(listOf(fhirModel, published)),
                )
                .build()
        val model = modelManager(published, usQualityCore).resolveModel("USQualityCore", "0.5.0")
        for (profile in profiles(usQualityCore)) {
            assertTrue(
                model.resolveTypeName(profile.name!!) is ClassType,
                "${profile.name} did not resolve to a class",
            )
        }
    }

    @Test
    fun emitChangedOnlyResolvesToTheSameElements() {
        val restated = usCoreBuilder().build()
        val changedOnly = usCoreBuilder(usCoreSettings.copy(emitChangedOnly = true)).build()
        val restatedModel = modelManager(restated).resolveModel("USCore", "6.1.0")
        val changedOnlyModel = modelManager(changedOnly).resolveModel("USCore", "6.1.0")

        for (profile in profiles(restated)) {
            assertEquals(
                elements(restatedModel, profile.name!!),
                elements(changedOnlyModel, profile.name!!),
                "${profile.name} resolves to different elements",
            )
        }

        val restatedCount =
            restated.typeInfo.filterIsInstance<ClassInfo>().sumOf { it.element.size }
        val changedOnlyCount =
            changedOnly.typeInfo.filterIsInstance<ClassInfo>().sumOf { it.element.size }
        assertTrue(
            changedOnlyCount < restatedCount / 2,
            "emitChangedOnly emitted $changedOnlyCount of $restatedCount elements",
        )
        // No emitted element has the type it inherits, unless it is prohibited
        val resolver = ModelInfoClassResolver(listOf(fhirModel, changedOnly))
        for (classInfo in changedOnly.typeInfo.filterIsInstance<ClassInfo>()) {
            for (element in classInfo.element.filter { it.prohibited != true }) {
                assertNotEquals(
                    resolver.inheritedElement(classInfo.baseType!!, element.name!!)?.type,
                    ElementType.of(element, "USCore"),
                    "${classInfo.name}.${element.name} is unchanged",
                )
            }
        }
        // Patient changes no element's type, so only its backbone-typed elements could differ
        assertTrue(
            changedOnly.typeInfo
                .filterIsInstance<ClassInfo>()
                .single { it.name == "PatientProfile" }
                .element
                .isEmpty()
        )
    }

    /**
     * Every element of the class, inherited ones included, with backbone classes expanded to their
     * own elements: a restated backbone class (`USCore.PatientProfile.Contact`) and the inherited
     * one it stands in for (`FHIR.Patient.Contact`) describe the same element.
     */
    private fun elements(model: Model, className: String): Map<String, String> =
        describe(model.resolveTypeName(className) as ClassType, depth = 0)

    private fun describe(type: ClassType, depth: Int): Map<String, String> =
        type.allElements.associate { it.name to describe(it.type, depth) }.toSortedMap()

    private fun describe(type: DataType, depth: Int): String =
        when {
            type is ListType -> "List<${describe(type.elementType, depth)}>"
            type is ClassType && isBackbone(type) && depth < MAX_DEPTH ->
                describe(type, depth + 1).toString()
            else -> type.toString()
        }

    private fun isBackbone(type: ClassType): Boolean = type.name.substringAfter('.').contains('.')

    companion object {
        private const val MAX_DEPTH = 4
    }
}
