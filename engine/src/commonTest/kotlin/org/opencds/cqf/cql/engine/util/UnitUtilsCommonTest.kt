package org.opencds.cqf.cql.engine.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.cql2elm.ucum.UcumService
import org.cqframework.cql.shared.BigDecimal
import org.opencds.cqf.cql.engine.elm.executing.DivideEvaluator
import org.opencds.cqf.cql.engine.elm.executing.MultiplyEvaluator
import org.opencds.cqf.cql.engine.execution.Environment
import org.opencds.cqf.cql.engine.execution.State
import org.opencds.cqf.cql.engine.runtime.Quantity

/**
 * Runs on every target, unlike `UnitUtilsTest`, which needs the JVM-only `ucum` module. The UCUM
 * service here knows no conversions, which is all that combining units needs.
 */
internal class UnitUtilsCommonTest {
    private val conversions = mutableListOf<Pair<String, String>>()

    private val ucumService =
        object : UcumService {
            override fun convert(
                value: BigDecimal,
                sourceUnit: String,
                destUnit: String,
            ): BigDecimal {
                conversions.add(sourceUnit to destUnit)
                throw IllegalArgumentException("Cannot convert $sourceUnit to $destUnit")
            }

            override fun validate(unit: String): String? = null

            override fun multiply(
                left: Pair<BigDecimal, String>,
                right: Pair<BigDecimal, String>,
            ): Pair<BigDecimal, String> = error("Not needed")

            override fun divideBy(
                left: Pair<BigDecimal, String>,
                right: Pair<BigDecimal, String>,
            ): Pair<BigDecimal, String> = error("Not needed")
        }

    private val state =
        State(Environment(LibraryManager(ModelManager(), lazyUcumService = lazy { ucumService })))

    private fun quantity(value: String, unit: String) = Quantity(BigDecimal(value), unit)

    private fun assertQuantity(value: String, unit: String, actual: Any?) {
        val quantity = assertIs<Quantity>(actual)
        assertEquals(0, quantity.value!!.compareTo(BigDecimal(value)), "value of $quantity")
        assertEquals(unit, quantity.unit)
    }

    @Test
    fun combinesDifferentUnits() {
        assertEquals("mg/mL", UnitUtils.combineUnits("mg", "mL", UnitOperation.DIVIDE, state))
        assertEquals("mg.mL", UnitUtils.combineUnits("mg", "mL", UnitOperation.MULTIPLY, state))
    }

    @Test
    fun combinesSameUnits() {
        assertEquals("cm2", UnitUtils.combineUnits("cm", "cm", UnitOperation.MULTIPLY, state))
        assertEquals("1", UnitUtils.combineUnits("g/cm3", "g/cm3", UnitOperation.DIVIDE, state))
    }

    @Test
    fun doesNotConvertBetweenUnitsThatAnnotateDifferently() {
        val (first, second) =
            UnitUtils.convertToMostGranularCommeasurableUnit(
                BigDecimal("12"),
                "{breaths}/min",
                BigDecimal("60"),
                "{beats}/min",
                state,
            )
        assertEquals("{breaths}/min", first.second)
        assertEquals("{beats}/min", second.second)
        assertTrue(conversions.isEmpty())
    }

    @Test
    fun triesToConvertBetweenUnitsThatAnnotateAlike() {
        UnitUtils.convertToMostGranularCommeasurableUnit(
            BigDecimal("1"),
            "g{dose}",
            BigDecimal("500"),
            "mg{dose}",
            state,
        )
        assertEquals(listOf("mg{dose}" to "g{dose}"), conversions)
    }

    @Test
    fun dividesQuantitiesWithDifferentUnits() {
        assertQuantity(
            "5",
            "mg/mL",
            DivideEvaluator.divide(quantity("10", "mg"), quantity("2", "mL"), state),
        )
        assertQuantity(
            "25",
            "kg/m2",
            DivideEvaluator.divide(quantity("100", "kg"), quantity("4", "m2"), state),
        )
    }

    @Test
    fun multipliesQuantitiesWithDifferentUnits() {
        assertQuantity(
            "35",
            "mg",
            MultiplyEvaluator.multiply(quantity("0.5", "mg/kg"), quantity("70", "kg"), state),
        )
        assertQuantity(
            "12",
            "mg.mL",
            MultiplyEvaluator.multiply(quantity("6", "mg"), quantity("2", "mL"), state),
        )
    }
}
