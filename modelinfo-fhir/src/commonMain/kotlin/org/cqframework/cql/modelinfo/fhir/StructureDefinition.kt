package org.cqframework.cql.modelinfo.fhir

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** Prefix of the `cqf-modelInfo-*` extensions defined by the Using CQL with FHIR IG. */
internal const val CQF_MODELINFO_EXTENSION_PREFIX =
    "http://hl7.org/fhir/StructureDefinition/cqf-modelInfo-"

/**
 * The parts of a FHIR StructureDefinition that the ModelInfo rules read. Only the snapshot is read;
 * a StructureDefinition without one must have its snapshot generated before it gets here.
 */
@Suppress("LongParameterList")
class StructureDefinition(
    val url: String,
    val name: String,
    val title: String?,
    val type: String,
    val kind: String,
    val isAbstract: Boolean,
    val baseDefinition: String?,
    val derivation: String?,
    /** The `cqf-modelInfo-*` extensions, keyed by the part of the url after the prefix. */
    val modelInfoExtensions: Map<String, JsonElement>,
    val elements: List<ElementDefinition>,
    /** For an extension definition, where the extension may be used. */
    val contexts: List<ExtensionContext> = emptyList(),
    val id: String? = null,
) {
    val isExtension: Boolean
        get() = type == "Extension" && derivation == "constraint"

    /**
     * True if this defines a type (a resource, data type or primitive) rather than constraining
     * one. `Element` and `Resource`, which derive from nothing, have no derivation.
     */
    val isSpecialization: Boolean
        get() = derivation != "constraint"

    override fun toString(): String = url

    companion object {
        fun fromJson(json: String): StructureDefinition =
            fromJson(Json.parseToJsonElement(json).jsonObject)

        fun fromJson(json: JsonObject): StructureDefinition {
            require(json.string("resourceType") == "StructureDefinition") {
                "Expected a StructureDefinition, found ${json.string("resourceType")}"
            }
            val url = json.requireString("url")
            val snapshot =
                requireNotNull(json["snapshot"]?.jsonObject) {
                    "StructureDefinition $url has no snapshot"
                }
            return StructureDefinition(
                url = url,
                name = json.requireString("name"),
                title = json.string("title"),
                type = json.requireString("type"),
                kind = json.requireString("kind"),
                isAbstract = json.boolean("abstract") ?: false,
                baseDefinition = json.string("baseDefinition"),
                derivation = json.string("derivation"),
                modelInfoExtensions = modelInfoExtensions(json),
                elements =
                    snapshot.array("element").map { ElementDefinition.fromJson(it.jsonObject) },
                contexts =
                    json.array("context").mapNotNull { context ->
                        val obj = context.jsonObject
                        val type = obj.string("type") ?: return@mapNotNull null
                        val expression = obj.string("expression") ?: return@mapNotNull null
                        ExtensionContext(type, expression)
                    },
                id = json.string("id"),
            )
        }
    }
}

/** The parts of an ElementDefinition that the ModelInfo rules read. */
@Suppress("LongParameterList")
class ElementDefinition(
    val id: String,
    val path: String,
    val sliceName: String?,
    val min: Int?,
    val max: String?,
    val types: List<TypeRef>,
    val contentReference: String?,
    /** `base.path`: the element this one constrains, in the resource or type that defines it. */
    val basePath: String?,
    /** `base.max`: the cardinality of the element where it is defined. */
    val baseMax: String?,
    /** `fixedUri` or `patternUri`, as an extension's `url` element carries it. */
    val fixedUri: String? = null,
    val isModifier: Boolean = false,
    val binding: ElementBinding? = null,
    val short: String? = null,
    val definition: String? = null,
    val comment: String? = null,
    val constraints: List<ElementConstraint> = emptyList(),
) {
    /** True for a slice, or for any element inside a slice. */
    val isInSlice: Boolean
        get() = id.contains(':')

    override fun toString(): String = id

    companion object {
        fun fromJson(json: JsonObject): ElementDefinition {
            val path = json.requireString("path")
            val base = json["base"]?.jsonObject
            return ElementDefinition(
                id = json.string("id") ?: path,
                path = path,
                sliceName = json.string("sliceName"),
                min = (json["min"] as? JsonPrimitive)?.intOrNull,
                max = json.string("max"),
                types = json.array("type").map { TypeRef.fromJson(it.jsonObject) },
                contentReference = json.string("contentReference"),
                basePath = base?.string("path"),
                baseMax = base?.string("max"),
                fixedUri = json.string("fixedUri") ?: json.string("patternUri"),
                isModifier = json.boolean("isModifier") ?: false,
                binding = json["binding"]?.jsonObject?.let { ElementBinding.fromJson(it) },
                short = json.string("short"),
                definition = json.string("definition"),
                comment = json.string("comment"),
                constraints =
                    json.array("constraint").mapNotNull {
                        ElementConstraint.fromJson(it.jsonObject)
                    },
            )
        }
    }
}

