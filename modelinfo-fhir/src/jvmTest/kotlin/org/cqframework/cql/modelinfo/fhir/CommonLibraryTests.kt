package org.cqframework.cql.modelinfo.fhir

import java.io.File
import kotlinx.io.Buffer
import kotlinx.io.Source
import kotlinx.io.writeString
import org.cqframework.cql.cql2elm.CqlTranslator
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.LibrarySourceProvider
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.cql2elm.tracking.Trackable.resultType
import org.cqframework.cql.cql2elm.tracking.Trackable.trackbacks
import org.hl7.cql.model.DataType
import org.hl7.cql.model.ModelIdentifier
import org.hl7.cql.model.ModelInfoProvider
import org.hl7.cql.model.NamespaceInfo
import org.hl7.elm.r1.ExpressionDef
import org.hl7.elm.r1.FunctionDef
import org.hl7.elm.r1.VersionedIdentifier
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Builds the Common libraries for US Core 6.1.0 and QI-Core 6.0.0, compiles them, and compares them
 * with the hand-written `USCoreCommon` and `QICoreCommon` that us-cql-ig publishes. The comparison
 * matches functions by the extension url they read and the type they extend, and is listed, with
 * the reason for each difference, in a `*-common-differences.txt` file next to the fixtures.
 */
internal class CommonLibraryTests {
    @Test
    fun usCoreCommon() {
        val (usCore, builder) = usCoreCommonBuilder()
        val source = builder.build()
        assertEquals("USCoreCommon", builder.libraryName)
        assertMatchesResource("uscore-6.1.0-common.cql", source)
        assertEquals(emptyList<String>(), compile(source, listOf(usCore)).errorMessages())

        assertExpectedDifferences(
            "uscore-6.1.0-common-differences.txt",
            published =
                compile(
                    resourceText("USCoreCommon-2.0.0.cql"),
                    listOf(modelInfoResource("uscore-modelinfo-6.1.0-derived.xml")),
                ),
            generated = compile(source, listOf(usCore)),
            extensionUrls = extensionUrls(USCORE_SDS),
            warnings = builder.warnings,
        )
    }

    @Test
    fun usCoreCommonFunctionsResolveOnProfiles() {
        val (usCore, builder) = usCoreCommonBuilder()
        val compiled =
            compile(
                """
                library Test version '1.0.0'

                using USCore version '6.1.0'
                using FHIR version '4.0.1'

                include USCoreCommon version '6.1.0'

                context Patient

                define Race: Patient.race()
                define OmbCategory: Patient.race().ombCategory
                define BirthSex: Patient.birthSex()
                define GenderIdentity: [USCore.RelatedPersonProfile] P return P.genderIdentity()
                """
                    .trimIndent(),
                listOf(usCore),
                mapOf("USCoreCommon|6.1.0" to builder.build()),
            )
        assertEquals(emptyList<String>(), compiled.errorMessages())
        val types =
            compiled.translator.translatedLibrary!!.library!!.statements!!.def.associate {
                it.name to it.resultType.toString()
            }
        assertEquals("list<FHIR.Coding>", types["OmbCategory"])
        assertEquals("FHIR.code", types["BirthSex"])
        assertEquals("list<list<FHIR.CodeableConcept>>", types["GenderIdentity"])
    }

    @Test
    fun qiCoreCommon() {
        val (usCore, _) = usCoreCommonBuilder()
        val qiCore =
            ModelInfoBuilder(
                    qiCoreIg,
                    structureDefinitions(QICORE_SDS),
                    ModelInfoClassResolver(listOf(fhirModel, usCore)),
                )
                .build()
        val builder =
            CommonLibraryBuilder(
                qiCore,
                structureDefinitions(QICORE_SDS),
                ModelInfoClassResolver(listOf(fhirModel, usCore, qiCore)),
            )
        val source = builder.build()
        assertEquals("QICoreCommon", builder.libraryName)
        assertMatchesResource("qicore-6.0.0-common.cql", source)
        assertEquals(emptyList<String>(), compile(source, listOf(usCore, qiCore)).errorMessages())

        assertExpectedDifferences(
            "qicore-6.0.0-common-differences.txt",
            published =
                compile(
                    resourceText("QICoreCommon-2.0.0.cql"),
                    listOf(
                        modelInfoResource("uscore-modelinfo-6.1.0-derived.xml"),
                        modelInfoResource("qicore-modelinfo-6.0.0-derived.xml"),
                    ),
                ),
            generated = compile(source, listOf(usCore, qiCore)),
            extensionUrls = extensionUrls(QICORE_SDS),
            warnings = builder.warnings,
        )
    }

