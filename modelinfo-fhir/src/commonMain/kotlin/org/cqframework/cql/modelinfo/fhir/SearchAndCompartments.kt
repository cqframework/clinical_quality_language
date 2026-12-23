package org.cqframework.cql.modelinfo.fhir

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * The parts of a FHIR CompartmentDefinition that the ModelInfo rules read. The base FHIR model
 * takes its contexts (Patient, Encounter, ...) from these, and each resource's relationships to
 * them.
 */
class CompartmentDefinition(
    val url: String,
    /** The resource type the compartment is for, e.g. `Patient`. */
    val code: String,
    /** For each resource type in the compartment, the search parameters that link it. */
    val resources: Map<String, List<String>>,
) {
    override fun toString(): String = url

    companion object {
        fun fromJson(json: JsonObject): CompartmentDefinition {
            require(json.string("resourceType") == "CompartmentDefinition") {
                "Expected a CompartmentDefinition, found ${json.string("resourceType")}"
            }
            return CompartmentDefinition(
                url = json.requireString("url"),
                code = json.requireString("code"),
                resources =
                    json
                        .array("resource")
                        .map { it.jsonObject }
                        .associate { resource ->
                            resource.requireString("code") to
                                resource.array("param").map { (it as JsonPrimitive).content }
                        },
            )
        }
    }
}

/** The parts of a FHIR SearchParameter that the ModelInfo rules read. */
@Suppress("LongParameterList")
class SearchParameterDefinition(
    val url: String,
    val code: String,
    /** The resource types the parameter applies to. */
    val base: List<String>,
    /** `token`, `reference`, `date`, ... */
    val type: String,
    /** A FHIRPath expression; for several bases, one `Base.path` for each, joined by `|`. */
    val expression: String?,
    /** For a reference parameter, the resource types it can refer to. */
    val target: List<String>,
    val experimental: Boolean,
) {
    override fun toString(): String = url

    companion object {
        fun fromJson(json: JsonObject): SearchParameterDefinition {
            require(json.string("resourceType") == "SearchParameter") {
                "Expected a SearchParameter, found ${json.string("resourceType")}"
            }
            return SearchParameterDefinition(
                url = json.requireString("url"),
                code = json.requireString("code"),
                base = json.array("base").map { (it as JsonPrimitive).content },
                type = json.requireString("type"),
                expression = json.string("expression"),
                target = json.array("target").map { (it as JsonPrimitive).content },
                experimental = json.boolean("experimental") ?: false,
            )
        }
    }
}
