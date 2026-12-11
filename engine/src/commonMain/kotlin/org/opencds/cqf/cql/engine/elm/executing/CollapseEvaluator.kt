package org.opencds.cqf.cql.engine.elm.executing

import org.cqframework.cql.shared.BigDecimal
import org.cqframework.cql.shared.ONE
import org.cqframework.cql.shared.ZERO
import org.opencds.cqf.cql.engine.exception.InvalidOperatorArgument
import org.opencds.cqf.cql.engine.execution.State
import org.opencds.cqf.cql.engine.runtime.BaseTemporal
import org.opencds.cqf.cql.engine.runtime.Date
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.List
import org.opencds.cqf.cql.engine.runtime.Precision
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.SortHelper
import org.opencds.cqf.cql.engine.runtime.Time
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.decimalTypeName
import org.opencds.cqf.cql.engine.runtime.integerTypeName
import org.opencds.cqf.cql.engine.runtime.toCqlDecimal
import org.opencds.cqf.cql.engine.runtime.toCqlInteger
import org.opencds.cqf.cql.engine.runtime.toCqlList

/*
collapse(argument List<Interval<T>>) List<Interval<T>>
collapse(argument List<Interval<T>>, per Quantity) List<Interval<T>>

The collapse operator returns the unique set of intervals that completely covers the ranges present in the given list of intervals.
    In other words, adjacent intervals within a sorted list are merged if they either overlap or meet.

Note that because the semantics for overlaps and meets are themselves defined in terms of the interval successor and predecessor operators,
    sets of date/time-based intervals that are only defined to a particular precision will calculate meets and overlaps at that precision.
    For example, a list of DateTime-based intervals where the boundaries are all specified to the hour will collapse at the hour precision,
        unless the collapse precision is overridden with the per argument.

The per argument determines the precision at which the collapse will be performed, and must be a quantity value that is compatible with the
    point type of the input intervals. For numeric intervals, this means a default unit ('1'). For date/time intervals, this means a temporal duration.

If the list of intervals is empty, the result is empty. If the list of intervals contains a single interval, the result is a list with that interval.
    If the list of intervals contains nulls, they will be excluded from the resulting list.

If the list argument is null, the result is null.

If the per argument is null, the default unit interval for the point type of the intervals involved will be used
    (i.e. the interval that has a width equal to the result of the successor function for the point type).
*/
object CollapseEvaluator {
    private fun getIntervalWithPerApplied(
        interval: Interval,
        per: Quantity,
        state: State?,
    ): Interval {
        if (per.value == BigDecimal("0")) {
            return interval
        } else if (interval.pointType == integerTypeName) {
            return Interval(
                interval.start,
                true,
                AddEvaluator.add(interval.end, per.value!!.toInt().toCqlInteger(), state),
                true,
                state = state,
            )
        } else if (interval.pointType == decimalTypeName) {
            return Interval(
                interval.start,
                true,
                AddEvaluator.add(interval.end, per.value?.toCqlDecimal(), state),
                true,
                state = state,
            )
        } else {
            return Interval(
                interval.start,
                true,
                AddEvaluator.add(interval.end, per, state),
                true,
                state = state,
            )
        }
    }

    /**
     * The precision to compare the boundaries at: the unit of [per], or the finest precision of the
     * point type when [per] has been added to the intervals ([perApplied]) or when the type doesn't
     * have the unit.
     */
    private fun collapsePrecision(
        intervals: kotlin.collections.List<Interval>,
        per: Quantity,
        perApplied: kotlin.Boolean,
    ): String? {
        val point = intervals.firstNotNullOfOrNull { it.start ?: it.end }
        return when {
            perApplied -> finestPrecision(point)
            per.unit == "1" -> null
            else -> comparisonPrecision(point, per.unit!!)
        }
    }

    /** The finest precision values like [point] can be compared at: day for a Date. */
    private fun finestPrecision(point: Value?): String = if (point is Date) "day" else "millisecond"

    /**
     * [precision], or the finest precision of [point]'s type when the type doesn't have it, such as
     * hour for a Date (`per 1 hour`). Date and Time reject such a precision when compared, and
     * comparing at the finest precision is what they did before.
     */
    private fun comparisonPrecision(point: Value?, precision: String): String {
        val valid =
            when (point) {
                is Date -> Precision.fromString(precision) in DATE_PRECISIONS
                is Time -> Precision.fromString(precision) !in DATE_PRECISIONS
                else -> true
            }
        return if (valid) precision else finestPrecision(point)
    }

    private val DATE_PRECISIONS =
        setOf(Precision.YEAR, Precision.MONTH, Precision.WEEK, Precision.DAY)

    fun collapse(list: Value?, per: Value?, state: State?): List? {
        if (list == null) {
            return null
        }

        if (!(list is List && list.all { it is Interval? } && per is Quantity?)) {
            throw InvalidOperatorArgument(
                "Collapse(List<Interval<T>>, Quantity)",
                "Collapse(${list.typeAsString}, ${per?.typeAsString})",
            )
        }

        val intervals = list.filterIsInstance<Interval>().toMutableList()

        return collapse(intervals, per, state).toCqlList()
    }

    fun collapse(
        intervals: kotlin.collections.List<Interval>,
        per: Quantity?,
        state: State?,
    ): kotlin.collections.List<Interval> {
        val intervals = intervals.toMutableList()

        if (intervals.size == 1 || intervals.isEmpty()) {
            return intervals
        }
        val first = intervals[0]
        val isTemporal = first.start is BaseTemporal || first.end is BaseTemporal

        intervals.sortWith { left, right -> SortHelper.compare(left, right, state) }
        val effectivePer = per ?: Quantity().withValue(BigDecimal(0)).withDefaultUnit()
        // Temporal DataTypes already receive the precision adjustments at the OverlapsEvaluator
        // and MeetsEvaluator. But they can only do full units (ms, seconds, days): They cannot do
        // "4 days" of precision. The getIntervalWithPerApplied takes that into account.
        val perIsOneUnit =
            isTemporal &&
                (effectivePer.value!!.compareTo(ONE) == 0 ||
                    effectivePer.value.compareTo(ZERO) == 0)
        val precision = collapsePrecision(intervals, effectivePer, isTemporal && !perIsOneUnit)

        var i = 0
        while (i < intervals.size - 1) {
            val applyPer =
                if (perIsOneUnit) intervals[i]
                else getIntervalWithPerApplied(intervals[i], effectivePer, state)

            val doMerge =
                AnyTrueEvaluator.anyTrue(
                        listOf(
                                OverlapsEvaluator.overlaps(
                                    applyPer,
                                    intervals[i + 1],
                                    precision,
                                    state,
                                ),
                                MeetsEvaluator.meets(applyPer, intervals[i + 1], precision, state),
                            )
                            .toCqlList()
                    )
                    .value

            if (doMerge) {
                val isNextEndGreater =
                    if (isTemporal)
                        AfterEvaluator.after(intervals[i + 1].end, applyPer.end, precision, state)
                            ?.value
                    else GreaterEvaluator.greater(intervals[i + 1].end, applyPer.end, state)?.value

                intervals[i] =
                    Interval(
                        applyPer.start,
                        true,
                        if (isNextEndGreater != null && isNextEndGreater) (intervals[i + 1]).end
                        else applyPer.end,
                        true,
                        state = state,
                    )
                intervals.removeAt(i + 1)
                i -= 1
            }
            ++i
        }

        return intervals
    }
}
