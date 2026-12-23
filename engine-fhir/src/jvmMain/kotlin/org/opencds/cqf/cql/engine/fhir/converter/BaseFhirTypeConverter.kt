package org.opencds.cqf.cql.engine.fhir.converter

import ca.uhn.fhir.model.api.TemporalPrecisionEnum
import java.io.PrintWriter
import java.io.StringWriter
import java.math.BigDecimal
import java.time.format.DateTimeFormatter
import java.util.*
import org.apache.commons.lang3.NotImplementedException
import org.hl7.fhir.instance.model.api.IBase
import org.hl7.fhir.instance.model.api.IBaseCoding
import org.hl7.fhir.instance.model.api.IBaseDatatype
import org.hl7.fhir.instance.model.api.IBaseHasExtensions
import org.hl7.fhir.instance.model.api.IBaseParameters
import org.hl7.fhir.instance.model.api.ICompositeType
import org.hl7.fhir.instance.model.api.IIdType
import org.hl7.fhir.instance.model.api.IPrimitiveType
import org.opencds.cqf.cql.engine.exception.InvalidPrecision
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.CQL_TYPE_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.TIME_PRECISION_EXT_URL
import org.opencds.cqf.cql.engine.runtime.Boolean
import org.opencds.cqf.cql.engine.runtime.Code
import org.opencds.cqf.cql.engine.runtime.Concept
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
import org.opencds.cqf.cql.engine.runtime.timeTypeName
import org.opencds.cqf.cql.engine.runtime.toCqlBoolean
import org.opencds.cqf.cql.engine.runtime.toCqlDecimal
import org.opencds.cqf.cql.engine.runtime.toCqlInteger
import org.opencds.cqf.cql.engine.runtime.toCqlList
import org.opencds.cqf.cql.engine.runtime.toCqlLong
import org.opencds.cqf.cql.engine.runtime.toCqlString

internal abstract class BaseFhirTypeConverter : FhirTypeConverter {
    private val parameterWriter = ParameterWriter(this)
    private val parameterReader = ParameterReader(this)

    override fun toFhirParameters(values: Map<kotlin.String, Value?>): IBaseParameters {
        return parameterWriter.toFhirParameters(values)
    }

    override fun addFhirParameter(
        parameters: IBaseParameters,
        name: kotlin.String,
        value: Value?,
        cqlType: kotlin.String?,
    ) {
        parameterWriter.addParameter(parameters, name, value, cqlType)
    }

    override fun toCqlParameters(parameters: IBaseParameters): Map<kotlin.String, Value?> {
        return parameterReader.toCqlParameters(parameters)
    }

    override fun toCqlTypeSpecifier(value: Value?): kotlin.String? {
        return CqlTypeSpecifiers.of(value)
    }

    override fun toFhirTuple(value: Tuple?): IBase? {
        return value?.let { parameterWriter.toFhirTuple(it) }
    }

    // The version-specific Parameters structures, for ParameterWriter and ParameterReader

    /** A new, empty Parameters resource. */
    internal abstract fun newParameters(): IBaseParameters

    /** Adds a parameter with the given name to [parameters], and returns it. */
    internal abstract fun addParameter(parameters: IBaseParameters, name: kotlin.String?): IBase

    /** Adds a part with the given name to [parameter], and returns it. */
    internal abstract fun addPart(parameter: IBase, name: kotlin.String): IBase

    /** Sets the value of a parameter or part: its resource for a resource, else its value. */
    internal abstract fun setParameterValue(parameter: IBase, value: IBase)

    internal abstract fun parametersOf(parameters: IBaseParameters): kotlin.collections.List<IBase>

    internal abstract fun partsOf(parameter: IBase): kotlin.collections.List<IBase>

    internal abstract fun nameOf(parameter: IBase): kotlin.String?

    /** The value of a parameter or part, or its resource, or null when it has neither. */
    internal abstract fun valueOf(parameter: IBase): IBase?

    /** True for a Parameters.parameter or Parameters.parameter.part. */
    internal abstract fun isParameter(value: IBase): kotlin.Boolean

    /** A boolean with no value and a data-absent-reason of unknown, for a null. */
    internal abstract fun dataAbsentValue(): IBase

    /** A boolean with no value and cqf-isEmptyList, for an empty List. */
    internal abstract fun emptyListValue(): IBase

    /** A boolean with no value and cqf-isEmptyTuple, for an empty Tuple. */
    internal abstract fun emptyTupleValue(): IBase

    /** Adds cqf-cqlType to a parameter or part, unless [cqlType] is null. */
    internal fun setCqlType(parameter: IBase, cqlType: kotlin.String?) {
        if (cqlType == null) {
            return
        }
        val extension = (parameter as IBaseHasExtensions).addExtension()
        extension.setUrl(CQL_TYPE_EXT_URL)
        extension.setValue(toFhirString(cqlType.toCqlString()) as IBaseDatatype)
    }

