package org.opencds.cqf.cql.engine.util

import kotlin.collections.linkedMapOf
import kotlin.text.Regex
import org.cqframework.cql.cql2elm.ucum.UcumService
import org.cqframework.cql.shared.BigDecimal
import org.cqframework.cql.shared.RoundingMode
import org.cqframework.cql.shared.ZERO
import org.opencds.cqf.cql.engine.execution.State

enum class UnitOperation {
    MULTIPLY,
    DIVIDE,
}

@Suppress("TooManyFunctions", "ReturnCount")
object UnitUtils {
    private val UNIT_REGEX = Regex("""^(.*[^-\d])?([-]?\d*)$""")

    private fun checkUnit(unit: String?): String {
        return if (unit.isNullOrBlank()) "1" else unit
    }

    private fun isQuotient(unit: String): Boolean {
        return splitTopLevel(unit, '/', limit = 2).size > 1
    }

    private fun isMultiple(unit: String): Boolean {
        return splitTopLevel(unit, '.', limit = 2).size > 1
    }

    private fun isComplexUnit(unit: String): Boolean {
        return isMultiple(unit) || isQuotient(unit)
    }

    // The closing brace is escaped because JS rejects a lone one in a Unicode-mode regex
    private val ANNOTATION_REGEX = Regex("""\{[^}]*\}""")

    /** Splits a trailing annotation off a simple unit: `mg2{dose}` gives `mg2` and `{dose}`. */
    private fun splitAnnotation(unit: String): Pair<String, String> {
        if (!unit.endsWith("}")) {
            return unit to ""
        }
        val start = unit.lastIndexOf('{')
        return if (start < 0) unit to "" else unit.substring(0, start) to unit.substring(start)
    }

    private fun isNumber(unit: String): Boolean = unit.isNotEmpty() && unit.all { it.isDigit() }

    /**
     * Writes [base] raised to [exponent] (at least 1) as a UCUM unit. A numeric factor is
     * multiplied out, since an exponent written after it would read as more digits, and the
     * exponent goes before an annotation, which UCUM does not allow an exponent on.
     */
    private fun formatFactor(base: String, exponent: Int): String {
        if (exponent == 1) {
            return base
        }
        val (unit, annotation) = splitAnnotation(base)
        return when {
            unit.isEmpty() -> List(exponent) { base }.joinToString(".")
            isNumber(unit) -> BigDecimal(unit).pow(exponent).toPlainString() + annotation
            else -> "$unit$exponent$annotation"
        }
    }

    /** The annotations in [unit], which UCUM treats as unity but which still mean something. */
    private fun annotationsOf(unit: String): List<String> =
        ANNOTATION_REGEX.findAll(unit).map { it.value }.toList()

    private fun getBaseUnitAndPower(unit: String): Pair<String, Int> {

        if (isComplexUnit(unit)) {
            return unit to 1
        }

        val (unitPart, annotation) = splitAnnotation(checkUnit(unit))
        if (unitPart.isEmpty()) {
            return annotation to 1
        }

        val (base, power) = getSimpleBaseUnitAndPower(unitPart)
        return "$base$annotation" to power
    }

    private fun getSimpleBaseUnitAndPower(fixedUnit: String): Pair<String, Int> {
        val match = UNIT_REGEX.matchEntire(fixedUnit) ?: error("Invalid unit format: $fixedUnit")

        var term = match.groups[1]?.value
        var power = match.groups[2]?.value

        if (term.isNullOrBlank()) {
            term = power
            power = "1"
        } else {
            power = power.takeUnless { it.isNullOrBlank() } ?: "1"
        }

        return (term ?: error("Missing base unit")) to power.toInt()
    }

