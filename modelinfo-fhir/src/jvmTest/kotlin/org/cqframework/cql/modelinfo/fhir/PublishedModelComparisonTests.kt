package org.cqframework.cql.modelinfo.fhir

import java.io.File
import kotlinx.io.asSource
import kotlinx.io.buffered
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.serializing.parseModelInfoXml
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Builds US Core 6.1.0 and US Quality Core 0.5.0 from their packages' StructureDefinitions and
 * compares them, class by class, with the model infos the IGs publish (us-cql-ig's `USCore
 * 6.1.0-derived`, built by cqf-tooling, and US Quality Core's own). Every difference is listed,
 * with the reason for it, in an `*-expected-differences.txt` file next to the fixtures; the test
 * fails on any difference not listed there, and on any listed one that no longer occurs.
 *
 * The StructureDefinitions are cut down to the fields the builder reads.
 */
internal class PublishedModelComparisonTests {
    @Test
    fun usCore() {
        val builder = usCoreBuilder()
        val generated = builder.build()

        assertEquals("USCore", generated.name)
        assertEquals("6.1.0", generated.version, "version is taken as given by the settings")
        assertEquals("http://hl7.org/fhir/us/core", generated.url)
        assertEquals("http://hl7.org/fhir", generated.targetUrl)
        assertEquals("USCore", generated.targetQualifier)
        assertEquals("PatientProfile", generated.patientClassName)
        assertEquals("birthDate", generated.patientBirthDatePropertyName)
        assertEquals(
            listOf("System 1.0.0", "FHIR 4.0.1"),
            generated.requiredModelInfo.map { "${it.name} ${it.version}" },
        )
        assertEquals(
            listOf(
                "Practitioner=PractitionerProfile",
                "Device=ImplantableDeviceProfile",
                "Patient=PatientProfile",
                "Encounter=EncounterProfile",
                "RelatedPerson=RelatedPersonProfile",
            ),
            generated.contextInfo.map { "${it.name}=${it.contextType!!.name}" },
        )

        assertExpectedDifferences(
            "uscore-6.1.0-expected-differences.txt",
            modelInfoResource("uscore-modelinfo-6.1.0-derived.xml"),
            generated,
            extensionUrls("uscore-6.1.0-structuredefinitions.json"),
            builder.warnings,
        )
    }

    /** A reference to another profile's backbone class shows as a difference. */
    @Test
    fun comparisonSeesAnotherProfilesBackboneClass() {
        val published = modelInfoResource("uscore-modelinfo-6.1.0-derived.xml")
        val generated = usCoreBuilder().build()
        val extensions = extensionUrls("uscore-6.1.0-structuredefinitions.json")
        val before = ModelComparison(published, generated, extensions).differenceLines()
        val referenceRange =
            generated.typeInfo
                .filterIsInstance<ClassInfo>()
                .single { it.name == "BMIProfile.Component" }
                .element
                .single { it.name == "referenceRange" }
        referenceRange.elementTypeSpecifier = null
        ElementType.ListOf(ElementType.Named("USCore.VitalSignsProfile.ReferenceRange"))
            .applyTo(referenceRange)
        val after = ModelComparison(published, generated, extensions).differenceLines()
        assertEquals(
            listOf(
                "[element type] Observation.Component: referenceRange: published " +
                    "List<USCore.Observation.ReferenceRange>, generated " +
                    "List<USCore.VitalSignsProfile.ReferenceRange>"
            ),
            after - before.toSet(),
        )
    }

    /** A base type that is another profile's backbone class shows as a difference too. */
    @Test
    fun comparisonSeesAnotherProfilesBackboneClassAsABaseType() {
        val published = modelInfoResource("uscore-modelinfo-6.1.0-derived.xml")
        val generated = usCoreBuilder().build()
        val extensions = extensionUrls("uscore-6.1.0-structuredefinitions.json")
        val before = ModelComparison(published, generated, extensions).differenceLines()
        generated.typeInfo
            .filterIsInstance<ClassInfo>()
            .single { it.name == "BMIProfile.Component" }
            .baseType = "USCore.BloodPressureProfile.Component"
        val after = ModelComparison(published, generated, extensions).differenceLines()
        assertEquals(
            listOf(
                "[baseType] Observation.Component: published FHIR.Observation.Component, " +
                    "generated USCore.BloodPressureProfile.Component"
            ),
            after - before.toSet(),
        )
    }

    @Test
    fun usQualityCore() {
        val builder =
            ModelInfoBuilder(
                usQualityCoreIg,
                structureDefinitions("usqualitycore-0.5.0-structuredefinitions.json"),
                ModelInfoClassResolver(
                    listOf(fhirModel, modelInfoResource("uscore-modelinfo-6.1.0-derived.xml"))
                ),
            )
        val generated = builder.build()

        assertEquals("USQualityCore", generated.name)
        assertEquals("0.5.0", generated.version)
        assertEquals("http://fhir.org/guides/onc/us-quality-core", generated.url)
        assertEquals("usqualitycore", generated.targetQualifier)
        assertEquals("Patient", generated.patientClassName)
        assertEquals(
            listOf("System 1.0.0", "FHIR 4.0.1", "USCore 6.1.0-derived"),
            generated.requiredModelInfo.map { "${it.name} ${it.version}" },
        )
        assertEquals(
            listOf(
                "Practitioner=Practitioner",
                "Device=Device",
                "Patient=Patient",
                "Encounter=Encounter",
                "RelatedPerson=RelatedPerson",
            ),
            generated.contextInfo.map { "${it.name}=${it.contextType!!.name}" },
        )

        assertExpectedDifferences(
            "usqualitycore-0.5.0-expected-differences.txt",
            modelInfoResource("usqualitycore-modelinfo-0.5.0.xml"),
            generated,
            extensionUrls("usqualitycore-0.5.0-structuredefinitions.json"),
            builder.warnings,
        )
    }

    private fun extensionUrls(resource: String): Set<String> =
        structureDefinitions(resource).filter { it.isExtension }.map { it.url }.toSet()

    /**
     * Each line of [expectedResource] that is not blank or a `#` comment is one expected difference
     * or `[warning]`. On a mismatch, the actual list is written under `build/` for review.
     */
    private fun assertExpectedDifferences(
        expectedResource: String,
        published: ModelInfo,
        generated: ModelInfo,
        extensionUrls: Set<String>,
        warnings: List<String>,
    ) {
        val actual =
            ModelComparison(published, generated, extensionUrls).differenceLines() +
                warnings.sorted().map { "[warning] $it" }
        val expected =
            resourceText(expectedResource)
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
        if (actual.toSet() != expected.toSet()) {
            val out = File("build/model-comparison/$expectedResource")
            out.parentFile.mkdirs()
            out.writeText(actual.joinToString("\n", postfix = "\n"))
        }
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
}

internal fun resourceText(path: String): String =
    requireNotNull(PublishedModelComparisonTests::class.java.getResourceAsStream(path)) {
            "Missing test resource $path"
        }
        .readBytes()
        .decodeToString()

internal fun modelInfoResource(path: String): ModelInfo =
    parseModelInfoXml(
        requireNotNull(PublishedModelComparisonTests::class.java.getResourceAsStream(path)) {
                "Missing test resource $path"
            }
            .asSource()
            .buffered()
    )

internal fun structureDefinitions(resource: String): List<StructureDefinition> =
    resourcesOf(resourceText(resource))
        .filter { it.string("resourceType") == "StructureDefinition" }
        .map { StructureDefinition.fromJson(it) }

internal val fhirModel: ModelInfo by lazy {
    modelInfoResource("/org/hl7/fhir/fhir-modelinfo-4.0.1.xml")
}

internal val usCoreIg =
    ImplementationGuideInfo("USCore", "hl7.fhir.us.core", "6.1.0", "http://hl7.org/fhir/us/core")

internal val usQualityCoreIg =
    ImplementationGuideInfo(
        "USQualityCore",
        "fhir.onc.us-quality-core",
        "0.5.0",
        "http://fhir.org/guides/onc/us-quality-core",
    )

internal val usCoreSettings: ModelInfoSettings by lazy {
    ModelInfoSettings.fromParametersJson(resourceText("uscore-6.1.0-modelinfo-settings.json"))
}

internal fun usCoreBuilder(settings: ModelInfoSettings = usCoreSettings): ModelInfoBuilder =
    ModelInfoBuilder(
        usCoreIg,
        structureDefinitions("uscore-6.1.0-structuredefinitions.json"),
        ModelInfoClassResolver(listOf(fhirModel)),
        settings,
    )
