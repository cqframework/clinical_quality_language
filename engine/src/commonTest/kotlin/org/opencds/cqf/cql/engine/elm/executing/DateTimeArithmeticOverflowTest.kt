package org.opencds.cqf.cql.engine.elm.executing

import kotlin.test.Test
import kotlin.test.assertNull
import org.cqframework.cql.shared.BigDecimal
import org.opencds.cqf.cql.engine.runtime.Date
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.Quantity

class DateTimeArithmeticOverflowTest {
    private val utc = BigDecimal("0")

    private fun quantity(value: Int, unit: String) =
        Quantity().withValue(BigDecimal(value.toString())).withUnit(unit)

    @Test
    fun addOutsideSupportedYearRangeReturnsNull() {
        assertNull(AddEvaluator.add(Date(9999, 12, 31), quantity(1, "day"), null))
        assertNull(
            AddEvaluator.add(DateTime(utc, 9999, 12, 31, 23, 59, 59, 999), quantity(1, "day"), null)
        )
        assertNull(
            AddEvaluator.add(
                DateTime(utc, 9999, 12, 31, 23, 59, 59, 999),
                quantity(1, "millisecond"),
                null,
            )
        )
        assertNull(AddEvaluator.add(DateTime(utc, 2005, 10, 10), quantity(8000, "years"), null))
    }

    @Test
    fun subtractOutsideSupportedYearRangeReturnsNull() {
        assertNull(SubtractEvaluator.subtract(Date(1, 1, 1), quantity(1, "day"), null))
        assertNull(
            SubtractEvaluator.subtract(DateTime(utc, 1, 1, 1, 0, 0, 0, 0), quantity(1, "day"), null)
        )
        assertNull(
            SubtractEvaluator.subtract(
                DateTime(utc, 1, 1, 1, 0, 0, 0, 0),
                quantity(1, "millisecond"),
                null,
            )
        )
        assertNull(
            SubtractEvaluator.subtract(DateTime(utc, 2005, 10, 10), quantity(2005, "years"), null)
        )
    }
}
