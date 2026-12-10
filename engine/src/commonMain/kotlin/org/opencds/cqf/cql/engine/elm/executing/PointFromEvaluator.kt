package org.opencds.cqf.cql.engine.elm.executing

import kotlin.jvm.JvmStatic
import org.opencds.cqf.cql.engine.exception.InvalidInterval
import org.opencds.cqf.cql.engine.exception.InvalidOperatorArgument
import org.opencds.cqf.cql.engine.execution.State
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.Value

/*
point from(argument Interval<T>) : T
The point from operator extracts the single point from a unit interval. If the argument is not a unit interval, a run-time error is thrown.

If the argument is null, the result is null.
* */
object PointFromEvaluator {
    @JvmStatic
    fun pointFrom(operand: Value?, state: State?): Value? {
        if (operand == null) {
            return null
        }

        if (operand is Interval) {
            val start = operand.start
            val end = operand.end

            val equal = EqualEvaluator.equal(start, end, state)

            // Whether the interval is a unit interval is unknown, as for Interval(null, null), so
            // the point is too. Closed null boundaries are the minimum and maximum of the point
            // type, so Interval[null, null] is the maximum interval and never a unit interval, even
            // when its point type and so its start and end are unknown.
            val isMaximumInterval =
                operand.low == null &&
                    operand.lowClosed &&
                    operand.high == null &&
                    operand.highClosed
            if (equal?.value == true || (equal == null && !isMaximumInterval)) {
                // A unit interval's point is its start. When it is unknown whether the interval is
                // a unit interval, the point is unknown too.
                return if (equal == null) null else start
            }

            throw InvalidInterval(
                "Cannot perform PointFrom operation on intervals that are not unit intervals."
            )
        }

        throw InvalidOperatorArgument(
            "PointFrom(Interval<T>)",
            "PointFrom(${operand.typeAsString})",
        )
    }
}
