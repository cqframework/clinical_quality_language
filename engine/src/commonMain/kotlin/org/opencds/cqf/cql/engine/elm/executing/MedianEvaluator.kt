package org.opencds.cqf.cql.engine.elm.executing

import kotlin.jvm.JvmStatic
import org.cqframework.cql.shared.BigDecimal
import org.opencds.cqf.cql.engine.exception.InvalidOperatorArgument
import org.opencds.cqf.cql.engine.execution.State
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.Integer
import org.opencds.cqf.cql.engine.runtime.List
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.SortHelper
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.toCqlDecimal
import org.opencds.cqf.cql.engine.runtime.toCqlInteger

/*
Median(argument List<Decimal>) Decimal
Median(argument List<Quantity>) Quantity

The Median operator returns the median of the elements in source.
If the source contains no non-null elements, null is returned.
If the source is null, the result is null.
*/
object MedianEvaluator {
    @JvmStatic
    fun median(source: Value?, state: State?): Value? {
        if (source == null) {
            return null
        }

        if (source is List) {
            val itr = source.iterator()

            if (!itr.hasNext()) { // empty
                return null
            }

            val values = mutableListOf<Value?>()
            while (itr.hasNext()) {
                val value = itr.next()
                if (value != null) {
                    values.add(value)
                }
            }

            if (values.isEmpty()) { // all null
                return null
            }

            values.sortWith { left, right -> SortHelper.compare(left, right, state) }

            if (values.size % 2 != 0) {
                return values[values.size / 2]
            } else {
                if (values[0] is Integer) { // size of list is even
                    // Add the two middle values as Longs so the sum cannot overflow. Their
                    // truncated mean always fits in an Integer.
                    val upper = (values[values.size / 2] as Integer).value.toLong()
                    val lower = (values[(values.size / 2) - 1] as Integer).value.toLong()
                    return ((upper + lower) / 2L).toInt().toCqlInteger()
                } else if (values[0] is Decimal || values[0] is Quantity) {
                    return DivideEvaluator.divide(
                        AddEvaluator.add(
                            values[values.size / 2],
                            values[(values.size / 2) - 1],
                            state,
                        ),
                        BigDecimal("2.0").toCqlDecimal(),
                        state,
                    )
                }
            }
        }

        throw InvalidOperatorArgument(
            "Median(List<Decimal>) or Median(List<Quantity>)",
            "Median(${source.typeAsString})",
        )
    }
}
