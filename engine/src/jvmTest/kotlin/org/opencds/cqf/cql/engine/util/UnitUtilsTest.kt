package org.opencds.cqf.cql.engine.util

import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.opencds.cqf.cql.engine.execution.CqlTestBase
import org.opencds.cqf.cql.engine.execution.Environment
import org.opencds.cqf.cql.engine.execution.State
import kotlin.test.assertFailsWith

internal class UnitUtilsTest : CqlTestBase() {
    private val state: State by lazy { State(Environment(libraryManager)) }

    private fun combine(left: String, right: String, op: UnitOperation): String? =
        UnitUtils.combineUnits(left, right, op, state)

    private fun convert(value: String, from: String, to: String): BigDecimal? =
        UnitUtils.convertUnit(BigDecimal(value), from, to, state)

    // ---------- combineUnits: squaring
    @Test
    fun testMultiplyUnitsWithCompoundDenominator() {
        val result = combine("m/(s.kg)", "m/(s.kg)", UnitOperation.MULTIPLY)
        assertEquals("m2/(s2.kg2)", result)
    }

    @Test
    fun testCancelFactorInCompoundDenominator() {
        val result = combine("m/(s.kg)", "s", UnitOperation.MULTIPLY)
        assertEquals("m/kg", result)
    }

    @Test
    fun testDivideIdenticalCompoundUnits() {
        val result = combine("m/(s.kg)", "m/(s.kg)", UnitOperation.DIVIDE)
        assertEquals("1", result)
    }

    @Test
    fun testMultiplyUnitWithNestedDivision() {
        val result = combine("m/(s/kg)", "s", UnitOperation.MULTIPLY)
        assertEquals("m.kg", result)
    }

    // ---------- combineUnits: complex/nested expressions

    @Test
    fun combinesUnitsWithAlternatingMultiplicationAndDivisionOperators() {
        val result = combine("mL/min.kg/s", "mg", UnitOperation.MULTIPLY)
        assertEquals("mL.kg.mg/(min.s)", result)
    }

    // ---------- combineUnits: annotations

    @Test
    fun preservesEGFRUnitAnnotations() {
        val result = combine("mL/min/{1.73_m2}", "1", UnitOperation.MULTIPLY)
        assertEquals("mL/min/{1.73_m2}", result)
    }

    @Test
    fun preservesAnnotationsContainingDigits() {
        assertEquals(
            "mg{dose123}.s",
            combine("mg{dose123}", "s", UnitOperation.MULTIPLY),
        )
    }

    @Test
    fun preservesAnnotatedDenominator() {
        assertEquals(
            "mL.s/{kg.min}",
            combine("mL/{kg.min}", "s", UnitOperation.MULTIPLY),
        )
    }

    @Test
    fun preservesAnnotationsContainingSlashes() {
        val result = combine("mg{a/b}", "s", UnitOperation.MULTIPLY)
        assertEquals("mg{a/b}.s", result)
    }

    @Test
    fun preservesAnnotationsContainingPeriods() {
        assertEquals(
            "mg{a.b}.s",
            combine("mg{a.b}", "s", UnitOperation.MULTIPLY),
        )
    }

    // combineUnits: parenthesis
    @Test
    fun preservesNestedParenthesizedGroups() {
        val result = combine("(kg.(min.s).mg)", "mL", UnitOperation.MULTIPLY)
        assertEquals("kg.min.s.mg.mL", result)
    }

    @Test
    fun preservesParenthesizedQuotient() {
        val result = combine("(mL/min)", "kg", UnitOperation.MULTIPLY)
        assertEquals("mL.kg/min", result)
    }

    // ---------- combineUnits: multiplication ----------

    @Test
    fun multiplyDistinctBaseUnitsJoinsFactors() {
        assertEquals("m.s", combine("m", "s", UnitOperation.MULTIPLY))
    }

    @Test
    fun multiplySameBaseUnitAddsExponents() {
        assertEquals("m2", combine("m", "m", UnitOperation.MULTIPLY))
    }

    @Test
    fun multiplyExistingExponentIsAccumulated() {
        assertEquals("m3", combine("m2", "m", UnitOperation.MULTIPLY))
    }

    @Test
    fun multiplyByUnityLeavesOtherUnitUnchanged() {
        assertEquals("m", combine("1", "m", UnitOperation.MULTIPLY))
        assertEquals("m", combine("m", "1", UnitOperation.MULTIPLY))
    }

    @Test
    fun multiplyQuotientByBaseUnitCancelsDenominator() {
        // (m/s) * s == m
        assertEquals("m", combine("m/s", "s", UnitOperation.MULTIPLY))
    }

    @Test
    fun multiplyBaseUnitByQuotientCancelsDenominator() {
        // m * (s/m) == s
        assertEquals("s", combine("m", "s/m", UnitOperation.MULTIPLY))
    }

    @Test
    fun multiplyInvalidUnitReturnsNull() {
        assertFailsWith(IllegalArgumentException::class) {
            assertNull(combine("xyz", "m", UnitOperation.MULTIPLY))
        }

        assertFailsWith(IllegalArgumentException::class) {
            assertNull(combine("m", "xyz", UnitOperation.MULTIPLY))
        }
    }

    // ---------- combineUnits: division ----------

    @Test
    fun divideQuotientByBaseUnitCancelsNumerator() {
        assertEquals(
            "/s",
            combine("m/s", "m", UnitOperation.DIVIDE),
        )
    }

