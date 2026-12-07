package org.cqframework.fhir.npm

import java.io.File
import kotlinx.io.asSource
import kotlinx.io.buffered
import org.cqframework.cql.cql2elm.CqlTranslator
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.modelinfo.fhir.ModelInfoSettings
import org.hl7.cql.model.ModelIdentifier
import org.hl7.cql.model.ModelInfoProvider
import org.hl7.cql.model.NamespaceInfo
import org.hl7.elm.r1.VersionedIdentifier
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.serializing.parseModelInfoXml
import org.hl7.fhir.r5.context.ILoggingService
import org.hl7.fhir.utilities.npm.FilesystemPackageCacheManager
import org.hl7.fhir.utilities.npm.NpmPackage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Builds the FHIR 4.0.1 model from `hl7.fhir.r4.core` and compares it, line by line, with the
 * published models: the Using CQL IG's, built without metadata, and the translator's bundled copy,
 * built with it. Every difference is listed, with the reason for it, in an
 * `*-expected-differences.txt` file; the test fails on any difference not listed, and on any listed
 * one that no longer occurs.
 *
 * The Using CQL IG's model and settings are those of its 3.0.0 CI build, which corrects the labels
 * and primary code paths of 2.0.0's; they are copied here until 3.0.0 is published.
 */
internal class FhirBaseModelTests : ILoggingService {
    @Test
    fun matchesTheUsingCqlModel() {
        val builder = FhirBaseModel.builder(core, settings)
        val generated = builder.build()
        assertEquals("FHIR", generated.name)
        assertEquals("4.0.1", generated.version)
        assertExpectedDifferences(
            "fhir-4.0.1-expected-differences.txt",
            publishedModel(),
            generated,
            builder.warnings,
        )
    }

    @Test
    fun matchesTheBundledModelWithMetadata() {
        val builder = FhirBaseModel.builder(core, settings.copy(includeMetadata = true))
        assertExpectedDifferences(
            "fhir-4.0.1-metadata-expected-differences.txt",
            bundledModel(),
            builder.build(),
            builder.warnings,
        )
    }

    /**
     * The Using CQL and US CQL IGs' libraries that use only FHIR translate to the same ELM against
     * the generated model as against the published one, but for one difference: SimpleQuantity is a
     * profile, so its class has Quantity as its target, and a `FHIR.SimpleQuantity` is written as a
     * Quantity.
     */
    @Test
    fun translatesLikeThePublishedModel() {
        val generated = FhirBaseModel.builder(core, settings).build()
        val published =
            translate(publishedModel()).mapValues { (_, elm) ->
                elm.replace("{http://hl7.org/fhir}SimpleQuantity", "{http://hl7.org/fhir}Quantity")
            }
        val actual = translate(generated)
        val different = LIBRARIES.keys.filter { published[it] != actual[it] }
        for (name in different) {
            val out = File("build/model-comparison/elm")
            out.mkdirs()
            File(out, "$name-published.json").writeText(published.getValue(name))
            File(out, "$name-generated.json").writeText(actual.getValue(name))
        }
        assertEquals(emptyList<String>(), different, "Libraries whose ELM differs")
    }

    /** Each of [LIBRARIES], as ELM JSON, translated against [fhir]. */
    private fun translate(fhir: ModelInfo): Map<String, String> {
        val modelManager = ModelManager()
        modelManager.modelInfoLoader.registerModelInfoProvider(
            object : ModelInfoProvider {
                override fun load(modelIdentifier: ModelIdentifier): ModelInfo? =
                    if (modelIdentifier.id == "FHIR" && modelIdentifier.version == "4.0.1") fhir
                    else null
            },
            true,
        )
        val libraryManager = LibraryManager(modelManager)
        for (uri in LIBRARIES.values.distinct()) {
            libraryManager.namespaceManager.ensureNamespaceRegistered(
                NamespaceInfo(NAMESPACES.getValue(uri), uri)
            )
        }
        libraryManager.librarySourceLoader.registerProvider(
            NpmLibrarySourceProvider(mutableListOf(uvCql, usCql), LibraryLoader("4.0.1"), this)
        )
        return LIBRARIES.mapValues { (name, uri) ->
            val source =
                requireNotNull(
                    libraryManager.librarySourceLoader.getLibrarySource(
                        VersionedIdentifier().withId(name).withSystem(uri)
                    )
                ) {
                    "No library $name"
                }
            val translator =
                CqlTranslator.fromSource(
                    NamespaceInfo(NAMESPACES.getValue(uri), uri),
                    source,
                    libraryManager,
                )
            assertEquals(emptyList<String>(), translator.errors.map { it.message }, name)
            translator.toJson()
        }
    }

    override fun logMessage(message: String?) = Unit

