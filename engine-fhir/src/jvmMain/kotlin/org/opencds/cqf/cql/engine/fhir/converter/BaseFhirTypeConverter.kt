package org.opencds.cqf.cql.engine.fhir.converter

import ca.uhn.fhir.model.api.TemporalPrecisionEnum
import java.io.PrintWriter
import java.io.StringWriter
import java.math.BigDecimal
import java.util.*
import org.apache.commons.lang3.NotImplementedException
import org.hl7.fhir.instance.model.api.IBase
import org.hl7.fhir.instance.model.api.IBaseCoding
import org.hl7.fhir.instance.model.api.IBaseHasExtensions
import org.hl7.fhir.instance.model.api.ICompositeType
import org.hl7.fhir.instance.model.api.IIdType
import org.hl7.fhir.instance.model.api.IPrimitiveType
import org.opencds.cqf.cql.engine.exception.InvalidPrecision
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.CQL_TYPE_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.TIME_PRECISION_EXT_URL
import org.opencds.cqf.cql.engine.runtime.Boolean
import org.opencds.cqf.cql.engine.runtime.Code
import org.opencds.cqf.cql.engine.runtime.Concept
import org.opencds.cqf.cql.engine.runtime.Constants
import org.opencds.cqf.cql.engine.runtime.Date
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.Integer
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.List
import org.opencds.cqf.cql.engine.runtime.Long
import org.opencds.cqf.cql.engine.runtime.Precision
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.Ratio
import org.opencds.cqf.cql.engine.runtime.String
import org.opencds.cqf.cql.engine.runtime.TemporalHelper
import org.opencds.cqf.cql.engine.runtime.Time
import org.opencds.cqf.cql.engine.runtime.Tuple
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.dateTimeTypeName
import org.opencds.cqf.cql.engine.runtime.dateTypeName
import org.opencds.cqf.cql.engine.runtime.decimalTypeName
import org.opencds.cqf.cql.engine.runtime.integerTypeName
import org.opencds.cqf.cql.engine.runtime.longTypeName
import org.opencds.cqf.cql.engine.runtime.quantityTypeName
import org.opencds.cqf.cql.engine.runtime.toCqlBoolean
import org.opencds.cqf.cql.engine.runtime.toCqlDecimal
import org.opencds.cqf.cql.engine.runtime.toCqlInteger
import org.opencds.cqf.cql.engine.runtime.toCqlList
import org.opencds.cqf.cql.engine.runtime.toCqlLong
import org.opencds.cqf.cql.engine.runtime.toCqlString

internal abstract class BaseFhirTypeConverter : FhirTypeConverter {
    override fun isFhirType(value: Any): kotlin.Boolean {
        require(value !is Iterable<*>) { "isFhirType can not be used for Iterables" }
        return value is IBase
    }

    override fun toFhirTypes(values: List): MutableList<Any?> {
        val converted: MutableList<Any?> = ArrayList<Any?>()
        for (value in values) {
            if (value == null) {
                converted.add(null)
            } else if (value is List) {
                converted.add(toFhirTypes(value))
            } else if (isFhirType(value)) {
                converted.add(value)
            } else {
                converted.add(toFhirType(value))
            }
        }

        return converted
    }

    override fun toFhirType(value: Value?): IBase? {
        if (value == null) {
            return null
        }

        require(value !is List) { "use toFhirTypes(Iterable<Object>) for iterables" }

        if (value is Exception) {
            return toFhirOperationOutcome(value)
        }

        if (isFhirType(value)) {
            return value as IBase
        }

        require(isCqlType(value)) { "can't convert ${value.javaClass.name} to FHIR type" }

        when (value) {
            is Boolean -> return toFhirBoolean(value)
            is Integer -> return toFhirInteger(value)
            is Long -> return toFhirLong(value)
            is Decimal -> return toFhirDecimal(value)
            is Date -> return toFhirDate(value)
            is DateTime -> return toFhirDateTime(value)
            is Time -> return toFhirTime(value)
            is String -> return toFhirString(value)
            is Quantity -> return toFhirQuantity(value)
            is Ratio -> return toFhirRatio(value)
            is Code -> return toFhirCoding(value)
            is Concept -> return toFhirCodeableConcept(value)
            is Interval -> return toFhirInterval(value)
            is Tuple -> return toFhirTuple(value)
            else -> return toCqlText(value)
        }
    }

