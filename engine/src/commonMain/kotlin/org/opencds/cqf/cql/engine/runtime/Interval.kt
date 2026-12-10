package org.opencds.cqf.cql.engine.runtime

import kotlin.js.JsExport
import kotlin.jvm.JvmOverloads
import org.cqframework.cql.shared.JsOnlyExport
import org.cqframework.cql.shared.QName
import org.opencds.cqf.cql.engine.elm.executing.GreaterEvaluator.greater
import org.opencds.cqf.cql.engine.elm.executing.MaxValueEvaluator.maxValue
import org.opencds.cqf.cql.engine.elm.executing.MinValueEvaluator.minValue
import org.opencds.cqf.cql.engine.elm.executing.PredecessorEvaluator.predecessor
import org.opencds.cqf.cql.engine.elm.executing.SubtractEvaluator.subtract
import org.opencds.cqf.cql.engine.elm.executing.SuccessorEvaluator.successor
import org.opencds.cqf.cql.engine.exception.InvalidInterval
import org.opencds.cqf.cql.engine.exception.InvalidOperatorArgument
import org.opencds.cqf.cql.engine.exception.TypeOverflow
import org.opencds.cqf.cql.engine.exception.TypeUnderflow
import org.opencds.cqf.cql.engine.execution.State

@JsOnlyExport
class Interval
@JvmOverloads
@Suppress("NON_EXPORTABLE_TYPE")
constructor(
    val low: Value?,
    val lowClosed: kotlin.Boolean,
    val high: Value?,
    val highClosed: kotlin.Boolean,
    val isUncertain: kotlin.Boolean = false,
) : Value {
    override val typeAsString: kotlin.String
        get() = "Interval<${this.pointType}>"

    /** The type of the boundary values, when at least one boundary is present. */
    private val inferredPointType: QName?

    /** The point type given when the interval was built, used when both boundaries are null. */
    private var declaredPointType: QName? = null

    /**
     * Inferred from the runtime values of the low and/or high boundaries. When both boundaries are
     * null, this is the point type given when the interval was built, or System.Any when none was.
     */
    val pointType: QName
        get() = inferredPointType ?: declaredPointType ?: anyTypeName

    init {
        val lowNamedType = getNamedTypeForCqlValue(low)
        val highNamedType = getNamedTypeForCqlValue(high)

        if (lowNamedType == null) {
            throw InvalidInterval(
                "The low boundary value of the interval must be an instance of a CQL named type."
            )
        }
        if (highNamedType == null) {
            throw InvalidInterval(
                "The high boundary value of the interval must be an instance of a CQL named type."
            )
        }

        if (low != null && high != null) {
            // Make sure low and high are of the same type
            if (lowNamedType != highNamedType) {
                throw InvalidInterval(
                    "Low and high boundary values of an interval must be of the same type."
                )
            }
        }

        // Use the type of the non-null boundary. Both boundaries can be null: an interval with
        // null boundaries is still an interval, and its point type is then the declared one.
        inferredPointType =
            when {
                low != null -> lowNamedType
                high != null -> highNamedType
                else -> null
            }

        // Make sure the start is not after the end. Without a state, Quantities in different units
        // can't be compared (no UCUM service), so the constructor that takes one checks those.
        if (low != null && high != null) {
            checkStartNotAfterEnd(null)
        }
    }

    @JsExport.Ignore
    constructor(
        low: Value?,
        lowClosed: kotlin.Boolean,
        high: Value?,
        highClosed: kotlin.Boolean,
        isUncertain: kotlin.Boolean = false,
        state: State? = null,
    ) : this(low, lowClosed, high, highClosed, isUncertain) {
        // The primary constructor has already checked everything that can be compared without a
        // state, which leaves Quantities in different units.
        if (low is Quantity && high is Quantity && low.unit != high.unit) {
            checkStartNotAfterEnd(state)
        }
    }

    /**
     * Builds an interval whose point type is known even when both boundaries are null, such as
     * `Interval[null as Integer, null as Integer]`. When a boundary is present, its type is the
     * point type and [pointType] is ignored.
     */
    @JsExport.Ignore
    constructor(
        low: Value?,
        lowClosed: kotlin.Boolean,
        high: Value?,
        highClosed: kotlin.Boolean,
        pointType: QName?,
        state: State? = null,
    ) : this(low, lowClosed, high, highClosed, false, state) {
        withDeclaredPointType(pointType)
    }

    private fun withDeclaredPointType(pointType: QName?): Interval {
        if (inferredPointType == null) {
            declaredPointType = pointType
        }
        return this
    }

    /**
     * Throws if the start is after the end. An order that is unknown, such as between boundaries of
     * different precisions, or a start or end that can't be represented, doesn't show that the
     * start is after the end, so it is allowed.
     */
    private fun checkStartNotAfterEnd(state: State?) {
        val isStartAfterEnd =
            try {
                greater(this.start, this.end, state)
            } catch (_: TypeOverflow) {
                null
            } catch (_: TypeUnderflow) {
                null
            }
        if (isStartAfterEnd?.value == true) {
            throw InvalidInterval(
                "Invalid Interval - the ending boundary ($high) must be greater than or equal to the starting boundary ($low)."
            )
        }
    }

    fun withLow(low: Value?): Interval {
        return Interval(low, lowClosed, high, highClosed, isUncertain)
            .withDeclaredPointType(pointType)
    }

    fun withHigh(high: Value?): Interval {
        return Interval(low, lowClosed, high, highClosed, isUncertain)
            .withDeclaredPointType(pointType)
    }

    val start: Value?
        /*
        Returns the starting point of the interval.

        If the low boundary of the interval is open, returns the Successor of the low value of the interval.
        Note that if the low value of the interval is null, the result is null.

        If the low boundary of the interval is closed and the low value of the interval is not null,
        returns the low value of the interval. Otherwise, the result is the minimum value of
        the point type of the interval.
         */
        get() {
            return if (!lowClosed) {
                successor(low)
            } else if (low != null) {
                low
            } else if (high is Quantity) {
                Quantity().withValue(Constants.MIN_DECIMAL).withUnit(high.unit)
            } else if (hasNoMinimumOrMaximum()) {
                null
            } else {
                minValue(pointType)
            }
        }

    val end: Value?
        /*
        Returns the ending point of an interval.

        If the high boundary of the interval is open, returns the Predecessor of the high value of the interval.
        Note that if the high value of the interval is null, the result is null.

        If the high boundary of the interval is closed and the high value of the interval is not null,
        returns the high value of the interval. Otherwise, the result is the maximum value of
        the point type of the interval.
         */
        get() {
            return if (!highClosed) {
                predecessor(high)
            } else if (high != null) {
                high
            } else if (low is Quantity) {
                Quantity().withValue(Constants.MAX_DECIMAL).withUnit(low.unit)
            } else if (hasNoMinimumOrMaximum()) {
                null
            } else {
                maxValue(pointType)
            }
        }

    /**
     * True when the minimum and maximum of the point type are unknown, so a closed null boundary
     * has no value: the point type is unknown (System.Any), or it is Quantity and neither boundary
     * gives a unit.
     */
    private fun hasNoMinimumOrMaximum(): kotlin.Boolean =
        pointType == anyTypeName || pointType == quantityTypeName

    private var hash = 0

    override fun hashCode(): Int {
        var result = hash
        if (result == 0) {
            result = listOf(low, lowClosed, high, highClosed, isUncertain, pointType).hashCode()
            hash = result
        }
        return result
    }

    override fun equals(other: Any?): kotlin.Boolean =
        this === other ||
            (other is Interval &&
                low == other.low &&
                lowClosed == other.lowClosed &&
                high == other.high &&
                highClosed == other.highClosed &&
                isUncertain == other.isUncertain &&
                pointType == other.pointType)

    override fun toString(): kotlin.String {
        return "Interval${if (this.lowClosed) "[" else "("}${if (this.low == null) "null" else this.low.toString()}, ${if (this.high == null) "null" else this.high.toString()}${if (this.highClosed) "]" else ")"}"
    }

    companion object {
        @JsExport.Ignore
        fun getSize(start: Value?, end: Value?, state: State?): Value? {
            if (start == null || end == null) {
                return null
            }

            if (start is Integer || start is Decimal || start is Quantity) {
                return subtract(end, start, state)
            }

            throw InvalidOperatorArgument(
                "Cannot perform width operator with argument of type '${start.typeAsString}'."
            )
        }
    }
}
