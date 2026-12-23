package org.cqframework.fhir.npm

import kotlinx.io.Buffer
import kotlinx.io.Source
import kotlinx.io.readString
import kotlinx.io.writeString
import org.cqframework.cql.cql2elm.CqlTranslator
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.LibrarySourceProvider
import org.cqframework.cql.cql2elm.ModelManager
import org.hl7.cql.model.ModelIdentifier
import org.hl7.cql.model.NamespaceInfo
import org.hl7.elm.r1.VersionedIdentifier
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.ModelSpecifier
import org.hl7.fhir.r5.context.ILoggingService
import org.hl7.fhir.utilities.npm.NpmPackage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Generates US Core 6.1.0 and QI-Core 6.0.0 from their packages and compiles us-cql-ig's libraries
 * against them. The libraries say `using USCore version '6.1.0-derived'`, the version us-cql-ig
 * publishes its own model under; they are compiled against the generated `6.1.0` instead.
 */
internal class StructureDefinitionModelInfoProviderTests : ILoggingService {
    private fun libraryManager(): Pair<LibraryManager, StructureDefinitionModelInfoProvider> {
        val modelManager = ModelManager()
        val libraryManager = LibraryManager(modelManager)
        for ((name, uri) in NAMESPACES) {
            libraryManager.namespaceManager.ensureNamespaceRegistered(NamespaceInfo(name, uri))
        }
        val provider =
            StructureDefinitionModelInfoProvider.register(modelManager, packages, libraryManager)
        libraryManager.librarySourceLoader.registerProvider(
            GeneratedVersions(
                NpmLibrarySourceProvider(packages.toMutableList(), LibraryLoader("4.0.1"), this)
            )
        )
        return libraryManager to provider
    }

    @Test
    fun usCqlLibrariesCompileAgainstGeneratedModels() {
        val (libraryManager, provider) = libraryManager()
        val errors =
            US_CQL_LIBRARIES.associateWith { name ->
                val source =
                    requireNotNull(
                        libraryManager.librarySourceLoader.getLibrarySource(
                            VersionedIdentifier().withId(name).withSystem(US_CQL)
                        )
                    ) {
                        "us-cql-ig has no library $name"
                    }
                // In its own namespace, so its unqualified includes resolve to us-cql-ig's
                // libraries
                CqlTranslator.fromSource(
                        NamespaceInfo("hl7.fhir.us.cql", US_CQL),
                        source,
                        libraryManager,
                    )
                    .errors
                    .map { it.message }
            }
        assertEquals(US_CQL_LIBRARIES.associateWith { emptyList<String>() }, errors)
        assertEquals("6.1.0", provider.modelForPackage("hl7.fhir.us.core")!!.version)
        assertEquals(
            listOf("System 1.0.0", "FHIR 4.0.1", "USCore 6.1.0"),
            provider.modelForPackage("hl7.fhir.us.qicore")!!.requiredModelInfo.map {
                "${it.name} ${it.version}"
            },
        )
    }

    @Test
    fun generatedCommonLibraryIsServed() {
        val (libraryManager, _) = libraryManager()
        val translator =
            CqlTranslator.fromText(
                """
                library Test version '1.0.0'

                using USCore version '6.1.0'
                using FHIR version '4.0.1'

                include USCoreCommon version '6.1.0'

                context Patient

                define OmbCategory: Patient.race().ombCategory
                """
                    .trimIndent(),
                libraryManager,
            )
        assertEquals(emptyList<String>(), translator.errors.map { it.message })
        assertNotNull(translator.translatedLibrary!!.library!!.includes!!.def.single())
    }