    @Test
    fun lowerCamelCase() {
        assertEquals("race", CommonLibraryBuilder.lowerCamel("Race"))
        assertEquals("uscdiRequirement", CommonLibraryBuilder.lowerCamel("USCDIRequirement"))
        assertEquals("npi", CommonLibraryBuilder.lowerCamel("NPI"))
        assertEquals("\"code\"", CommonLibraryBuilder.identifier("code"))
        assertEquals("ombCategory", CommonLibraryBuilder.identifier("ombCategory"))
    }

    private fun usCoreCommonBuilder(): Pair<ModelInfo, CommonLibraryBuilder> {
        val usCore = usCoreBuilder().build()
        return usCore to
            CommonLibraryBuilder(
                usCore,
                structureDefinitions(USCORE_SDS),
                ModelInfoClassResolver(listOf(fhirModel, usCore)),
                usCoreSettings,
            )
    }

    private fun extensionUrls(resource: String): Set<String> =
        structureDefinitions(resource).filter { it.isExtension }.map { it.url }.toSet()

    /**
     * Compiles [source] with [models] and the libraries the published Common libraries include:
     * `FHIRHelpers` and `FHIRCommon` from the Using CQL IG, in its `hl7.fhir.uv.cql` namespace.
     */
    private fun compile(
        source: String,
        models: List<ModelInfo>,
        libraries: Map<String, String> = emptyMap(),
    ): Compiled {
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
        val libraryManager = LibraryManager(modelManager)
        libraryManager.namespaceManager.addNamespace(
            NamespaceInfo("hl7.fhir.uv.cql", "http://hl7.org/fhir/uv/cql")
        )
        val sources =
            libraries +
                mapOf(
                    "FHIRHelpers|4.0.1" to resourceText("FHIRHelpers-4.0.1.cql"),
                    "FHIRCommon|2.0.0" to resourceText("FHIRCommon-2.0.0.cql"),
                )
        libraryManager.librarySourceLoader.registerProvider(
            object : LibrarySourceProvider {
                override fun getLibrarySource(libraryIdentifier: VersionedIdentifier): Source? =
                    sources["${libraryIdentifier.id}|${libraryIdentifier.version}"]?.let {
                        Buffer().apply { writeString(it) }
                    }
            }
        )
        return Compiled(CqlTranslator.fromText(source, libraryManager), source)
    }

    /** A compiled library, with the source it was compiled from. */
    private class Compiled(val translator: CqlTranslator, val source: String) {
        fun errorMessages(): List<String> = translator.errors.map { it.message.orEmpty() }
    }

    /**
     * Each line of [expectedResource] that is not blank or a `#` comment is one expected difference
     * or `[warning]`. On a mismatch, the actual list is written under `build/` for review.
     */
    private fun assertExpectedDifferences(
        expectedResource: String,
        published: Compiled,
        generated: Compiled,
        extensionUrls: Set<String>,
        warnings: List<String>,
    ) {
        assertEquals(emptyList<String>(), published.errorMessages(), "published library errors")
        val actual =
            differences(functions(published, extensionUrls), functions(generated, extensionUrls)) +
                warnings.sorted().map { "[warning] $it" }
        val expected =
            if (javaClass.getResource(expectedResource) == null) emptyList()
            else
                resourceText(expectedResource)
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
        if (actual.toSet() != expected.toSet()) writeActual(expectedResource, actual)
        assertEquals(
            emptyList<String>(),
            actual - expected.toSet(),
            "Differences not listed in $expectedResource",
        )
        assertEquals(
            emptyList<String>(),
            expected - actual.toSet(),
            "Differences listed in $expectedResource that no longer occur",
        )
    }

    private fun assertMatchesResource(resource: String, actual: String) {
        val expected =
            if (javaClass.getResource(resource) == null) null
            else resourceText(resource).replace("\r\n", "\n")
        if (expected != actual) writeActual(resource, listOf(actual.trimEnd()))
        assertEquals(expected, actual, "Generated source differs from $resource")
    }

