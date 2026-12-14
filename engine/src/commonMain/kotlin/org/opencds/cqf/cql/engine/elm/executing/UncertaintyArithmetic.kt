package org.opencds.cqf.cql.engine.elm.executing

import org.opencds.cqf.cql.engine.execution.State
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.Value

/**
 * Arithmetic on uncertainties, such as the result of a duration or difference between imprecise
 * dates and times. An uncertainty is an interval of the values the exact result could have, so the
 * result of an operation is the range of results for every pair of values from the two operands.
 * The extremes of that range are among the results for the operands' boundaries.
 */
internal object UncertaintyArithmetic {
    /**
     * Applies [operation] to the boundaries of [left] and [right], and returns the interval from
     * the smallest to the largest result, or null if any result is null.
     */
    fun combine(
        left: Interval,
        right: Interval,
        state: State?,
        operation: (Value?, Value?) -> Value?,
    ): Interval? {
        val results =
            listOf(
                operation(left.start, right.start),
                operation(left.start, right.end),
                operation(left.end, right.start),
                operation(left.end, right.end),
            )
        if (results.any { it == null }) {
            return null
        }
        var low = results[0]
        var high = results[0]
        for (result in results.drop(1)) {
            if (LessEvaluator.less(result, low, state)?.value == true) {
                low = result
            }
            if (GreaterEvaluator.greater(result, high, state)?.value == true) {
                high = result
            }
        }
        return Interval(
            low,
            true,
            high,
            true,
            isUncertain = left.isUncertain || right.isUncertain,
            state = state,
        )
    }

    /**
     * Like [combine], for division. If [right] contains zero, the quotient has no bound, so the
     * result is null.
     */
    fun combineDivision(
        left: Interval,
        right: Interval,
        state: State?,
        operation: (Value?, Value?) -> Value?,
    ): Interval? {
        // The zero of the boundaries' type
        val zero = SubtractEvaluator.subtract(right.start, right.start, state)
        val containsZero =
            LessOrEqualEvaluator.lessOrEqual(right.start, zero, state)?.value != false &&
                GreaterOrEqualEvaluator.greaterOrEqual(right.end, zero, state)?.value != false
        return if (containsZero) null else combine(left, right, state, operation)
    }
}
