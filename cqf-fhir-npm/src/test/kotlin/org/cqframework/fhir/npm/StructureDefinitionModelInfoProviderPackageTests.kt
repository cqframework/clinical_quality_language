package org.cqframework.fhir.npm

import java.io.File
import org.cqframework.cql.cql2elm.CqlTranslator
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.cql2elm.tracking.Trackable.resultType
import org.hl7.cql.model.ModelIdentifier
import org.hl7.cql.model.NamespaceManager
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.fhir.utilities.npm.FilesystemPackageCacheManager
import org.hl7.fhir.utilities.npm.NpmPackage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The provider on two small packages: one whose StructureDefinitions have only a differential, and
 * one that publishes its own model and Common library.
 */
internal class StructureDefinitionModelInfoProviderPackageTests {
    private fun fixture(name: String): NpmPackage =
        NpmPackage.fromFolder(File(javaClass.getResource("packages/$name")!!.toURI()).path)

    @Test
    fun generatesMissingSnapshots() {
        val modelManager = ModelManager()
        val libraryManager = LibraryManager(modelManager)
        val provider =
            StructureDefinitionModelInfoProvider.register(
                modelManager,
                listOf(core, fixture("example.fhir.differential")),
                libraryManager,
            )

        val model = provider.modelForPackage("example.fhir.differential")!!
        assertEquals("Differential", model.name)
        assertEquals("1.0.0", model.version)
        val patient = model.typeInfo.filterIsInstance<ClassInfo>().single { it.name == "Patient" }
        assertEquals("FHIR.Patient", patient.baseType)
        assertEquals(true, patient.element.single { it.name == "deceased" }.prohibited)

        val translator =
            CqlTranslator.fromText(
                """
                library Test version '1.0.0'

                using Differential version '1.0.0'
                using FHIR version '4.0.1'

                include DifferentialCommon version '1.0.0'

                context Patient

                define Flag: Patient.flag()
                """
                    .trimIndent(),
                libraryManager,
            )
        assertEquals(emptyList<String>(), translator.errors.map { it.message })
        val flag =
            translator.translatedLibrary!!.library!!.statements!!.def.single { it.name == "Flag" }
        assertEquals("FHIR.boolean", flag.resultType.toString())
    }

    @Test
    fun usesThePublishedModelAndLibrary() {
        val published = fixture("example.fhir.published")
        val provider = StructureDefinitionModelInfoProvider(listOf(published), { fhirModel })
        val model = provider.load(ModelIdentifier("Published", version = "1.0.0"))!!
        assertEquals("pub", model.targetQualifier, "the published model's own qualifier")
        assertTrue(
            "define fluent function published" in
                provider.commonLibraryForPackage("example.fhir.published")!!
        )

        val generating =
            StructureDefinitionModelInfoProvider(
                listOf(published),
                { fhirModel },
                usePublished = false,
            )
        assertEquals(
            "published",
            generating.modelForPackage("example.fhir.published")!!.targetQualifier,
        )
        assertTrue(
            "@comment: Generated" in generating.commonLibraryForPackage("example.fhir.published")!!
        )
    }

    @Test
    fun matchesModelsByNameVersionAndNamespace() {
        val provider =
            StructureDefinitionModelInfoProvider(
                listOf(fixture("example.fhir.published")),
                { fhirModel },
            )
        assertNull(provider.load(ModelIdentifier("Published", version = "2.0.0")))
        assertNull(provider.load(ModelIdentifier("Published", system = "http://example.org/other")))
        assertNull(provider.load(ModelIdentifier("Other")))
        assertEquals(
            "1.0.0",
            provider
                .load(ModelIdentifier("Published", system = "http://example.org/fhir/published"))!!
                .version,
        )

        val namespaces = NamespaceManager()
        provider.setNamespaceManager(namespaces)
        assertEquals(
            "http://example.org/fhir/published",
            namespaces.resolveNamespaceUri("example.fhir.published"),
        )
        // Registering again leaves the namespace as it is
        provider.setNamespaceManager(namespaces)
        assertEquals(
            "http://example.org/fhir/published",
            namespaces.resolveNamespaceUri("example.fhir.published"),
        )
    }

    companion object {
        private val core: NpmPackage by lazy {
            FilesystemPackageCacheManager.Builder().build().loadPackage("hl7.fhir.r4.core", "4.0.1")
        }

        private val fhirModel by lazy {
            ModelManager().modelInfoLoader.getModelInfo(ModelIdentifier("FHIR", version = "4.0.1"))
        }
    }
}
