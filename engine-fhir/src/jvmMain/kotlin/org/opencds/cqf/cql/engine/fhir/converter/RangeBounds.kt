package org.opencds.cqf.cql.engine.fhir.converter

import java.math.BigDecimal
import org.cqframework.cql.shared.QName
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
     * has no open boundaries, so an open boundary is moved in by one step at the point's precision:
     * 1 for Integer and Long, and for Decimal and Quantity the last decimal place of the finer of
     * the two boundaries, so Interval[1.0, 1.4) gives 1.0 to 1.3, each with a precision of 1, and
     * Interval(1, 1.5] gives 1.1 to 1.5. A closed null boundary is the minimum or maximum value of
     * the point type.
     *
     * Throws an [IllegalArgumentException] for an interval that has no point in it at that step,
     * such as Interval(2147483647, null] of Integer, which a Range can't hold.
     */
    fun toRangeBounds(value: Interval): Pair<RangeBound?, RangeBound?> {
        // Each open boundary moves in at the finer of the two boundaries' decimal places, so
        // Interval(1, 1.5] gives 1.1 to 1.5 rather than 2 to 1.5. Moving in at that place can
        // still cross them, e.g. Interval(1.0, 1.1) would give 1.1 to 1.0. Move in at the next
        // decimal place instead, down to CQL's Decimal step, so Interval(1.0, 1.1) gives 1.01
        // to 1.09.
        var places = maxOf(scaleOf(value.low) ?: 0, scaleOf(value.high) ?: 0)
        var bounds = toRangeBounds(value, places)
        while (isCrossed(bounds) && places < Constants.MAX_DECIMAL.scale()) {
            places++
            bounds = toRangeBounds(value, places)
        }
        require(!isCrossed(bounds) && bounds.toList().all { it == null || isInRange(value, it) }) {
            "FHIR Range can't hold the empty Interval ${value}: moving its open boundaries in " +
                "leaves no value of the point type between them"
        }
        return bounds
    }

    private fun toRangeBounds(value: Interval, places: Int?): Pair<RangeBound?, RangeBound?> {
        // The unit of a Quantity point, for a closed null boundary: the other boundary's, or the
        // unit 1 when neither boundary gives one, as CQL's minimum and maximum Quantity have
        val unit = (value.low as? Quantity)?.unit ?: (value.high as? Quantity)?.unit ?: "1"
        return Pair(
            toRangeBound(value.pointType, value.low, value.lowClosed, true, places, unit),
            toRangeBound(value.pointType, value.high, value.highClosed, false, places, unit),
        )
    }

    /** Decimal places of a Decimal or Quantity point, or null for any other point. */
    private fun scaleOf(point: Value?): Int? {
        return when (point) {
            is Decimal -> maxOf(point.value.scale(), 0)
            is Quantity -> point.value?.let { maxOf(it.scale(), 0) }
            else -> null
        }
    }

    private fun isCrossed(bounds: Pair<RangeBound?, RangeBound?>): Boolean {
        val (low, high) = bounds
        return low != null && high != null && low.value > high.value
    }

    /** True when [bound] is within the minimum and maximum values of the point type. */
    private fun isInRange(value: Interval, bound: RangeBound): Boolean {
        val min = toLimitRangeBound(value.pointType, true, null).value
        val max = toLimitRangeBound(value.pointType, false, null).value
        return bound.value >= min && bound.value <= max
    }

    /**
     * The closed bound for an Interval boundary, or null when the Range leaves it out. An open
     * Decimal or Quantity boundary moves in at its last decimal place, or at [places] decimal
     * places when given.
     */
    @Suppress("LongParameterList")
    private fun toRangeBound(
        pointType: QName,
        point: Value?,
        closed: Boolean,
        isLow: Boolean,
        places: Int?,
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
                else -> BigDecimal.ONE.movePointLeft(maxOf(scale, places ?: scale))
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
