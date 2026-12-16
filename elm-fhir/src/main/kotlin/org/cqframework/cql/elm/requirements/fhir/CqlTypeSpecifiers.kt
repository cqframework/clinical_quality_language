package org.cqframework.cql.elm.requirements.fhir

import org.hl7.cql.model.ChoiceType
import org.hl7.cql.model.DataType
import org.hl7.cql.model.IntervalType
import org.hl7.cql.model.ListType
import org.hl7.cql.model.NamedType
import org.hl7.cql.model.TupleType
import org.opencds.cqf.cql.engine.fhir.converter.CqlIdentifiers

/**
 * CQL type specifiers for the cqf-cqlType extension, which Using CQL with FHIR requires to be valid
 * CQL type specifier syntax: `System.Integer`, `FHIR.Encounter`, `List<FHIR.Encounter>`,
 * `Interval<System.DateTime>`, `Tuple { id System.String, value System.Decimal }`, `Tuple { }` or
 * `Choice<FHIR.Observation, FHIR.Condition>`, with names quoted where CQL requires it, as in
 * `List<QICore."observation-bmi">` or `Tuple { "day" System.Integer }`, by the same rules
 * ([CqlIdentifiers]) as the engine uses. These are the type specifiers the engine's FHIR type
 * converters write on Parameters, so a ParameterDefinition and the parameter that carries its value
 * agree.
 *
 * The model's own `toString()` is not type specifier syntax: it gives `list<...>` and
 * `tuple{id:System.String}`, with colons that a type specifier doesn't have.
 */
internal object CqlTypeSpecifiers {

    /**
     * The type specifier of [type], or null for a type that has none, such as an unresolved generic
     * type parameter.
     */
    fun of(type: DataType?): String? {
        return when (type) {
            is ListType -> of(type.elementType)?.let { "List<$it>" }
            is IntervalType -> of(type.pointType)?.let { "Interval<$it>" }
            is TupleType -> ofTuple(type)
            is ChoiceType ->
                type.types.map { of(it) ?: return null }.joinToString(", ", "Choice<", ">")
            is NamedType -> ofNamed(type)
            else -> null
        }
    }

    /**
     * A named type, qualified by its model, with its name quoted when it isn't a simple identifier,
     * such as `QICore."observation-bmi"`, or `FHIR."Patient.Contact"` for a type whose name has a
     * dot in it.
     */
    private fun ofNamed(type: NamedType): String {
        val name = CqlIdentifiers.identifier(type.simpleName)
        return if (type.namespace.isEmpty()) name else "${type.namespace}.$name"
    }

    private fun ofTuple(type: TupleType): String? {
        val elements =
            type.elements.map {
                of(it.type)?.let { t -> "${CqlIdentifiers.tupleElementName(it.name)} $t" }
            }
        return when {
            elements.isEmpty() -> "Tuple { }"
            elements.any { it == null } -> null
            else -> elements.joinToString(", ", "Tuple { ", " }")
        }
    }
}