    /**
     * Converts a Long to the FHIR type that System.Long maps to in this FHIR version. Defaults to
     * integer64; versions without integer64 override this.
     *
     * @param value the value to convert
     * @return the FHIR representation of the Long
     */
    protected open fun toFhirLong(value: Long): IBase? {
        return toFhirInteger64(value)
    }

    /**
     * Determines whether the given string is a CQL calendar unit
     *
     * @param unit
     * @return true if the given unit is a CQL calendar unit
     */
    override fun isCqlCalendarUnit(unit: kotlin.String?): kotlin.Boolean {
        if (unit == null) {
            return false
        }

        return when (unit) {
            "milliseconds",
            "millisecond",
            "seconds",
            "second",
            "minutes",
            "minute",
            "hours",
            "hour",
            "days",
            "day",
            "weeks",
            "week",
            "months",
            "month",
            "years",
            "year" -> true
            else -> false
        }
    }

    /**
     * Converts the given CQL unit to a UCUM definite-time duration unit according to the table and
     * process defined in the CQL specification: https://cql.hl7.org/02-authorsguide.html#quantities
     *
     * @param unit
     * @return An equivalent UCUM unit for the given CQL calendar duration unit, if the input is a
     *   CQL calendar duration unit, otherwise returns the input unit.
     */
    override fun toUcumUnit(unit: kotlin.String?): kotlin.String? {
        if (unit == null) {
            return null
        }

        return when (unit) {
            "milliseconds",
            "millisecond" -> "ms"
            "seconds",
            "second" -> "s"
            "minutes",
            "minute" -> "min"
            "hours",
            "hour" -> "h"
            "days",
            "day" -> "d"
            "weeks",
            "week" -> "wk"
            "months",
            "month" -> "mo"
            "years",
            "year" -> "a"
            else -> unit
        }
    }

    /**
     * Converts a Ucum unit to the equivalent CQL unit according to the table defined in the CQL
     * specification: https://cql.hl7.org/02-authorsguide.html#quantities
     *
     * @param unit
     * @return A CQL calendar unit if the input unit is a Ucum definite-duration unit, otherwise,
     *   the input unit
     */
    override fun toCqlCalendarUnit(unit: kotlin.String?): kotlin.String? {
        return when (unit) {
            null -> null
            "ms" -> "millisecond"
            "s" -> "second"
            "min" -> "minute"
            "h" -> "hour"
            "d" -> "day"
            "wk" -> "week"
            "mo" -> "month"
            "a" -> "year"
            else -> unit
        }
    }

    override fun toFhirInterval(value: Interval?): IBase? {
        if (value == null) {
            return null
        }

        return when (value.pointType) {
            dateTypeName,
            dateTimeTypeName -> toFhirPeriod(value)
            quantityTypeName,
            integerTypeName,
            longTypeName,
            decimalTypeName -> toFhirRange(value)
            else -> toCqlText(value)
        }
    }

    /** A closed bound of a FHIR Range built from an Interval of Integer, Long or Decimal. */
    protected class RangeBound(
        val value: BigDecimal,
        /** Decimal places of a Decimal point, for the quantity-precision extension. */
        val precision: Int?,
    )

    /**
     * Returns the closed low and high bounds of an Interval of Integer, Long or Decimal, for a FHIR
     * Range. Using CQL with FHIR (3.0.0-ballot, Conformance Requirement 4.3) maps these intervals
     * to FHIR.Range. A Range has no open boundaries, so an open boundary is moved in by one step at
     * the point's precision: 1 for Integer and Long, and the last decimal place for Decimal, so
     * Interval[1.0, 1.4) gives 1.0 to 1.3, each with a precision of 1. A null boundary gives no
     * bound.
     */
    protected fun toRangeBounds(value: Interval): Pair<RangeBound?, RangeBound?> {
        var bounds = toRangeBounds(value, null)
        // Moving both open boundaries in at the last decimal place can cross them, e.g.
        // Interval(1.0, 1.1) would give 1.1 to 1.0. Move them in at the next decimal place
        // instead, down to CQL's Decimal step, so Interval(1.0, 1.1) gives 1.01 to 1.09.
        var places = maxOf(bounds.first?.precision ?: 0, bounds.second?.precision ?: 0)
        while (isCrossedDecimalRange(bounds) && places < Constants.MAX_DECIMAL.scale()) {
            places++
            bounds = toRangeBounds(value, places)
        }
        return bounds
    }

