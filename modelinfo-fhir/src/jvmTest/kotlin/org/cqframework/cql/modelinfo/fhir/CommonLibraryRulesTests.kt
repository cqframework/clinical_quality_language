package org.cqframework.cql.modelinfo.fhir

import kotlinx.io.Buffer
import kotlinx.io.Source
import kotlinx.io.writeString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.cqframework.cql.cql2elm.CqlTranslator
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.LibrarySourceProvider
import org.cqframework.cql.cql2elm.ModelManager
import org.hl7.elm.r1.VersionedIdentifier
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The Common library rules on small hand-written extensions, for the cases US Core and QI-Core
 * don't reach. Every generated library must also compile.
 */
internal class CommonLibraryRulesTests {
    private val model = ModelInfo().withName("Test").withVersion("1.0.0").withUrl(BASE)

    private fun build(
        vararg definitions: StructureDefinition,
        settings: ModelInfoSettings = ModelInfoSettings(),
    ): CommonLibraryBuilder =
        CommonLibraryBuilder(
            model,
            definitions.toList(),
            ModelInfoClassResolver(listOf(fhirModel)),
            settings,
        )

    @Test
    fun skipsContextsWithNoFhirTypeAndWarns() {
        val builder =
            build(
                extension(
                    "flag",
                    contexts =
                        listOf(
                            "element" to "Patient.name",
                            "fhirpath" to "Patient",
                            "element" to "NoSuchType",
                            "element" to "Patient.noSuchElement",
                        ),
                    valueTypes = listOf("boolean"),
                )
            )
        val source = builder.build()
        assertTrue("define fluent function flag(humanName FHIR.HumanName):" in source, source)
        assertEquals(
            listOf(
                "Skipped context fhirpath 'Patient' of $BASE/flag",
                "Skipped context 'NoSuchType' of $BASE/flag: no FHIR type with extension",
                "Skipped context 'Patient.noSuchElement' of $BASE/flag: no FHIR type with extension",
            ),
            builder.warnings,
        )
        assertCompiles(source)
    }

    @Test
    fun settingsExcludeAndRenameExtensions() {
        val builder =
            build(
                extension("excluded", valueTypes = listOf("string")),
                extension("excludedByExtension", valueTypes = listOf("string"), isIncluded = false),
                extension("renamed", valueTypes = listOf("string")),
                settings =
                    ModelInfoSettings(
                        profiles =
                            mapOf(
                                "$BASE/excluded" to ProfileSettings(isIncluded = false),
                                "$BASE/renamed" to ProfileSettings(label = "nickname"),
                            )
                    ),
            )
        val source = builder.build()
        assertTrue("excluded" !in source.substringAfter("library"), source)
        assertTrue("define fluent function nickname(patient FHIR.Patient):" in source, source)
        assertCompiles(source)
    }

    @Test
    fun aLabelThatIsNotAnIdentifierIsQuoted() {
        val source =
            build(
                    extension("spaced", valueTypes = listOf("string")),
                    settings =
                        ModelInfoSettings(
                            profiles = mapOf("$BASE/spaced" to ProfileSettings(label = "my value"))
                        ),
                )
                .build()
        assertTrue("define fluent function \"my value\"(patient FHIR.Patient):" in source, source)
        assertCompiles(source)
    }

    @Test
    fun aSecondExtensionWithTheSameFunctionIsSkipped() {
        val builder =
            build(
                extension("first", name = "TestNoteExtension", valueTypes = listOf("string")),
                extension("second", name = "TestNote", valueTypes = listOf("markdown")),
            )
        val source = builder.build()
        assertEquals(1, Regex("define fluent function note\\(").findAll(source).count(), source)
        assertEquals(
            listOf("Skipped note(FHIR.Patient) for $BASE/second: $BASE/first already defines it"),
            builder.warnings,
        )
        assertCompiles(source)
    }

    @Test
    fun valuesWithSystemUnknownAndNoTypes() {
        val builder =
            build(
                extension(
                    "systemValue",
                    valueTypes = listOf("http://hl7.org/fhirpath/System.String"),
                ),
                extension("unknownValue", valueTypes = listOf("NoSuchType")),
                extension("noValue"),
                extension("singleNoValue"),
                profileSlicing("singleNoValue", max = "1"),
            )
        val source = builder.build()
        assertTrue(".value as System.String" in source, source)
        assertTrue(".value as FHIR.NoSuchType" in source, source)
        assertEquals(listOf("No FHIR type for value type 'NoSuchType'"), builder.warnings)
        assertTrue(
            "define fluent function noValue(patient FHIR.Patient):\n" +
                "  patient.extension E where E.url.value = '$BASE/noValue'\n" in source,
            source,
        )
        assertTrue(
            "define fluent function singleNoValue(patient FHIR.Patient):\n" +
                "  singleton from (patient.extension E where E.url.value = '$BASE/singleNoValue')\n" in
                source,
            source,
        )
    }

    @Test
    fun nestedSubExtensionsReturnTheExtension() {
        val source =
            build(
                    extension(
                        "nested",
                        subExtensions =
                            listOf(
                                SubExtension("part", max = "1", valueTypes = emptyList()),
                                SubExtension("parts", max = "*", valueTypes = emptyList()),
                                SubExtension("removed", max = "0", valueTypes = listOf("string")),
                                SubExtension("code", max = "1", valueTypes = listOf("code")),
                            ),
                    ),
                    profileSlicing("nested", max = "1"),
                )
                .build()
        assertTrue(
            "      part: singleton from (E.extension S where S.url.value = 'part'),\n" +
                "      parts: E.extension S where S.url.value = 'parts',\n" +
                "      \"code\": (singleton from (E.extension S where S.url.value = 'code'))" +
                ".value as FHIR.code\n" in source,
            source,
        )
        assertTrue("removed" !in source, source)
        assertCompiles(source)
    }