    /**
     * An IG with a profile of US Quality Core's Patient, as CMS's QMD IG has. US Quality Core 0.5.0
     * publishes its model, which requires the `USCore 6.1.0-derived` that us-cql-ig publishes. With
     * an [NpmModelInfoProvider] registered after the generating provider, the published models are
     * served: the IG's generated model builds on US Quality Core's published one, which loads with
     * us-cql-ig's USCore. Without one, every model is generated.
     */
    @Test
    fun aGeneratedModelBuildsOnThePublishedModelOfItsBase() {
        val packages = qualityCorePackages + qualityCoreProfile
        for (published in listOf(true, false)) {
            val modelManager = ModelManager()
            val libraryManager = LibraryManager(modelManager)
            val provider =
                StructureDefinitionModelInfoProvider.register(
                    modelManager,
                    packages,
                    libraryManager,
                )
            if (published) {
                modelManager.modelInfoLoader.registerModelInfoProvider(
                    NpmModelInfoProvider(packages.toMutableList(), LibraryLoader("4.0.1"), this),
                    true,
                )
            }
            val translator =
                CqlTranslator.fromText(
                    """
                    library Test version '1.0.0'

                    using Profiled version '1.0.0'
                    using FHIR version '4.0.1'

                    include FHIRHelpers version '4.0.1'

                    context Patient

                    define BirthDate: Patient.birthDate

                    define Female: Patient.gender = 'female'

                    define ContactNames: Patient.contact C return C.name
                    """
                        .trimIndent(),
                    libraryManager,
                )
            assertEquals(emptyList<String>(), translator.errors.map { it.message }, "$published")

            val model = provider.modelForPackage("example.fhir.profiled")!!
            assertEquals(
                "USQualityCore.Patient",
                model.typeInfo
                    .filterIsInstance<ClassInfo>()
                    .single { it.identifier == "$PROFILED/StructureDefinition/profiled-patient" }
                    .baseType,
            )
            val qualityCore =
                modelManager.resolveModel(ModelIdentifier("USQualityCore", QUALITY_CORE, "0.5.0"))
            assertEquals(
                if (published) "USCore 6.1.0-derived" else "USCore 6.1.0",
                qualityCore.modelInfo.requiredModelInfo
                    .single { it.name == "USCore" }
                    .let { "${it.name} ${it.version}" },
                "$published",
            )
        }
    }

    /**
     * QI-Core 6.0.0 publishes a flattened model, whose classes derive from its own, not FHIR's: its
     * `Patient.active` is a `System.Boolean`, not a `FHIR.boolean`. An IG with a profile of
     * QI-Core's Patient can't be built on it, so with that model served first, building fails and
     * says why.
     */
    @Test
    fun aGeneratedModelIsNotBuiltOnAFlattenedModel() {
        val packages =
            packages.filter { it.name() != "hl7.fhir.us.cql" && it.name() != "hl7.fhir.uv.cql" } +
                profilePackage(
                    "example.fhir.qiprofiled",
                    "QiProfiled",
                    "hl7.fhir.us.qicore" to "6.0.0",
                    "http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-patient",
                )
        val modelManager = ModelManager()
        val provider = StructureDefinitionModelInfoProvider.register(modelManager, packages)
        modelManager.modelInfoLoader.registerModelInfoProvider(
            NpmModelInfoProvider(packages.toMutableList(), LibraryLoader("4.0.1"), this),
            true,
        )
        val error =
            assertThrows<IllegalStateException> {
                provider.modelForPackage("example.fhir.qiprofiled")
            }
        assertEquals(
            "example.fhir.qiprofiled#1.0.0 can't be built on QICore 6.0.0, the model served for " +
                "hl7.fhir.us.qicore#6.0.0: it is not Derived from FHIR 4.0.1, so its types are " +
                "not that model's (it is flattened, or built on another version of FHIR) and a " +
                "Derived model can't be built on it",
            error.message,
        )
    }

    /** A served model Derived from another version of FHIR is not Derived from this one. */
    @Test
    fun aGeneratedModelIsNotBuiltOnAModelOfAnotherFhirVersion() {
        val packages =
            packages.filter { it.name() != "hl7.fhir.us.cql" && it.name() != "hl7.fhir.uv.cql" } +
                profilePackage(
                    "example.fhir.qiprofiled",
                    "QiProfiled",
                    "hl7.fhir.us.qicore" to "6.0.0",
                    "http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-patient",
                )
        val modelManager = ModelManager()
        val stu3QiCore =
            ModelInfo().also {
                it.name = "QICore"
                it.version = "6.0.0"
                it.requiredModelInfo =
                    mutableListOf(ModelSpecifier().withName("FHIR").withVersion("3.0.0"))
            }
        val provider =
            StructureDefinitionModelInfoProvider(
                packages,
                { id ->
                    if (id.id == "QICore") stu3QiCore
                    else runCatching { modelManager.modelInfoLoader.getModelInfo(id) }.getOrNull()
                },
            )
        val error =
            assertThrows<IllegalStateException> {
                provider.modelForPackage("example.fhir.qiprofiled")
            }
        assertEquals(
            "example.fhir.qiprofiled#1.0.0 can't be built on QICore 6.0.0, the model served for " +
                "hl7.fhir.us.qicore#6.0.0: it is not Derived from FHIR 4.0.1, so its types are " +
                "not that model's (it is flattened, or built on another version of FHIR) and a " +
                "Derived model can't be built on it",
            error.message,
        )
    }

