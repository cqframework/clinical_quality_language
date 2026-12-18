package org.cqframework.fhir.npm

import kotlinx.io.readString
import org.cqframework.cql.cql2elm.CqlTranslator
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.modelinfo.fhir.FhirHelpersBuilder
import org.cqframework.cql.modelinfo.fhir.ModelInfoSettings
import org.hl7.cql.model.ModelIdentifier
import org.hl7.elm.r1.VersionedIdentifier
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.fhir.utilities.npm.FilesystemPackageCacheManager
import org.hl7.fhir.utilities.npm.NpmPackage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The provider given FHIR core packages: it generates the FHIR model, and FHIRHelpers, for a
 * version with no published model (FHIR 5.0.0), or for any version when asked to.
 */
internal class FhirCorePackageTests {
    /**
     * FHIRHelpers generated for FHIR 4.0.1 has every line of the Using CQL IG's FHIRHelpers (4.0.2,
     * in its 3.0.0 CI build) but its version, which is the model's. Two lines are ordered
     * differently: Period's case in ToValue, and getValue for boolean.
     */
    @Test
    fun generatesTheUsingCqlFhirHelpers() {
        val settings =
            ModelInfoSettings.fromParametersJson(
                resource("cql-ig-3.0.0-ci-fhir-modelinfo-settings.json")
            )
        val generated = FhirHelpersBuilder(FhirBaseModel.builder(r4, settings).build()).build()
        val published = resource("cql-ig-3.0.0-ci-FHIRHelpers-4.0.2.cql")
        fun lines(cql: String) = cql.lines().map { it.trimEnd() }.filter { it.isNotEmpty() }
        assertEquals(
            listOf("library FHIRHelpers version '4.0.2'"),
            lines(published) - lines(generated).toSet(),
        )
        assertEquals(
            listOf("library FHIRHelpers version '4.0.1'"),
            lines(generated) - lines(published).toSet(),
        )
        assertEquals(lines(published).size, lines(generated).size)
    }

    /**
     * FHIR 5.0.0 has no settings of its own, so the Using CQL IG's settings for 4.0.1 are carried
     * forward, and a resource they don't name takes the first coded element of code, type and
     * category.
     */
    @Test
    fun carriesFhir4SettingsForward() {
        val provider =
            StructureDefinitionModelInfoProvider(listOf(r5), { null }, listOf(r4Settings))
        val model = provider.modelForPackage("hl7.fhir.r5.core")!!
        assertEquals("5.0.0", model.version)
        assertTrue(
            "FHIR 5.0.0: no settings for this version; using those for FHIR 4.0.1" in
                provider.warnings,
            provider.warnings.toString(),
        )
        val classes = model.typeInfo.map { it as ClassInfo }.associateBy { it.name }
        assertEquals("code", classes.getValue("Condition").primaryCodePath, "from the settings")
        assertEquals(
            "medication.concept",
            classes.getValue("MedicationRequest").primaryCodePath,
            "4.0.1's medication is a CodeableReference in 5.0.0",
        )
        assertEquals(
            "code",
            classes.getValue("Transport").primaryCodePath,
            "new in 5.0.0, so not in the settings",
        )
        fun type(path: String) =
            classes
                .getValue(path.substringBeforeLast('.'))
                .element
                .single { it.name == path.substringAfterLast('.') }
                .elementType
        // A binding name another class has gives way to its ValueSet's name, as HAPI's enums have
        assertEquals(
            mapOf(
                "Subscription.status" to "FHIR.SubscriptionStatusCodes",
                "SubscriptionStatus.status" to "FHIR.SubscriptionStatusCodes",
                "ConceptMap.Property.type" to "FHIR.ConceptMapPropertyType",
                "GraphDefinition.Node.type" to "FHIR.VersionIndependentResourceTypesAll",
                "Specimen.combined" to "FHIR.SpecimenCombined",
            ),
            listOf(
                    "Subscription.status",
                    "SubscriptionStatus.status",
                    "ConceptMap.Property.type",
                    "GraphDefinition.Node.type",
                    "Specimen.combined",
                )
                .associateWith { type(it) },
        )
        assertEquals(
            emptyList<String>(),
            classes.keys.filterNotNull().filter { Regex("[A-Za-z]2$").containsMatchIn(it) },
            "no enum class is numbered",
        )
    }

    @Test
    fun compilesAgainstFhir5() {
        val modelManager = ModelManager()
        val libraryManager = LibraryManager(modelManager)
        val provider =
            StructureDefinitionModelInfoProvider.register(
                modelManager,
                listOf(r5),
                libraryManager,
                listOf(r4Settings),
            )
        val model = provider.modelForPackage("hl7.fhir.r5.core")!!
        assertEquals("FHIR", model.name)
        assertEquals("5.0.0", model.version)
        assertSame(
            model,
            modelManager.modelInfoLoader.getModelInfo(ModelIdentifier("FHIR", version = "5.0.0")),
        )

        val helpers =
            libraryManager.librarySourceLoader
                .getLibrarySource(
                    VersionedIdentifier().withId("FHIRHelpers").withVersion("5.0.0")
                )!!
                .readString()
        assertEquals(emptyList<String>(), translate(helpers, libraryManager), "FHIRHelpers")
        assertEquals(emptyList<String>(), translate(FHIR5_LIBRARY, libraryManager))
    }

