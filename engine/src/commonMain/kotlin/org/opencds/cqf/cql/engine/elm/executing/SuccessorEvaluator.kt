package org.opencds.cqf.cql.engine.elm.executing

import kotlin.jvm.JvmStatic
import org.cqframework.cql.shared.BigDecimal
import org.cqframework.cql.shared.ONE
import org.opencds.cqf.cql.engine.exception.InvalidOperatorArgument
import org.opencds.cqf.cql.engine.runtime.Constants
import org.opencds.cqf.cql.engine.runtime.Date
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.Integer
import org.opencds.cqf.cql.engine.runtime.Long
import org.opencds.cqf.cql.engine.runtime.Precision
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.Time
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.toCqlDecimal
import org.opencds.cqf.cql.engine.runtime.toCqlInteger
import org.opencds.cqf.cql.engine.runtime.toCqlLong

/*
successor of<T>(argument T) T

The successor operator returns the successor of the argument. For example, the successor of 1 is 2.
  If the argument is already the maximum value for the type, or the result cannot otherwise be
  represented (i.e. would result in overflow), the result is null.
The successor operator is defined for the Integer, Long, Decimal, DateTime, and Time types.
For Integer, Long successor is equivalent to adding 1.
For Decimal, successor is equivalent to adding the minimum precision value for the Decimal type, or 10^-08.
For DateTime and Time values, successor is equivalent to adding a time-unit quantity for the
  lowest specified precision of the value.
  For example, if the DateTime is fully specified, successor is equivalent to adding 1 millisecond;
    if the DateTime is specified to the second, successor is equivalent to adding one second, etc.
If the argument is null, the result is null.
*/
object SuccessorEvaluator {
    // The maximum representable year for Date/DateTime values (see the bounds enforced by the
    // Date and DateTime types).
    private const val MAX_YEAR = 9999

    /**
     * Returns [value] as a Decimal, or null if it exceeds the maximum Decimal value and so cannot
     * be represented.
     */
    private fun decimalOrNull(value: BigDecimal): Decimal? =
        if (value.compareTo(Constants.MAX_DECIMAL) > 0) null else value.toCqlDecimal()

    /** Applies [successor] to the value of [quantity], keeping its unit. */
    private fun quantitySuccessor(quantity: Quantity, successor: (Decimal) -> Value?): Quantity? {
        val value = successor(quantity.value!!.toCqlDecimal()) as Decimal? ?: return null
        return Quantity().withValue(value.value).withUnit(quantity.unit)
    }

    @JvmStatic
    fun successor(value: Value?): Value? {
        if (value == null) {
            return null
        }

        // If the argument is already the maximum value for its type, the result is null.
        if (value is Integer) {
            return if (value.value >= Constants.MAX_INT) null else (value.value + 1).toCqlInteger()
        } else if (value is Long) {
            return if (value.value >= Constants.MAX_LONG) null else (value.value + 1).toCqlLong()
        } else if (value is Decimal) {
            return decimalOrNull(value.value.add(BigDecimal("0.00000001")))
        } else if (value is Quantity) {
            return quantitySuccessor(value) { successor(it) }
        } else if (value is Date) {
            val next = value.date.plus(1, value.precision.toChronoUnit())
            // If incrementing overflows the representable year range, the result is null.
            return if (next.getYear() > MAX_YEAR) null else Date(next, value.precision)
        } else if (value is DateTime) {
            val next = value.dateTime.plus(1, value.precision.toChronoUnit())
            // If incrementing overflows the representable year range, the result is null.
            return if (next.getYear() > MAX_YEAR) null else DateTime(next, value.precision)
        } else if (value is Time) {
            val t = value
            // If the value is already the maximum for its precision, incrementing overflows the
            // representable range and the result is null.
            val overflow =
                when (t.precision) {
                    Precision.HOUR -> t.time.getHour() == 23
                    Precision.MINUTE -> t.time.getHour() == 23 && t.time.getMinute() == 59
                    Precision.SECOND ->
                        t.time.getHour() == 23 &&
                            t.time.getMinute() == 59 &&
                            t.time.getSecond() == 59
                    Precision.MILLISECOND ->
                        t.time.getHour() == 23 &&
                            t.time.getMinute() == 59 &&
                            t.time.getSecond() == 59 &&
                            t.time.get(Precision.MILLISECOND.toChronoField()) == 999
                    Precision.DAY,
                    Precision.MONTH,
                    Precision.WEEK,
                    Precision.YEAR -> false
                }
            return if (overflow) null
            else Time(t.time.plus(1, t.precision.toChronoUnit()), t.precision)
        }

        throw InvalidOperatorArgument(
            "The Successor operation is not implemented for type ${value.typeAsString}"
        )
    }

    /**
     * Returns the successor of the given value, taking into account the precision of the given
     * quantity. This is a convenience method and not an overload of the successor operator.
     *
     * @param value the value to get the successor of
     * @param quantity the quantity specifying the precision
     * @return the successor of the value
     */
    @JvmStatic
    fun successor(value: Value?, quantity: Quantity?): Value? {
        if (value is Decimal) {
            val scale = quantity!!.value!!.scale()
            val step = if (scale > 0) ONE.scaleByPowerOfTen(-scale) else ONE
            return decimalOrNull(value.value.add(step))
        } else if (value is Quantity) {
            return quantitySuccessor(value) { successor(it, quantity) }
        }

        return successor(value)
    }
}