    override fun logDebugMessage(category: ILoggingService.LogCategory?, message: String?) = Unit

    @Deprecated("Deprecated in FHIR core") override fun isDebugLogging(): Boolean = false

    private fun publishedModel(): ModelInfo =
        parseModelInfoXml(
            requireNotNull(javaClass.getResourceAsStream("$CQL_IG-fhir-modelinfo-4.0.1.xml"))
                .asSource()
                .buffered()
        )

    private fun bundledModel(): ModelInfo =
        parseModelInfoXml(
            requireNotNull(javaClass.getResourceAsStream("/org/hl7/fhir/fhir-modelinfo-4.0.1.xml"))
                .asSource()
                .buffered()
        )

    /**
     * Each line of [expectedResource] that is not blank or a `#` comment is a line only the
     * published model has (`- `), only the generated one has (`+ `), or a builder warning
     * (`[warning] `). A class only the generated model has, such as one for a FHIR profile, is
     * listed by its `class` line alone: its elements and backbone classes are left out. On a
     * mismatch, the actual list is written under `build/` for review.
     */
    private fun assertExpectedDifferences(
        expectedResource: String,
        published: ModelInfo,
        generated: ModelInfo,
        warnings: List<String>,
    ) {
        val publishedLines = published.lines().toSet()
        val generatedLines = generated.lines().toSet()
        val generatedOnly =
            generated.typeInfo.map { (it as ClassInfo).name!! }.toSet() -
                published.typeInfo.map { (it as ClassInfo).name!! }.toSet()
        fun listed(line: String): Boolean {
            val (kind, subject) = line.split(' ')
            val owner = if (kind in CLASS_LINES) subject else subject.substringBeforeLast('.')
            return owner !in generatedOnly || (kind == "class" && '.' !in owner)
        }
        val actual =
            (publishedLines - generatedLines).map { "- $it" } +
                (generatedLines - publishedLines).filter { listed(it) }.map { "+ $it" } +
                warnings.sorted().map { "[warning] $it" }
        val expected =
            requireNotNull(javaClass.getResourceAsStream(expectedResource)) {
                    "Missing test resource $expectedResource"
                }
                .readBytes()
                .decodeToString()
                .lines()
                .map { it.trimEnd() }
                .filter { it.isNotBlank() && !it.startsWith("#") }
        if (actual.toSet() != expected.toSet()) {
            val out = File("build/model-comparison/$expectedResource")
            out.parentFile.mkdirs()
            out.writeText(actual.sorted().joinToString("\n", postfix = "\n"))
        }
        assertEquals(
            emptyList<String>(),
            (actual - expected.toSet()).sorted(),
            "Differences not listed in $expectedResource",
        )
        assertEquals(
            emptyList<String>(),
            (expected - actual.toSet()).sorted(),
            "Differences listed in $expectedResource that no longer occur",
        )
    }

    companion object {
        /** The kinds of line whose subject is a class, rather than one of its members. */
        private val CLASS_LINES = setOf("class", "relationship")

        /** The prefix of the Using CQL IG 3.0.0 CI build's files, copied here. */
        private const val CQL_IG = "cql-ig-3.0.0-ci"
        private const val UV_CQL = "http://hl7.org/fhir/uv/cql"
        private const val US_CQL = "http://hl7.org/fhir/us/cql"
        private val NAMESPACES = mapOf(UV_CQL to "hl7.fhir.uv.cql", US_CQL to "hl7.fhir.us.cql")

        /** The libraries that use FHIR alone, with the namespace each is published in. */
        private val LIBRARIES =
            mapOf(
                "FHIRHelpers" to UV_CQL,
                "FHIRCommon" to UV_CQL,
                "FHIRHelpersTests" to UV_CQL,
                "FHIRCommonTests" to UV_CQL,
                "CumulativeMedicationDuration" to US_CQL,
                "CumulativeMedicationDurationTests" to US_CQL,
            )
        private val cache by lazy { FilesystemPackageCacheManager.Builder().build() }
        private val core: NpmPackage by lazy { cache.loadPackage("hl7.fhir.r4.core", "4.0.1") }
        private val uvCql: NpmPackage by lazy { cache.loadPackage("hl7.fhir.uv.cql", "2.0.0") }
        private val usCql: NpmPackage by lazy { cache.loadPackage("hl7.fhir.us.cql", "2.0.0") }

        /** The Using CQL IG's settings for FHIR 4.0.1. */
        private val settings: ModelInfoSettings by lazy {
            ModelInfoSettings.fromParametersJson(
                requireNotNull(
                        FhirBaseModelTests::class
                            .java
                            .getResourceAsStream("$CQL_IG-fhir-modelinfo-settings.json")
                    )
                    .readBytes()
                    .decodeToString()
            )
        }
    }
}
