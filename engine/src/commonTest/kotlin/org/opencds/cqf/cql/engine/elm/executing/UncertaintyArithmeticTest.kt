package org.opencds.cqf.cql.engine.elm.executing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.toCqlInteger

/** Arithmetic on uncertainties ranges over every pair of values from the two operands. */
class UncertaintyArithmeticTest {
    private fun uncertainty(low: Int, high: Int) =
        Interval(low.toCqlInteger(), true, high.toCqlInteger(), true, true)

    private fun assertRange(low: Int, high: Int, actual: Any?) {
        val interval = actual as Interval
        assertEquals(low.toCqlInteger(), interval.start)
        assertEquals(high.toCqlInteger(), interval.end)
        assertTrue(interval.isUncertain)
    }

    @Test
    fun add() {
        assertRange(34, 88, AddEvaluator.add(uncertainty(17, 44), uncertainty(17, 44), null))
    }

    @Test
    fun subtract() {
        assertRange(
            1,
            39,
            SubtractEvaluator.subtract(uncertainty(17, 44), uncertainty(5, 16), null),
        )
        assertRange(
            -72,
            -15,
            SubtractEvaluator.subtract(uncertainty(17, 44), uncertainty(59, 89), null),
        )
    }

    @Test
    fun multiplyWithNegativeBoundaries() {
        // The extremes come from the cross products: -3 * 5 and 4 * 5
        assertRange(
            -15,
            20,
            MultiplyEvaluator.multiply(uncertainty(-3, 4), uncertainty(2, 5), null),
        )
        // -3 * -5 and 4 * -5
        assertRange(
            -20,
            15,
            MultiplyEvaluator.multiply(uncertainty(-3, 4), uncertainty(-5, -2), null),
        )
    }

    @Test
    fun truncatedDivide() {
        assertRange(
            1,
            8,
            TruncatedDivideEvaluator.div(uncertainty(17, 44), uncertainty(5, 16), null),
        )
        assertRange(
            -8,
            -1,
            TruncatedDivideEvaluator.div(uncertainty(17, 44), uncertainty(-16, -5), null),
        )
    }

    @Test
    fun divisionByAnUncertaintyThatContainsZeroIsNull() {
        assertNull(TruncatedDivideEvaluator.div(uncertainty(17, 44), uncertainty(-1, 5), null))
        assertNull(TruncatedDivideEvaluator.div(uncertainty(17, 44), uncertainty(0, 5), null))
    }
}