    private fun convertToBaseUnit(
        fromVal: BigDecimal,
        fromUnit: String,
        toBaseUnit: String,
        state: State,
    ): Pair<BigDecimal, String>? {
        val fromPower = getBaseUnitAndPower(fromUnit).second
        val toUnit =
            if (fromPower > 0) {
                formatFactor(toBaseUnit, fromPower)
            } else {
                "${toBaseUnit}${fromPower}"
            }

        val newVal = convertUnit(fromVal, fromUnit, toUnit, state)

        return if (newVal != null) {
            newVal to toUnit
        } else {
            null
        }
    }

    private fun formatFactors(factorPowers: MutableMap<String, Int>, positive: Boolean): String {
        return factorPowers.entries
            .filter { (base, power) -> base != "1" && if (positive) power > 0 else power < 0 }
            .joinToString(".") { (base, power) -> formatFactor(base, kotlin.math.abs(power)) }
    }

    private fun addFactors(factorPowers: MutableMap<String, Int>, unit: String, sign: Int) {
        splitTopLevel(unit, '/').forEachIndexed { index, section ->
            splitTopLevel(section, '.').forEachIndexed { factorIndex, factor ->
                if (factor.isNotBlank()) {
                    val factorSign = if (index > 0 && factorIndex == 0) -sign else sign

                    if (factor.startsWith("(") && factor.endsWith(")")) {
                        addFactors(factorPowers, factor.substring(1, factor.length - 1), factorSign)
                    } else {
                        val (base, power) = getBaseUnitAndPower(factor)

                        factorPowers[base] = (factorPowers[base] ?: 0) + factorSign * power
                    }
                }
            }
        }
    }

    private fun combineFactors(left: String, right: String, isDivision: Boolean): String {
        val factorPowers = linkedMapOf<String, Int>()

        addFactors(factorPowers, left, 1)
        addFactors(factorPowers, right, if (isDivision) -1 else 1)

        val numerator = formatFactors(factorPowers, true)
        val rawDenominator = formatFactors(factorPowers, false)
        val denominator = if (isMultiple(rawDenominator)) "($rawDenominator)" else rawDenominator

        val result =
            when {
                numerator.isEmpty() && denominator.isEmpty() -> "1"
                denominator.isEmpty() -> numerator
                numerator.isEmpty() -> "/$denominator"
                else -> "$numerator/$denominator"
            }

        return checkUnit(result)
    }

    private fun combineUnitsInternal(
        left: String,
        right: String,
        operation: UnitOperation,
    ): String {
        val isDivision = operation == UnitOperation.DIVIDE

        if (right == "1") return left
        if (!isDivision && left == "1") return right

        return combineFactors(left, right, isDivision)
    }

    fun convertToMostGranularCommeasurableUnit(
        val1: BigDecimal,
        unit1: String,
        val2: BigDecimal,
        unit2: String,
        state: State,
    ): Pair<Pair<BigDecimal, String>, Pair<BigDecimal, String>> {

        var normalizedUnit1 = checkUnit(unit1)
        var normalizedUnit2 = checkUnit(unit2)

        // UCUM converts between any two annotations, since it treats them all as unity, so
        // '{breaths}' would become '{beats}'. Only convert units that annotate alike.
        if (
            normalizedUnit1 == normalizedUnit2 ||
                annotationsOf(normalizedUnit1) != annotationsOf(normalizedUnit2)
        ) {
            return Pair(val1, normalizedUnit1) to Pair(val2, normalizedUnit2)
        }

        val baseUnit1 = getBaseUnitAndPower(normalizedUnit1).first
        val baseUnit2 = getBaseUnitAndPower(normalizedUnit2).first

        val conversion2 =
            convertToBaseUnit(val2, normalizedUnit2, baseUnit1, state)
                ?: // The units were not convertible; return the quantities as-is
                return Pair(val1, normalizedUnit1) to Pair(val2, normalizedUnit2)

        val newVal2 = conversion2.first
        val newUnit2 = conversion2.second

        // Prefer conversion to smaller units when the numeric value increases
        if (newVal2.abs() >= val2.abs()) {
            return Pair(Pair(val1, normalizedUnit1), Pair(newVal2, newUnit2))
        }

        // Otherwise, try converting the first quantity instead
        val conversion1 =
            convertToBaseUnit(val1, normalizedUnit1, baseUnit2, state)
                ?: // Fallback: retain the successful second-quantity conversion
                return Pair(val1, normalizedUnit1) to Pair(newVal2, newUnit2)

        val newVal1 = conversion1.first
        val newUnit1 = conversion1.second

        return Pair(newVal1, newUnit1) to Pair(val2, normalizedUnit2)
    }