    private fun toRangeBounds(value: Interval, places: Int?): Pair<RangeBound?, RangeBound?> {
        return Pair(
            toRangeBound(value.low, value.lowClosed, true, places),
            toRangeBound(value.high, value.highClosed, false, places),
        )
    }

    private fun isCrossedDecimalRange(bounds: Pair<RangeBound?, RangeBound?>): kotlin.Boolean {
        val (low, high) = bounds
        return low?.precision != null && high?.precision != null && low.value > high.value
    }

    /**
     * The closed bound for an Interval boundary. An open Decimal boundary moves in at its last
     * decimal place, or at [places] decimal places when given.
     */
    private fun toRangeBound(
        point: Value?,
        closed: kotlin.Boolean,
        isLow: kotlin.Boolean,
        places: Int?,
    ): RangeBound? {
        if (point == null) {
            return null
        }

        val (number, scale) =
            when (point) {
                is Integer -> Pair(BigDecimal(point.value), null)
                is Long -> Pair(BigDecimal(point.value), null)
                is Decimal -> Pair(point.value, maxOf(point.value.scale(), 0))
                else ->
                    throw IllegalArgumentException(
                        "FHIR Range can only be created from an Interval of Integer, Long, Decimal or Quantity type"
                    )
            }

        val step =
            when {
                closed -> BigDecimal.ZERO
                scale == null -> BigDecimal.ONE
                else -> BigDecimal.ONE.movePointLeft(maxOf(scale, places ?: scale))
            }
        val bound = if (isLow) number.add(step) else number.subtract(step)
        return RangeBound(bound, scale?.let { bound.scale() })
    }

    /**
     * The Interval of Integer, Long or Decimal that a FHIR Range written by [toFhirRange] gives:
     * one whose cqf-cqlType is Interval<System.Integer>, Interval<System.Long> or
     * Interval<System.Decimal>. Null for any other Range, which is an Interval of Quantity.
     */
    protected fun toCqlNumericInterval(
        range: IBase,
        low: IPrimitiveType<BigDecimal>?,
        high: IPrimitiveType<BigDecimal>?,
    ): Interval? {
        val cqlType =
            (range as? IBaseHasExtensions)
                ?.extension
                ?.firstOrNull { it.url == CQL_TYPE_EXT_URL }
                ?.let { (it.value as? IPrimitiveType<*>)?.valueAsString }
        val toPoint: (BigDecimal) -> Value =
            when (cqlType) {
                "Interval<System.Integer>" -> { number -> number.intValueExact().toCqlInteger() }
                "Interval<System.Long>" -> { number -> number.longValueExact().toCqlLong() }
                "Interval<System.Decimal>" -> { number -> number.toCqlDecimal() }
                else -> return null
            }
        return Interval(low?.value?.let(toPoint), true, high?.value?.let(toPoint), true)
    }

    /**
     * The cqf-cqlType of an Interval of Integer, Long or Decimal, e.g. Interval<System.Integer>.
     */
    protected fun toRangeCqlType(value: Interval): kotlin.String {
        return "Interval<System.${value.pointType.getLocalPart()}>"
    }

    override fun isCqlType(value: Any): kotlin.Boolean {
        return value is Value
    }

    override fun toCqlTypes(values: Iterable<*>): Iterable<Value?> {
        val converted = mutableListOf<Value?>()
        for (value in values) {
            if (value == null) {
                converted.add(null)
            } else if (value is Iterable<*>) {
                converted.add(toCqlTypes(value).toCqlList())
            } else if (isCqlType(value)) {
                converted.add(value as Value)
            } else {
                converted.add(toCqlType(value))
            }
        }

        return converted
    }