    /**
     * Removes the deprecated cqf-cqlType that [toFhirType] puts on a Range, a Period or an R4
     * string for a Long, which may not appear on the value itself, from [value], and returns it.
     */
    internal fun removeCqlType(value: IBase): IBase {
        (value as? IBaseHasExtensions)?.extension?.removeIf { it.url == CQL_TYPE_EXT_URL }
        return value
    }

    /**
     * The CQL value of a FHIR value, read as the CQL type [cqlType] that the cqf-cqlType of its
     * parameter or part gives, if any.
     */
    internal fun toCqlValue(value: IBase, cqlType: kotlin.String?): Value? {
        return when {
            cqlType == "System.Long" && value.fhirType() == "string" ->
                (value as IPrimitiveType<*>).valueAsString?.toLong()?.toCqlLong()
            value is ICompositeType &&
                (value.fhirType() == "Range" || value.fhirType() == "Period") ->
                toCqlInterval(value, cqlType ?: cqlTypeOf(value))
            else -> toCqlType(value)
        }
    }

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
            dateTimeTypeName,
            timeTypeName -> toFhirPeriod(value)
            quantityTypeName,
            integerTypeName,
            longTypeName,
            decimalTypeName -> toFhirRange(value)
            else -> toCqlText(value)
        }
    }

    /**
     * The Interval a FHIR Range or Period gives, as its cqf-cqlType says, if it has one. Using CQL
     * with FHIR puts cqf-cqlType on the parameter that holds the value, which [toCqlParameters]
     * reads; a Range or Period from an earlier version of this converter has it on the value.
     */
    override fun toCqlInterval(value: ICompositeType?): Interval? {
        return value?.let { toCqlInterval(it, cqlTypeOf(it)) }
    }

    /**
     * The Interval a FHIR Range or Period gives, read as the CQL type [cqlType] when one is given.
     *
     * @throws IllegalArgumentException if [value] is not a Range or Period
     */
    protected abstract fun toCqlInterval(value: ICompositeType, cqlType: kotlin.String?): Interval

    /**
     * The Interval a FHIR Range gives. Its CQL type says whether the bounds are Integers, Longs or
     * Decimals; without one they are Quantities. A bound that is absent, or has no value, is an
     * open null boundary, and a bound at the minimum or maximum value of the point type is a closed
     * null boundary.
     *
     * @param cqlType the CQL type of the Range, such as Interval<System.Integer>, if known
     * @param low the Range's low Quantity, or null when the Range has none
     * @param high the Range's high Quantity, or null when the Range has none
     * @param valueOf the value element of a Range Quantity
     */
    protected fun toCqlRangeInterval(
        cqlType: kotlin.String?,
        low: ICompositeType?,
        high: ICompositeType?,
        valueOf: (ICompositeType) -> IPrimitiveType<BigDecimal>?,
    ): Interval {
        val (pointType, toPoint) =
            when (cqlType) {
                "Interval<System.Integer>" ->
                    integerTypeName to
                        { q: ICompositeType ->
                            valueOf(q)!!.value.intValueExact().toCqlInteger()
                        }
                "Interval<System.Long>" ->
                    longTypeName to
                        { q: ICompositeType ->
                            valueOf(q)!!.value.longValueExact().toCqlLong()
                        }
                "Interval<System.Decimal>" ->
                    decimalTypeName to { q: ICompositeType -> valueOf(q)!!.value.toCqlDecimal() }
                else -> quantityTypeName to { q: ICompositeType -> toCqlQuantity(q)!! }
            }
        val lowPoint = low?.takeIf { valueOf(it)?.value != null }?.let(toPoint)
        val highPoint = high?.takeIf { valueOf(it)?.value != null }?.let(toPoint)
        val (lowValue, lowClosed) = IntervalBoundaries.toCqlLowBoundary(lowPoint)
        val (highValue, highClosed) = IntervalBoundaries.toCqlHighBoundary(highPoint, false)
        return Interval(lowValue, lowClosed, highValue, highClosed, pointType)
    }

    /**
     * The FHIR dateTime text for a Time boundary of a Period. Using CQL with FHIR writes it on the
     * minimum date, 0001-01-01, and its example writes it in UTC. At hour or minute precision, the
     * time is zero-filled to seconds (see [toTimePrecisionCode]).
     */
    protected fun toPeriodTimeText(value: Time): kotlin.String {
        return "${MIN_DATE_TEXT}T${toFhirTimeString(value)}Z"
    }

    /**
     * The Interval a FHIR Period gives. Its CQL type says whether the boundaries are Dates,
     * DateTimes or Times; without one each boundary's precision decides between Date and DateTime.
     *
     * An absent start, or one with no value, is an open null boundary. An absent end is a closed
     * null boundary (the period is ongoing), and an end element with no value, such as one with
     * only a data-absent-reason, is an open null boundary. A boundary at the minimum or maximum
     * value of the point type is a closed null boundary.
     *
     * @param cqlType the CQL type of the Period, such as Interval<System.Date>, if known
     * @param start the Period's start element, or null when it has none
     * @param end the Period's end element, or null when it has none
     */
    protected fun toCqlPeriodInterval(
        cqlType: kotlin.String?,
        start: IPrimitiveType<java.util.Date>?,
        end: IPrimitiveType<java.util.Date>?,
    ): Interval {
        val startPoint = start?.takeIf { it.value != null }?.let { toCqlPeriodPoint(cqlType, it) }
        val endPoint = end?.takeIf { it.value != null }?.let { toCqlPeriodPoint(cqlType, it) }
        val (lowValue, lowClosed) = IntervalBoundaries.toCqlLowBoundary(startPoint)
        val (highValue, highClosed) = IntervalBoundaries.toCqlHighBoundary(endPoint, end == null)
        val pointType =
            when (cqlType) {
                "Interval<System.Date>" -> dateTypeName
                "Interval<System.Time>" -> timeTypeName
                else -> dateTimeTypeName
            }
        return Interval(lowValue, lowClosed, highValue, highClosed, pointType)
    }

    private fun toCqlPeriodPoint(
        cqlType: kotlin.String?,
        boundary: IPrimitiveType<java.util.Date>,
    ): Value? {
        return when (cqlType) {
            "Interval<System.DateTime>" -> toCqlDateTime(boundary)
            "Interval<System.Time>" -> toCqlPeriodTime(boundary)
            else -> toCqlTemporal(boundary)
        }
    }

    /**
     * The Time a Period boundary written by [toPeriodTimeText] gives: the time of a dateTime on
     * 0001-01-01, at the precision of its time-precision extension, if any. Its offset is ignored,
     * since a Time has none.
     */
    private fun toCqlPeriodTime(boundary: IPrimitiveType<java.util.Date>): Time {
        val text = boundary.valueAsString
        require(text.startsWith("${MIN_DATE_TEXT}T")) {
            "A Time boundary of a FHIR Period must be a dateTime on $MIN_DATE_TEXT, not $text"
        }
        val time = text.substringAfter('T').replace(OFFSET_SUFFIX, "")
        return withTimePrecision(Time(time), boundary)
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

    /**
     * The Tuple a parameter or part gives, as [toFhirTuple] writes it.
     *
     * @throws NotImplementedException for any other FHIR value
     */
    override fun toCqlTuple(value: IBase?): Tuple? {
        if (value == null) {
            return null
        }

        if (!isParameter(value)) {
            throw NotImplementedException("toCqlTuple can only read a parameter or part")
        }
        return parameterReader.read(value, cqlTypeOf(value)) as? Tuple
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

    /** The value of the cqf-cqlType extension on a FHIR element, or null when it has none. */
    internal fun cqlTypeOf(value: IBase): kotlin.String? {
        return extensionValue(value, CQL_TYPE_EXT_URL)
    }

    /**
     * The value of an extension on a FHIR element, as a string, or null when the element has no
     * such extension.
     */
    internal fun extensionValue(value: IBase, url: kotlin.String): kotlin.String? {
        return (value as? IBaseHasExtensions)
            ?.extension
            ?.firstOrNull { it.url == url }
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

    /** True for a DateTime precision that has a time: hour or finer. */
    protected fun hasTime(precision: Precision): kotlin.Boolean {
        return precision.toDateTimeIndex() > Precision.DAY.toDateTimeIndex()
    }

    /**
     * The FHIR dateTime text for a DateTime with a time (see [hasTime]), with the DateTime's
     * offset: to milliseconds at millisecond precision, and otherwise to seconds, zero-filled at
     * hour or minute precision (see [toTimePrecisionCode]).
     */
    protected fun toFhirDateTimeText(value: DateTime): kotlin.String {
        require(hasTime(value.precision)) { "$value has no time" }
        val pattern =
            if (value.precision == Precision.MILLISECOND) "uuuu-MM-dd'T'HH:mm:ss.SSSXXX"
            else "uuuu-MM-dd'T'HH:mm:ssXXX"
        return zeroFilled(value).dateTime.format(DateTimeFormatter.ofPattern(pattern))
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

    private companion object {
        /** The minimum date, which a Time boundary of a FHIR Period is written on. */
        const val MIN_DATE_TEXT = "0001-01-01"

        /** The offset at the end of a FHIR dateTime: Z, or +hh:mm or -hh:mm. */
        val OFFSET_SUFFIX = Regex("(Z|[+-]\\d{2}:\\d{2})$")
    }
}