    /**
     * Serves us-cql-ig's libraries with the `-derived` model versions replaced by the generated
     * ones.
     */
    private class GeneratedVersions(private val inner: LibrarySourceProvider) :
        LibrarySourceProvider {
        override fun getLibrarySource(libraryIdentifier: VersionedIdentifier): Source? {
            val text = inner.getLibrarySource(libraryIdentifier)?.readString() ?: return null
            val replaced =
                text
                    .replace("version '6.1.0-derived'", "version '6.1.0'")
                    .replace("version '6.0.0-derived'", "version '6.0.0'")
            return Buffer().apply { writeString(replaced) }
        }
    }

    override fun logMessage(message: String?) = Unit

    override fun logDebugMessage(category: ILoggingService.LogCategory?, message: String?) = Unit

    @Deprecated("Deprecated in FHIR core") override fun isDebugLogging(): Boolean = false

    companion object {
        private const val US_CQL = "http://hl7.org/fhir/us/cql"
        private val NAMESPACES =
            mapOf("hl7.fhir.uv.cql" to "http://hl7.org/fhir/uv/cql", "hl7.fhir.us.cql" to US_CQL)
        private val US_CQL_LIBRARIES =
            listOf(
                "USCoreCommon",
                "USCoreElements",
                "USCoreTests",
                "QICoreCommon",
                "QICoreCommonTests",
            )

        private val packages: List<NpmPackage> by lazy {
            val cache = testPackageCache
            listOf(
                    "hl7.fhir.r4.core" to "4.0.1",
                    "hl7.fhir.us.core" to "6.1.0",
                    "hl7.fhir.us.qicore" to "6.0.0",
                    "hl7.fhir.us.cql" to "2.0.0",
                    "hl7.fhir.uv.cql" to "2.0.0",
                )
                .map { (id, version) -> cache.loadPackage(id, version) }
        }

        private const val QUALITY_CORE = "http://fhir.org/guides/onc/us-quality-core"
        private const val PROFILED = "http://example.org/fhir/example.fhir.profiled"

        private val qualityCorePackages: List<NpmPackage> by lazy {
            packages.filter { it.name() != "hl7.fhir.us.qicore" } +
                testPackageCache.loadPackage("fhir.onc.us-quality-core", "0.5.0")
        }

        /** An IG whose Patient profile is based on US Quality Core's, as CMS's QMD IG's is. */
        private val qualityCoreProfile: NpmPackage by lazy {
            profilePackage(
                "example.fhir.profiled",
                "Profiled",
                "fhir.onc.us-quality-core" to "0.5.0",
                "$QUALITY_CORE/StructureDefinition/us-quality-core-patient",
            )
        }

        /** An IG [id], named [name], with a Patient profile whose base is [baseDefinition]. */
        private fun profilePackage(
            id: String,
            name: String,
            dependency: Pair<String, String>,
            baseDefinition: String,
        ): NpmPackage {
            val canonical = "http://example.org/fhir/$id"
            return packageFolder(
                id,
                "1.0.0",
                mapOf("hl7.fhir.r4.core" to "4.0.1", dependency),
                mapOf(
                    "ImplementationGuide-$id.json" to
                        """
                        {
                          "resourceType": "ImplementationGuide",
                          "id": "$id",
                          "url": "$canonical/ImplementationGuide/$id",
                          "name": "$name",
                          "status": "draft",
                          "packageId": "$id",
                          "fhirVersion": ["4.0.1"]
                        }
                        """
                            .trimIndent(),
                    "StructureDefinition-profiled-patient.json" to
                        """
                        {
                          "resourceType": "StructureDefinition",
                          "id": "profiled-patient",
                          "url": "$canonical/StructureDefinition/profiled-patient",
                          "name": "ProfiledPatient",
                          "status": "draft",
                          "kind": "resource",
                          "abstract": false,
                          "type": "Patient",
                          "baseDefinition": "$baseDefinition",
                          "derivation": "constraint",
                          "differential": { "element": [ { "id": "Patient", "path": "Patient" } ] }
                        }
                        """
                            .trimIndent(),
                ),
            )
        }
    }
}