    override fun toCqlType(value: Any?): Value? {
        if (value == null) {
            return null
        }

        require(value !is Iterable<*>) { "use toCqlTypes(Iterable<Object>) for iterables" }

        if (isCqlType(value)) {
            return value as Value
        }

        require(isFhirType(value)) { "can't convert ${value.javaClass.name} to CQL type" }

        when (value.javaClass.getSimpleName()) {
            "IdType" -> return toCqlId(value as IIdType)
            "BooleanType" -> return toCqlBoolean(value.asIPrimitive())
            "IntegerType" -> return toCqlInteger(value.asIPrimitive())
            "Integer64Type" -> return toCqlLong(value.asIPrimitive())
            "DecimalType" -> return toCqlDecimal(value.asIPrimitive())
            "DateType" -> return toCqlDate(value.asIPrimitive())
            "InstantType",
            "DateTimeType" -> return toCqlDateTime(value.asIPrimitive())
            "TimeType" -> return toCqlTime(value.asIPrimitive())
            "StringType" -> return toCqlString(value.asIPrimitive())
            "Quantity" -> return toCqlQuantity(value as ICompositeType)
            "Ratio" -> return toCqlRatio(value as ICompositeType)
            "Coding" -> return toCqlCode(value as IBaseCoding)
            "CodeableConcept" -> return toCqlConcept(value as ICompositeType)
            "Period",
            "Range" -> return toCqlInterval(value as ICompositeType)
            else ->
                throw IllegalArgumentException(
                    "missing case statement for: ${value.javaClass.name}"
                )
        }
    }

    private fun <T> Any?.asIPrimitive(): IPrimitiveType<T>? {
        @Suppress("UNCHECKED_CAST")
        return this as? IPrimitiveType<T>
    }

    override fun toCqlId(value: IIdType?): String? {
        if (value == null) {
            return null
        }

        return value.idPart?.toCqlString()
    }

    override fun toCqlBoolean(value: IPrimitiveType<kotlin.Boolean>?): Boolean? {
        if (value == null) {
            return null
        }

        return value.getValue()?.toCqlBoolean()
    }

    override fun toCqlInteger(value: IPrimitiveType<Int>?): Integer? {
        if (value == null) {
            return null
        }

        return value.getValue()?.toCqlInteger()
    }

    override fun toCqlLong(value: IPrimitiveType<kotlin.Long>?): Long? {
        if (value == null) {
            return null
        }

        return value.getValue()?.toCqlLong()
    }

    override fun toCqlDecimal(value: IPrimitiveType<BigDecimal>?): Decimal? {
        if (value == null) {
            return null
        }

        return value.getValue()?.toCqlDecimal()
    }

    override fun toCqlTime(value: IPrimitiveType<kotlin.String>?): Time? {
        if (value == null) {
            return null
        }

        return withTimePrecision(Time(value.getValue()), value)
    }

    override fun toCqlString(value: IPrimitiveType<kotlin.String>?): String? {
        if (value == null) {
            return null
        }

        return value.getValue()?.toCqlString()
    }

    override fun toCqlTuple(value: IBase?): Tuple? {
        if (value == null) {
            return null
        }

        throw NotImplementedException("toCqlTuple is not yet implemented")
    }

    protected fun toTime(calendar: Calendar, calendarConstant: Int): Time {
        when (calendarConstant) {
            Calendar.HOUR -> return Time(calendar.get(Calendar.HOUR))
            Calendar.MINUTE ->
                return Time(calendar.get(Calendar.HOUR), calendar.get(Calendar.MINUTE))

            Calendar.SECOND ->
                return Time(
                    calendar.get(Calendar.HOUR),
                    calendar.get(Calendar.MINUTE),
                    calendar.get(Calendar.SECOND),
                )

            Calendar.MILLISECOND ->
                return Time(
                    calendar.get(Calendar.HOUR),
                    calendar.get(Calendar.MINUTE),
                    calendar.get(Calendar.SECOND),
                    calendar.get(Calendar.MILLISECOND),
                )

            else -> throw InvalidPrecision("Invalid temporal precision $calendarConstant")
        }
    }

