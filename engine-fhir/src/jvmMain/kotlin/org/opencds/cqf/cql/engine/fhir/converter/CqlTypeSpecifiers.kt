package org.opencds.cqf.cql.engine.fhir.converter

import org.cqframework.cql.shared.QName
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.List
import org.opencds.cqf.cql.engine.runtime.NamedTypeValue
import org.opencds.cqf.cql.engine.runtime.Tuple
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.dateTimeTypeName
import org.opencds.cqf.cql.engine.runtime.dateTypeName
import org.opencds.cqf.cql.engine.runtime.decimalTypeName
import org.opencds.cqf.cql.engine.runtime.integerTypeName
import org.opencds.cqf.cql.engine.runtime.longTypeName
import org.opencds.cqf.cql.engine.runtime.quantityTypeName
import org.opencds.cqf.cql.engine.runtime.timeTypeName

/**
 * CQL type specifiers, such as `System.Integer`, `Interval<System.Date>`, `List<FHIR.Encounter>` or
 * `Tuple { id System.String, value System.Decimal }`, as the cqf-cqlType extension gives them.
 *
 * cqf-cqlType says what CQL type the value of a `Parameters.parameter`, `Parameters.parameter.part`
 * or `ParameterDefinition` is. It may only appear on those elements (or on an extension), not on
 * the FHIR value itself, so the type converters put it on the parameter or part that holds a value.
 */
internal object CqlTypeSpecifiers {
    const val ANY = "System.Any"

    private const val LIST_PREFIX = "List<"
    private const val INTERVAL_PREFIX = "Interval<"
    private const val TUPLE_PREFIX = "Tuple"

    /**
     * The CQL type specifier of a value, as far as the runtime value tells it, or null for a null
     * value or an empty Tuple, whose types the value doesn't give.
     *
     * The element type of a List is the type its elements share, `System.Any` when it has none but
     * nulls, and a Choice of their types when they differ. The type of a Tuple element that is null
     * is `System.Any`.
     */
    fun of(value: Value?): String? {
        return when (value) {
            null -> null
            is List -> "$LIST_PREFIX${elementType(value)}>"
            is Interval -> "$INTERVAL_PREFIX${of(value.pointType)}>"
            is Tuple ->
                if (value.elements.isEmpty()) null
                else
                    value.elements.entries.joinToString(", ", "$TUPLE_PREFIX { ", " }") {
                        "${it.key} ${of(it.value) ?: ANY}"
                    }
            is NamedTypeValue -> of(value.type)
            else -> ANY
        }
    }

    /** The type specifier of a named type, qualified by its model, such as `System.Integer`. */
    fun of(type: QName): String {
        val model = type.getPrefix()
        return if (model.isEmpty()) type.getLocalPart() else "$model.${type.getLocalPart()}"
    }

    private fun elementType(value: List): String {
        val types = value.mapNotNull { of(it) }.distinct()
        return when (types.size) {
            0 -> ANY
            1 -> types.single()
            else -> types.joinToString(", ", "Choice<", ">")
        }
    }

    /** True for a List type specifier, such as `List<System.Integer>`. */
    fun isList(type: String?): Boolean = type != null && type.startsWith(LIST_PREFIX)

    /** True for an Interval type specifier, such as `Interval<System.Date>`. */
    fun isInterval(type: String?): Boolean = type != null && type.startsWith(INTERVAL_PREFIX)

    /** True for a Tuple type specifier. */
    fun isTuple(type: String?): Boolean = type != null && type.startsWith(TUPLE_PREFIX)

    /** The element type of a List type specifier, or null for any other type specifier. */
    fun elementTypeOf(type: String?): String? {
        return if (isList(type)) type!!.removePrefix(LIST_PREFIX).removeSuffix(">").trim() else null
    }

    /**
     * The point type of an Interval type specifier whose points are a System type a FHIR Range or
     * Period holds, or null for any other type specifier.
     */
    fun pointTypeOf(type: String?): QName? {
        return when (type) {
            "Interval<System.Integer>" -> integerTypeName
            "Interval<System.Long>" -> longTypeName
            "Interval<System.Decimal>" -> decimalTypeName
            "Interval<System.Quantity>" -> quantityTypeName
            "Interval<System.Date>" -> dateTypeName
            "Interval<System.DateTime>" -> dateTimeTypeName
            "Interval<System.Time>" -> timeTypeName
            else -> null
        }
    }
}
