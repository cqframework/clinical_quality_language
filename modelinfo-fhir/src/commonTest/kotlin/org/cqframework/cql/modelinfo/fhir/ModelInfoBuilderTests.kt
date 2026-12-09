package org.cqframework.cql.modelinfo.fhir

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ClassInfoElement
import org.hl7.elm_modelinfo.r1.ContextInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.ModelSpecifier
import org.hl7.elm_modelinfo.r1.NamedTypeSpecifier

/**
 * The builder's rules on small StructureDefinitions, read from JSON, over a small FHIR model. Being
 * common code, these also run on JS.
 */
class ModelInfoBuilderTests {
    @Test
    fun readsABundleOfStructureDefinitions() {
        val sds = definitions()
        assertEquals(13, sds.size)
        val patientB = sds.single { it.name == "PatientB" }
        assertEquals("$IG/patient-a|1.0.0", patientB.baseDefinition)
        val value =
            sds.single { it.name == "ObsA" }.elements.single { it.path == "Observation.value" }
        assertEquals(listOf("$IG/qty-one", "$IG/qty-two"), value.types.single().profiles)
        assertEquals("*", value.baseMax)
    }

    @Test
    fun walksPastAnExcludedLocalProfile() {
        val obsA = classes().getValue("ObsA")
        assertEquals("Test.ObsC", obsA.baseType, "ObsB is excluded, so ObsA derives from ObsC")
        assertEquals("code", obsA.primaryCodePath)
    }

    @Test
    fun findsThePatientContextThroughAVersionedBaseDefinition() {
        val model = build()
        val patient = model.contextInfo.single { it.name == "Patient" }
        assertEquals("PatientA", patient.contextType!!.name)
        assertEquals("birthDate", patient.birthDateElement)
        assertEquals("PatientA", model.patientClassName)
    }

    @Test
    fun typesSeveralProfilesAsAChoiceWhereTheInheritedElementIsAChoice() {
        val amount = classes().getValue("ObsA").element.single { it.name == "amount" }
        assertEquals(
            ElementType.Choice(
                listOf(ElementType.Named("Test.QtyOne"), ElementType.Named("Test.QtyTwo"))
            ),
            ElementType.of(amount, "Test"),
        )
    }

    @Test
    fun keepsTheInheritedTypeForSeveralProfilesOfASingleType() {
        // A choice is not a subtype of a single type, so the translator would reject it as a
        // redeclaration (GeneratedModelLoadingTests loads this model)
        val builder = builder()
        val obsA = builder.build().typeInfo.map { it as ClassInfo }.single { it.name == "ObsA" }
        fun typeOf(name: String) = ElementType.of(obsA.element.single { it.name == name }, "Test")
        assertEquals(ElementType.Named("FHIR.CodeableConcept"), typeOf("code"))
        assertEquals(ElementType.ListOf(ElementType.Named("FHIR.Quantity")), typeOf("value"))
        assertEquals(
            listOf(
                "ObsA.code allows Test.CcOne, Test.CcTwo, but a choice can't redeclare " +
                    "FHIR.CodeableConcept, so it keeps FHIR.CodeableConcept",
                "ObsA.value allows Test.QtyOne, Test.QtyTwo, but a choice can't redeclare " +
                    "FHIR.Quantity, so it keeps FHIR.Quantity",
            ),
            builder.warnings.filter { it.startsWith("ObsA.") },
        )
    }

    @Test
    fun keepsProhibitedElementsWhenEmittingChangedOnly() {
        val obsC = classes(SETTINGS.copy(emitChangedOnly = true)).getValue("ObsC")
        assertEquals(listOf("note"), obsC.element.map { it.name }, "code is unchanged")
        assertEquals(true, obsC.element.single().prohibited)
    }

    @Test
    fun keepsAnElementSingularWhenTheClassItInheritsDeclaresItSingular() {
        val builder = builder()
        val obsD = builder.build().typeInfo.map { it as ClassInfo }.single { it.name == "ObsD" }
        assertEquals("FHIR.Reference", obsD.element.single { it.name == "focus" }.elementType)
        // Reported once, for ObsD, and not again for ObsE, which inherits it from ObsD
        assertEquals(
            listOf("ObsD.focus is singular, as Alpha.ObsX declares it, though its data is a list"),
            builder.warnings.filter { "is singular" in it },
        )
        assertEquals(
            "FHIR.Reference",
            classes().getValue("ObsE").element.single { it.name == "focus" }.elementType,
        )
    }

