package org.cqframework.cql.modelinfo.fhir

import org.hl7.elm_modelinfo.r1.BindingInfo
import org.hl7.elm_modelinfo.r1.BindingStrength
import org.hl7.elm_modelinfo.r1.ChoiceTypeSpecifier
import org.hl7.elm_modelinfo.r1.ClassInfoElement
import org.hl7.elm_modelinfo.r1.ConstraintInfo
import org.hl7.elm_modelinfo.r1.ExpressionInfo
import org.hl7.elm_modelinfo.r1.NamedTypeSpecifier
import org.hl7.elm_modelinfo.r1.RelationshipInfo
import org.hl7.elm_modelinfo.r1.SearchInfo

/*
 * The metadata a model carries when `includeMetadata` is set: element documentation, bindings and
 * invariants from the snapshot, and searches from SearchParameters. The translator does not need
 * any of it; tools such as the language server show it to authors. Context relationships, from
 * CompartmentDefinitions, are built here too, but every model has them, metadata or not.
 */

private const val FHIRPATH = "text/fhirpath"

/** Copies [ed]'s documentation, binding and invariants onto [element]. */
internal fun ClassInfoElement.applyMetadata(ed: ElementDefinition, sdUrl: String) {
    description = ed.short
    definition = ed.definition
    comment = ed.comment
    binding =
        ed.binding?.let { b ->
            BindingInfo().also {
                it.name = b.name
                it.description = b.description
                it.strength =
                    BindingStrength.fromValue(
                        b.strength.replaceFirstChar { c -> c.uppercaseChar() }
                    )
            }
        }
    // Invariants this definition declares; inherited ones, such as ele-1, are on their own element
    constraint =
        ed.constraints
            .filter { it.source == null || it.source == sdUrl }
            .map { c ->
                ConstraintInfo().also {
                    it.name = c.key
                    it.severity = c.severity.uppercase()
                    it.message = c.human
                    c.expression?.let { e ->
                        it.expression =
                            mutableListOf(
                                ExpressionInfo().also { x ->
                                    x.language = FHIRPATH
                                    x.expression = e
                                }
                            )
                    }
                }
            }
            .toMutableList()
}

/**
 * The searches [parameters] give resource type [resourceType], one per parameter that applies to
 * it. The path is the parameter's expression for this type (`Observation.code |
 * Observation.component. code` gives `code|component.code`); a parameter whose expression does not
 * start from the type, such as one with a cast, gets no search. Experimental and composite
 * parameters get none either.
 */
internal fun searchInfos(
    resourceType: String,
    parameters: List<SearchParameterDefinition>,
    modelName: String,
): List<SearchInfo> =
    parameters
        .filter {
            resourceType in it.base &&
                !it.experimental &&
                it.type != "composite" &&
                it.expression != null
        }
        .mapNotNull { parameter ->
            val paths = searchPaths(resourceType, parameter)
            if (paths.isEmpty()) return@mapNotNull null
            SearchInfo().also { search ->
                search.name = parameter.code
                search.path = paths.joinToString("|")
                if (parameter.type == "reference" && parameter.target.size > 1) {
                    search.typeSpecifier =
                        ChoiceTypeSpecifier()
                            .withChoice(
                                parameter.target.map {
                                    NamedTypeSpecifier().also { t ->
                                        t.namespace = modelName
                                        t.name = it
                                    }
                                }
                            )
                } else {
                    search.type = searchType(parameter, modelName)
                }
            }
        }

/** The paths [parameter]'s expression gives for [resourceType], relative to it. */
private fun searchPaths(resourceType: String, parameter: SearchParameterDefinition): List<String> {
    val prefix = "$resourceType."
    return parameter.expression
        ?.split('|')
        .orEmpty()
        .map { it.trim() }
        .filter { it.startsWith(prefix) }
        .map { it.removePrefix(prefix) }
}

private fun searchType(parameter: SearchParameterDefinition, modelName: String): String? =
    when (parameter.type) {
        "reference" -> "$modelName.${parameter.target.singleOrNull() ?: "Reference"}"
        "token" -> "System.Code"
        "date" -> "System.DateTime"
        "string",
        "uri" -> "System.String"
        "number" -> "System.Decimal"
        "quantity" -> "System.Quantity"
        "special" -> "System.Any"
        else -> null
    }

/**
 * The relationships [compartments] give resource type [resourceType] to each context. A compartment
 * names the search parameters that put a resource in it; the related key is the element each one
 * searches (`subject` for `subject.where(resolve() is Patient)`, `agent.who` for AuditEvent's
 * `agent`), several joined by `;`. The compartment's own resource (`{def}`) has no relationship to
 * itself.
 */
internal fun contextRelationships(
    resourceType: String,
    compartments: List<CompartmentDefinition>,
    parameters: List<SearchParameterDefinition>,
): List<RelationshipInfo> =
    compartments.flatMap { compartment ->
        compartment.resources[resourceType]
            .orEmpty()
            .filter { it != "{def}" }
            .map { param ->
                val paths =
                    parameters
                        .firstOrNull {
                            it.code == param && resourceType in it.base && !it.experimental
                        }
                        ?.let { searchPaths(resourceType, it) }
                        .orEmpty()
                        .map { path -> path.split('.').takeWhile { '(' !in it }.joinToString(".") }
                        .filter { it.isNotEmpty() }
                        .distinct()
                compartment.code to paths.ifEmpty { listOf(param) }.joinToString(";")
            }
            // Two parameters, such as Condition's patient and subject, can search one element
            .distinct()
            .map { (context, key) ->
                RelationshipInfo().also {
                    it.context = context
                    it.relatedKeyElement = key
                }
            }
    }
