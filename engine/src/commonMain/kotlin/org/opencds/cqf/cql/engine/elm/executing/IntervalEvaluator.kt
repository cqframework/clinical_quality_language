package org.opencds.cqf.cql.engine.elm.executing

import org.cqframework.cql.elm.visiting.ElmLibraryVisitor
import org.cqframework.cql.shared.QName
import org.hl7.elm.r1.As
import org.hl7.elm.r1.Expression
import org.hl7.elm.r1.Interval
import org.hl7.elm.r1.IntervalTypeSpecifier
import org.hl7.elm.r1.NamedTypeSpecifier
import org.opencds.cqf.cql.engine.execution.State
import org.opencds.cqf.cql.engine.runtime.Boolean
import org.opencds.cqf.cql.engine.runtime.Value

object IntervalEvaluator {
    fun internalEvaluate(
        interval: Interval?,
        state: State?,
        visitor: ElmLibraryVisitor<Value?, State?>,
    ): Value? {
        val low =
            if (interval!!.low != null) visitor.visitExpression(interval.low!!, state) else null

        var lowClosedObj: Boolean? = Boolean.FALSE
        if (interval.lowClosedExpression != null) {
            lowClosedObj =
                visitor.visitExpression(interval.lowClosedExpression!!, state) as Boolean?
        }

        val lowClosed =
            if (interval.lowClosedExpression != null && lowClosedObj != null) lowClosedObj.value
            else interval.isLowClosed()

        val high =
            if (interval.high != null) visitor.visitExpression(interval.high!!, state) else null

        var highClosedObj: Boolean? = Boolean.FALSE
        if (interval.highClosedExpression != null) {
            highClosedObj =
                visitor.visitExpression(interval.highClosedExpression!!, state) as Boolean?
        }

        val highClosed =
            if (interval.highClosedExpression != null && highClosedObj != null) highClosedObj.value
            else interval.isHighClosed()

        // An interval with null boundaries is still an interval: a closed null boundary is the
        // minimum or maximum of the point type (Start, End), and an open one is unknown. Neither
        // boundary carries a type then, so the point type comes from the ELM.
        return org.opencds.cqf.cql.engine.runtime.Interval(
            low,
            lowClosed ?: true,
            high,
            highClosed ?: true,
            if (low == null && high == null) declaredPointType(interval, state) else null,
            state = state,
        )
    }

    /**
     * The point type the ELM declares for an interval: the type a boundary is cast to
     * (`Interval[null as Integer, null as Integer]`, or the implicit cast the translator adds when
     * an operator needs `Interval<Integer>`), or the interval's result type when the translator
     * annotates it. Null when the ELM does not say, and the interval is then an Interval<Any>.
     */
    private fun declaredPointType(interval: Interval, state: State?): QName? {
        val declared =
            castType(interval.low)
                ?: castType(interval.high)
                ?: ((interval.resultTypeSpecifier as? IntervalTypeSpecifier)?.pointType
                        as? NamedTypeSpecifier)
                    ?.name
        return declared?.let { state?.environment?.fixupQName(it) ?: it }
    }

    private fun castType(boundary: Expression?): QName? =
        (boundary as? As)?.let { it.asType ?: (it.asTypeSpecifier as? NamedTypeSpecifier)?.name }
}