    protected fun toDateTime(calendar: Calendar, calendarConstant: Int): DateTime {
        val tz =
            if (calendar.getTimeZone() == null) TimeZone.getDefault() else calendar.getTimeZone()
        val zoneOffset = tz.toZoneId().rules.getStandardOffset(calendar.toInstant())
        when (calendarConstant) {
            Calendar.YEAR ->
                return DateTime(
                    TemporalHelper.zoneToOffset(zoneOffset),
                    calendar.get(Calendar.YEAR),
                )
            Calendar.MONTH ->
                return DateTime(
                    TemporalHelper.zoneToOffset(zoneOffset),
                    calendar.get(Calendar.YEAR),
                    calendar.get(Calendar.MONTH) + 1,
                )

            Calendar.DAY_OF_MONTH ->
                return DateTime(
                    TemporalHelper.zoneToOffset(zoneOffset),
                    calendar.get(Calendar.YEAR),
                    calendar.get(Calendar.MONTH) + 1,
                    calendar.get(Calendar.DAY_OF_MONTH),
                )

            Calendar.HOUR_OF_DAY ->
                return DateTime(
                    TemporalHelper.zoneToOffset(zoneOffset),
                    calendar.get(Calendar.YEAR),
                    calendar.get(Calendar.MONTH) + 1,
                    calendar.get(Calendar.DAY_OF_MONTH),
                    calendar.get(Calendar.HOUR_OF_DAY),
                )

            Calendar.MINUTE ->
                return DateTime(
                    TemporalHelper.zoneToOffset(zoneOffset),
                    calendar.get(Calendar.YEAR),
                    calendar.get(Calendar.MONTH) + 1,
                    calendar.get(Calendar.DAY_OF_MONTH),
                    calendar.get(Calendar.HOUR_OF_DAY),
                    calendar.get(Calendar.MINUTE),
                )

            Calendar.SECOND ->
                return DateTime(
                    TemporalHelper.zoneToOffset(zoneOffset),
                    calendar.get(Calendar.YEAR),
                    calendar.get(Calendar.MONTH) + 1,
                    calendar.get(Calendar.DAY_OF_MONTH),
                    calendar.get(Calendar.HOUR_OF_DAY),
                    calendar.get(Calendar.MINUTE),
                    calendar.get(Calendar.SECOND),
                )

            Calendar.MILLISECOND ->
                return DateTime(
                    TemporalHelper.zoneToOffset(zoneOffset),
                    calendar.get(Calendar.YEAR),
                    calendar.get(Calendar.MONTH) + 1,
                    calendar.get(Calendar.DAY_OF_MONTH),
                    calendar.get(Calendar.HOUR_OF_DAY),
                    calendar.get(Calendar.MINUTE),
                    calendar.get(Calendar.SECOND),
                    calendar.get(Calendar.MILLISECOND),
                )

            else -> throw InvalidPrecision("Invalid temporal precision $calendarConstant")
        }
    }

    protected fun toDate(calendar: Calendar, calendarConstant: Int): Date {
        return when (calendarConstant) {
            Calendar.YEAR -> Date(calendar.get(Calendar.YEAR))
            Calendar.MONTH -> Date(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1)

            Calendar.DAY_OF_MONTH ->
                Date(
                    calendar.get(Calendar.YEAR),
                    calendar.get(Calendar.MONTH) + 1,
                    calendar.get(Calendar.DAY_OF_MONTH),
                )

            else -> throw InvalidPrecision("Invalid temporal precision $calendarConstant")
        }
    }

    /**
     * A boundary of a FHIR Period as a CQL Date or DateTime, or null when the Period has no such
     * boundary. A date-only boundary could be either, so a Period tagged with the cqf-cqlType
     * Interval<System.DateTime> gives DateTimes; otherwise each boundary's precision decides, as
     * [toCqlTemporal] does (which gives Dates for a Period tagged Interval<System.Date>).
     */
    protected fun toCqlPeriodBoundary(
        period: IBase,
        boundary: IPrimitiveType<java.util.Date>?,
    ): Value? {
        if (boundary?.value == null) {
            return null
        }
        return if (toCqlType(period) == "Interval<System.DateTime>") {
            toCqlDateTime(boundary)
        } else {
            toCqlTemporal(boundary)
        }
    }