    private fun writeActual(resource: String, lines: List<String>) {
        val out = File("build/common-library/$resource")
        out.parentFile.mkdirs()
        out.writeText(lines.joinToString("\n", postfix = "\n"))
    }

    /** A fluent function, with the url of the extension it reads, if it reads one. */
    private class Function(
        val name: String,
        val operands: List<DataType>,
        val resultType: String,
        val extensionUrl: String?,
        val isIgExtension: Boolean,
    ) {
        val signature: String
            get() = "$name(${operands.joinToString(", ")})"

        /** True if this function can be called on whatever [other] is called on. */
        fun covers(other: Function): Boolean {
            val mine = operands.firstOrNull()
            val theirs = other.operands.firstOrNull()
            return mine != null &&
                theirs != null &&
                extensionUrl == other.extensionUrl &&
                (theirs == mine || theirs.isSubTypeOf(mine))
        }

        /**
         * True if this function's operand is [other]'s or derives from it, as overloads resolve.
         */
        fun isAtLeastAsSpecificAs(other: Function): Boolean {
            val mine = operands.first()
            val theirs = other.operands.first()
            return mine == theirs || mine.isSubTypeOf(theirs)
        }
    }

    private fun functions(compiled: Compiled, extensionUrls: Set<String>): List<Function> {
        val lines = compiled.source.lines()
        return compiled.translator.translatedLibrary!!
            .library!!
            .statements!!
            .def
            .filterIsInstance<FunctionDef>()
            .filter { it.fluent == true }
            .map { def ->
                val text = definitionText(def, lines)
                val url =
                    URL_LITERAL.findAll(text)
                        .map { it.groupValues[1] }
                        .firstOrNull { it.contains("/StructureDefinition/") }
                Function(
                    name = def.name!!,
                    operands = def.operand.map { it.resultType!! },
                    resultType = def.resultType.toString(),
                    extensionUrl = url,
                    isIgExtension = url in extensionUrls,
                )
            }
    }

    private fun definitionText(def: ExpressionDef, lines: List<String>): String {
        val trackback = def.trackbacks.first()
        return lines.subList(trackback.startLine - 1, trackback.endLine).joinToString("\n")
    }

    /**
     * Lines describing how [generated] differs from [published], for the functions that read the
     * IG's extensions; other published functions are listed as hand-written. A published function
     * matches the generated one that reads the same extension on the same type or a type it derives
     * from, as a function on `FHIR.Patient` covers one on a Patient profile.
     */
    private fun differences(published: List<Function>, generated: List<Function>): List<String> {
        val matched = HashSet<Function>()
        val lines = ArrayList<String>()
        for (p in published) {
            when {
                !p.isIgExtension && p.extensionUrl != null ->
                    lines.add("[other extension] ${p.signature}: ${p.extensionUrl}")
                !p.isIgExtension -> lines.add("[hand-written] ${p.signature}")
                else -> {
                    val candidates = generated.filter { it.covers(p) }
                    val g =
                        candidates.firstOrNull { it.operands.first() == p.operands.first() }
                            ?: candidates.firstOrNull { c ->
                                candidates.all { c.isAtLeastAsSpecificAs(it) }
                            }
                            ?: candidates.firstOrNull()
                    if (g == null) {
                        lines.add("[only published] ${p.signature}: ${p.extensionUrl}")
                        continue
                    }
                    matched.add(g)
                    if (g.name != p.name) {
                        lines.add("[name] published ${p.signature}, generated ${g.signature}")
                    }
                    if (g.resultType != p.resultType) {
                        lines.add(
                            "[result type] ${g.signature}: published ${p.resultType}, " +
                                "generated ${g.resultType}"
                        )
                    }
                }
            }
        }
        for (g in generated) {
            if (g !in matched) lines.add("[only generated] ${g.signature}")
        }
        return lines.sorted().distinct()
    }

    companion object {
        private const val USCORE_SDS = "uscore-6.1.0-structuredefinitions.json"
        private const val QICORE_SDS = "qicore-6.0.0-structuredefinitions.json"
        private val URL_LITERAL = Regex("'(http[^']+)'")

        private val qiCoreIg =
            ImplementationGuideInfo(
                "QICore",
                "hl7.fhir.us.qicore",
                "6.0.0",
                "http://hl7.org/fhir/us/qicore",
            )
    }
}
