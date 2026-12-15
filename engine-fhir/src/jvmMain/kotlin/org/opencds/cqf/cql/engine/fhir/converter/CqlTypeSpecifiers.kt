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
 * `Tuple { id System.String, value System.Decimal }`, as the cqf-cqlType extension gives them, with
 * names that aren't simple identifiers quoted, such as `Tuple { "Date of Birth" System.Date }`, as
 * are Tuple element names that are CQL keywords, such as `Tuple { "day" System.Integer }`.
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
    private val simpleIdentifier = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private const val EMPTY_TUPLE = "Tuple { }"

    /**
     * The keywords of the CQL grammar (cql.g4 and fhirpath.g4) that its `referentialIdentifier`
     * doesn't take, so a Tuple element with one of these names must be quoted. The others, listed
     * under `keywordIdentifier`, such as `code`, `date` and `where`, can be element names as they
     * are.
     */
    private val reservedWords =
        setOf(
            "Choice",
            "Code",
            "Concept",
            "Interval",
            "List",
            "Tuple",
            "after",
            "aggregate",
            "all",
            "and",
            "as",
            "before",
            "between",
            "case",
            "cast",
            "collapse",
            "convert",
            "day",
            "days",
            "difference",
            "distinct",
            "duration",
            "during",
            "else",
            "exists",
            "expand",
            "external",
            "false",
            "flatten",
            "from",
            "hour",
            "hours",
            "if",
            "in",
            "is",
            "let",
            "maximum",
            "millisecond",
            "milliseconds",
            "minimum",
            "minute",
            "minutes",
            "month",
            "months",
            "not",
            "null",
            "occurs",
            "of",
            "or",
            "per",
            "point",
            "properly",
            "return",
            "returns",
            "same",
            "second",
            "seconds",
            "singleton",
            "sort",
            "then",
            "to",
            "true",
            "week",
            "weeks",
            "when",
            "with",
            "within",
            "without",
            "year",
            "years",
        )

    /**
     * The CQL type specifier of a value, as far as the runtime value tells it, or null for a null
     * value, whose type the value doesn't give.
     *
     * The element type of a List is the type its elements share, `System.Any` when it has none but
     * nulls, and a Choice of their types when they differ. An empty List within a List takes the
     * List type of the others, if any. The type of a Tuple element that is null is `System.Any`,
     * and the type of an empty Tuple is `Tuple { }`. A Tuple type specifier has no colons: each
     * element is its name, a space and its type.
     */
    fun of(value: Value?): String? {
        return when (value) {
            null -> null
            is List -> "$LIST_PREFIX${elementType(value)}>"
            is Interval -> "$INTERVAL_PREFIX${of(value.pointType)}>"
            is Tuple ->
                if (value.elements.isEmpty()) EMPTY_TUPLE
                else
                    value.elements.entries.joinToString(", ", "$TUPLE_PREFIX { ", " }") {
                        "${identifier(it.key, true)} ${of(it.value) ?: ANY}"
                    }
            is NamedTypeValue -> of(value.type)
            else -> ANY
        }
    }

    /**
     * The type specifier of a named type, qualified by its model, such as `System.Integer`, with
     * its name quoted when it isn't a simple identifier, such as `QICore."observation-bmi"`.
     */
    fun of(type: QName): String {
        val model = type.getPrefix()
        val name = identifier(type.getLocalPart())
        return if (model.isEmpty()) name else "$model.$name"
    }

    /**
     * A name as a CQL identifier: as it is when it is a simple identifier, and otherwise quoted,
     * such as `"Date of Birth"`, so the type specifier stays valid CQL. A Tuple element name
     * ([isElement]) is also quoted when it is a keyword that CQL doesn't take as an element name,
     * such as `day`, `Code` or `return`; keywords that CQL does take, such as `code`, `date` or
     * `where`, aren't.
     */
    private fun identifier(name: String, isElement: Boolean = false): String {
        return if (simpleIdentifier.matches(name) && !(isElement && name in reservedWords)) name
        else "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    private fun elementType(value: List): String {
        // An empty List says nothing of its element type, so it takes the type of the other Lists
        val types = value.filterNot { isEmptyList(it) }.mapNotNull { of(it) }.distinct()
        return when (types.size) {
            0 -> if (value.any { isEmptyList(it) }) "$LIST_PREFIX$ANY>" else ANY
            1 -> types.single()
            else -> types.joinToString(", ", "Choice<", ">")
        }
    }

    private fun isEmptyList(value: Value?): Boolean = value is List && !value.iterator().hasNext()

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
