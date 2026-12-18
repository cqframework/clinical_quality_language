package org.cqframework.cql.modelinfo.fhir

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.hl7.elm_modelinfo.r1.ChoiceTypeSpecifier
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ClassInfoElement
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The rules for type definitions on a miniature core package: a few primitives and types, two
 * resources, a profile of each kind, a compartment and some search parameters; and on an IG that
 * defines a resource of its own. FhirBaseModelTests, in cqf-fhir-npm, checks the rules against the
 * whole of FHIR 4.0.1.
 */
internal class TypeDefinitionRulesTests {
    private fun build(settings: ModelInfoSettings = ModelInfoSettings()): ModelInfoBuilder =
        ModelInfoBuilder(
            ImplementationGuideInfo("FHIR", "test.core", "9.9.9", FHIR),
            CORE.map { StructureDefinition.fromJson(it) },
            ModelInfoClassResolver(emptyList()),
            settings,
            searchParameters = SEARCH_PARAMETERS.map { SearchParameterDefinition.fromJson(it) },
            compartments = COMPARTMENTS.map { CompartmentDefinition.fromJson(it) },
        )

    private val ModelInfo.classes: Map<String, ClassInfo>
        get() = typeInfo.filterIsInstance<ClassInfo>().associateBy { it.name!! }

    private fun ClassInfo.types(): Map<String, String?> =
        element.associate { e ->
            e.name!! to
                (e.elementType
                    ?: (e.elementTypeSpecifier as? ChoiceTypeSpecifier)?.let { "Choice" }
                    ?: "List")
        }

    @Test
    @Suppress("LongMethod")
    fun buildsClassesForTypesAndResources() {
        val model = build().build()
        val classes = model.classes
        assertEquals(
            setOf(
                "AdministrativeGender",
                "BackboneElement",
                "DomainResource",
                "Element",
                "Extension",
                "Patient",
                "Patient.Contact",
                "PatientProfile",
                "Quantity",
                "Resource",
                "SimpleQuantity",
                "code",
                "date",
                "integer",
                "positiveInt",
                "string",
                "uri",
            ),
            classes.keys,
            "no class for the extension or the logical model",
        )
        assertEquals("System.Any", classes.getValue("Element").baseType)
        assertEquals("System.Any", classes.getValue("Resource").baseType)
        assertEquals("FHIR.string", classes.getValue("code").baseType)
        assertEquals(mapOf("id" to "System.String"), classes.getValue("Element").types())
        assertEquals(
            mapOf("id" to "FHIR.id"),
            classes.getValue("Resource").types(),
            "an id, though the snapshot says string",
        )
        assertEquals(
            mapOf("url" to "FHIR.uri", "value" to "Choice"),
            classes.getValue("Extension").types(),
        )
        assertEquals(mapOf("value" to "System.Integer"), classes.getValue("positiveInt").types())
        assertEquals(mapOf("value" to "System.String"), classes.getValue("code").types())
        assertEquals(
            mapOf("value" to "FHIR.integer"),
            classes.getValue("SimpleQuantity").types(),
            "a profile restates the elements of its type",
        )
        assertEquals("Quantity", classes.getValue("SimpleQuantity").target)
        assertEquals("FHIR.Patient", classes.getValue("PatientProfile").baseType)
        assertEquals(
            mapOf(
                "gender" to "FHIR.AdministrativeGender",
                "birthDate" to "FHIR.date",
                "contact" to "List",
            ),
            classes.getValue("Patient").types(),
        )
        assertEquals(
            mapOf("gender" to "FHIR.AdministrativeGender", "contact" to "List"),
            classes.getValue("Patient.Contact").types(),
            "a content reference names the backbone class",
        )
        assertEquals(
            mapOf("value" to "System.String"),
            classes.getValue("AdministrativeGender").types(),
        )
        assertEquals(true, classes.getValue("Resource").retrievable, "abstract, but the root")
        assertEquals(false, classes.getValue("DomainResource").retrievable, "abstract")
        assertEquals(false, classes.getValue("Quantity").retrievable)
        assertEquals("Patient", classes.getValue("Patient").label, "the name, without a title")
        assertNull(classes.getValue("Patient").target, "a base class is its own target")
    }

