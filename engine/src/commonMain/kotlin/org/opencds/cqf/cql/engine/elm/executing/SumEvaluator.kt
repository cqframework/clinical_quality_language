package org.opencds.cqf.cql.engine.elm.executing

import kotlin.jvm.JvmStatic
import org.opencds.cqf.cql.engine.exception.InvalidOperatorArgument
import org.opencds.cqf.cql.engine.execution.State
import org.opencds.cqf.cql.engine.runtime.List
import org.opencds.cqf.cql.engine.runtime.Value

/*
Sum(argument List<Integer>) Integer
Sum(argument List<Long>) Long
Sum(argument List<Decimal>) Decimal
Sum(argument List<Quantity>) Quantity

The Sum operator returns the sum of non-null elements in the source.
If the source contains no non-null elements, null is returned.
If the list is null, the result is null.
Return types: Integer, BigDecimal & Quantity
*/
object SumEvaluator {
    @JvmStatic
    fun sum(source: Value?, state: State?): Value? {
        if (source == null) {
            return null
        }

        if (source is List) {
            val elements = source.filterNotNull()
            var sum: Value? = elements.firstOrNull()
            for (element in elements.drop(1)) {
                // A null total means the sum overflowed, so the whole sum is null. Carrying on
                // would restart the total from the next element.
                if (sum == null) {
                    break
                }
                sum = AddEvaluator.add(sum, element, state)
            }

            return sum
        }

        throw InvalidOperatorArgument(
            "Sum(List<Integer>), Sum(List<Long>), Sum(List<Decimal>) or Sum(List<Quantity>)",
            "Sum(${source.typeAsString})",
        )
    }
}
