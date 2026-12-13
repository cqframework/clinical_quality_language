// The expected FHIR values are JSON, which reads best on one line each
@file:Suppress("MaxLineLength")

package org.opencds.cqf.cql.engine.fhir.converter

import ca.uhn.fhir.context.FhirContext
import ca.uhn.fhir.context.FhirVersionEnum
import ca.uhn.fhir.parser.StrictErrorHandler
import java.math.BigDecimal
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.stream.Stream
import org.cqframework.cql.shared.QName
import org.hl7.fhir.instance.model.api.IBase
import org.hl7.fhir.instance.model.api.IBaseResource
import org.hl7.fhir.instance.model.api.ICompositeType
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.CQL_TYPE_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.DATA_ABSENT_REASON_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.QUANTITY_PRECISION_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.TIME_PRECISION_EXT_URL
import org.opencds.cqf.cql.engine.runtime.Date
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.Precision
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.Time
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.dateTimeTypeName
import org.opencds.cqf.cql.engine.runtime.dateTypeName
import org.opencds.cqf.cql.engine.runtime.decimalTypeName
import org.opencds.cqf.cql.engine.runtime.integerTypeName
import org.opencds.cqf.cql.engine.runtime.longTypeName
import org.opencds.cqf.cql.engine.runtime.quantityTypeName
import org.opencds.cqf.cql.engine.runtime.timeTypeName
import org.opencds.cqf.cql.engine.runtime.toCqlDecimal
import org.opencds.cqf.cql.engine.runtime.toCqlInteger
import org.opencds.cqf.cql.engine.runtime.toCqlLong

/**
 * Round trips of CQL Intervals of Integer, Long, Decimal, Quantity, Date, DateTime and Time through
 * FHIR Range and Period values, in every FHIR version the converters support.
 *
 * The FHIR semantics of a Range or Period boundary are that a boundary that is present is
 * inclusive, and a boundary that is absent is unknown (an open null boundary in CQL), except that
 * an absent Period.end means the period is ongoing, to the end of time (a closed null boundary). So
 * a closed null Period.end is absent, and any other closed null boundary is written as the minimum
 * or maximum value of the point type. An open null Period.end is an end element with no value and a
 * data-absent-reason of unknown. Reading back, the minimum or maximum value of the point type at
 * the boundary's own precision (the one its time-precision extension gives, if any) is a closed
 * null.
 *
 * FHIR values are compared as JSON: the expected JSON is parsed and encoded again by the same FHIR
 * version's parser, so the order of its members and its whitespace don't matter.
 */