    @Test
    fun declaresConversionsContextsAndRelationships() {
        val model = build().build()
        assertEquals(
            listOf(
                "FHIR.Quantity FHIRHelpers.ToQuantity System.Quantity",
                "FHIR.date FHIRHelpers.ToDate System.Date",
                "FHIR.integer FHIRHelpers.ToInteger System.Integer",
                "FHIR.string FHIRHelpers.ToString System.String",
                "FHIR.uri FHIRHelpers.ToString System.String",
                "FHIR.AdministrativeGender FHIRHelpers.ToString System.String",
            ),
            model.conversionInfo.map { "${it.fromType} ${it.functionName} ${it.toType}" },
        )
        assertEquals("Patient", model.patientClassName)
        assertEquals("birthDate.value", model.patientBirthDatePropertyName)
        assertEquals(
            listOf("Patient id FHIR.Patient birthDate.value"),
            model.contextInfo.map {
                "${it.name} ${it.keyElement} ${it.contextType!!.namespace}.${it.contextType!!.name} " +
                    it.birthDateElement
            },
            "one context per compartment code, from the definition that lists the most resources",
        )
        assertEquals(
            listOf("Patient contact", "Patient contact;contact.contact"),
            model.classes.getValue("Patient").contextRelationship.map {
                "${it.context} ${it.relatedKeyElement}"
            },
            "the element the search parameter searches; not the compartment's own {def}",
        )
        assertNull(model.targetUrl, "a model is not its own target")
        assertEquals(
            emptyList<Any>(),
            model.classes.getValue("Patient").search,
            "searches are metadata",
        )
    }

    @Test
    fun includesMetadataWhenAsked() {
        val model = build(ModelInfoSettings(includeMetadata = true)).build()
        val patient = model.classes.getValue("Patient")
        assertEquals(
            listOf(
                "birthdate birthDate System.DateTime",
                "gender gender System.Code",
                "link contact|contact.contact FHIR.Patient",
                "linked contact.where(resolve() is Patient) Choice",
            ),
            patient.search
                .map {
                    "${it.name} ${it.path} ${it.type ?: (it.typeSpecifier as? ChoiceTypeSpecifier)?.let { "Choice" }}"
                }
                .sorted(),
            "no search for an experimental or composite parameter, or one cast in its expression",
        )
        val gender = patient.element.single { it.name == "gender" }
        assertEquals("male | female", gender.description)
        assertEquals("The patient's gender", gender.definition)
        assertEquals("Not sex", gender.comment)
        assertEquals("AdministrativeGender", gender.binding!!.name)
        assertEquals("Required", gender.binding!!.strength!!.value())
        val contact = patient.element.single { it.name == "contact" }
        assertEquals(
            listOf("pat-1 ERROR Contact needs a gender: gender.exists()"),
            contact.constraint.map {
                "${it.name} ${it.severity} ${it.message}: ${it.expression.single().expression}"
            },
            "only the invariants this definition declares",
        )
    }

    @Test
    fun ignoresLabelsThatNameOtherClasses() {
        val builder =
            build(
                ModelInfoSettings(
                    profiles =
                        mapOf(
                            "$SD/Quantity" to ProfileSettings(label = "Patient"),
                            "$SD/uri" to ProfileSettings(label = "Link"),
                            "$SD/string" to ProfileSettings(label = "Link"),
                        )
                )
            )
        val classes = builder.build().classes
        assertEquals("Quantity", classes.getValue("Quantity").label)
        assertEquals("uri", classes.getValue("uri").label)
        assertEquals("string", classes.getValue("string").label)
        assertEquals(
            listOf(
                "Ignored label 'Link' for $SD/string: FHIR.uri has that name or label; using " +
                    "'string'",
                "Ignored label 'Link' for $SD/uri: FHIR.string has that name or label; using 'uri'",
                "Ignored label 'Patient' for $SD/Quantity: FHIR.Patient has that name or label; " +
                    "using 'Quantity'",
            ),
            builder.warnings.filter { it.startsWith("Ignored label") }.sorted(),
        )
    }

