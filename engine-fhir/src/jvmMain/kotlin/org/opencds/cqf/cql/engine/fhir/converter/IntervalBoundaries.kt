package org.opencds.cqf.cql.engine.fhir.converter

import java.time.LocalDate
import org.cqframework.cql.shared.QName
import org.opencds.cqf.cql.engine.elm.executing.MaxValueEvaluator.maxValue
import org.opencds.cqf.cql.engine.elm.executing.MinValueEvaluator.minValue
import org.opencds.cqf.cql.engine.runtime.Date
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.Integer
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.Long
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.Time
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.dateTimeTypeName
import org.opencds.cqf.cql.engine.runtime.dateTypeName
import org.opencds.cqf.cql.engine.runtime.decimalTypeName
import org.opencds.cqf.cql.engine.runtime.integerTypeName
import org.opencds.cqf.cql.engine.runtime.longTypeName
import org.opencds.cqf.cql.engine.runtime.quantityTypeName
import org.opencds.cqf.cql.engine.runtime.timeTypeName

/**
 * The rules for CQL Interval boundaries in FHIR Period values, and for reading the boundaries of
 * FHIR Range and Period values, which the version-specific type converters share. [RangeBounds]
 * gives the bounds of a FHIR Range.
 */
internal object IntervalBoundaries {
    /*
     * Interval boundaries in FHIR
     *
     * Using CQL with FHIR (3.0.0-ballot, Conformance Requirement 4.3) maps Intervals of Integer,
     * Long, Decimal and Quantity to FHIR.Range, and Intervals of Date, DateTime and Time to
     * FHIR.Period. A boundary that is present in a Range or Period is inclusive. A boundary that is
     * absent is unknown (an open null boundary), except that an absent Period.end means the period
     * is ongoing: it runs to the end of time (a closed null boundary).
     *
     * So, from CQL to FHIR:
     * - A closed boundary with a value is that value.
     * - An open boundary with a value is the closed boundary next to it, at the value's own
     *   precision (the successor of a low boundary, the predecessor of a high boundary), even
     *   when the other boundary is at a finer one. When that makes the boundaries cross, as for
     *   Interval[1.5, 2), the interval is invalid, and writing it throws.
     * - A closed null boundary is the minimum (low) or maximum (high) value of the point type,
     *   except for Period.end, which is absent, since an absent end already runs to the end of time.
     * - An open null boundary is absent, except for Period.end, where absent means a closed null
     *   boundary. An open null Period.end is an end element with no value and a data-absent-reason
     *   of unknown.
     *
     * And from FHIR to CQL, every boundary present is closed, and the minimum or maximum value of
     * the point type, at the boundary's own precision, is a closed null boundary.
     */

    /**
     * The cqf-cqlType of the FHIR Period for an Interval of Date, DateTime or Time, which says how
     * to read its boundaries: a date-only boundary could be a Date or a DateTime, and a Time
     * boundary is written as a dateTime.
     */
    fun toPeriodCqlType(value: Interval): String {
        return when (value.pointType) {
            dateTypeName -> "Interval<System.Date>"
            dateTimeTypeName -> "Interval<System.DateTime>"
            timeTypeName -> "Interval<System.Time>"
            else ->
                throw IllegalArgumentException(
                    "FHIR Period can only be created from an Interval of Date, DateTime or Time type"
                )
        }
    }

    /**
     * True when the FHIR Period for [value] needs an end element with no value and a
     * data-absent-reason of unknown: the interval's high boundary is an open null, an unknown end,
     * while an absent Period.end means the period runs to the end of time.
     */
    fun isUnknownPeriodEnd(value: Interval): Boolean {
        return !value.highClosed && value.high == null
    }

    /**
     * The start of the FHIR Period for [value], or null when the Period has no start (an open null
     * low boundary). Throws an [IllegalArgumentException] for an open low boundary with no
     * successor, such as that of Interval(@9999-12-31, null], which is empty, so no Period holds
     * it.
     */
    fun toPeriodStart(value: Interval): Value? {
        val start = value.start
        require(value.low == null || value.lowClosed || start != null) { emptyPeriodMessage(value) }
        return start
    }