    @Test
    fun doesNotReportASingularElementThatIsNotEmitted() {
        // Under emitChangedOnly, ObsD.focus has the type it inherits, so it isn't emitted
        val builder = builder(SETTINGS.copy(emitChangedOnly = true))
        val obsD = builder.build().typeInfo.map { it as ClassInfo }.single { it.name == "ObsD" }
        assertTrue(obsD.element.none { it.name == "focus" })
        assertEquals(emptyList(), builder.warnings.filter { "is singular" in it })
    }

    @Test
    fun dropsABackboneClassThatOnlyReferencesItselfWhenEmittingChangedOnly() {
        // ObsF.Component changes nothing but names itself, as QuestionnaireResponse's item and
        // answer name each other, so it is dropped, and with it ObsF's component element
        val changedOnly = classes(SETTINGS.copy(emitChangedOnly = true))
        assertTrue("ObsF.Component" !in changedOnly, changedOnly.keys.toString())
        assertTrue(changedOnly.getValue("ObsF").element.none { it.name == "component" })

        // ObsG.Component changes code, so it stays, deriving from what ObsF.Component stood in for
        val obsGComponent = changedOnly.getValue("ObsG.Component")
        assertEquals(FHIR_COMPONENT, obsGComponent.baseType)
        assertEquals(
            ElementType.ListOf(ElementType.Named("Test.ObsG.Component")),
            ElementType.of(obsGComponent.element.single { it.name == "component" }, "Test"),
        )

        // Restated, ObsG.Component derives from ObsF.Component
        assertEquals("Test.ObsF.Component", classes().getValue("ObsG.Component").baseType)
    }

    @Test
    fun ordersRequiredModelsByDependency() {
        // ObsD, read first, derives from Alpha.ObsX; Alpha requires FHIR
        assertEquals(listOf("System", "FHIR", "Alpha"), build().requiredModelInfo.map { it.name })
    }

    private fun builder(settings: ModelInfoSettings = SETTINGS) =
        ModelInfoBuilder(
            ImplementationGuideInfo("Test", "example.test", "1.0.0", "http://example.org/fhir"),
            definitions(),
            ModelInfoClassResolver(listOf(fhirModel(), alphaModel())),
            settings,
        )

    private fun build(settings: ModelInfoSettings = SETTINGS): ModelInfo = builder(settings).build()

    private fun classes(settings: ModelInfoSettings = SETTINGS): Map<String, ClassInfo> =
        build(settings).typeInfo.map { it as ClassInfo }.associateBy { it.name!! }

    private fun definitions(): List<StructureDefinition> =
        resourcesOf(bundle(BUNDLE_ENTRIES)).map { StructureDefinition.fromJson(it) }

