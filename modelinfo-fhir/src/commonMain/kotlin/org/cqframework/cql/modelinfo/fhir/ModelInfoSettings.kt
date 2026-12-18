package org.cqframework.cql.modelinfo.fhir

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Settings for one profile, from the `profile` parameter of `cql-modelinfosettings`. */
data class ProfileSettings(
    val isIncluded: Boolean? = null,
    val isRetrievable: Boolean? = null,
    val label: String? = null,
    val primaryCodePath: String? = null,
)

/**
 * Settings for building a model, as defined by the Using CQL with FHIR IG's `cql-modelinfosettings`
 * Parameters profile. Anything not given here falls back to the `cqf-modelInfo-*` extensions and
 * then to the IG itself.
 */
data class ModelInfoSettings(
    val modelName: String? = null,
    val modelVersion: String? = null,
    val modelUrl: String? = null,
    val modelNamespace: String? = null,
    val targetUrl: String? = null,
    val targetQualifier: String? = null,
    val patientClassName: String? = null,
    val patientBirthDatePropertyName: String? = null,
    /**
     * When true, a class emits only the elements that are new or whose type differs from the
     * element it inherits; the rest are inherited through `baseType`. When false (the default),
     * every element of the resource is restated.
     */
    val emitChangedOnly: Boolean = false,
    /**
     * When true, elements carry their documentation, bindings and invariants, and classes for
     * resources carry their searches. Their context relationships are built either way, as the
     * published models without metadata have them.
     */
    val includeMetadata: Boolean = false,
    val profiles: Map<String, ProfileSettings> = emptyMap(),
) {
    companion object {
        fun fromParametersJson(json: String): ModelInfoSettings =
            fromParameters(Json.parseToJsonElement(json).jsonObject)

        fun fromParameters(parameters: JsonObject): ModelInfoSettings {
            require(parameters.string("resourceType") == "Parameters") {
                "Expected a Parameters resource, found ${parameters.string("resourceType")}"
            }
            val top = parameters.array("parameter").map { it.jsonObject }
            fun value(name: String): JsonElement? =
                top.firstOrNull { it.string("name") == name }?.value()
            val profiles =
                top.filter { it.string("name") == "profile" }
                    .mapNotNull { profile ->
                        val parts = profile.array("part").map { it.jsonObject }
                        fun part(name: String): JsonElement? =
                            parts.firstOrNull { it.string("name") == name }?.value()
                        val url = part("url")?.asString() ?: return@mapNotNull null
                        url to
                            ProfileSettings(
                                isIncluded = part("isIncluded")?.asBoolean(),
                                isRetrievable = part("isRetrievable")?.asBoolean(),
                                label = part("label")?.asString(),
                                primaryCodePath = part("primaryCodePath")?.asString(),
                            )
                    }
                    .toMap()
            return ModelInfoSettings(
                modelName = value("modelName")?.asString(),
                modelVersion = value("modelVersion")?.asString(),
                modelUrl = value("modelUrl")?.asString(),
                modelNamespace = value("modelNamespace")?.asString(),
                targetUrl = value("targetUrl")?.asString(),
                targetQualifier = value("targetQualifier")?.asString(),
                patientClassName = value("patientClassName")?.asString(),
                patientBirthDatePropertyName = value("patientBirthDatePropertyName")?.asString(),
                emitChangedOnly = value("emitChangedOnly")?.asBoolean() ?: false,
                includeMetadata = value("includeMetadata")?.asBoolean() ?: false,
                profiles = profiles,
            )
        }
    }
}