    /**
     * The end of the FHIR Period for [value], or null when the Period has no end: for a closed null
     * high boundary, since an absent end runs to the end of time, and for an open null one, which
     * is an end with no value (see [isUnknownPeriodEnd]). Throws an [IllegalArgumentException] for
     * an open high boundary with no predecessor, such as that of Interval[null, @0001-01-01).
     */
    fun toPeriodEnd(value: Interval): Value? {
        if (value.high == null) {
            return null
        }
        val end = value.end
        require(value.highClosed || end != null) { emptyPeriodMessage(value) }
        return end
    }

    /**
     * A low boundary read from FHIR as a CQL value and whether it is closed: an absent boundary
     * (null) is an open null, the minimum value of the point type is a closed null, and any other
     * value is closed.
     */
    fun toCqlLowBoundary(point: Value?): Pair<Value?, Boolean> {
        return when {
            point == null -> null to false
            isLimit(point, true) -> null to true
            else -> point to true
        }
    }

    /**
     * A high boundary read from FHIR as a CQL value and whether it is closed: an absent boundary
     * (null) is a null that is closed when [absentIsClosed] (a Period's end) and open otherwise,
     * the maximum value of the point type is a closed null, and any other value is closed.
     */
    fun toCqlHighBoundary(point: Value?, absentIsClosed: Boolean): Pair<Value?, Boolean> {
        return when {
            point == null -> null to absentIsClosed
            isLimit(point, false) -> null to true
            else -> point to true
        }
    }

    /**
     * True when [point] is the minimum ([isLow]) or maximum value of its type, as CQL's minimum and
     * maximum give it, which is what a closed null boundary is written as. A Quantity is compared
     * by value alone. A Date, DateTime or Time is compared at its own precision, which for a FHIR
     * dateTime or time is the one its time-precision extension gives: 9999-12-31T23:00:00 at hour
     * precision is the maximum DateTime, while 9999-12-31T23:00:00 at second precision is not. A
     * DateTime's offset is ignored.
     */
    private fun isLimit(point: Value, isLow: Boolean): Boolean {
        val limit: (QName) -> Value? = { type -> if (isLow) minValue(type) else maxValue(type) }
        return when (point) {
            is Integer -> point.value == (limit(integerTypeName) as Integer).value
            is Long -> point.value == (limit(longTypeName) as Long).value
            is Decimal -> point.value.compareTo((limit(decimalTypeName) as Decimal).value) == 0
            is Quantity -> point.value?.compareTo((limit(quantityTypeName) as Quantity).value) == 0
            is Date -> {
                val count = point.precision.toDateIndex() + 1
                dateFields(point.date).take(count) ==
                    dateFields((limit(dateTypeName) as Date).date).take(count)
            }
            is DateTime -> {
                val count = point.precision.toDateTimeIndex() + 1
                dateTimeFields(point).take(count) ==
                    dateTimeFields(limit(dateTimeTypeName) as DateTime).take(count)
            }
            is Time -> {
                val count = point.precision.toTimeIndex() + 1
                timeFields(point).take(count) == timeFields(limit(timeTypeName) as Time).take(count)
            }
            else -> false
        }
    }

    /** The year, month and day of a date, from the coarsest. */
    private fun dateFields(date: LocalDate): List<Int> {
        return listOf(date.year, date.monthValue, date.dayOfMonth)
    }

    /** The components of a DateTime in its own offset, from the year to the millisecond. */
    private fun dateTimeFields(value: DateTime): List<Int> {
        val dateTime = value.dateTime.toLocalDateTime()
        return dateFields(dateTime.toLocalDate()) +
            listOf(dateTime.hour, dateTime.minute, dateTime.second, dateTime.nano / NANOS_PER_MILLI)
    }

    /** The components of a Time, from the hour to the millisecond. */
    private fun timeFields(value: Time): List<Int> {
        val time = value.time
        return listOf(time.hour, time.minute, time.second, time.nano / NANOS_PER_MILLI)
    }

    private const val NANOS_PER_MILLI = 1_000_000
}

/** Why a FHIR Period can't hold [value], an empty Interval. */
private fun emptyPeriodMessage(value: Interval) =
    "FHIR Period can't hold the empty Interval ${value}: an open low boundary at the maximum " +
        "of the point type, or an open high boundary at the minimum, leaves no value of the " +
        "type inside it"