    fun combineUnits(
        unit1: String,
        unit2: String,
        operation: UnitOperation,
        state: State?,
    ): String? {
        val left = checkUnit(unit1)
        val right = checkUnit(unit2)

        val ucumService = state?.environment?.libraryManager?.ucumService!!
        ucumService.validate(left)?.let { throw IllegalArgumentException(it) }
        ucumService.validate(right)?.let { throw IllegalArgumentException(it) }

        return combineUnitsInternal(left, right, operation)
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    fun convertUnit(
        fromVal: BigDecimal,
        fromUnit: String,
        toUnit: String,
        state: State?,
    ): BigDecimal? {
        val sourceUnit = checkUnit(fromUnit)
        val destUnit = checkUnit(toUnit)

        if (sourceUnit == destUnit) {
            return fromVal
        }

        val ucumService = state?.environment?.libraryManager?.ucumService!!

        return try {
            // Throws if the units are not commensurable
            val converted = ucumService.convert(fromVal, sourceUnit, destUnit)
            if (ucumService.convert(ZERO, sourceUnit, destUnit).compareTo(ZERO) != 0) {
                // A scale with an offset, such as 'Cel' to 'K', which unit sizes cannot convert
                converted
            } else {
                // UCUM's convert rounds the conversion factor to the significant figures of the
                // unit definitions ('[mi_i]' is 1609 'm'), so scale by the exact unit sizes
                val exact =
                    fromVal
                        .multiply(canonicalSize(ucumService, sourceUnit))
                        .divide(
                            canonicalSize(ucumService, destUnit),
                            CONVERSION_SCALE,
                            RoundingMode.HALF_UP,
                        )
                        .stripTrailingZeros()
                // Keep whole numbers out of exponent notation: 1000000000, not 1E+9
                if (exact.scale() < 0) exact.setScale(0) else exact
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Decimal places kept when converting, before arithmetic rounds to the Decimal precision. Unit
     * sizes such as 1/60 are themselves rounded, so a few digits more than the 8 a Decimal keeps
     * absorb that error.
     */
    private const val CONVERSION_SCALE = 20

    /**
     * The size of [unit] in UCUM canonical units: 0.3048 for '[ft_i]' (in 'm'). UCUM's multiply
     * gives it exactly, where its convert rounds it to the significant figures of the unit
     * definitions.
     */
    private fun canonicalSize(ucumService: UcumService, unit: String): BigDecimal =
        ucumService.multiply(Pair(BigDecimal("1"), unit), Pair(BigDecimal("1"), "1")).first

    private fun splitTopLevel(
        unit: String,
        separator: Char,
        limit: Int = Int.MAX_VALUE,
    ): List<String> {
        val parts = mutableListOf<String>()
        var inAnnotation = false
        var groupDepth = 0
        var start = 0

        unit.forEachIndexed { index, char ->
            when {
                inAnnotation -> {
                    if (char == '}') inAnnotation = false
                }

                char == '{' -> inAnnotation = true
                char == '(' -> groupDepth++
                char == ')' -> groupDepth--

                char == separator && groupDepth == 0 && parts.size < limit - 1 -> {
                    parts.add(unit.substring(start, index))
                    start = index + 1
                }
            }
        }

        parts.add(unit.substring(start))
        return parts
    }
}
