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
) {
    val isExtension: Boolean
        get() = type == "Extension" && derivation == "constraint"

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
            )
        }
    }
}

/**
 * A `StructureDefinition.context`: where an extension may be used. For type `element`, the
 * expression is an element path such as `Patient` or `Encounter.diagnosis`.
 */
data class ExtensionContext(val type: String, val expression: String)

/** An `ElementDefinition.type`. */
class TypeRef(val code: String, val profiles: List<String>, val targetProfiles: List<String>) {
    override fun toString(): String = code

    companion object {
        fun fromJson(json: JsonObject): TypeRef =
            TypeRef(
                code = json.requireString("code"),
                profiles = json.array("profile").map { (it as JsonPrimitive).content },
                targetProfiles = json.array("targetProfile").map { (it as JsonPrimitive).content },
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
