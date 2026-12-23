package org.cqframework.fhir.npm

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.cqframework.cql.cql2elm.CqlTranslator
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.cql2elm.tracking.Trackable.resultType
import org.cqframework.cql.modelinfo.fhir.ModelInfoSettings
import org.hl7.cql.model.ModelIdentifier
import org.hl7.cql.model.NamespaceManager
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.fhir.r5.context.ILoggingService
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
    fun generatesTheModelAndLibraryAPackagePublishes() {
        val published = fixture("example.fhir.published")
        val provider = StructureDefinitionModelInfoProvider(listOf(published), { fhirModel })
        assertEquals(
            "published",
            provider.load(ModelIdentifier("Published", version = "1.0.0"))!!.targetQualifier,
        )
        assertTrue(
            "@comment: Generated" in provider.commonLibraryForPackage("example.fhir.published")!!
        )

        // The published ones are NpmModelInfoProvider's to serve: registered after the
        // generating provider, they come first
        val modelManager = ModelManager()
        StructureDefinitionModelInfoProvider.register(modelManager, listOf(core, published))
        val identifier = ModelIdentifier("Published", version = "1.0.0")
        assertEquals(
            "published",
            modelManager.modelInfoLoader.getModelInfo(identifier).targetQualifier,
        )
        modelManager.modelInfoLoader.registerModelInfoProvider(
            NpmModelInfoProvider(mutableListOf(published), LibraryLoader("4.0.1"), NoLogging),
            true,
        )
        assertEquals(
            "pub",
            modelManager.modelInfoLoader.getModelInfo(identifier.copy()).targetQualifier,
            "the published model's own qualifier",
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

    @Test
    fun aPackageWithNoCanonicalTakesTheImplementationGuideUrlOrIsSkipped() {
        val noCanonical =
            fixtureVariant(DIFFERENTIAL) {
                it.replaceIn(
                    "package.json",
                    "\"canonical\": \"http://example.org/fhir/differential\",",
                    "",
                )
            }
        val fromGuide =
            StructureDefinitionModelInfoProvider(listOf(core, noCanonical), { fhirModel })
        assertEquals("Differential", fromGuide.modelForPackage(DIFFERENTIAL)!!.name)
        assertEquals(
            "http://example.org/fhir/differential",
            fromGuide.load(ModelIdentifier("Differential"))!!.url,
        )

        val neither =
            fixtureVariant(DIFFERENTIAL) {
                it.replaceIn(
                    "package.json",
                    "\"canonical\": \"http://example.org/fhir/differential\",",
                    "",
                )
                it.replaceIn(
                    "ImplementationGuide-example.fhir.differential.json",
                    "\"url\": \"http://example.org/fhir/differential/ImplementationGuide/example.fhir.differential\",",
                    "",
                )
            }
        val skipping =
            StructureDefinitionModelInfoProvider(
                listOf(core, neither, fixture("example.fhir.published")),
                { fhirModel },
            )
        assertNull(skipping.modelForPackage(DIFFERENTIAL))
        assertEquals("Published", skipping.modelForPackage("example.fhir.published")!!.name)
        assertEquals(listOf("Skipped $DIFFERENTIAL#1.0.0: it has no canonical"), skipping.warnings)
    }

    @Test
    fun settingsForAnotherVersionOfThePackageAreIgnored() {
        val version2 =
            fixtureVariant(DIFFERENTIAL) {
                it.replaceIn("package.json", "\"version\": \"1.0.0\"", "\"version\": \"2.0.0\"")
                File(it, "Parameters-settings.json")
                    .writeText(
                        """
                        {
                          "resourceType": "Parameters",
                          "id": "settings",
                          "parameter": [
                            { "name": "modelName", "valueString": "Renamed" },
                            { "name": "modelVersion", "valueString": "1.0.0" },
                            { "name": "modelNamespace", "valueString": "$DIFFERENTIAL" }
                          ]
                        }
                        """
                            .trimIndent()
                    )
            }
        val provider = StructureDefinitionModelInfoProvider(listOf(core, version2), { fhirModel })
        val model = provider.modelForPackage(DIFFERENTIAL)!!
        assertEquals("Differential 2.0.0", "${model.name} ${model.version}")
        assertNull(provider.load(ModelIdentifier("Renamed")))
        assertTrue(
            "Ignored the settings for Renamed 1.0.0: $DIFFERENTIAL is version 2.0.0" in
                provider.warnings,
            provider.warnings.toString(),
        )

        // Settings given to the provider apply to whatever version is loaded
        val explicit =
            StructureDefinitionModelInfoProvider(
                listOf(core, version2),
                { fhirModel },
                listOf(
                    ModelInfoSettings(
                        modelName = "Explicit",
                        modelVersion = "1.0.0",
                        modelNamespace = DIFFERENTIAL,
                    )
                ),
            )
        val explicitModel = explicit.modelForPackage(DIFFERENTIAL)!!
        assertEquals("Explicit 1.0.0", "${explicitModel.name} ${explicitModel.version}")
    }

    @Test
    fun aProfileDerivesFromTheVersionItsPackageDependsOn() {
        val version2 =
            fixtureVariant(DIFFERENTIAL) {
                it.replaceIn("package.json", "\"version\": \"1.0.0\"", "\"version\": \"2.0.0\"")
            }
        val derived =
            packageFolder(
                "example.fhir.derived",
                "1.0.0",
                mapOf("hl7.fhir.r4.core" to "4.0.1", DIFFERENTIAL to "1.0.0"),
                mapOf(
                    "ImplementationGuide-example.fhir.derived.json" to
                        """
                        {
                          "resourceType": "ImplementationGuide",
                          "id": "example.fhir.derived",
                          "url": "http://example.org/fhir/example.fhir.derived/ImplementationGuide/example.fhir.derived",
                          "name": "Derived",
                          "status": "draft",
                          "packageId": "example.fhir.derived",
                          "fhirVersion": ["4.0.1"]
                        }
                        """
                            .trimIndent(),
                    "StructureDefinition-derived-patient.json" to
                        """
                        {
                          "resourceType": "StructureDefinition",
                          "id": "derived-patient",
                          "url": "http://example.org/fhir/example.fhir.derived/StructureDefinition/derived-patient",
                          "name": "DerivedPatient",
                          "status": "draft",
                          "kind": "resource",
                          "abstract": false,
                          "type": "Patient",
                          "baseDefinition": "http://example.org/fhir/differential/StructureDefinition/differential-patient",
                          "derivation": "constraint",
                          "differential": { "element": [ { "id": "Patient", "path": "Patient" } ] }
                        }
                        """
                            .trimIndent(),
                ),
            )
        val provider =
            StructureDefinitionModelInfoProvider(
                listOf(core, derived, fixture(DIFFERENTIAL), version2),
                { fhirModel },
            )
        assertEquals(
            listOf("System 1.0.0", "FHIR 4.0.1", "Differential 1.0.0"),
            provider.modelForPackage("example.fhir.derived")!!.requiredModelInfo.map {
                "${it.name} ${it.version}"
            },
        )
        // Asked for without a version, the latest
        assertEquals("2.0.0", provider.load(ModelIdentifier("Differential"))!!.version)
        assertEquals("1.0.0", provider.modelForPackage(DIFFERENTIAL, "1.0.0")!!.version)
    }

    @Test
    @Suppress("LongMethod")
    fun anIgsOwnResourceGetsTheIgsSearches() {
        val widget =
            packageFolder(
                "example.fhir.widget",
                "1.0.0",
                files =
                    mapOf(
                        "ImplementationGuide-example.fhir.widget.json" to
                            """
                            {
                              "resourceType": "ImplementationGuide",
                              "id": "example.fhir.widget",
                              "url": "http://example.org/fhir/example.fhir.widget/ImplementationGuide/example.fhir.widget",
                              "name": "Widgets",
                              "status": "draft",
                              "packageId": "example.fhir.widget",
                              "fhirVersion": ["4.0.1"]
                            }
                            """
                                .trimIndent(),
                        "StructureDefinition-Widget.json" to
                            """
                            {
                              "resourceType": "StructureDefinition",
                              "id": "Widget",
                              "url": "http://example.org/fhir/example.fhir.widget/StructureDefinition/Widget",
                              "name": "Widget",
                              "status": "draft",
                              "kind": "resource",
                              "abstract": false,
                              "type": "Widget",
                              "baseDefinition": "http://hl7.org/fhir/StructureDefinition/DomainResource",
                              "derivation": "specialization",
                              "snapshot": {
                                "element": [
                                  { "id": "Widget", "path": "Widget", "min": 0, "max": "*",
                                    "base": { "path": "Widget", "min": 0, "max": "*" } },
                                  { "id": "Widget.status", "path": "Widget.status", "min": 0, "max": "1",
                                    "base": { "path": "Widget.status", "min": 0, "max": "1" },
                                    "type": [ { "code": "string" } ] }
                                ]
                              }
                            }
                            """
                                .trimIndent(),
                        "SearchParameter-widget-status.json" to
                            """
                            {
                              "resourceType": "SearchParameter",
                              "id": "widget-status",
                              "url": "http://example.org/fhir/example.fhir.widget/SearchParameter/widget-status",
                              "name": "status",
                              "status": "draft",
                              "code": "status",
                              "base": ["Widget"],
                              "type": "string",
                              "expression": "Widget.status"
                            }
                            """
                                .trimIndent(),
                    ),
            )
        val provider =
            StructureDefinitionModelInfoProvider(
                listOf(core, widget),
                { fhirModel },
                listOf(
                    ModelInfoSettings(
                        modelNamespace = "example.fhir.widget",
                        includeMetadata = true,
                    )
                ),
            )
        val model = provider.modelForPackage("example.fhir.widget")!!
        val widgetClass =
            model.typeInfo.filterIsInstance<ClassInfo>().single { it.name == "Widget" }
        assertEquals(listOf("status status"), widgetClass.search.map { "${it.name} ${it.path}" })
    }

    @Test
    fun buildsOneModelAtATimeAcrossThreads() {
        val provider =
            StructureDefinitionModelInfoProvider(listOf(core, fixture(DIFFERENTIAL)), { fhirModel })
        val pool = Executors.newFixedThreadPool(THREADS)
        try {
            val start = CountDownLatch(1)
            val results =
                (1..THREADS).map {
                    pool.submit<ModelInfo> {
                        start.await()
                        provider.load(ModelIdentifier("Differential", version = "1.0.0"))
                    }
                }
            start.countDown()
            val models = results.map { it.get(2, TimeUnit.MINUTES) }
            assertTrue(models.all { it === models.first() })
        } finally {
            pool.shutdown()
        }
    }

    private object NoLogging : ILoggingService {
        override fun logMessage(message: String?) = Unit

        override fun logDebugMessage(category: ILoggingService.LogCategory?, message: String?) =
            Unit

        @Deprecated("Deprecated in FHIR core") override fun isDebugLogging(): Boolean = false
    }

    companion object {
        private const val DIFFERENTIAL = "example.fhir.differential"
        private const val THREADS = 4

        private val core: NpmPackage by lazy {
            testPackageCache.loadPackage("hl7.fhir.r4.core", "4.0.1")
        }

        private val fhirModel by lazy {
            ModelManager().modelInfoLoader.getModelInfo(ModelIdentifier("FHIR", version = "4.0.1"))
        }
    }
}
