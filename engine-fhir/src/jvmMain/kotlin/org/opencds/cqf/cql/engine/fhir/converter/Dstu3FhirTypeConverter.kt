package org.opencds.cqf.cql.engine.fhir.converter

import ca.uhn.fhir.model.api.TemporalPrecisionEnum
import java.math.BigDecimal
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.stream.Collectors
import org.apache.commons.lang3.NotImplementedException
import org.hl7.fhir.dstu3.model.BaseDateTimeType
import org.hl7.fhir.dstu3.model.BooleanType
import org.hl7.fhir.dstu3.model.CodeType
import org.hl7.fhir.dstu3.model.CodeableConcept
import org.hl7.fhir.dstu3.model.Coding
import org.hl7.fhir.dstu3.model.DateTimeType
import org.hl7.fhir.dstu3.model.DateType
import org.hl7.fhir.dstu3.model.DecimalType
import org.hl7.fhir.dstu3.model.IdType
import org.hl7.fhir.dstu3.model.IntegerType
import org.hl7.fhir.dstu3.model.OperationOutcome
import org.hl7.fhir.dstu3.model.Parameters
import org.hl7.fhir.dstu3.model.Period
import org.hl7.fhir.dstu3.model.Range
import org.hl7.fhir.dstu3.model.Resource
import org.hl7.fhir.dstu3.model.SimpleQuantity
import org.hl7.fhir.dstu3.model.StringType
import org.hl7.fhir.dstu3.model.TimeType
import org.hl7.fhir.dstu3.model.Type
import org.hl7.fhir.instance.model.api.IBase
import org.hl7.fhir.instance.model.api.IBaseCoding
import org.hl7.fhir.instance.model.api.IBaseDatatype
import org.hl7.fhir.instance.model.api.IBaseOperationOutcome
import org.hl7.fhir.instance.model.api.ICompositeType
import org.hl7.fhir.instance.model.api.IIdType
import org.hl7.fhir.instance.model.api.IPrimitiveType
import org.opencds.cqf.cql.engine.elm.executing.ToStringEvaluator
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.CQL_TEXT_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.CQL_TYPE_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.DATA_ABSENT_REASON_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.DATA_ABSENT_REASON_UNKNOWN_CODE
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.EMPTY_LIST_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.EMPTY_TUPLE_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.NATIVE_STACK_TRACE_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.QUANTITY_PRECISION_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.TIME_PRECISION_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.IntervalBoundaries.isUnknownPeriodEnd
import org.opencds.cqf.cql.engine.fhir.converter.IntervalBoundaries.toPeriodCqlType
import org.opencds.cqf.cql.engine.fhir.converter.IntervalBoundaries.toPeriodEnd
import org.opencds.cqf.cql.engine.fhir.converter.RangeBounds.RangeBound
import org.opencds.cqf.cql.engine.fhir.converter.RangeBounds.toRangeBounds
import org.opencds.cqf.cql.engine.fhir.converter.RangeBounds.toRangeCqlType
import org.opencds.cqf.cql.engine.runtime.BaseTemporal
import org.opencds.cqf.cql.engine.runtime.Boolean
import org.opencds.cqf.cql.engine.runtime.Code
import org.opencds.cqf.cql.engine.runtime.Concept
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.Integer
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.List
import org.opencds.cqf.cql.engine.runtime.Long
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.Ratio
import org.opencds.cqf.cql.engine.runtime.String
import org.opencds.cqf.cql.engine.runtime.Time
import org.opencds.cqf.cql.engine.runtime.Tuple
import org.opencds.cqf.cql.engine.runtime.Value

internal class Dstu3FhirTypeConverter : BaseFhirTypeConverter() {
    override fun toFhirId(value: String?): IIdType? {
        if (value == null) {
            return null
        }

        return IdType(value.value)
    }