/**
 * A `StructureDefinition.context`: where an extension may be used. For type `element`, the
 * expression is an element path such as `Patient` or `Encounter.diagnosis`.
 */
data class ExtensionContext(val type: String, val expression: String)

/** An `ElementDefinition.binding`. */
class ElementBinding(
    /** `required`, `extensible`, `preferred` or `example`. */
    val strength: String,
    /**
     * The `elementdefinition-bindingName` extension: the name of the value set's codes as a type.
     */
    val name: String?,
    val description: String?,
    val valueSet: String?,
) {
    companion object {
        private const val BINDING_NAME =
            "http://hl7.org/fhir/StructureDefinition/elementdefinition-bindingName"

        fun fromJson(json: JsonObject): ElementBinding? {
            val strength = json.string("strength") ?: return null
            return ElementBinding(
                strength = strength,
                name =
                    json
                        .array("extension")
                        .map { it.jsonObject }
                        .firstOrNull { it.string("url") == BINDING_NAME }
                        ?.value()
                        ?.asString(),
                description = json.string("description"),
                valueSet = json.string("valueSet"),
            )
        }
    }
}

/** An `ElementDefinition.constraint`: an invariant. */
class ElementConstraint(
    val key: String,
    val severity: String,
    val human: String,
    val expression: String?,
    /** The StructureDefinition that defines the invariant, if not the one it appears in. */
    val source: String?,
) {
    companion object {
        fun fromJson(json: JsonObject): ElementConstraint? =
            ElementConstraint(
                key = json.string("key") ?: return null,
                severity = json.string("severity") ?: return null,
                human = json.string("human") ?: return null,
                expression = json.string("expression"),
                source = json.string("source"),
            )
    }
}

/** An `ElementDefinition.type`. */
class TypeRef(
    val code: String,
    val profiles: List<String>,
    val targetProfiles: List<String>,
    /**
     * For a FHIRPath system type, such as `Resource.id`'s, the FHIR type the element has in
     * instances: the `structuredefinition-fhir-type` extension.
     */
    val fhirType: String? = null,
) {
    override fun toString(): String = code

    companion object {
        private const val FHIR_TYPE =
            "http://hl7.org/fhir/StructureDefinition/structuredefinition-fhir-type"

        fun fromJson(json: JsonObject): TypeRef =
            TypeRef(
                code = json.requireString("code"),
                profiles = json.array("profile").map { (it as JsonPrimitive).content },
                targetProfiles = json.array("targetProfile").map { (it as JsonPrimitive).content },
                fhirType =
                    json
                        .array("extension")
                        .map { it.jsonObject }
                        .firstOrNull { it.string("url") == FHIR_TYPE }
                        ?.value()
                        ?.asString(),
            )
    }
}

internal fun JsonObject.string(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.requireString(name: String): String =
    requireNotNull(string(name)) { "Missing required property '$name'" }

internal fun JsonObject.boolean(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.array(name: String): JsonArray =
    this[name] as? JsonArray ?: JsonArray(emptyList())

/** The value of an extension or parameter: its single `value[x]` property. */
internal fun JsonObject.value(): JsonElement? =
    entries.firstOrNull { it.key.startsWith("value") }?.value

private fun modelInfoExtensions(json: JsonObject): Map<String, JsonElement> =
    json
        .array("extension")
        .mapNotNull { ext ->
            val obj = ext.jsonObject
            val url = obj.string("url") ?: return@mapNotNull null
            if (!url.startsWith(CQF_MODELINFO_EXTENSION_PREFIX)) return@mapNotNull null
            val value = obj.value() ?: return@mapNotNull null
            url.removePrefix(CQF_MODELINFO_EXTENSION_PREFIX) to value
        }
        .toMap()

internal fun JsonElement.asString(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonElement.asBoolean(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull

/** Splits a FHIR JSON Bundle, or a single resource, into its resources. */
fun resourcesOf(json: String): List<JsonObject> {
    val root = Json.parseToJsonElement(json).jsonObject
    return if (root.string("resourceType") == "Bundle") {
        root.array("entry").mapNotNull { it.jsonObject["resource"]?.jsonObject }
    } else listOf(root)
}