    /**
     * An IG that defines a resource of its own, a profile of it and a profile of a FHIR resource:
     * the resource gets a class built as FHIR's are, on FHIR's classes.
     */
    @Test
    fun buildsClassesForAnIgsOwnResources() {
        val builder =
            ModelInfoBuilder(
                ImplementationGuideInfo("Example", "example.fhir", "1.0.0", EXAMPLE),
                IG.map { StructureDefinition.fromJson(it) },
                ModelInfoClassResolver(listOf(fhirModel)),
            )
        val model = builder.build()
        val classes = model.classes
        assertEquals(
            setOf("PatientProfile", "Widget", "Widget.Part", "WidgetProfile", "WidgetStatus"),
            classes.keys,
        )
        val widget = classes.getValue("Widget")
        assertEquals("FHIR.DomainResource", widget.baseType)
        assertEquals(true, widget.retrievable)
        assertNull(widget.target)
        assertEquals(
            mapOf(
                "status" to "Example.WidgetStatus",
                "size" to "FHIR.Quantity",
                "category" to "List",
                "part" to "List",
            ),
            widget.types(),
        )
        assertEquals("category", widget.primaryCodePath, "no code or type, so its category")
        assertEquals("category", classes.getValue("WidgetProfile").primaryCodePath, "inherited")
        assertEquals(mapOf("name" to "FHIR.string"), classes.getValue("Widget.Part").types())
        assertEquals("FHIR.Element", classes.getValue("WidgetStatus").baseType)
        assertEquals("Example.Widget", classes.getValue("WidgetProfile").baseType)
        assertEquals(
            mapOf("status" to "Example.WidgetStatus"),
            classes.getValue("WidgetProfile").types(),
            "a profile keeps the enum type of the element it constrains",
        )
        assertEquals("FHIR.Patient", classes.getValue("PatientProfile").baseType)
        assertEquals(
            emptyList<Any>(),
            model.conversionInfo,
            "FHIRHelpers has no conversions for the IG's types",
        )
        assertEquals(
            listOf("System 1.0.0", "FHIR 4.0.1"),
            model.requiredModelInfo.map { "${it.name} ${it.version}" },
        )
        assertEquals("PatientProfile", model.patientClassName)
        assertEquals("birthDate", model.patientBirthDatePropertyName)
    }

    private fun buildIg(
        vararg extra: JsonObject,
        models: List<ModelInfo> = listOf(fhirModel),
        valueSetNames: (String) -> String? = { null },
    ): ModelInfoBuilder =
        ModelInfoBuilder(
            ImplementationGuideInfo("Example", "example.fhir", "1.0.0", EXAMPLE),
            (IG + extra).map { StructureDefinition.fromJson(it) },
            ModelInfoClassResolver(models),
            valueSetNames = valueSetNames,
        )

    private fun patientProfile(name: String, id: String = name, title: String? = null) =
        sd(
            name,
            "resource",
            base = "Patient",
            derivation = "constraint",
            type = "Patient",
            canonical = EXAMPLE,
            id = id,
            title = title,
        )

    @Test
    fun replacesDefaultLabelsThatClash() {
        val builder =
            buildIg(
                patientProfile("TitledPatient", title = "Patient"),
                patientProfile("FirstShared", title = "Shared Title"),
                patientProfile("SecondShared", title = "Shared Title"),
            )
        val classes = builder.build().classes
        assertEquals(
            "TitledPatient",
            classes.getValue("TitledPatient").label,
            "a label FHIR.Patient has as its name",
        )
        assertEquals("FirstShared", classes.getValue("FirstShared").label)
        assertEquals("SecondShared", classes.getValue("SecondShared").label)
        assertEquals(
            listOf(
                "Ignored label 'Patient' for $EXAMPLE/StructureDefinition/TitledPatient: " +
                    "FHIR.Patient has that name or label; using 'TitledPatient'",
                "Ignored label 'Shared Title' for $EXAMPLE/StructureDefinition/FirstShared: " +
                    "Example.SecondShared has that name or label; using 'FirstShared'",
                "Ignored label 'Shared Title' for $EXAMPLE/StructureDefinition/SecondShared: " +
                    "Example.FirstShared has that name or label; using 'SecondShared'",
            ),
            builder.warnings.filter { it.startsWith("Ignored label") }.sorted(),
        )
    }

    @Test
    fun numbersAClassNameItsIdCanNotTake() {
        val builder =
            buildIg(
                patientProfile("Bp Profile", id = "observation-bp"),
                patientProfile("Bp-Profile", id = "bp-profile"),
                patientProfile("ObservationBp", id = "observationbp"),
            )
        val identifiers = builder.build().classes.mapValues { it.value.identifier }
        assertEquals("$EXAMPLE/StructureDefinition/observationbp", identifiers["ObservationBp"])
        assertEquals("$EXAMPLE/StructureDefinition/observation-bp", identifiers["ObservationBp2"])
        assertEquals("$EXAMPLE/StructureDefinition/bp-profile", identifiers["BpProfile"])
        assertEquals(
            listOf(
                "$EXAMPLE/StructureDefinition/observation-bp is named Example.ObservationBp2: its " +
                    "name and its id give names other classes have"
            ),
            builder.warnings.filter { "is named" in it },
        )
    }