    /** The value of the cqf-cqlType extension on a FHIR element, or null when it has none. */
    protected fun toCqlType(value: IBase): kotlin.String? {
        return (value as? IBaseHasExtensions)
            ?.extension
            ?.firstOrNull { it.url == CQL_TYPE_EXT_URL }
            ?.let { (it.value as? IPrimitiveType<*>)?.valueAsString }
    }

    /**
     * The code of the time-precision extension for a DateTime or Time at hour or minute precision,
     * or null for any other precision.
     *
     * FHIR dateTime and time values need minutes and seconds once they have an hour, so Using CQL
     * with FHIR (conformance requirement 4.3, FHIR Type Mapping) maps these values to FHIR values
     * zero-filled to seconds, with the time-precision extension giving their actual precision.
     */
    protected fun toTimePrecisionCode(precision: Precision): kotlin.String? {
        return when (precision) {
            Precision.HOUR -> "h"
            Precision.MINUTE -> "min"
            else -> null
        }
    }

    /**
     * The precision the time-precision extension gives a FHIR dateTime, instant or time (HOUR for
     * `h`, MINUTE for `min`), or null when it has no such extension. This reads back what
     * [toTimePrecisionCode] writes.
     */
    protected fun toTimePrecision(value: IBase): Precision? {
        val extension =
            (value as? IBaseHasExtensions)?.extension?.firstOrNull {
                it.url == TIME_PRECISION_EXT_URL
            }
        return when ((extension?.value as? IPrimitiveType<*>)?.valueAsString) {
            "h" -> Precision.HOUR
            "min" -> Precision.MINUTE
            else -> null
        }
    }

    /**
     * The DateTime at the precision the time-precision extension on [fhirValue] gives, when that
     * precision is coarser than the one the FHIR value was read at.
     */
    protected fun withTimePrecision(value: DateTime, fhirValue: IBase): DateTime {
        val precision = toTimePrecision(fhirValue) ?: return value
        return if (precision.toDateTimeIndex() < value.precision.toDateTimeIndex()) {
            value.withPrecision(precision)
        } else {
            value
        }
    }

    /**
     * The Time at the precision the time-precision extension on [fhirValue] gives, when that
     * precision is coarser than the one the FHIR value was read at.
     */
    protected fun withTimePrecision(value: Time, fhirValue: IBase): Time {
        val precision = toTimePrecision(fhirValue) ?: return value
        return if (precision.toTimeIndex() < value.precision.toTimeIndex()) {
            value.withPrecision(precision)
        } else {
            value
        }
    }

    /** The DateTime with the components below its precision set to their minimum (zero). */
    protected fun zeroFilled(value: DateTime): DateTime {
        return value.expandPartialMinFromPrecision(value.precision)
    }

    /**
     * The FHIR time string for a Time: at hour or minute precision, zero-filled to seconds (see
     * [toTimePrecisionCode]).
     */
    protected fun toFhirTimeString(value: Time): kotlin.String {
        if (toTimePrecisionCode(value.precision) == null) {
            return value.toStringInner()
        }
        return Time(value.expandPartialMinFromPrecision(value.precision).time, Precision.SECOND)
            .toStringInner()
    }

    protected fun toFhirPrecision(precision: Precision): TemporalPrecisionEnum {
        val name =
            when (precision) {
                Precision.WEEK -> TemporalPrecisionEnum.DAY.name
                // Zero-filled to seconds, see toTimePrecisionCode
                Precision.HOUR,
                Precision.MINUTE -> TemporalPrecisionEnum.SECOND.name
                Precision.MILLISECOND -> TemporalPrecisionEnum.MILLI.name
                else -> precision.name
            }
        return TemporalPrecisionEnum.valueOf(name)
    }

    protected fun getStackTraceAsString(exception: Exception): kotlin.String {
        val sw = StringWriter()
        PrintWriter(sw).use { pw -> exception.printStackTrace(pw) }
        return sw.toString()
    }
}