    companion object {
        /**
         * The test model built with [settings], after the models it builds on, for loading through
         * the translator (in GeneratedModelLoadingTests).
         */
        internal fun buildTestModels(settings: ModelInfoSettings = SETTINGS): List<ModelInfo> =
            listOf(fhirModel(), alphaModel(), ModelInfoBuilderTests().build(settings))

        private const val IG = "http://example.org/fhir/StructureDefinition"
        private const val FHIR_SD = "http://hl7.org/fhir/StructureDefinition"
        private const val FHIR_COMPONENT = "FHIR.Observation.Component"

        private val SETTINGS =
            ModelInfoSettings(
                profiles =
                    mapOf(
                        "$IG/obs-b" to ProfileSettings(isIncluded = false),
                        "$IG/obs-c" to ProfileSettings(primaryCodePath = "code"),
                    )
            )

        private fun element(
            path: String,
            type: String?,
            max: String = "1",
            baseMax: String = max,
            profiles: List<String> = emptyList(),
        ): String {
            val typeJson =
                type?.let {
                    val profileJson = profiles.joinToString(",", "[", "]") { p -> "\"$p\"" }
                    ""","type":[{"code":"$it","profile":$profileJson}]"""
                } ?: ""
            return """{"id":"$path","path":"$path","min":0,"max":"$max",""" +
                """"base":{"path":"$path","max":"$baseMax"}$typeJson}"""
        }

        /** A list-valued element defined by the element at [reference], e.g. `#a.b`. */
        private fun contentReference(path: String, reference: String): String =
            element(path, null, max = "*").removeSuffix("}") +
                ""","contentReference":"$reference"}"""

        /** A profile whose url is the IG's, with its name in kebab case: ObsA is `.../obs-a`. */
        private fun sd(
            name: String,
            type: String,
            base: String,
            vararg elements: String,
            kind: String = "resource",
        ): String {
            val url = "$IG/" + name.replace(Regex("(?<=[a-z])(?=[A-Z])"), "-").lowercase()
            return """{"resourceType":"StructureDefinition","url":"$url","name":"$name",""" +
                """"type":"$type","kind":"$kind","abstract":false,"derivation":"constraint",""" +
                """"baseDefinition":"$base","snapshot":{"element":[""" +
                (listOf(element(type, null)) + elements).joinToString(",") +
                "]}}"
        }

        private fun bundle(entries: List<String>): String =
            """{"resourceType":"Bundle","entry":[""" +
                entries.joinToString(",") { """{"resource":$it}""" } +
                "]}"

        private val BUNDLE_ENTRIES =
            listOf(
                // Read first, so its base's model is used first
                sd(
                    "ObsD",
                    "Observation",
                    "http://alpha.org/StructureDefinition/obs-x",
                    element("Observation.focus", "Reference", max = "*"),
                ),
                sd("PatientA", "Patient", "$FHIR_SD/Patient", element("Patient.birthDate", "date")),
                sd(
                    "PatientB",
                    "Patient",
                    "$IG/patient-a|1.0.0",
                    element("Patient.birthDate", "date"),
                ),
                sd(
                    "ObsC",
                    "Observation",
                    "$FHIR_SD/Observation",
                    element("Observation.code", "CodeableConcept"),
                    element("Observation.note", "Annotation", max = "0", baseMax = "*"),
                ),
                sd(
                    "ObsB",
                    "Observation",
                    "$IG/obs-c",
                    element("Observation.code", "CodeableConcept"),
                ),
                sd(
                    "ObsA",
                    "Observation",
                    "$IG/obs-b",
                    // Several profiles of a single type, which a choice can't redeclare
                    element(
                        "Observation.code",
                        "CodeableConcept",
                        profiles = listOf("$IG/cc-one", "$IG/cc-two"),
                    ),
                    element(
                        "Observation.value",
                        "Quantity",
                        max = "*",
                        profiles = listOf("$IG/qty-one", "$IG/qty-two"),
                    ),
                    // Several profiles where the inherited element is a choice
                    element(
                        "Observation.amount[x]",
                        "Quantity",
                        profiles = listOf("$IG/qty-one", "$IG/qty-two"),
                    ),
                ),
                sd("QtyOne", "Quantity", "$FHIR_SD/Quantity", kind = "complex-type"),
                sd("QtyTwo", "Quantity", "$FHIR_SD/Quantity", kind = "complex-type"),
                sd("CcOne", "CodeableConcept", "$FHIR_SD/CodeableConcept", kind = "complex-type"),
                sd("CcTwo", "CodeableConcept", "$FHIR_SD/CodeableConcept", kind = "complex-type"),
                // Inherits ObsD's singular focus, so it isn't reported again
                sd(
                    "ObsE",
                    "Observation",
                    "$IG/obs-d",
                    element("Observation.focus", "Reference", max = "*"),
                ),
                // A backbone that changes nothing but references itself
                sd(
                    "ObsF",
                    "Observation",
                    "$FHIR_SD/Observation",
                    element("Observation.component", "BackboneElement", max = "*"),
                    element("Observation.component.code", "CodeableConcept"),
                    contentReference("Observation.component.component", "#Observation.component"),
                ),
                // Changes the backbone ObsF's restates, so its backbone class derives from ObsF's
                sd(
                    "ObsG",
                    "Observation",
                    "$IG/obs-f",
                    element("Observation.component", "BackboneElement", max = "*"),
                    element(
                        "Observation.component.code",
                        "CodeableConcept",
                        profiles = listOf("$IG/cc-one"),
                    ),
                    contentReference("Observation.component.component", "#Observation.component"),
                ),
            )

        private fun classInfo(
            namespace: String,
            name: String,
            baseType: String?,
            identifier: String?,
            vararg elements: Pair<String, String>,
        ): ClassInfo =
            ClassInfo().also { c ->
                c.namespace = namespace
                c.name = name
                c.baseType = baseType
                c.identifier = identifier
                c.retrievable = identifier != null
                c.element =
                    elements
                        .map { (n, t) ->
                            ClassInfoElement().also { e ->
                                e.name = n
                                ElementType.Named(t).applyTo(e)
                            }
                        }
                        .toMutableList()
            }

        private fun fhirModel(): ModelInfo =
            ModelInfo().also { m ->
                m.name = "FHIR"
                m.version = "4.0.1"
                m.url = "http://hl7.org/fhir"
                m.typeInfo =
                    mutableListOf(
                        classInfo("FHIR", "Element", null, null),
                        classInfo("FHIR", "date", "FHIR.Element", null),
                        classInfo("FHIR", "CodeableConcept", "FHIR.Element", null),
                        classInfo("FHIR", "Annotation", "FHIR.Element", null),
                        classInfo("FHIR", "Reference", "FHIR.Element", null),
                        classInfo("FHIR", "Quantity", "FHIR.Element", null),
                        classInfo("FHIR", "Patient", null, null, "birthDate" to "FHIR.date"),
                        fhirObservation(),
                        fhirObservationComponent(),
                    )
                m.contextInfo =
                    mutableListOf(
                        ContextInfo().also {
                            it.name = "Patient"
                            it.keyElement = "id"
                            it.contextType =
                                NamedTypeSpecifier().also { t ->
                                    t.namespace = "FHIR"
                                    t.name = "Patient"
                                }
                        }
                    )
            }

        private fun classElement(name: String, type: ElementType): ClassInfoElement =
            ClassInfoElement().also {
                it.name = name
                type.applyTo(it)
            }

        private fun named(name: String) = ElementType.Named(name)

        private fun listType(name: String) = ElementType.ListOf(named(name))

        private fun fhirObservation(): ClassInfo =
            classInfo("FHIR", "Observation", null, null).also {
                it.element =
                    mutableListOf(
                        classElement("code", named("FHIR.CodeableConcept")),
                        classElement("note", listType("FHIR.Annotation")),
                        classElement("value", listType("FHIR.Quantity")),
                        classElement("focus", listType("FHIR.Reference")),
                        classElement(
                            "amount",
                            ElementType.Choice(
                                listOf(named("FHIR.Quantity"), named("FHIR.CodeableConcept"))
                            ),
                        ),
                        classElement("component", listType(FHIR_COMPONENT)),
                    )
            }

        /** FHIR's Observation.Component, which, unlike the real one, can nest. */
        private fun fhirObservationComponent(): ClassInfo =
            classInfo("FHIR", FHIR_COMPONENT.removePrefix("FHIR."), "FHIR.Element", null).also {
                it.element =
                    mutableListOf(
                        classElement("code", named("FHIR.CodeableConcept")),
                        classElement("component", listType(FHIR_COMPONENT)),
                    )
            }

        /** A published model, built on FHIR, that declares Observation.focus singular. */
        private fun alphaModel(): ModelInfo =
            ModelInfo().also { m ->
                m.name = "Alpha"
                m.version = "1.0.0"
                m.url = "http://alpha.org"
                m.requiredModelInfo =
                    mutableListOf(ModelSpecifier().withName("FHIR").withVersion("4.0.1"))
                m.typeInfo =
                    mutableListOf(
                        classInfo(
                            "Alpha",
                            "ObsX",
                            "FHIR.Observation",
                            "http://alpha.org/StructureDefinition/obs-x",
                            "focus" to "FHIR.Reference",
                        )
                    )
            }
    }
}