    @Test
    @Suppress("LongMethod")
    fun enumClassesTakeNamesNoOtherClassHas() {
        val builder =
            buildIg(
                sd(
                    "Gadget",
                    "resource",
                    El("Gadget.id", listOf("${SYSTEM}String"), base = "Resource.id"),
                    El(
                        "Gadget.kind",
                        listOf("code"),
                        binding = "required" to "WidgetProfile",
                        valueSet = "$EXAMPLE/ValueSet/kinds",
                    ),
                    El(
                        "Gadget.mode",
                        listOf("code"),
                        binding = "required" to "WidgetProfile",
                        valueSet = "$EXAMPLE/ValueSet/modes",
                    ),
                    El(
                        "Gadget.status",
                        listOf("code"),
                        binding = "required" to "status",
                        valueSet = "$EXAMPLE/ValueSet/statuses",
                    ),
                    El(
                        "Gadget.state",
                        listOf("code"),
                        binding = "required" to "Status",
                        valueSet = "$EXAMPLE/ValueSet/states",
                    ),
                    El(
                        "Gadget.phase",
                        listOf("code"),
                        binding = "required" to "Status",
                        valueSet = "$EXAMPLE/ValueSet/statuses|1.0.0",
                    ),
                    base = "DomainResource",
                    canonical = EXAMPLE,
                )
            )
        val classes = builder.build().classes
        assertEquals(
            mapOf(
                "kind" to "Example.WidgetProfileCodes",
                "mode" to "Example.WidgetProfile2",
                "status" to "Example.Status",
                "state" to "Example.Status2",
                "phase" to "Example.Status",
            ),
            classes.getValue("Gadget").types(),
            "status and phase bind the same value set",
        )
        assertEquals("Example.Widget", classes.getValue("WidgetProfile").baseType)
        assertEquals(
            listOf(
                "The enum class for binding Status ($EXAMPLE/ValueSet/states) is Example.Status2: " +
                    "Example.Status is the enum class for another binding",
                "The enum class for binding WidgetProfile ($EXAMPLE/ValueSet/kinds) is " +
                    "Example.WidgetProfileCodes: Example.WidgetProfile is another class",
                "The enum class for binding WidgetProfile ($EXAMPLE/ValueSet/modes) is " +
                    "Example.WidgetProfile2: Example.WidgetProfile is another class",
            ),
            builder.warnings.filter { it.startsWith("The enum class") }.sorted(),
        )
    }

    /**
     * A binding name another class has gives way to the bound ValueSet's name, as HAPI names its
     * enums, and two bindings of one value set share the class it names.
     */
    @Test
    fun enumClassesFallBackToTheirValueSetsNames() {
        fun code(name: String, binding: String, valueSet: String) =
            El(
                "Gadget.$name",
                listOf("code"),
                binding = "required" to binding,
                valueSet = "$EXAMPLE/ValueSet/$valueSet",
            )
        val builder =
            buildIg(
                sd(
                    "Gadget",
                    "resource",
                    El("Gadget.id", listOf("${SYSTEM}String"), base = "Resource.id"),
                    code("state", "GadgetState", "states"),
                    code("status", "Gadget", "states"),
                    code("combined", "GadgetState", "combined"),
                    code("kind", "Gadget", "kinds"),
                    base = "DomainResource",
                    canonical = EXAMPLE,
                ),
                valueSetNames =
                    mapOf(
                        "$EXAMPLE/ValueSet/states" to "GadgetState",
                        "$EXAMPLE/ValueSet/combined" to "GadgetCombined",
                    )::get,
            )
        val classes = builder.build().classes
        assertEquals(
            mapOf(
                "state" to "Example.GadgetState",
                "status" to "Example.GadgetState",
                "combined" to "Example.GadgetCombined",
                "kind" to "Example.GadgetCodes",
            ),
            classes.getValue("Gadget").types(),
            "status binds the value set state does; kind's value set has no known name",
        )
        assertEquals(
            listOf(
                "The enum class for binding Gadget ($EXAMPLE/ValueSet/kinds) is " +
                    "Example.GadgetCodes: Example.Gadget is another class",
                "The enum class for binding Gadget ($EXAMPLE/ValueSet/states) is " +
                    "Example.GadgetState: Example.Gadget is another class",
                "The enum class for binding GadgetState ($EXAMPLE/ValueSet/combined) is " +
                    "Example.GadgetCombined: Example.GadgetState is the enum class for another " +
                    "binding",
            ),
            builder.warnings.filter { it.startsWith("The enum class") }.sorted(),
        )
    }