    @Test
    fun requiresTheFhirModel() {
        val builder =
            CommonLibraryBuilder(
                model,
                listOf(extension("flag", valueTypes = listOf("boolean"))),
                ModelInfoClassResolver(emptyList()),
            )
        assertThrows<IllegalArgumentException> { builder.build() }
    }

    private class SubExtension(val name: String, val max: String, val valueTypes: List<String>)

    @Suppress("LongParameterList", "LongMethod")
    private fun extension(
        id: String,
        name: String = "Test${id.replaceFirstChar { it.uppercaseChar() }}Extension",
        contexts: List<Pair<String, String>> = listOf("element" to "Patient"),
        valueTypes: List<String> = emptyList(),
        subExtensions: List<SubExtension> = emptyList(),
        isIncluded: Boolean? = null,
    ): StructureDefinition =
        StructureDefinition.fromJson(
            buildJsonObject {
                put("resourceType", "StructureDefinition")
                put("url", "$BASE/$id")
                put("name", name)
                put("type", "Extension")
                put("kind", "complex-type")
                put("derivation", "constraint")
                put("baseDefinition", "http://hl7.org/fhir/StructureDefinition/Extension")
                if (isIncluded != null) {
                    putJsonArray("extension") {
                        add(
                            buildJsonObject {
                                put("url", CQF_MODELINFO_EXTENSION_PREFIX + "isIncluded")
                                put("valueBoolean", isIncluded)
                            }
                        )
                    }
                }
                putJsonArray("context") {
                    for ((type, expression) in contexts) {
                        add(
                            buildJsonObject {
                                put("type", type)
                                put("expression", expression)
                            }
                        )
                    }
                }
                putJsonObject("snapshot") {
                    putJsonArray("element") {
                        add(element("Extension", "Extension"))
                        for (sub in subExtensions) {
                            val sliceId = "Extension.extension:${sub.name}"
                            add(element(sliceId, "Extension.extension", sub.name, sub.max))
                            add(
                                element(
                                    "$sliceId.url",
                                    "Extension.extension.url",
                                    fixedUri = sub.name,
                                )
                            )
                            add(
                                element(
                                    "$sliceId.value[x]",
                                    "Extension.extension.value[x]",
                                    max = if (sub.valueTypes.isEmpty()) "0" else "1",
                                    types = sub.valueTypes,
                                )
                            )
                        }
                        add(
                            element(
                                "Extension.value[x]",
                                "Extension.value[x]",
                                max = if (valueTypes.isEmpty()) "0" else "1",
                                types = valueTypes,
                            )
                        )
                    }
                }
            }
        )

    /** A Patient profile that slices the extension [id] with this [max]. */
    private fun profileSlicing(id: String, max: String): StructureDefinition =
        StructureDefinition.fromJson(
            buildJsonObject {
                put("resourceType", "StructureDefinition")
                put("url", "$BASE/patient-$id")
                put("name", "TestPatient")
                put("type", "Patient")
                put("kind", "resource")
                put("derivation", "constraint")
                put("baseDefinition", "http://hl7.org/fhir/StructureDefinition/Patient")
                putJsonObject("snapshot") {
                    putJsonArray("element") {
                        add(element("Patient", "Patient"))
                        add(
                            element(
                                "Patient.extension:$id",
                                "Patient.extension",
                                sliceName = id,
                                max = max,
                                types = listOf("Extension"),
                                profiles = listOf("$BASE/$id"),
                            )
                        )
                    }
                }
            }
        )

    @Suppress("LongParameterList")
    private fun element(
        id: String,
        path: String,
        sliceName: String? = null,
        max: String = "1",
        types: List<String> = emptyList(),
        profiles: List<String> = emptyList(),
        fixedUri: String? = null,
    ) = buildJsonObject {
        put("id", id)
        put("path", path)
        if (sliceName != null) put("sliceName", sliceName)
        put("min", 0)
        put("max", max)
        if (fixedUri != null) put("fixedUri", fixedUri)
        if (types.isNotEmpty()) {
            put(
                "type",
                buildJsonArray {
                    for (code in types) {
                        add(
                            buildJsonObject {
                                put("code", code)
                                if (profiles.isNotEmpty()) {
                                    put(
                                        "profile",
                                        buildJsonArray {
                                            profiles.forEach { add(JsonPrimitive(it)) }
                                        },
                                    )
                                }
                            }
                        )
                    }
                },
            )
        }
    }

    private fun assertCompiles(source: String) {
        val libraryManager = LibraryManager(ModelManager())
        libraryManager.librarySourceLoader.registerProvider(
            object : LibrarySourceProvider {
                override fun getLibrarySource(libraryIdentifier: VersionedIdentifier): Source? =
                    null
            }
        )
        val translator =
            CqlTranslator.fromSource(Buffer().apply { writeString(source) }, libraryManager)
        assertEquals(emptyList<String>(), translator.errors.map { it.message }, source)
    }

    companion object {
        private const val BASE = "http://example.org/fhir/StructureDefinition"
    }
}
