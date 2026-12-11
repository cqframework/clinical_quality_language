package org.opencds.cqf.cql.engine.elm.executing

import kotlin.jvm.JvmStatic
import org.cqframework.cql.cql2elm.ucum.UcumService
import org.cqframework.cql.shared.BigDecimal
import org.cqframework.cql.shared.RoundingMode
import org.opencds.cqf.cql.engine.exception.InvalidOperatorArgument
import org.opencds.cqf.cql.engine.execution.State
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.DecimalHelper
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.toCqlDecimal

/*
/(left Decimal, right Decimal) Decimal
/(left Quantity, right Decimal) Quantity
/(left Quantity, right Quantity) Quantity

The divide (/) operator performs numeric division of its arguments.
Note that this operator is Decimal division; for Integer division, use the truncated divide (div) operator.
When invoked with Integer arguments, the arguments will be implicitly converted to Decimal.
For division operations involving quantities, the resulting quantity will have the appropriate unit. For example:
12 'cm2' / 3 'cm'
In this example, the result will have a unit of 'cm'.
If either argument is null, the result is null.
*/
@Suppress("CyclomaticComplexMethod")
object DivideEvaluator {
    private val ONE = BigDecimal("1")

    /**
     * Decimal places kept when dividing values converted to canonical units, before rounding to the
     * Decimal precision. Unit sizes such as 1/60 are themselves rounded, so a few digits more than
     * the 8 a Decimal keeps absorb that error: 3 '[ft_i]' / 1 '[yd_i]' is 1, not 0.99999999.
     */
    private const val CANONICAL_DIVISION_SCALE = 20

    /**
     * The size of [unit] in UCUM canonical units: 0.3048 for '[ft_i]' (in 'm'). UCUM's multiply
     * gives it exactly where its divideBy rounds it to the significant figures of the unit
     * definitions (0.305).
     */
    private fun canonicalSize(ucumService: UcumService, unit: String): BigDecimal =
        ucumService.multiply(Pair(ONE, unit), Pair(ONE, "1")).first

    private fun divideHelper(left: Decimal, right: Decimal?, state: State?): Decimal? {
        if (EqualEvaluator.equal(right, BigDecimal("0.0").toCqlDecimal(), state)?.value == true) {
            return null
        }

        return try {
            DecimalHelper.verifyPrecision(left.value.divide(right!!.value), null).toCqlDecimal()
        } catch (e: ArithmeticException) {
            left.value.divide(right!!.value, 8, RoundingMode.FLOOR).toCqlDecimal()
        }
    }

    /**
     * Divides [leftValue] in a unit of [leftSize] canonical units by [rightValue] in a unit of
     * [rightSize], giving the quotient in canonical units.
     */
    private fun divideInCanonicalUnits(
        leftValue: BigDecimal,
        leftSize: BigDecimal,
        rightValue: BigDecimal,
        rightSize: BigDecimal,
        state: State?,
    ): Decimal? {
        if (leftSize.compareTo(rightSize) == 0) {
            // Units of the same size: Decimal division, -5.5 'mg' / 2.0 'mg' is -2.75 '1'
            return divideHelper(leftValue.toCqlDecimal(), rightValue.toCqlDecimal(), state)
        }
        val quotient =
            leftValue
                .multiply(leftSize)
                .divide(
                    rightValue.multiply(rightSize),
                    CANONICAL_DIVISION_SCALE,
                    RoundingMode.HALF_UP,
                )
        return DecimalHelper.verifyPrecision(quotient.stripTrailingZeros(), null).toCqlDecimal()
    }

    @JvmStatic
    fun divide(left: Value?, right: Value?, state: State?): Value? {
        if (left == null || right == null) {
            return null
        }

        if (left is Decimal && right is Decimal) {
            return divideHelper(left, right, state)
        } else if (left is Quantity && right is Quantity) {
            val leftValue = left.value!!
            val leftUnit = left.unit!!
            val rightValue = right.value!!
            val rightUnit = right.unit!!
            if (
                EqualEvaluator.equal(
                        rightValue.toCqlDecimal(),
                        BigDecimal("0.0").toCqlDecimal(),
                        state,
                    )
                    ?.value != false
            ) {
                return null
            }
            val resultValue: Decimal?
            val resultUnit: String
            if (rightUnit == "1") {
                resultValue =
                    divideHelper(leftValue.toCqlDecimal(), rightValue.toCqlDecimal(), state)
                resultUnit = leftUnit
            } else {
                val ucumService = state?.environment?.libraryManager?.ucumService!!
                try {
                    // UCUM's divideBy gives the result unit, in canonical units, but rounds its
                    // value to the operands' significant figures (-5.5 / 2.0 gives -2.8). So take
                    // only the unit from it, and divide the values converted to canonical units.
                    resultUnit =
                        ucumService
                            .divideBy(Pair(ONE, leftUnit), Pair(ONE, rightUnit))
                            .second
                            .ifEmpty { "1" }
                    resultValue =
                        divideInCanonicalUnits(
                            leftValue,
                            canonicalSize(ucumService, leftUnit),
                            rightValue,
                            canonicalSize(ucumService, rightUnit),
                            state,
                        )
                } catch (e: Exception) {
                    @Suppress("TooGenericExceptionThrown") throw RuntimeException(e)
                }
            }
            return Quantity().withValue(resultValue?.value).withUnit(resultUnit)
        } else if (left is Quantity && right is Decimal) {
            val value = divideHelper(left.value!!.toCqlDecimal(), right, state)
            return if (value != null) Quantity().withValue(value.value).withUnit(left.unit)
            else null
        } else if (left is Interval && right is Interval) {
            return UncertaintyArithmetic.combineDivision(left, right, state) { l, r ->
                divide(l, r, state)
            }
        }

        throw InvalidOperatorArgument(
            "Divide(Decimal, Decimal), Divide(Quantity, Decimal), Divide(Quantity, Quantity)",
            "Divide(${left.typeAsString}, ${right.typeAsString})",
        )
    }
}