internal class IntervalFhirMappingTests {

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("cqlCases")
    fun cqlIntervalRoundTripsThroughFhir(version: FhirVersionEnum, case: CqlCase) {
        val converter = FhirTypeConverterFactory().create(version)

        val fhir = converter.toFhirInterval(case.interval)!!
        Assertions.assertEquals(
            normalized(version, case.fhirType, case.fhirJson),
            encoded(version, case.fhirType, fhir),
            "CQL to FHIR",
        )

        val back = converter.toCqlInterval(fhir as ICompositeType)
        Assertions.assertEquals(case.back, back, "FHIR to CQL")

        // The interval read back is written as the same FHIR value, or as the canonical one for a
        // boundary at the limit of its type
        Assertions.assertEquals(
            normalized(version, case.fhirType, case.backJson),
            encoded(version, case.fhirType, converter.toFhirInterval(back)!!),
            "CQL read back, to FHIR again",
        )
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("fhirCases")
    fun fhirValueRoundTripsThroughCql(version: FhirVersionEnum, case: FhirCase) {
        val converter = FhirTypeConverterFactory().create(version)
        val fhir = parsed(version, case.fhirType, case.fhirJson)

        val cql = converter.toCqlInterval(fhir)
        Assertions.assertEquals(case.cql, cql, "FHIR to CQL")

        Assertions.assertEquals(
            normalized(version, case.fhirType, case.backJson),
            encoded(version, case.fhirType, converter.toFhirInterval(cql)!!),
            "CQL to FHIR again",
        )
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("versions")
    fun timeBoundaryMustBeOnTheMinimumDate(version: FhirVersionEnum) {
        val converter = FhirTypeConverterFactory().create(version)
        val period =
            parsed(
                version,
                "Period",
                """{ ${cqlType("Interval<System.Time>")}, "start": "2024-01-01T10:30:00Z" }""",
            )
        Assertions.assertThrows(IllegalArgumentException::class.java) {
            converter.toCqlInterval(period)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("versions")
    fun rangeOfOtherPointTypesIsRejected(version: FhirVersionEnum) {
        val converter = FhirTypeConverterFactory().create(version)
        Assertions.assertThrows(IllegalArgumentException::class.java) {
            converter.toFhirRange(Interval(Date(2024, 1, 1), true, Date(2024, 1, 31), true))
        }
        Assertions.assertThrows(IllegalArgumentException::class.java) {
            converter.toFhirPeriod(Interval(5.toCqlInteger(), true, 10.toCqlInteger(), true))
        }
    }

    /**
     * A CQL Interval, the FHIR value it is written as, the Interval that value reads as, and the
     * FHIR value that Interval is written as.
     */
    class CqlCase(
        val name: String,
        val interval: Interval,
        val fhirType: String,
        val fhirJson: String,
        val back: Interval,
        val backJson: String = fhirJson,
    ) {
        override fun toString() = name
    }

    /**
     * A FHIR value, the CQL Interval it reads as, and the FHIR value that Interval is written as.
     */
    class FhirCase(
        val name: String,
        val fhirType: String,
        val fhirJson: String,
        val cql: Interval,
        val backJson: String = fhirJson,
    ) {
        override fun toString() = name
    }

    /** How an Interval boundary is given in CQL. */
    enum class Boundary(val label: String) {
        CLOSED_VALUE("closed value"),
        OPEN_VALUE("open value"),
        CLOSED_NULL("closed null"),
        OPEN_NULL("open null"),
    }

    /**
     * The values and FHIR JSON for the boundaries of an Interval of one point type.
     *
     * @param low the low boundary value
     * @param high the high boundary value
     * @param lowStep the closed boundary an open [low] moves in to
     * @param highStep the closed boundary an open [high] moves in to
     * @param json the FHIR JSON for a boundary value: a Quantity object for a Range, a dateTime
     *   string for a Period
     * @param minJson the FHIR JSON for the minimum value of the point type
     * @param maxJson the FHIR JSON for the maximum value of the point type
     */
    @Suppress("LongParameterList")
    class PointType(
        val cqlType: String,
        val pointType: QName,
        val low: Value,
        val high: Value,
        val lowStep: Value,
        val highStep: Value,
        val json: (Value) -> String,
        val minJson: String,
        val maxJson: String,
        /** True when the Range or Period carries cqf-cqlType (all but Interval<System.Quantity>) */
        val hasCqlType: Boolean = true,
        /**
         * The FHIR JSON for the minimum and maximum when neither boundary has a value, if that
         * differs: a Quantity limit takes the other boundary's unit, or the unit 1 when it has
         * none.
         */
        val minJsonAlone: String = minJson,
        val maxJsonAlone: String = maxJson,
    ) {
        val isPeriod =
            pointType == dateTypeName || pointType == dateTimeTypeName || pointType == timeTypeName
        val fhirType = if (isPeriod) "Period" else "Range"

        fun case(lowBoundary: Boundary, highBoundary: Boundary): CqlCase {
            val interval =
                Interval(
                    if (lowBoundary.hasValue()) low else null,
                    lowBoundary.isClosed(),
                    if (highBoundary.hasValue()) high else null,
                    highBoundary.isClosed(),
                    pointType,
                )
            val back =
                Interval(
                    backValue(lowBoundary, low, lowStep),
                    lowBoundary != Boundary.OPEN_NULL,
                    backValue(highBoundary, high, highStep),
                    highBoundary != Boundary.OPEN_NULL,
                    pointType,
                )
            val (lowName, highName) = if (isPeriod) "start" to "end" else "low" to "high"
            val alone = !lowBoundary.hasValue() && !highBoundary.hasValue()
            val members = mutableListOf<String>()
            if (hasCqlType) {
                members.add(cqlType(cqlType))
            }
            boundaryJson(lowBoundary, low, lowStep, if (alone) minJsonAlone else minJson)?.let {
                members.add("\"$lowName\": $it")
            }
            if (isPeriod && highBoundary == Boundary.OPEN_NULL) {
                members.add("\"_end\": { ${dataAbsentReason()} }")
            } else if (isPeriod && highBoundary == Boundary.CLOSED_NULL) {
                // An absent end runs to the end of time
            } else {
                boundaryJson(highBoundary, high, highStep, if (alone) maxJsonAlone else maxJson)
                    ?.let { members.add("\"$highName\": $it") }
            }
            return CqlCase(
                "$cqlType [${lowBoundary.label}, ${highBoundary.label}]",
                interval,
                fhirType,
                "{ ${members.joinToString(", ")} }",
                back,
            )
        }

        private fun backValue(boundary: Boundary, value: Value, step: Value): Value? {
            return when (boundary) {
                Boundary.CLOSED_VALUE -> value
                Boundary.OPEN_VALUE -> step
                else -> null
            }
        }

        private fun boundaryJson(
            boundary: Boundary,
            value: Value,
            step: Value,
            limitJson: String,
        ): String? {
            return when (boundary) {
                Boundary.CLOSED_VALUE -> json(value)
                Boundary.OPEN_VALUE -> json(step)
                Boundary.CLOSED_NULL -> limitJson
                Boundary.OPEN_NULL -> null
            }
        }

        private fun Boundary.hasValue() =
            this == Boundary.CLOSED_VALUE || this == Boundary.OPEN_VALUE

        private fun Boundary.isClosed() =
            this == Boundary.CLOSED_VALUE || this == Boundary.CLOSED_NULL
    }

    companion object {
        private val versions =
            listOf(
                FhirVersionEnum.DSTU2_HL7ORG,
                FhirVersionEnum.DSTU3,
                FhirVersionEnum.R4,
                FhirVersionEnum.R5,
            )

        private const val UCUM = "http://unitsofmeasure.org"
        private const val CALENDAR_UNITS = "http://hl7.org/fhirpath/CodeSystem/calendar-units"
        private const val MIN_DECIMAL = "-99999999999999999999.99999999"
        private const val MAX_DECIMAL = "99999999999999999999.99999999"

        /**
         * The offset a date-only FHIR dateTime is read with as a CQL DateTime: the standard offset
         * of the default time zone, which January dates are in.
         */
        private val defaultOffset: ZoneOffset =
            ZonedDateTime.of(2024, 1, 1, 0, 0, 0, 0, ZoneId.systemDefault()).offset

        @JvmStatic fun versions(): Stream<FhirVersionEnum> = versions.stream()

        @JvmStatic
        fun cqlCases(): Stream<Arguments> {
            val cases =
                pointTypes.flatMap { type ->
                    Boundary.entries.flatMap { low ->
                        Boundary.entries.map { high -> type.case(low, high) }
                    }
                } + precisionCases
            return versions.stream().flatMap { version ->
                cases.stream().map { Arguments.of(version, it) }
            }
        }

        @JvmStatic
        fun fhirCases(): Stream<Arguments> {
            return versions.stream().flatMap { version ->
                fhirCases.stream().map { Arguments.of(version, it) }
            }
        }

        fun cqlType(type: String) =
            """"extension": [ { "url": "$CQL_TYPE_EXT_URL", "valueString": "$type" } ]"""

        fun dataAbsentReason() =
            """"extension": [ { "url": "$DATA_ABSENT_REASON_EXT_URL", "valueCode": "unknown" } ]"""

        fun timePrecision(code: String) =
            """{ "extension": [ { "url": "$TIME_PRECISION_EXT_URL", "valueCode": "$code" } ] }"""

        /** A unitless Range Quantity, with quantity-precision when [precision] is given. */
        fun number(value: String, precision: Int? = null): String {
            return if (precision == null) {
                """{ "value": $value }"""
            } else {
                """{ "value": $value, "_value": { "extension": [ { "url": "$QUANTITY_PRECISION_EXT_URL", "valueInteger": $precision } ] } }"""
            }
        }

        /** A Range Quantity in a UCUM unit. */
        fun ucum(value: String, unit: String) =
            """{ "value": $value, "unit": "$unit", "system": "$UCUM", "code": "$unit" }"""

        fun quantity(value: String, unit: String) =
            Quantity().withValue(BigDecimal(value)).withUnit(unit)

        fun decimal(value: String) = BigDecimal(value).toCqlDecimal()

        fun utc(text: String) = DateTime(text, ZoneOffset.UTC)

        private val pointTypes =
            listOf(
                PointType(
                    "Interval<System.Integer>",
                    integerTypeName,
                    5.toCqlInteger(),
                    10.toCqlInteger(),
                    6.toCqlInteger(),
                    9.toCqlInteger(),
                    { number(it.toString()) },
                    number("-2147483648"),
                    number("2147483647"),
                ),
                PointType(
                    "Interval<System.Long>",
                    longTypeName,
                    3000000000L.toCqlLong(),
                    4000000000L.toCqlLong(),
                    3000000001L.toCqlLong(),
                    3999999999L.toCqlLong(),
                    { number(it.toString().removeSuffix("L")) },
                    number("-9223372036854775808"),
                    number("9223372036854775807"),
                ),
                PointType(
                    "Interval<System.Decimal>",
                    decimalTypeName,
                    decimal("1.0"),
                    decimal("1.5"),
                    decimal("1.1"),
                    decimal("1.4"),
                    { number(it.toString(), 1) },
                    number(MIN_DECIMAL, 8),
                    number(MAX_DECIMAL, 8),
                ),
                PointType(
                    "Interval<System.Quantity>",
                    quantityTypeName,
                    quantity("1.0", "mg"),
                    quantity("1.5", "mg"),
                    quantity("1.1", "mg"),
                    quantity("1.4", "mg"),
                    { ucum((it as Quantity).value!!.toPlainString(), "mg") },
                    ucum(MIN_DECIMAL, "mg"),
                    ucum(MAX_DECIMAL, "mg"),
                    hasCqlType = false,
                    minJsonAlone = ucum(MIN_DECIMAL, "1"),
                    maxJsonAlone = ucum(MAX_DECIMAL, "1"),
                ),
                PointType(
                    "Interval<System.Date>",
                    dateTypeName,
                    Date(2024, 1, 1),
                    Date(2024, 1, 31),
                    Date(2024, 1, 2),
                    Date(2024, 1, 30),
                    { "\"${(it as Date).toStringInner()}\"" },
                    "\"0001-01-01\"",
                    "\"9999-12-31\"",
                ),
                PointType(
                    "Interval<System.DateTime>",
                    dateTimeTypeName,
                    utc("2024-01-01T10:30:00.123"),
                    utc("2024-01-31T10:30:00.123"),
                    utc("2024-01-01T10:30:00.124"),
                    utc("2024-01-31T10:30:00.122"),
                    { "\"${(it as DateTime).toStringInner().replace("+00:00", "Z")}\"" },
                    "\"0001-01-01T00:00:00.000Z\"",
                    "\"9999-12-31T23:59:59.999Z\"",
                ),
                PointType(
                    "Interval<System.Time>",
                    timeTypeName,
                    Time("10:30:00.123"),
                    Time("11:30:00.123"),
                    Time("10:30:00.124"),
                    Time("11:30:00.122"),
                    { "\"0001-01-01T${(it as Time).toStringInner()}Z\"" },
                    "\"0001-01-01T00:00:00.000Z\"",
                    "\"0001-01-01T23:59:59.999Z\"",
                ),
            )

        /** Intervals whose boundaries are at other precisions, or at the limits of the type. */
        private val precisionCases: List<CqlCase> by lazy {
            val minusSix = ZoneOffset.ofHours(-6)
            listOf(
                // Both open boundaries moved in at the last decimal place would cross (1.1 to
                // 1.0), so they move in at the next one
                CqlCase(
                    "Interval<System.Decimal> (1.0, 1.1) moves in at the next decimal place",
                    Interval(decimal("1.0"), false, decimal("1.1"), false),
                    "Range",
                    """{ ${cqlType("Interval<System.Decimal>")}, "low": ${number("1.01", 2)}, "high": ${number("1.09", 2)} }""",
                    Interval(decimal("1.01"), true, decimal("1.09"), true),
                ),
                CqlCase(
                    "Interval<System.Quantity> (1.0 'mg', 1.1 'mg') moves in at the next decimal place",
                    Interval(quantity("1.0", "mg"), false, quantity("1.1", "mg"), false),
                    "Range",
                    """{ "low": ${ucum("1.01", "mg")}, "high": ${ucum("1.09", "mg")} }""",
                    Interval(quantity("1.01", "mg"), true, quantity("1.09", "mg"), true),
                ),
                CqlCase(
                    "Interval<System.Decimal> [1, 5) of whole decimals moves in by one",
                    Interval(decimal("1"), true, decimal("5"), false),
                    "Range",
                    """{ ${cqlType("Interval<System.Decimal>")}, "low": ${number("1", 0)}, "high": ${number("4", 0)} }""",
                    Interval(decimal("1"), true, decimal("4"), true),
                ),
                CqlCase(
                    "Interval<System.Quantity> [1 'days', 3 'days') in a calendar unit",
                    Interval(quantity("1", "days"), true, quantity("3", "days"), false),
                    "Range",
                    """{ "low": { "value": 1, "unit": "days", "system": "$CALENDAR_UNITS", "code": "d" }, "high": { "value": 2, "unit": "days", "system": "$CALENDAR_UNITS", "code": "d" } }""",
                    Interval(quantity("1", "days"), true, quantity("2", "days"), true),
                ),
                // With neither boundary giving a unit, the limits are in the unit 1, as CQL's
                // minimum and maximum Quantity are
                CqlCase(
                    "Interval<System.Quantity> [null, null] with no unit",
                    Interval(null, true, null, true, quantityTypeName),
                    "Range",
                    """{ "low": ${ucum(MIN_DECIMAL, "1")}, "high": ${ucum(MAX_DECIMAL, "1")} }""",
                    Interval(null, true, null, true, quantityTypeName),
                ),
                // A closed boundary at the limit of the type is written as that limit, which
                // reads back as a closed null: the same interval, since a closed null boundary
                // starts or ends at the limit
                CqlCase(
                    "Interval<System.Integer> [5, maximum Integer] reads back with a closed null",
                    Interval(5.toCqlInteger(), true, Int.MAX_VALUE.toCqlInteger(), true),
                    "Range",
                    """{ ${cqlType("Interval<System.Integer>")}, "low": ${number("5")}, "high": ${number("2147483647")} }""",
                    Interval(5.toCqlInteger(), true, null, true, integerTypeName),
                ),
                CqlCase(
                    "Interval<System.Date> [minimum Date, 2024-01-31] reads back with a closed null",
                    Interval(Date(1, 1, 1), true, Date(2024, 1, 31), true),
                    "Period",
                    """{ ${cqlType("Interval<System.Date>")}, "start": "0001-01-01", "end": "2024-01-31" }""",
                    Interval(null, true, Date(2024, 1, 31), true, dateTypeName),
                ),
                CqlCase(
                    "Interval<System.Date> [2024-01, 2024-03) at month precision",
                    Interval(Date(2024, 1), true, Date(2024, 3), false),
                    "Period",
                    """{ ${cqlType("Interval<System.Date>")}, "start": "2024-01", "end": "2024-02" }""",
                    Interval(Date(2024, 1), true, Date(2024, 2), true),
                ),
                CqlCase(
                    "Interval<System.Date> (2020, 2024) at year precision",
                    Interval(Date(2020), false, Date(2024), false),
                    "Period",
                    """{ ${cqlType("Interval<System.Date>")}, "start": "2021", "end": "2023" }""",
                    Interval(Date(2021), true, Date(2023), true),
                ),
                CqlCase(
                    "Interval<System.DateTime> [2024-01-01T10, 2024-01-01T12) at hour precision",
                    Interval(
                        DateTime("2024-01-01T10", minusSix),
                        true,
                        DateTime("2024-01-01T12", minusSix),
                        false,
                    ),
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:00:00-06:00", "_start": ${timePrecision("h")}, "end": "2024-01-01T11:00:00-06:00", "_end": ${timePrecision("h")} }""",
                    Interval(
                        DateTime("2024-01-01T10", minusSix),
                        true,
                        DateTime("2024-01-01T11", minusSix),
                        true,
                    ),
                ),
                CqlCase(
                    "Interval<System.DateTime> (2024-01-01T10:30, null] at minute precision",
                    Interval(DateTime("2024-01-01T10:30", minusSix), false, null, true),
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:31:00-06:00", "_start": ${timePrecision("min")} }""",
                    Interval(DateTime("2024-01-01T10:31", minusSix), true, null, true),
                ),
                CqlCase(
                    "Interval<System.DateTime> [2024-01-01T10:30:15, 2024-01-01T10:30:20) at second precision",
                    Interval(utc("2024-01-01T10:30:15"), true, utc("2024-01-01T10:30:20"), false),
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:15Z", "end": "2024-01-01T10:30:19Z" }""",
                    Interval(utc("2024-01-01T10:30:15"), true, utc("2024-01-01T10:30:19"), true),
                ),
                CqlCase(
                    "Interval<System.DateTime> [2024-01-01, 2024-01-31) at day precision",
                    Interval(
                        DateTime("2024-01-01", defaultOffset),
                        true,
                        DateTime("2024-01-31", defaultOffset),
                        false,
                    ),
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01", "end": "2024-01-30" }""",
                    Interval(
                        DateTime("2024-01-01", defaultOffset),
                        true,
                        DateTime("2024-01-30", defaultOffset),
                        true,
                    ),
                ),
                // A closed boundary at the limit of the type at its own precision is written as
                // that value, which reads back as a closed null
                CqlCase(
                    "Interval<System.DateTime> [2024-01-01T10:30:00, last second of 9999] reads back with a closed null",
                    Interval(utc("2024-01-01T10:30:00"), true, utc("9999-12-31T23:59:59"), true),
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00Z", "end": "9999-12-31T23:59:59Z" }""",
                    Interval(utc("2024-01-01T10:30:00"), true, null, true),
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00Z" }""",
                ),
                CqlCase(
                    "Interval<System.Time> [T00, T05) at hour precision reads back with a closed null",
                    Interval(Time("00"), true, Time("05"), false),
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T00:00:00Z", "_start": ${timePrecision("h")}, "end": "0001-01-01T04:00:00Z", "_end": ${timePrecision("h")} }""",
                    Interval(null, true, Time("04"), true, timeTypeName),
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T00:00:00.000Z", "end": "0001-01-01T04:00:00Z", "_end": ${timePrecision("h")} }""",
                ),
                CqlCase(
                    "Interval<System.Time> [T10, T12) at hour precision",
                    Interval(Time("10"), true, Time("12"), false),
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T10:00:00Z", "_start": ${timePrecision("h")}, "end": "0001-01-01T11:00:00Z", "_end": ${timePrecision("h")} }""",
                    Interval(Time("10"), true, Time("11"), true),
                ),
                CqlCase(
                    "Interval<System.Time> (T10:30, T11:30] at minute precision",
                    Interval(Time("10:30"), false, Time("11:30"), true),
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T10:31:00Z", "_start": ${timePrecision("min")}, "end": "0001-01-01T11:30:00Z", "_end": ${timePrecision("min")} }""",
                    Interval(Time("10:31"), true, Time("11:30"), true),
                ),
                CqlCase(
                    "Interval<System.Time> [T10:30:00, T11:30:00] at second precision",
                    Interval(Time("10:30:00"), true, Time("11:30:00"), true),
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T10:30:00Z", "end": "0001-01-01T11:30:00Z" }""",
                    Interval(Time("10:30:00"), true, Time("11:30:00"), true),
                ),
            )
        }

        /** FHIR values, including ones written by other systems, and what they read as. */
        private val fhirCases: List<FhirCase> by lazy {
            listOf(
                // Period: an absent end is ongoing, to the end of time
                FhirCase(
                    "Period with a date start and no end",
                    "Period",
                    """{ "start": "2024-01-01" }""",
                    Interval(Date(2024, 1, 1), true, null, true),
                    """{ ${cqlType("Interval<System.Date>")}, "start": "2024-01-01" }""",
                ),
                FhirCase(
                    "Period with a dateTime start and no end",
                    "Period",
                    """{ "start": "2024-01-01T10:30:00.123Z" }""",
                    Interval(utc("2024-01-01T10:30:00.123"), true, null, true),
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00.123Z" }""",
                ),
                FhirCase(
                    "Period of Times with no end",
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T10:30:00Z" }""",
                    Interval(Time("10:30:00"), true, null, true),
                ),
                // Period: an absent start is unknown
                FhirCase(
                    "Period with no start",
                    "Period",
                    """{ "end": "2024-01-31" }""",
                    Interval(null, false, Date(2024, 1, 31), true),
                    """{ ${cqlType("Interval<System.Date>")}, "end": "2024-01-31" }""",
                ),
                FhirCase(
                    "Period with neither boundary",
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")} }""",
                    Interval(null, false, null, true, dateTimeTypeName),
                ),
                // Period: an end with no value is unknown
                FhirCase(
                    "Period with an end with only a data-absent-reason",
                    "Period",
                    """{ ${cqlType("Interval<System.Date>")}, "start": "2024-01-01", "_end": { ${dataAbsentReason()} } }""",
                    Interval(Date(2024, 1, 1), true, null, false),
                ),
                FhirCase(
                    "Period with a start and an end with only a data-absent-reason",
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "_start": { ${dataAbsentReason()} }, "_end": { ${dataAbsentReason()} } }""",
                    Interval(null, false, null, false, timeTypeName),
                    """{ ${cqlType("Interval<System.Time>")}, "_end": { ${dataAbsentReason()} } }""",
                ),
                // Period: the minimum and maximum values are closed nulls. A closed null start is
                // written as the minimum, and a closed null end is absent.
                FhirCase(
                    "Period from the minimum Date",
                    "Period",
                    """{ "start": "0001-01-01", "end": "2024-01-31" }""",
                    Interval(null, true, Date(2024, 1, 31), true),
                    """{ ${cqlType("Interval<System.Date>")}, "start": "0001-01-01", "end": "2024-01-31" }""",
                ),
                FhirCase(
                    "Period to the maximum Date",
                    "Period",
                    """{ ${cqlType("Interval<System.Date>")}, "start": "2024-01-01", "end": "9999-12-31" }""",
                    Interval(Date(2024, 1, 1), true, null, true),
                    """{ ${cqlType("Interval<System.Date>")}, "start": "2024-01-01" }""",
                ),
                FhirCase(
                    "Period between the minimum and maximum DateTimes",
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "0001-01-01T00:00:00.000Z", "end": "9999-12-31T23:59:59.999Z" }""",
                    Interval(null, true, null, true, dateTimeTypeName),
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "0001-01-01T00:00:00.000Z" }""",
                ),
                // The maximum DateTime in another offset is still the maximum
                FhirCase(
                    "Period to the maximum DateTime in another offset",
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00.123Z", "end": "9999-12-31T23:59:59.999-05:00" }""",
                    Interval(utc("2024-01-01T10:30:00.123"), true, null, true),
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00.123Z" }""",
                ),
                FhirCase(
                    "Period between the minimum and maximum Times",
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T00:00:00.000Z", "end": "0001-01-01T23:59:59.999Z" }""",
                    Interval(null, true, null, true, timeTypeName),
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T00:00:00.000Z" }""",
                ),
                // A Time has no offset, so the offset of a Time boundary is ignored
                FhirCase(
                    "Period of Times with an offset",
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T10:30:00+05:00", "end": "0001-01-01T11:30:00+05:00" }""",
                    Interval(Time("10:30:00"), true, Time("11:30:00"), true),
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T10:30:00Z", "end": "0001-01-01T11:30:00Z" }""",
                ),
                // The minimum and maximum are compared at the boundary's own precision, which
                // the time-precision extension gives for an hour or minute
                FhirCase(
                    "Period between the minimum and maximum DateTimes at hour precision",
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "0001-01-01T00:00:00Z", "_start": ${timePrecision("h")}, "end": "9999-12-31T23:00:00Z", "_end": ${timePrecision("h")} }""",
                    Interval(null, true, null, true, dateTimeTypeName),
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "0001-01-01T00:00:00.000Z" }""",
                ),
                FhirCase(
                    "Period to the maximum DateTime at minute precision",
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00Z", "end": "9999-12-31T23:59:00Z", "_end": ${timePrecision("min")} }""",
                    Interval(utc("2024-01-01T10:30:00"), true, null, true),
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00Z" }""",
                ),
                FhirCase(
                    "Period to the maximum DateTime at second precision",
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00Z", "end": "9999-12-31T23:59:59Z" }""",
                    Interval(utc("2024-01-01T10:30:00"), true, null, true),
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00Z" }""",
                ),
                FhirCase(
                    "Period between the minimum and maximum DateTimes at year and day precision",
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "0001", "end": "9999-12-31" }""",
                    Interval(null, true, null, true, dateTimeTypeName),
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "0001-01-01T00:00:00.000Z" }""",
                ),
                FhirCase(
                    "Period between the minimum and maximum Dates at month precision",
                    "Period",
                    """{ ${cqlType("Interval<System.Date>")}, "start": "0001-01", "end": "9999-12" }""",
                    Interval(null, true, null, true, dateTypeName),
                    """{ ${cqlType("Interval<System.Date>")}, "start": "0001-01-01" }""",
                ),
                FhirCase(
                    "Period between the minimum and maximum Times at hour precision",
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T00:00:00Z", "_start": ${timePrecision("h")}, "end": "0001-01-01T23:00:00Z", "_end": ${timePrecision("h")} }""",
                    Interval(null, true, null, true, timeTypeName),
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T00:00:00.000Z" }""",
                ),
                FhirCase(
                    "Period to the maximum Time at minute precision",
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T10:30:00Z", "end": "0001-01-01T23:59:00Z", "_end": ${timePrecision("min")} }""",
                    Interval(Time("10:30:00"), true, null, true),
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T10:30:00Z" }""",
                ),
                // A value short of the limit at its precision is a value, even when it is the
                // limit at a coarser precision
                FhirCase(
                    "Period to the last hour of 9999 at second precision",
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00Z", "end": "9999-12-31T23:00:00Z" }""",
                    Interval(utc("2024-01-01T10:30:00"), true, utc("9999-12-31T23:00:00"), true),
                ),
                FhirCase(
                    "Period to an hour short of the maximum DateTime at hour precision",
                    "Period",
                    """{ ${cqlType("Interval<System.DateTime>")}, "start": "2024-01-01T10:30:00Z", "end": "9999-12-31T22:00:00Z", "_end": ${timePrecision("h")} }""",
                    Interval(
                        utc("2024-01-01T10:30:00"),
                        true,
                        utc("9999-12-31T22:00:00").withPrecision(Precision.HOUR),
                        true,
                    ),
                ),
                FhirCase(
                    "Period from a minute after the minimum Time at minute precision",
                    "Period",
                    """{ ${cqlType("Interval<System.Time>")}, "start": "0001-01-01T00:01:00Z", "_start": ${timePrecision("min")}, "end": "0001-01-01T10:30:00Z" }""",
                    Interval(Time("00:01"), true, Time("10:30:00"), true),
                ),
                // Range: an absent bound is unknown
                FhirCase(
                    "Range of Quantities with no high",
                    "Range",
                    """{ "low": ${ucum("5", "mg")} }""",
                    Interval(quantity("5", "mg"), true, null, false),
                ),
                FhirCase(
                    "Range of Longs with no low",
                    "Range",
                    """{ ${cqlType("Interval<System.Long>")}, "high": ${number("4000000000")} }""",
                    Interval(null, false, 4000000000L.toCqlLong(), true),
                ),
                FhirCase(
                    "Range of Integers with neither bound",
                    "Range",
                    """{ ${cqlType("Interval<System.Integer>")} }""",
                    Interval(null, false, null, false, integerTypeName),
                ),
                // Range: the minimum and maximum values are closed nulls
                FhirCase(
                    "Range between the minimum and maximum Integers",
                    "Range",
                    """{ ${cqlType("Interval<System.Integer>")}, "low": ${number("-2147483648")}, "high": ${number("2147483647")} }""",
                    Interval(null, true, null, true, integerTypeName),
                ),
                FhirCase(
                    "Range from the minimum Decimal, without quantity-precision",
                    "Range",
                    """{ ${cqlType("Interval<System.Decimal>")}, "low": ${number(MIN_DECIMAL)}, "high": ${number("1.5", 1)} }""",
                    Interval(null, true, decimal("1.5"), true),
                    """{ ${cqlType("Interval<System.Decimal>")}, "low": ${number(MIN_DECIMAL, 8)}, "high": ${number("1.5", 1)} }""",
                ),
                FhirCase(
                    "Range of Quantities to the maximum Decimal",
                    "Range",
                    """{ "low": ${ucum("1", "mg")}, "high": ${ucum(MAX_DECIMAL, "mg")} }""",
                    Interval(quantity("1", "mg"), true, null, true),
                ),
            )
        }

        /** The FHIR context for a version, with a parser that fails on anything it can't read. */
        private fun context(version: FhirVersionEnum): FhirContext {
            val context = FhirContext.forCached(version)
            context.setParserErrorHandler(StrictErrorHandler())
            return context
        }

        /** A Parameters resource whose one parameter has the given value. */
        private fun parameters(type: String, json: String) =
            """{ "resourceType": "Parameters", "parameter": [ { "name": "result", "value$type": $json } ] }"""

        /** The FHIR value in [json], as the given version reads it. */
        fun parsed(version: FhirVersionEnum, type: String, json: String): ICompositeType {
            val parameters = context(version).newJsonParser().parseResource(parameters(type, json))
            val parameter = invoke(parameters, "getParameter").let { (it as List<*>).single()!! }
            return invoke(parameter, "getValue") as ICompositeType
        }

        /** The JSON the given version writes for [json], to compare with [encoded]. */
        fun normalized(version: FhirVersionEnum, type: String, json: String): String {
            val context = context(version)
            return context
                .newJsonParser()
                .encodeResourceToString(
                    context.newJsonParser().parseResource(parameters(type, json))
                )
        }

        /** The JSON the given version writes for a FHIR value, as a Parameters resource. */
        fun encoded(version: FhirVersionEnum, type: String, value: IBase): String {
            Assertions.assertEquals(type, (value as ICompositeType).fhirType())
            val context = context(version)
            val parameters = context.getResourceDefinition("Parameters").newInstance()
            val parameter = invoke(parameters, "addParameter")!!
            parameter.javaClass.getMethod("setName", String::class.java).invoke(parameter, "result")
            parameter.javaClass.methods
                .first { it.name == "setValue" && it.parameterCount == 1 }
                .invoke(parameter, value)
            return context.newJsonParser().encodeResourceToString(parameters as IBaseResource)
        }

        private fun invoke(target: Any, method: String): Any? =
            target.javaClass.getMethod(method).invoke(target)
    }
}