    override fun toFhirBoolean(value: Boolean?): BooleanType? {
        if (value == null) {
            return null
        }

        return BooleanType(value.value)
    }

    override fun toFhirInteger(value: Integer?): IPrimitiveType<Int>? {
        if (value == null) {
            return null
        }

        return IntegerType(value.value)
    }

    override fun toFhirInteger64(value: Long?): IPrimitiveType<kotlin.Long> {
        throw IllegalArgumentException("FHIR DSTU3 does not support Long/Integer64 values")
    }

    override fun toFhirDecimal(value: Decimal?): IPrimitiveType<BigDecimal>? {
        if (value == null) {
            return null
        }

        return DecimalType(value.value)
    }

    override fun toFhirDate(
        value: org.opencds.cqf.cql.engine.runtime.Date?
    ): IPrimitiveType<Date>? {
        if (value == null) {
            return null
        }

        return DateType(value.toStringInner())
    }

    override fun toFhirDateTime(value: DateTime?): IPrimitiveType<Date>? {
        if (value == null) {
            return null
        }

        val result =
            DateTimeType(zeroFilled(value).dateTime.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
        result.precision = toFhirPrecision(value.precision)
        toTimePrecisionCode(value.precision)?.let {
            result.addExtension(TIME_PRECISION_EXT_URL, CodeType(it))
        }
        return result
    }

    override fun toFhirTime(value: Time?): IPrimitiveType<kotlin.String>? {
        if (value == null) {
            return null
        }

        val result = TimeType(toFhirTimeString(value))
        toTimePrecisionCode(value.precision)?.let {
            result.addExtension(TIME_PRECISION_EXT_URL, CodeType(it))
        }
        return result
    }

    override fun toFhirString(value: String?): IPrimitiveType<kotlin.String>? {
        if (value == null) {
            return null
        }

        return StringType(value.value)
    }

    override fun toFhirQuantity(value: Quantity?): ICompositeType? {
        if (value == null) {
            return null
        }

        val unit = value.unit
        val system =
            if (isCqlCalendarUnit(unit)) "http://hl7.org/fhirpath/CodeSystem/calendar-units"
            else "http://unitsofmeasure.org"
        val ucumUnit = toUcumUnit(unit)

        return org.hl7.fhir.dstu3.model
            .Quantity()
            .setSystem(system)
            .setCode(ucumUnit)
            .setValue(value.value)
            .setUnit(unit)
    }

    override fun toFhirRatio(value: Ratio?): ICompositeType? {
        if (value == null) {
            return null
        }

        return org.hl7.fhir.dstu3.model
            .Ratio()
            .setNumerator(toFhirQuantity(value.numerator) as org.hl7.fhir.dstu3.model.Quantity?)
            .setDenominator(toFhirQuantity(value.denominator) as org.hl7.fhir.dstu3.model.Quantity?)
    }

    override fun toFhirCoding(value: Code?): IBaseCoding? {
        if (value == null) {
            return null
        }

        val coding = Coding()
        coding.setSystem(value.system)
        coding.setCode(value.code)
        coding.setDisplay(value.display)
        coding.setVersion(value.version)
        return coding
    }

    override fun toFhirCodeableConcept(value: Concept?): ICompositeType? {
        if (value == null) {
            return null
        }

        val codeableConcept = CodeableConcept()
        codeableConcept.setText(value.display)
        if (value.codes != null) {
            for (c in value.codes) {
                codeableConcept.addCoding(toFhirCoding(c) as Coding?)
            }
        }

        return codeableConcept
    }

    override fun toFhirPeriod(value: Interval?): ICompositeType? {
        if (value == null) {
            return null
        }

        // cqf-cqlType says whether the boundaries are Dates, DateTimes or Times, since a date-only
        // boundary could be a Date or a DateTime, and a Time is written as a dateTime
        val period = Period()
        period.addExtension().setUrl(CQL_TYPE_EXT_URL).setValue(StringType(toPeriodCqlType(value)))
        value.start?.let { period.startElement = toFhirPeriodBoundary(it) }
        if (isUnknownPeriodEnd(value)) {
            period.endElement = DateTimeType()
            period.endElement
                .addExtension()
                .setUrl(DATA_ABSENT_REASON_EXT_URL)
                .setValue(CodeType(DATA_ABSENT_REASON_UNKNOWN_CODE))
        } else {
            toPeriodEnd(value)?.let { period.endElement = toFhirPeriodBoundary(it) }
        }
        return period
    }

    private fun toFhirPeriodBoundary(point: Value): DateTimeType {
        return when (point) {
            is DateTime -> toFhirDateTime(point) as DateTimeType
            // A FHIR dateTime can hold a date alone, so keep the Date's own precision rather than
            // building a DateTime at midnight in the server's time zone
            is org.opencds.cqf.cql.engine.runtime.Date -> DateTimeType(point.toStringInner())
            is Time -> {
                val result = DateTimeType(toPeriodTimeText(point))
                toTimePrecisionCode(point.precision)?.let {
                    result.addExtension().setUrl(TIME_PRECISION_EXT_URL).setValue(CodeType(it))
                }
                result
            }
            else -> throw IllegalArgumentException("can't write ${point.typeAsString} in a Period")
        }
    }

    // An Interval of Integer, Long or Decimal is a Range of unitless quantities, with cqf-cqlType
    // giving the interval type, and quantity-precision on each Decimal bound. An Interval of
    // Quantity is a Range of Quantities.
    override fun toFhirRange(value: Interval?): ICompositeType? {
        if (value == null) {
            return null
        }

        val (low, high) = toRangeBounds(value)
        val range = Range()
        toRangeCqlType(value)?.let {
            range.addExtension().setUrl(CQL_TYPE_EXT_URL).setValue(StringType(it))
        }
        if (low != null) {
            range.setLow(toFhirRangeQuantity(low))
        }
        if (high != null) {
            range.setHigh(toFhirRangeQuantity(high))
        }
        return range
    }

    private fun toFhirRangeQuantity(bound: RangeBound): SimpleQuantity {
        if (bound.isQuantity) {
            return (toFhirQuantity(Quantity().withValue(bound.value).withUnit(bound.unit))
                    as org.hl7.fhir.dstu3.model.Quantity)
                .let { q -> q.castToSimpleQuantity(q) }
        }
        val quantity = SimpleQuantity().also { it.setValue(bound.value) }
        if (bound.precision != null) {
            quantity.valueElement
                .addExtension()
                .setUrl(QUANTITY_PRECISION_EXT_URL)
                .setValue(IntegerType(bound.precision))
        }
        return quantity
    }

    private fun addElementToParameter(
        param: Parameters.ParametersParameterComponent,
        key: kotlin.String?,
        value: Value?,
    ) {
        if (value == null) {
            // Null value, add a single empty value with an extension indicating the reason
            val dataAbsentValue: BooleanType =
                emptyBooleanWithExtension(
                    DATA_ABSENT_REASON_EXT_URL,
                    CodeType(DATA_ABSENT_REASON_UNKNOWN_CODE),
                )
            addPartWithNameAndValue(param, key, dataAbsentValue)
            return
        }

        if (value !is List) {
            // Single, non-null value
            addPartWithNameAndValue(param, key, toFhirType(value)!!)
            return
        }

        val iterable = value

        if (!iterable.iterator().hasNext()) {
            // Empty list
            val emptyListValue: BooleanType =
                emptyBooleanWithExtension(EMPTY_LIST_EXT_URL, BooleanType(true))
            addPartWithNameAndValue(param, key, emptyListValue)
        } else {
            // Non-empty list, one part per value
            val fhirTypes = this.toFhirTypes(iterable)
            for (fhirType in fhirTypes) {
                addPartWithNameAndValue(param, key, fhirType!!)
            }
        }
    }

    override fun toFhirTuple(value: Tuple?): IBase? {
        if (value == null) {
            return null
        }

        val parameters = Parameters()
        val param = parameters.addParameter()

        if (value.elements.isEmpty()) {
            param.setValue(emptyBooleanWithExtension(EMPTY_TUPLE_EXT_URL, BooleanType(true)))
        }

        for (key in value.elements.keys) {
            addElementToParameter(param, key, value.elements[key])
        }

        return param
    }

    override fun toCqlQuantity(value: ICompositeType?): Quantity? {
        if (value == null) {
            return null
        }

        require(value.fhirType() == "Quantity") { "value is not a FHIR Quantity" }

        val quantity = value as org.hl7.fhir.dstu3.model.Quantity
        require(!quantity.hasComparator()) {
            "Cannot convert a FHIR Quantity with a comparator to a CQL quantity"
        }
        return Quantity()
            .withUnit(toCqlCalendarUnit(quantity.getUnit()))
            .withValue(quantity.getValue())
    }

    override fun toCqlRatio(value: ICompositeType?): Ratio? {
        if (value == null) {
            return null
        }

        require(value.fhirType() == "Ratio") { "value is not a FHIR Ratio" }

        val ratio = value as org.hl7.fhir.dstu3.model.Ratio

        return Ratio()
            .withNumerator(toCqlQuantity(ratio.numerator))
            .withDenominator(toCqlQuantity(ratio.denominator))
    }

    override fun toCqlAny(value: IBase?): Any? {
        if (value == null) {
            return null
        }

        throw NotImplementedException("Unable to convert to System.Any type")
    }

    override fun toCqlCode(value: IBaseCoding?): Code? {
        if (value == null) {
            return null
        }

        val coding = value as Coding

        return Code()
            .withSystem(coding.getSystem())
            .withCode(coding.getCode())
            .withVersion(coding.getVersion())
            .withDisplay(coding.getDisplay())
    }

    override fun toCqlConcept(value: ICompositeType?): Concept? {
        if (value == null) {
            return null
        }

        require(value.fhirType() == "CodeableConcept") { "value is not a FHIR CodeableConcept" }

        val codeableConcept = value as CodeableConcept

        return Concept()
            .withDisplay(codeableConcept.getText())
            .withCodes(
                codeableConcept
                    .getCoding()
                    .stream()
                    .map<Code?> { x: Coding? -> toCqlCode(x) }
                    .collect(Collectors.toList())
            )
    }

    override fun toCqlInterval(value: ICompositeType?): Interval? {
        if (value == null) {
            return null
        }

        return when (value) {
            is Range ->
                toCqlRangeInterval(
                    value,
                    if (value.hasLow()) value.low else null,
                    if (value.hasHigh()) value.high else null,
                ) {
                    (it as org.hl7.fhir.dstu3.model.Quantity).valueElement
                }
            is Period ->
                toCqlPeriodInterval(
                    value,
                    if (value.hasStartElement()) value.startElement else null,
                    if (value.hasEndElement()) value.endElement else null,
                )
            else -> throw IllegalArgumentException("value is not a FHIR Range or Period")
        }
    }

    override fun toCqlDate(value: IPrimitiveType<Date>?): org.opencds.cqf.cql.engine.runtime.Date? {
        if (value == null) {
            return null
        }

        require(!(value.fhirType() != "date" || value.fhirType() == "dateTime")) {
            "value is not a FHIR Date or DateTime"
        }

        val baseDateTime = value as BaseDateTimeType
        when (baseDateTime.precision) {
            TemporalPrecisionEnum.YEAR,
            TemporalPrecisionEnum.DAY,
            TemporalPrecisionEnum.MONTH ->
                return toDate(baseDateTime.valueAsCalendar, baseDateTime.precision.calendarConstant)

            TemporalPrecisionEnum.SECOND,
            TemporalPrecisionEnum.MILLI,
            TemporalPrecisionEnum.MINUTE ->
                throw IllegalArgumentException("value has a precision higher than a CQL Date")

            else -> throw IllegalArgumentException("value has a precision higher than a CQL Date")
        }
    }

    override fun toCqlDateTime(value: IPrimitiveType<Date>?): DateTime? {
        if (value == null) {
            return null
        }

        if (value.fhirType() == "instant" || value.fhirType() == "dateTime") {
            val baseDateTime = value as BaseDateTimeType
            return withTimePrecision(
                toDateTime(baseDateTime.valueAsCalendar, baseDateTime.precision.calendarConstant),
                baseDateTime,
            )
        } else {
            throw IllegalArgumentException("value is not a FHIR Instant or DateTime")
        }
    }

    override fun toCqlTemporal(value: IPrimitiveType<Date>?): BaseTemporal? {
        if (value == null) {
            return null
        }

        if (
            value.fhirType() == "instant" ||
                value.fhirType() == "dateTime" ||
                value.fhirType() == "date"
        ) {
            val baseDateTime = value as BaseDateTimeType
            when (baseDateTime.precision) {
                TemporalPrecisionEnum.YEAR,
                TemporalPrecisionEnum.DAY,
                TemporalPrecisionEnum.MONTH ->
                    return toDate(
                        baseDateTime.valueAsCalendar,
                        baseDateTime.precision.calendarConstant,
                    )

                TemporalPrecisionEnum.SECOND,
                TemporalPrecisionEnum.MILLI,
                TemporalPrecisionEnum.MINUTE ->
                    return withTimePrecision(
                        toDateTime(
                            baseDateTime.valueAsCalendar,
                            baseDateTime.precision.calendarConstant,
                        ),
                        baseDateTime,
                    )

                else ->
                    return withTimePrecision(
                        toDateTime(
                            baseDateTime.valueAsCalendar,
                            baseDateTime.precision.calendarConstant,
                        ),
                        baseDateTime,
                    )
            }
        } else {
            throw IllegalArgumentException("value is not a FHIR Instant or DateTime")
        }
    }

    override fun toFhirOperationOutcome(exception: Exception?): IBaseOperationOutcome? {
        if (exception == null) {
            return null
        }

        val outcome = OperationOutcome()
        outcome
            .addIssue()
            .setSeverity(OperationOutcome.IssueSeverity.ERROR)
            .setCode(OperationOutcome.IssueType.EXCEPTION)
            .setDiagnostics(exception.message)
            .addExtension(NATIVE_STACK_TRACE_EXT_URL, StringType(getStackTraceAsString(exception)))

        return outcome
    }

    override fun toCqlText(value: Value?): IBaseDatatype? {
        if (value == null) {
            return null
        }

        val s = ToStringEvaluator.toString(value)?.value
        val text = StringType(s)
        text.addExtension(CQL_TEXT_EXT_URL, BooleanType(true))
        return text
    }

    companion object {
        private fun emptyBooleanWithExtension(url: kotlin.String?, value: Type?): BooleanType {
            val result = BooleanType(null as kotlin.String?)
            result.addExtension().setUrl(url).setValue(value)
            return result
        }

        private fun addPartWithNameAndValue(
            param: Parameters.ParametersParameterComponent,
            key: kotlin.String?,
            value: Any,
        ) {
            if (value is Parameters.ParametersParameterComponent) {
                value.setName(key)
                param.addPart(value)
            } else {
                val part = param.addPart().setName(key)
                when (value) {
                    is Resource -> {
                        part.setResource(value)
                    }

                    is Type -> {
                        part.setValue(value)
                    }

                    else -> {
                        throw IllegalArgumentException(
                            "Unsupported FHIR type: " + value.javaClass.getName()
                        )
                    }
                }
            }
        }
    }
}
