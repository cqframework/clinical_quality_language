package org.opencds.cqf.cql.engine.fhir.converter

import java.math.BigDecimal
import org.cqframework.cql.shared.QName
import org.opencds.cqf.cql.engine.exception.InvalidInterval
import org.opencds.cqf.cql.engine.runtime.Constants
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.Integer
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.Long
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.decimalTypeName
import org.opencds.cqf.cql.engine.runtime.integerTypeName
import org.opencds.cqf.cql.engine.runtime.longTypeName
import org.opencds.cqf.cql.engine.runtime.quantityTypeName

/**
 * The bounds of the FHIR Range for an Interval of Integer, Long, Decimal or Quantity, following the
 * rules for Interval boundaries in FHIR described in [IntervalBoundaries].
 */
internal object RangeBounds {
    /**
     * A closed bound of a FHIR Range built from an Interval of Integer, Long, Decimal or Quantity.
     */
    class RangeBound(
        val value: BigDecimal,
        /** Decimal places of a Decimal point, for the quantity-precision extension. */
        val precision: Int?,
        /** True for a Quantity point, whose bound is a Quantity in [unit]. */
        val isQuantity: Boolean = false,
        val unit: String? = null,
    )

    /**
     * Returns the closed low and high bounds of an Interval of Integer, Long, Decimal or Quantity,
     * for a FHIR Range, or null for a bound the Range leaves out (an open null boundary). A Range
     * has no open boundaries, so an open boundary is moved in by one step at the precision of its
     * value: 1 for Integer and Long, and the value's last decimal place for Decimal and Quantity,
     * so Interval[1.0, 1.4) gives 1.0 to 1.3, each with a precision of 1. A closed null boundary is
     * the minimum or maximum value of the point type.
     *
     * Throws an [InvalidInterval] when the bounds cross, as for Interval[1.5, 2), whose high
     * boundary moves in to 1, or Interval(1.0, 1.1), which gives 1.1 to 1.0. Throws an
     * [IllegalArgumentException] for an open low boundary at the maximum of the point type, which
     * has no successor, or an open high boundary at the minimum, which has no predecessor, as for
     * Interval(2147483647, null] of Integer. Such an interval is empty. An open boundary at the
     * other limit is fine: Interval(-2147483648, 2147483647) gives -2147483647 to 2147483646.
     */
    fun toRangeBounds(value: Interval): Pair<RangeBound?, RangeBound?> {
        // The unit of a Quantity point, for a closed null boundary: the other boundary's, or the
        // unit 1 when neither boundary gives one, as CQL's minimum and maximum Quantity have
        val unit = (value.low as? Quantity)?.unit ?: (value.high as? Quantity)?.unit ?: "1"
        val low = toRangeBound(value.pointType, value.low, value.lowClosed, true, unit)
        val high = toRangeBound(value.pointType, value.high, value.highClosed, false, unit)
        require(listOfNotNull(low, high).all { isInRange(value, it) }) {
            "FHIR Range can't hold the empty Interval ${value}: an open low boundary at the " +
                "maximum of the point type, or an open high boundary at the minimum, leaves no " +
                "value of the type inside it"
        }
        if (low != null && high != null && low.value > high.value) {
            throw InvalidInterval(
                "FHIR Range can't hold Interval ${value}: moving its open boundaries in at the " +
                    "precision of their values gives a low bound of ${low.value}, above the " +
                    "high bound of ${high.value}"
            )
        }
        return Pair(low, high)
    }

    /** Decimal places of a Decimal or Quantity point, or null for any other point. */
    private fun scaleOf(point: Value?): Int? {
        return when (point) {
            is Decimal -> maxOf(point.value.scale(), 0)
            is Quantity -> point.value?.let { maxOf(it.scale(), 0) }
            else -> null
        }
    }

    /** True when [bound] is within the minimum and maximum values of the point type. */
    private fun isInRange(value: Interval, bound: RangeBound): Boolean {
        val min = toLimitRangeBound(value.pointType, true, null).value
        val max = toLimitRangeBound(value.pointType, false, null).value
        return bound.value >= min && bound.value <= max
    }

    /**
     * The closed bound for an Interval boundary, or null when the Range leaves it out. An open
     * Decimal or Quantity boundary moves in at its last decimal place.
     */
    private fun toRangeBound(
        pointType: QName,
        point: Value?,
        closed: Boolean,
        isLow: Boolean,
        unit: String?,
    ): RangeBound? {
        if (point == null) {
            return if (closed) toLimitRangeBound(pointType, isLow, unit) else null
        }

        val number = toRangeNumber(point)
        val scale = scaleOf(point)
        val step =
            when {
                closed -> BigDecimal.ZERO
                scale == null -> BigDecimal.ONE
                else -> BigDecimal.ONE.movePointLeft(scale)
            }
        val bound = if (isLow) number.add(step) else number.subtract(step)
        return when (point) {
            is Quantity -> RangeBound(bound, null, true, point.unit)
            is Decimal -> RangeBound(bound, bound.scale())
            else -> RangeBound(bound, null)
        }
    }

    /** The number of an Integer, Long, Decimal or Quantity point. */
    private fun toRangeNumber(point: Value): BigDecimal {
        return when (point) {
            is Integer -> BigDecimal(point.value)
            is Long -> BigDecimal(point.value)
            is Decimal -> point.value
            is Quantity -> point.value!!
            else -> throw IllegalArgumentException(RANGE_POINT_TYPE_MESSAGE)
        }
    }

    /** The minimum (low) or maximum (high) value of the point type, as a Range bound. */
    private fun toLimitRangeBound(pointType: QName, isLow: Boolean, unit: String?): RangeBound {
        return when (pointType) {
            integerTypeName ->
                RangeBound(BigDecimal(if (isLow) Constants.MIN_INT else Constants.MAX_INT), null)
            longTypeName ->
                RangeBound(BigDecimal(if (isLow) Constants.MIN_LONG else Constants.MAX_LONG), null)
            decimalTypeName -> {
                val limit = if (isLow) Constants.MIN_DECIMAL else Constants.MAX_DECIMAL
                RangeBound(limit, limit.scale())
            }
            quantityTypeName ->
                RangeBound(
                    if (isLow) Constants.MIN_DECIMAL else Constants.MAX_DECIMAL,
                    null,
                    true,
                    unit,
                )
            else -> throw IllegalArgumentException(RANGE_POINT_TYPE_MESSAGE)
        }
    }

    /**
     * The cqf-cqlType of an Interval of Integer, Long or Decimal, e.g. Interval<System.Integer>, or
     * null for an Interval of Quantity, which is what a Range is read as without one.
     */
    fun toRangeCqlType(value: Interval): String? {
        return if (value.pointType == quantityTypeName) null
        else "Interval<System.${value.pointType.getLocalPart()}>"
    }

    private const val RANGE_POINT_TYPE_MESSAGE =
        "FHIR Range can only be created from an Interval of Integer, Long, Decimal or Quantity type"
}