    /**
     * A flattened model's classes have types of their own, not FHIR's: a profile built on one would
     * redeclare its elements with types the translator refuses, so the builder fails.
     */
    @Test
    fun failsToRedeclareAnElementWithAnIncompatibleType() {
        val flat =
            ModelInfo().also { model ->
                model.name = "Flat"
                model.version = "1.0.0"
                model.url = "http://example.org/flat"
                model.typeInfo =
                    mutableListOf(
                        ClassInfo().also {
                            it.namespace = "Flat"
                            it.name = "Patient"
                            it.identifier = "http://example.org/flat/StructureDefinition/patient"
                            it.baseType = "System.Any"
                            it.element =
                                mutableListOf(
                                    ClassInfoElement().also { e ->
                                        e.name = "active"
                                        e.elementType = "System.Boolean"
                                    }
                                )
                        }
                    )
            }
        val error =
            assertThrows<IllegalStateException> {
                buildIg(
                        sd(
                            "FlatPatientProfile",
                            "resource",
                            El("Patient.active", listOf("boolean")),
                            base = "http://example.org/flat/StructureDefinition/patient",
                            derivation = "constraint",
                            type = "Patient",
                            canonical = EXAMPLE,
                        ),
                        models = listOf(fhirModel, flat),
                    )
                    .build()
            }
        assertEquals(
            "Example.FlatPatientProfile.active is FHIR.boolean, which can't redeclare the " +
                "System.Boolean that Flat.Patient declares: " +
                "$EXAMPLE/StructureDefinition/FlatPatientProfile can't be built on Flat 1.0.0",
            error.message,
        )
    }

    @Test
    fun buildsFhirHelpers() {
        val helpers = FhirHelpersBuilder(build().build()).build()
        for (line in
            listOf(
                "library FHIRHelpers version '9.9.9'",
                "using FHIR version '9.9.9'",
                "define function ToValue(value Choice<string,\n        integer>):",
                "      when value is string then (value as string).value",
                "      when value is integer then (value as integer).value",
                "      else null",
                "define function ToString(value AdministrativeGender): value.value",
                "define function ToInteger(value integer): value.value",
                "define function ToDate(value date): value.value",
                "define function getValue(primitive uri) returns String: primitive.value",
                "define function resolve(reference String) returns Resource: external",
            )) {
            assertTrue(line in helpers, line)
        }
        assertFalse("ToInteger(value positiveInt)" in helpers, "positiveInt converts as an integer")
    }

    @Test
    fun namesEnumClassesFromBindingNames() {
        assertEquals("AdministrativeGender", enumClassName("AdministrativeGender"))
        assertEquals("Status", enumClassName("status"))
        assertEquals(
            "Messageheader_Response_Request",
            enumClassName("messageheader-response-request"),
        )
    }

