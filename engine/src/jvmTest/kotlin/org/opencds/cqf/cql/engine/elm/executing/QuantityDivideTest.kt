package org.opencds.cqf.cql.engine.elm.executing

import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.jupiter.api.Test
import org.opencds.cqf.cql.engine.execution.CqlTestBase
import org.opencds.cqf.cql.engine.execution.State
import org.opencds.cqf.cql.engine.runtime.Quantity

/**
 * Quantity / Quantity keeps the precision of Decimal division (#1963). The digits are compared
 * exactly, so trailing zeros (2.75000000) and rounding (0.99999999 for 1) both fail.
 */
internal class QuantityDivideTest : CqlTestBase() {
    private fun q(value: String, unit: String) =
        Quantity().withValue(BigDecimal(value)).withUnit(unit)

    private fun assertDivide(expected: String, left: Quantity, right: Quantity) {
        val result = DivideEvaluator.divide(left, right, State(environment!!))
        assertIs<Quantity>(result)
        assertEquals(expected, "${result.value!!.toPlainString()} '${result.unit}'")
    }

    @Test
    fun sameUnitIsDecimalDivision() {
        assertDivide("-2.75 '1'", q("-5.5", "mg"), q("2.0", "mg"))
        assertDivide("0.33333333 '1'", q("1.0", "mg"), q("3.0", "mg"))
    }

    @Test
    fun convertedUnitsKeepNoTrailingZeros() {
        assertDivide("2 '1'", q("1.0", "g"), q("500", "mg"))
        assertDivide("2500 'g.m-3'", q("10.0", "mg"), q("4.0", "mL"))
        assertDivide("0.04 'm'", q("12", "cm2"), q("3", "cm"))
        assertDivide("453.59237 '1'", q("1", "[lb_av]"), q("1", "g"))
        assertDivide("20 '1'", q("1", "h"), q("3", "min"))
    }

    @Test
    fun conversionsWithoutAnExactDecimalFactor() {
        assertDivide("1 '1'", q("3", "[ft_i]"), q("1", "[yd_i]"))
        assertDivide("1 '1'", q("7", "d"), q("1", "wk"))
        assertDivide("0.22222222 '1'", q("2", "[ft_i]"), q("3", "[yd_i]"))
        assertDivide("0.00220462 '1'", q("1", "g"), q("1", "[lb_av]"))
        assertDivide("60 '1'", q("1", "{beats}/min"), q("1", "{beats}/h"))
        assertDivide("1 '1'", q("1609.344", "m"), q("1", "[mi_i]"))
    }
}