    @Test
    fun prefersThePublishedFhirModel() {
        val modelManager = ModelManager()
        val provider = StructureDefinitionModelInfoProvider.register(modelManager, listOf(r4))
        val bundled =
            modelManager.modelInfoLoader.getModelInfo(ModelIdentifier("FHIR", version = "4.0.1"))
        assertNull(provider.load(ModelIdentifier("FHIR", version = "4.0.1")))
        assertNull(provider.fhirHelpersForPackage("hl7.fhir.r4.core"), "the published one is used")
        assertEquals(bundled, provider.modelForPackage("hl7.fhir.r4.core"))

        val generating =
            StructureDefinitionModelInfoProvider(listOf(r4), { bundled }, generateFhirModel = true)
        val generated = generating.load(ModelIdentifier("FHIR", version = "4.0.1"))
        assertNotNull(generated)
        assertNull(generating.load(ModelIdentifier("FHIR", version = "5.0.0")))
        assertNull(
            generating.load(
                ModelIdentifier("FHIR", system = "http://example.org", version = "4.0.1")
            )
        )
        assertEquals(
            "library FHIRHelpers version '4.0.1'",
            generating.fhirHelpersForPackage("hl7.fhir.r4.core")!!.lines()[8],
        )
    }

    /** A package that shares core's canonical and version, as `hl7.fhir.r4.examples` does. */
    @Test
    fun takesOnlyCorePackagesAsCore() {
        val examples =
            packageFolder(
                "hl7.fhir.r4.examples",
                "4.0.1",
                files = emptyMap(),
                canonical = "http://hl7.org/fhir",
                type = "fhir.examples",
            )
        val provider =
            StructureDefinitionModelInfoProvider(
                listOf(r4, examples),
                { null },
                generateFhirModel = true,
            )
        assertEquals("4.0.1", provider.modelForPackage("hl7.fhir.r4.core")?.version)
        assertNull(provider.modelForPackage("hl7.fhir.r4.examples"))
        assertTrue(examples.canonical() == "http://hl7.org/fhir" && !examples.isFhirCore())
        assertTrue(r4.isFhirCore() && r5.isFhirCore(), "R4's type is fhir.core, R5's Core")
    }

    private fun translate(cql: String, libraryManager: LibraryManager): List<String?> =
        CqlTranslator.fromText(cql, libraryManager).errors.map { it.message }

    private fun resource(name: String): String =
        requireNotNull(javaClass.getResourceAsStream(name)) { "Missing test resource $name" }
            .readBytes()
            .decodeToString()

    companion object {
        /** Conversions, enums, code-filtered retrieves and CodeableReference, on FHIR 5.0.0. */
        private val FHIR5_LIBRARY =
            """
            library Fhir5 version '1.0.0'

            using FHIR version '5.0.0'

            include FHIRHelpers version '5.0.0'

            codesystem "SNOMED": 'http://snomed.info/sct'

            valueset "Diabetes": 'http://example.org/fhir/ValueSet/diabetes'
            valueset "Insulin": 'http://example.org/fhir/ValueSet/insulin'

            context Patient

            define Adult: AgeInYears() >= 18
            define Female: Patient.gender = 'female'
            define Final:
              [Observation] O
                where O.status = 'final'
                  and (O.value as Quantity) > 5 'mg'
                  and (O.effective as dateTime) during Interval[@2024-01-01T, @2025-01-01T)
            define Coded: [Condition] C where C.code ~ Code '44054006' from "SNOMED"
            define DiabetesConditions: [Condition: "Diabetes"]
            define InsulinOrders: [MedicationRequest: "Insulin"]
            define Counted: [Observation] O where (O.value as integer) > 10
            define Reasons: [Procedure] P return P.reason.concept
            """
                .trimIndent()

        private val cache by lazy { FilesystemPackageCacheManager.Builder().build() }
        private val r4: NpmPackage by lazy { cache.loadPackage("hl7.fhir.r4.core", "4.0.1") }
        private val r5: NpmPackage by lazy { cache.loadPackage("hl7.fhir.r5.core", "5.0.0") }

        /** The Using CQL IG's settings for FHIR 4.0.1, from its 3.0.0 CI build. */
        private val r4Settings: ModelInfoSettings by lazy {
            ModelInfoSettings.fromParametersJson(
                FhirCorePackageTests::class
                    .java
                    .getResourceAsStream("cql-ig-3.0.0-ci-fhir-modelinfo-settings.json")!!
                    .readBytes()
                    .decodeToString()
            )
        }
    }
}