    companion object {
        private const val FHIR = "http://hl7.org/fhir"
        private const val EXAMPLE = "http://example.org/fhir"
        private const val SD = "$FHIR/StructureDefinition"
        private const val SYSTEM = "http://hl7.org/fhirpath/System."

        @Suppress("LongParameterList")
        private class El(
            val path: String,
            val types: List<String> = emptyList(),
            val max: String = "1",
            val base: String = path,
            val fhirType: String? = null,
            val contentReference: String? = null,
            val binding: Pair<String, String>? = null,
            val valueSet: String? = null,
            val doc: Triple<String, String, String>? = null,
            val constraints: List<Pair<String, String?>> = emptyList(),
        )

        /** A StructureDefinition; [base] is a FHIR type's name, or a canonical url. */
        @Suppress("LongParameterList")
        private fun sd(
            name: String,
            kind: String,
            vararg elements: El,
            base: String? = null,
            derivation: String? = "specialization",
            type: String = name,
            abstract: Boolean = false,
            canonical: String = FHIR,
            id: String = name,
            title: String? = null,
        ): JsonObject = buildJsonObject {
            put("resourceType", "StructureDefinition")
            put("id", id)
            put("url", "$canonical/StructureDefinition/$id")
            put("name", name)
            title?.let { put("title", it) }
            put("kind", kind)
            put("abstract", abstract)
            put("type", type)
            base?.let { put("baseDefinition", if ("://" in it) it else "$SD/$it") }
            derivation?.let { put("derivation", it) }
            putJsonObject("snapshot") {
                putJsonArray("element") {
                    add(buildJsonObject { put("path", type) })
                    for (e in elements) add(element(e, "$canonical/StructureDefinition/$id"))
                }
            }
        }

        @Suppress("LongMethod")
        private fun element(e: El, sdUrl: String): JsonObject = buildJsonObject {
            put("path", e.path)
            put("max", e.max)
            putJsonObject("base") {
                put("path", e.base)
                put("max", e.max)
            }
            e.contentReference?.let { put("contentReference", it) }
            putJsonArray("type") {
                for (t in e.types) {
                    add(
                        buildJsonObject {
                            put("code", t)
                            e.fhirType?.let { f ->
                                putJsonArray("extension") {
                                    add(
                                        buildJsonObject {
                                            put("url", "$SD/structuredefinition-fhir-type")
                                            put("valueUrl", f)
                                        }
                                    )
                                }
                            }
                        }
                    )
                }
            }
            e.binding?.let { (strength, name) ->
                putJsonObject("binding") {
                    put("strength", strength)
                    put("description", "The codes")
                    e.valueSet?.let { put("valueSet", it) }
                    putJsonArray("extension") {
                        add(
                            buildJsonObject {
                                put("url", "$SD/elementdefinition-bindingName")
                                put("valueString", name)
                            }
                        )
                    }
                }
            }
            e.doc?.let { (short, definition, comment) ->
                put("short", short)
                put("definition", definition)
                put("comment", comment)
            }
            putJsonArray("constraint") {
                for ((key, source) in e.constraints) {
                    add(
                        buildJsonObject {
                            put("key", key)
                            put("severity", "error")
                            put("human", "Contact needs a gender")
                            put("expression", "gender.exists()")
                            put("source", source ?: sdUrl)
                        }
                    )
                }
            }
        }

        private fun primitive(name: String, system: String, base: String = "Element") =
            sd(
                name,
                "primitive-type",
                El("$name.id", listOf("${SYSTEM}String"), base = "Element.id"),
                El("$name.value", listOf("$SYSTEM$system")),
                base = base,
            )

        private val CORE: List<JsonObject> =
            listOf(
                sd(
                    "Element",
                    "complex-type",
                    El("Element.id", listOf("${SYSTEM}String"), fhirType = "string"),
                    derivation = null,
                ),
                sd("BackboneElement", "complex-type", base = "Element"),
                sd(
                    "Extension",
                    "complex-type",
                    El("Extension.url", listOf("${SYSTEM}String"), fhirType = "uri"),
                    El("Extension.value[x]", listOf("string", "integer")),
                    base = "Element",
                ),
                primitive("string", "String"),
                primitive("code", "String", base = "string"),
                primitive("uri", "String"),
                primitive("integer", "Integer"),
                // R4 gives positiveInt's value a string type
                primitive("positiveInt", "String", base = "integer"),
                primitive("date", "Date"),
                sd(
                    "Quantity",
                    "complex-type",
                    El("Quantity.value", listOf("integer")),
                    El("Quantity.unit", listOf("string")),
                    base = "Element",
                ),
                sd(
                    "SimpleQuantity",
                    "complex-type",
                    El("Quantity.value", listOf("integer")),
                    base = "Quantity",
                    derivation = "constraint",
                    type = "Quantity",
                ),
                sd(
                    "Resource",
                    "resource",
                    El("Resource.id", listOf("${SYSTEM}String"), fhirType = "string"),
                    derivation = null,
                    abstract = true,
                ),
                sd(
                    "DomainResource",
                    "resource",
                    El("DomainResource.id", listOf("${SYSTEM}String"), base = "Resource.id"),
                    base = "Resource",
                    abstract = true,
                ),
                sd(
                    "Patient",
                    "resource",
                    El("Patient.id", listOf("${SYSTEM}String"), base = "Resource.id"),
                    El(
                        "Patient.gender",
                        listOf("code"),
                        binding = "required" to "AdministrativeGender",
                        doc = Triple("male | female", "The patient's gender", "Not sex"),
                    ),
                    El("Patient.birthDate", listOf("date")),
                    El(
                        "Patient.contact",
                        listOf("BackboneElement"),
                        max = "*",
                        constraints = listOf("pat-1" to null, "ele-1" to "$SD/Element"),
                    ),
                    El("Patient.contact.id", listOf("${SYSTEM}String"), base = "Element.id"),
                    El(
                        "Patient.contact.gender",
                        listOf("code"),
                        binding = "required" to "AdministrativeGender",
                    ),
                    El("Patient.contact.contact", max = "*", contentReference = "#Patient.contact"),
                    base = "DomainResource",
                ),
                sd(
                    "PatientProfile",
                    "resource",
                    base = "Patient",
                    derivation = "constraint",
                    type = "Patient",
                ),
                sd(
                    "flag",
                    "complex-type",
                    base = "Extension",
                    derivation = "constraint",
                    type = "Extension",
                ),
                sd("Definition", "logical", base = "Element", derivation = null),
            )

        private val IG: List<JsonObject> =
            listOf(
                sd(
                    "Widget",
                    "resource",
                    El("Widget.id", listOf("${SYSTEM}String"), base = "Resource.id"),
                    El("Widget.status", listOf("code"), binding = "required" to "WidgetStatus"),
                    El("Widget.size", listOf("Quantity")),
                    El("Widget.category", listOf("CodeableConcept"), max = "*"),
                    El("Widget.part", listOf("BackboneElement"), max = "*"),
                    El("Widget.part.name", listOf("string")),
                    base = "DomainResource",
                    canonical = EXAMPLE,
                ),
                sd(
                    "WidgetProfile",
                    "resource",
                    El("Widget.status", listOf("code"), base = "Widget.status"),
                    base = "$EXAMPLE/StructureDefinition/Widget",
                    derivation = "constraint",
                    type = "Widget",
                    canonical = EXAMPLE,
                ),
                sd(
                    "PatientProfile",
                    "resource",
                    El("Patient.birthDate", listOf("date")),
                    base = "Patient",
                    derivation = "constraint",
                    type = "Patient",
                    canonical = EXAMPLE,
                ),
            )

        private fun searchParameter(
            code: String,
            type: String,
            expression: String?,
            target: List<String> = emptyList(),
            experimental: Boolean = false,
        ) = buildJsonObject {
            put("resourceType", "SearchParameter")
            put("url", "$FHIR/SearchParameter/Patient-$code")
            put("code", code)
            put("base", buildJsonArray { add(JsonPrimitive("Patient")) })
            put("type", type)
            expression?.let { put("expression", it) }
            put("target", buildJsonArray { target.forEach { add(JsonPrimitive(it)) } })
            put("experimental", experimental)
        }

        private val SEARCH_PARAMETERS =
            listOf(
                searchParameter("gender", "token", "Patient.gender"),
                searchParameter("birthdate", "date", "Patient.birthDate | Person.birthDate"),
                searchParameter(
                    "link",
                    "reference",
                    "Patient.contact | Patient.contact.contact",
                    listOf("Patient"),
                ),
                searchParameter(
                    "linked",
                    "reference",
                    "Patient.contact.where(resolve() is Patient)",
                    listOf("Patient", "Group"),
                ),
                searchParameter("cast", "token", "(Patient.gender as code)"),
                searchParameter("composite", "composite", "Patient"),
                searchParameter("trial", "string", "Patient.birthDate", experimental = true),
                searchParameter("none", "special", null),
            )

        private fun compartment(id: String, resources: Map<String, List<String>>) =
            buildJsonObject {
                put("resourceType", "CompartmentDefinition")
                put("url", "$FHIR/CompartmentDefinition/$id")
                put("code", "Patient")
                putJsonArray("resource") {
                    for ((code, params) in resources) {
                        add(
                            buildJsonObject {
                                put("code", code)
                                put(
                                    "param",
                                    buildJsonArray { params.forEach { add(JsonPrimitive(it)) } },
                                )
                            }
                        )
                    }
                }
            }

        private val COMPARTMENTS =
            listOf(
                compartment("example", mapOf("Patient" to listOf("gender"))),
                compartment(
                    "patient",
                    mapOf(
                        "Patient" to listOf("{def}", "linked", "link"),
                        "Observation" to listOf("subject"),
                    ),
                ),
            )
    }
}
