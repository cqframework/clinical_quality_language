package org.opencds.cqf.cql.engine.elm.executing

import kotlin.jvm.JvmStatic
import org.opencds.cqf.cql.engine.exception.InvalidOperatorArgument
import org.opencds.cqf.cql.engine.runtime.Boolean
import org.opencds.cqf.cql.engine.runtime.Date
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.String
import org.opencds.cqf.cql.engine.runtime.Value

/*

    ConvertsToDate(argument Any) Boolean

    The ConvertsToDate operator returns true if its argument is or can be converted to a Date
        value. See the ToDate operator for a description of the supported conversions.

    If the input string is not formatted correctly, or does not represent a valid date value, the result is false.

    As with date literals, date values may be specified to any precision.

    If the argument is null, the result is null.

*/
object ConvertsToDateEvaluator {
    @JvmStatic
    fun convertsToDate(argument: Value?): Boolean? {
        if (argument == null) {
            return null
        }

        // A DateTime can always be converted, as ToDate(DateTime) is equivalent to date from
        if (argument is Date || argument is DateTime) {
            return Boolean.TRUE
        }

        // Supports the same string conversions as ToDate, including datetime-formatted strings.
        if (argument is String) {
            return if (ToDateEvaluator.toDate(argument) != null) Boolean.TRUE else Boolean.FALSE
        }

        throw InvalidOperatorArgument(
            "ConvertsToDate(Date), ConvertsToDate(DateTime) or ConvertsToDate(String)",
            "ConvertsToDate(${argument.typeAsString})",
        )
    }
}