    @Test
    fun divideQuotientsCancelsCommonDenominator() {
        assertEquals(
            "m/kg",
            combine("m/s", "kg/s", UnitOperation.DIVIDE),
        )
    }

    @Test
    fun divideDistinctBaseUnitsProducesQuotient() {
        assertEquals("m/s", combine("m", "s", UnitOperation.DIVIDE))
    }

    @Test
    fun divideSameUnitProducesUnity() {
        assertEquals("1", combine("m", "m", UnitOperation.DIVIDE))
    }

    @Test
    fun divideByUnityLeavesUnitUnchanged() {
        assertEquals("m", combine("m", "1", UnitOperation.DIVIDE))
    }

    @Test
    fun divideSquaredUnitReducesExponent() {
        // m2 / m == m
        assertEquals("m", combine("m2", "m", UnitOperation.DIVIDE))
    }

    @Test
    fun divideLeftUnityProducesReciprocal() {
        assertEquals("/s", combine("1", "s", UnitOperation.DIVIDE))
    }

    @Test
    fun divideInvalidUnitReturnsNull() {
        assertFailsWith(IllegalArgumentException::class) {
            assertNull(combine("m", "xyz", UnitOperation.DIVIDE))
        }

        assertFailsWith(IllegalArgumentException::class) {
            assertNull(combine("xyz", "m", UnitOperation.DIVIDE))
        }
    }

    // ---------- combineUnits: null/blank handling ----------

    @Test
    fun blankUnitIsTreatedAsUnity() {
        assertEquals("m", combine("", "m", UnitOperation.MULTIPLY))
        assertEquals("m", combine("m", "", UnitOperation.DIVIDE))
    }

    // ---------- convertUnit ----------

    @Test
    fun convertIdenticalUnitsReturnsValueUnchanged() {
        val value = BigDecimal("5")
        assertSame(value, UnitUtils.convertUnit(value, "mg", "mg", state))
    }

    @Test
    fun convertBlankUnitsAreTreatedAsUnity() {
        assertEquals(0, convert("5", "", "1")!!.compareTo(BigDecimal("5")))
    }

    @Test
    fun convertMilligramsToGrams() {
        assertEquals(0, convert("5", "mg", "g")!!.compareTo(BigDecimal("0.005")))
    }

    @Test
    fun convertIncompatibleUnitsReturnsNull() {
        assertNull(convert("5", "mg", "day"))
    }

    @Test
    fun convertUnparseableUnitReturnsNull() {
        // UCUM throws for an unknown unit; convertUnit swallows the exception and yields null.
        assertNull(convert("1", "xyz", "m"))
    }

    // ---------- convertToMostGranularCommeasurableUnit ----------

    @Test
    fun sameUnitsAreReturnedAsIs() {
        val (first, second) =
            UnitUtils.convertToMostGranularCommeasurableUnit(
                BigDecimal("5"),
                "mg",
                BigDecimal("3"),
                "mg",
                state,
            )
        assertEquals(BigDecimal("5"), first.first)
        assertEquals("mg", first.second)
        assertEquals(BigDecimal("3"), second.first)
        assertEquals("mg", second.second)
    }

    @Test
    fun convertsToSmallerUnitWhenFirstOperandIsLarger() {
        // 1 g and 500 mg -> 1000 mg and 500 mg (the more granular unit wins)
        val (first, second) =
            UnitUtils.convertToMostGranularCommeasurableUnit(
                BigDecimal("1"),
                "g",
                BigDecimal("500"),
                "mg",
                state,
            )
        assertEquals(0, first.first.compareTo(BigDecimal("1000")))
        assertEquals("mg", first.second)
        assertEquals(0, second.first.compareTo(BigDecimal("500")))
        assertEquals("mg", second.second)
    }

    @Test
    fun convertsSecondOperandWhenItIsLarger() {
        // 500 mg and 1 g -> 500 mg and 1000 mg
        val (first, second) =
            UnitUtils.convertToMostGranularCommeasurableUnit(
                BigDecimal("500"),
                "mg",
                BigDecimal("1"),
                "g",
                state,
            )
        assertEquals(0, first.first.compareTo(BigDecimal("500")))
        assertEquals("mg", first.second)
        assertEquals(0, second.first.compareTo(BigDecimal("1000")))
        assertEquals("mg", second.second)
    }

    @Test
    fun incompatibleUnitsAreReturnedUnconverted() {
        val (first, second) =
            UnitUtils.convertToMostGranularCommeasurableUnit(
                BigDecimal("5"),
                "mg",
                BigDecimal("2"),
                "day",
                state,
            )
        assertEquals(BigDecimal("5"), first.first)
        assertEquals("mg", first.second)
        assertEquals(BigDecimal("2"), second.first)
        assertEquals("day", second.second)
    }

    @Test
    fun convertsToMostGranularUnitWithNegativeOperands() {
        val (first, second) =
            UnitUtils.convertToMostGranularCommeasurableUnit(
                BigDecimal("-1"),
                "kg",
                BigDecimal("1"),
                "ug",
                state,
            )
        assertEquals(BigDecimal("-1000000000"), first.first)
        assertEquals("ug", first.second)
        assertEquals(BigDecimal("1"), second.first)
        assertEquals("ug", second.second)
    }
}
