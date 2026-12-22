package org.cqframework.cql.modelinfo.fhir

import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ClassInfoElement
import org.hl7.elm_modelinfo.r1.ContextInfo
import org.hl7.elm_modelinfo.r1.ConversionInfo
import org.hl7.elm_modelinfo.r1.NamedTypeSpecifier

/*
 * Rules for the parts of a model that come from type definitions (specializations) rather than
 * profiles: enum classes for required bindings, FHIRHelpers conversions, and contexts from
 * compartments. FHIR core defines every type this way; an IG can define its own resources too.
 */

/**
 * A class name made from a StructureDefinition name or id. A name that is an identifier is kept as
 * it is (`string`, `USCorePatientProfile`); others are joined in upper camel case: `observation-bp`
 * gives `ObservationBp`.
 */
internal fun classNameOf(name: String): String =
    if (IDENTIFIER.matches(name)) name
    else
        name
            .split(Regex("[^A-Za-z0-9]+"))
            .filter { it.isNotEmpty() }
            .joinToString("") { part -> part.replaceFirstChar { it.uppercaseChar() } }

private val IDENTIFIER = Regex("[A-Za-z][A-Za-z0-9]*")

/**
 * The class for the codes of a required binding, named from its `bindingName`:
 * `AdministrativeGender`, or `Messageheader_Response_Request` for `messageheader-response-request`.
 */
internal fun enumClassName(bindingName: String): String =
    bindingName
        .split(Regex("[^A-Za-z0-9]+"))
        .filter { it.isNotEmpty() }
        .joinToString("_") { part -> part.replaceFirstChar { it.uppercaseChar() } }

/** An enum class: an [element] whose `value` is the code, as a string. */
internal fun enumClass(modelName: String, name: String, element: String): ClassInfo =
    ClassInfo().also {
        it.namespace = modelName
        it.name = name
        it.retrievable = false
        it.baseType = element
        it.element =
            mutableListOf(
                ClassInfoElement().also { e ->
                    e.name = "value"
                    e.elementType = "System.String"
                }
            )
    }

/**
 * The implicit conversions the published FHIR models declare, each calling a FHIRHelpers function:
 * FHIR type to function and CQL type. Only these types convert directly; the other primitives
 * (`code`, `positiveInt`, `canonical`, ...) convert through the primitive they specialize. The
 * translator's overload resolution depends on this set, so it stays as published.
 */
private val CONVERSIONS: List<Triple<String, String, String>> =
    listOf(
        Triple("Coding", "ToCode", "System.Code"),
        Triple("CodeableConcept", "ToConcept", "System.Concept"),
        Triple("Quantity", "ToQuantity", "System.Quantity"),
        Triple("Period", "ToInterval", "Interval<System.DateTime>"),
        Triple("Range", "ToInterval", "Interval<System.Quantity>"),
        Triple("Ratio", "ToRatio", "System.Ratio"),
        Triple("decimal", "ToDecimal", "System.Decimal"),
        Triple("boolean", "ToBoolean", "System.Boolean"),
        Triple("time", "ToTime", "System.Time"),
        Triple("date", "ToDate", "System.Date"),
        Triple("instant", "ToDateTime", "System.DateTime"),
        Triple("dateTime", "ToDateTime", "System.DateTime"),
        Triple("integer", "ToInteger", "System.Integer"),
        Triple("integer64", "ToLong", "System.Long"),
        Triple("string", "ToString", "System.String"),
        Triple("uri", "ToString", "System.String"),
        Triple("base64Binary", "ToString", "System.String"),
        Triple("xhtml", "ToString", "System.String"),
    )

/**
 * The model's conversions: those in [CONVERSIONS] for the types it defines, then `ToString` for
 * each enum class. FHIRHelpers declares those for the model that defines the FHIR types, so a model
 * that defines none of them, such as an IG's with resources of its own, declares no conversions:
 * its enums are read through `value`.
 */
internal fun conversions(
    modelName: String,
    definedTypes: Set<String>,
    enumClassNames: Collection<String>,
): List<ConversionInfo> {
    fun conversion(from: String, function: String, to: String) =
        ConversionInfo().also {
            it.fromType = "$modelName.$from"
            it.functionName = "FHIRHelpers.$function"
            it.toType = to
        }
    val types =
        CONVERSIONS.filter { it.first in definedTypes }
            .map { (from, function, to) -> conversion(from, function, to) }
    if (types.isEmpty()) return emptyList()
    return types + enumClassNames.sorted().map { conversion(it, "ToString", "System.String") }
}

/**
 * The compartments that become contexts, one per code. R4's core package also has an example Device
 * compartment; where two share a code, the one that lists the most resources is used.
 */
internal fun contextCompartments(
    compartments: List<CompartmentDefinition>
): List<CompartmentDefinition> =
    compartments
        .groupBy { it.code }
        .map { (_, sameCode) -> sameCode.maxBy { it.resources.size } }
        .sortedBy { it.code }

/** A context for each compartment whose resource the model defines. */
internal fun compartmentContexts(
    modelName: String,
    compartments: List<CompartmentDefinition>,
    definedTypes: Set<String>,
): List<ContextInfo> =
    compartments
        .filter { it.code in definedTypes }
        .map { compartment ->
            ContextInfo().also {
                it.name = compartment.code
                it.keyElement = "id"
                it.contextType =
                    NamedTypeSpecifier().also { type ->
                        type.namespace = modelName
                        type.name = compartment.code
                    }
            }
        }
