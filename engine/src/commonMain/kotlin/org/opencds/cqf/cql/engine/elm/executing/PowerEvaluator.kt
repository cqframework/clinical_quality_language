package org.opencds.cqf.cql.engine.elm.executing

import kotlin.jvm.JvmStatic
import kotlin.math.pow
import org.cqframework.cql.shared.BigDecimal
import org.opencds.cqf.cql.engine.exception.InvalidOperatorArgument
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.DecimalHelper
import org.opencds.cqf.cql.engine.runtime.Integer
import org.opencds.cqf.cql.engine.runtime.Long
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.toCqlDecimal
import org.opencds.cqf.cql.engine.runtime.toCqlInteger
import org.opencds.cqf.cql.engine.runtime.toCqlLong

/*
^(argument Integer, exponent Integer) Integer
^(argument Decimal, exponent Decimal) Decimal

The power (^) operator raises the first argument to the power given by the second argument.
When invoked with mixed Integer and Decimal arguments, the Integer argument will be implicitly converted to Decimal.
If either argument is null, the result is null.
*/
object PowerEvaluator {
    /**
     * Above this exponent, 1 / base^n is below the smallest Decimal step (10^-8) for any base other
     * than 0, 1 and -1, so it rounds to the same value as for any larger exponent of the same
     * parity.
     */
    private const val MAX_SIGNIFICANT_NEGATIVE_EXPONENT = 64L

    /**
     * Integer and Long power with a negative [exponent], as the Decimal 1.0 / base^-exponent. The
     * division follows the Divide operator, so a zero base gives null and the result is rounded to
     * Decimal precision.
     */
    private fun negativePower(base: kotlin.Long, exponent: kotlin.Long): Value? {
        // The exponent is reduced to a small value of the same parity before it is negated, so
        // the minimum Long does not overflow
        val reduced =
            if (exponent >= -MAX_SIGNIFICANT_NEGATIVE_EXPONENT) -exponent
            else MAX_SIGNIFICANT_NEGATIVE_EXPONENT - (exponent and 1L)
        return DivideEvaluator.divide(
            BigDecimal("1.0").toCqlDecimal(),
            BigDecimal(base).pow(reduced.toInt()).toCqlDecimal(),
            null,
        )
    }

    @JvmStatic
    fun power(left: Value?, right: Value?): Value? {
        if (left == null || right == null) {
            return null
        }

        if (left is Integer && right is Integer) {
            if (right.value < 0) {
                return negativePower(left.value.toLong(), right.value.toLong())
            }
            return CheckedArithmetic.power(left.value, right.value)?.toCqlInteger()
        }

        if (left is Long && right is Long) {
            if (right.value < 0) {
                return negativePower(left.value, right.value)
            }

            return CheckedArithmetic.power(left.value, right.value)?.toCqlLong()
        }

        if (left is Decimal && right is Decimal) {
            val result = left.value.toDouble().pow(right.value.toDouble())
            if (!result.isFinite()) {
                return null
            }
            return DecimalHelper.validateDecimal(BigDecimal(result), null)?.toCqlDecimal()
        }

        throw InvalidOperatorArgument(
            "Power(Integer, Integer), Power(Long, Long) or Power(Decimal, Decimal)",
            "Power(${left.typeAsString}, ${right.typeAsString})",
        )
    }
}
