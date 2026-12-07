package org.cqframework.fhir.npm

import kotlinx.io.Buffer
import kotlinx.io.Source
import kotlinx.io.readString
import kotlinx.io.writeString
import org.cqframework.cql.cql2elm.CqlTranslator
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.LibrarySourceProvider
import org.cqframework.cql.cql2elm.ModelManager
import org.hl7.cql.model.NamespaceInfo
import org.hl7.elm.r1.VersionedIdentifier
import org.hl7.fhir.r5.context.ILoggingService
import org.hl7.fhir.utilities.npm.FilesystemPackageCacheManager
import org.hl7.fhir.utilities.npm.NpmPackage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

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
            StructureDefinitionModelInfoProvider.register(
                modelManager,
                packages,
                libraryManager,
                // QI-Core 6.0.0 publishes its flattened model; generate the derived one
                usePublished = false,
            )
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
            val cache = FilesystemPackageCacheManager.Builder().build()
            listOf(
                    "hl7.fhir.r4.core" to "4.0.1",
                    "hl7.fhir.us.core" to "6.1.0",
                    "hl7.fhir.us.qicore" to "6.0.0",
                    "hl7.fhir.us.cql" to "2.0.0",
                    "hl7.fhir.uv.cql" to "2.0.0",
                )
                .map { (id, version) -> cache.loadPackage(id, version) }
        }
    }
}
