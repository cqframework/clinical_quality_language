package org.opencds.cqf.cql.engine.fhir.converter

import ca.uhn.fhir.context.FhirContext
import ca.uhn.fhir.model.api.TemporalPrecisionEnum
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.stream.Collectors
import kotlin.test.assertIs
import org.apache.commons.lang3.NotImplementedException
import org.hamcrest.MatcherAssert
import org.hamcrest.Matchers
import org.hl7.fhir.instance.model.api.IBase
import org.hl7.fhir.instance.model.api.IBaseOperationOutcome
import org.hl7.fhir.instance.model.api.IPrimitiveType
import org.hl7.fhir.r4.model.Attachment
import org.hl7.fhir.r4.model.Base
import org.hl7.fhir.r4.model.BooleanType
import org.hl7.fhir.r4.model.CodeType
import org.hl7.fhir.r4.model.CodeableConcept
import org.hl7.fhir.r4.model.Coding
import org.hl7.fhir.r4.model.DateTimeType
import org.hl7.fhir.r4.model.DateType
import org.hl7.fhir.r4.model.DecimalType
import org.hl7.fhir.r4.model.Element
import org.hl7.fhir.r4.model.Extension
import org.hl7.fhir.r4.model.IdType
import org.hl7.fhir.r4.model.InstantType
import org.hl7.fhir.r4.model.IntegerType
import org.hl7.fhir.r4.model.OperationOutcome
import org.hl7.fhir.r4.model.Parameters
import org.hl7.fhir.r4.model.Patient
import org.hl7.fhir.r4.model.Period
import org.hl7.fhir.r4.model.Quantity
import org.hl7.fhir.r4.model.Range
import org.hl7.fhir.r4.model.Ratio
import org.hl7.fhir.r4.model.SimpleQuantity
import org.hl7.fhir.r4.model.StringType
import org.hl7.fhir.r4.model.TimeType
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.opencds.cqf.cql.engine.elm.executing.EqualEvaluator.equal
import org.opencds.cqf.cql.engine.exception.InvalidInterval
import org.opencds.cqf.cql.engine.fhir.converter.ConverterTestUtils.YYYY_MM_DD
import org.opencds.cqf.cql.engine.runtime.Code
import org.opencds.cqf.cql.engine.runtime.Concept
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.Integer
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.List
import org.opencds.cqf.cql.engine.runtime.Precision
import org.opencds.cqf.cql.engine.runtime.Time
import org.opencds.cqf.cql.engine.runtime.Tuple
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.toCqlBoolean
import org.opencds.cqf.cql.engine.runtime.toCqlDecimal
import org.opencds.cqf.cql.engine.runtime.toCqlInteger
import org.opencds.cqf.cql.engine.runtime.toCqlList
import org.opencds.cqf.cql.engine.runtime.toCqlLong
import org.opencds.cqf.cql.engine.runtime.toCqlString

internal class R4TypeConverterTests {
    private fun compareIterables(left: Iterable<Any?>, right: Iterable<Any?>): Boolean {
        val leftIterator = left.iterator()
        val rightIterator = right.iterator()

        while (leftIterator.hasNext() && rightIterator.hasNext()) {
            val currentL = leftIterator.next()
            val currentR = rightIterator.next()

            val result = compareObjects(currentL, currentR)
            if (!result) {
                return false
            }
        }

        return !leftIterator.hasNext() && !rightIterator.hasNext()
    }

    private fun compareObjects(left: Any?, right: Any?): Boolean {
        if ((left == null) xor (right == null)) {
            return false
        }

        if (left == null && right == null) {
            return true
        }

        if (left!!.javaClass != right!!.javaClass) {
            return false
        }

        if (left is Iterable<*>) {
            return compareIterables(left, right as Iterable<Any?>)
        }

        if (left is Value) {
            return left == right as Value
        }

        if (left is Base) {
            return left.equalsDeep(right as Base)
        }

        return left == right
    }

    // CQL-to-FHIR
    @Test
    fun isFhirType() {
        Assertions.assertTrue(typeConverter.isFhirType(Patient()))
        Assertions.assertTrue(typeConverter.isFhirType(IdType()))
        Assertions.assertTrue(typeConverter.isFhirType(Quantity()))
        Assertions.assertTrue(typeConverter.isFhirType(Ratio()))
        Assertions.assertTrue(typeConverter.isFhirType(BooleanType()))
        Assertions.assertTrue(typeConverter.isFhirType(IntegerType()))
        Assertions.assertTrue(typeConverter.isFhirType(DecimalType()))
        Assertions.assertTrue(typeConverter.isFhirType(DateType()))
        Assertions.assertTrue(typeConverter.isFhirType(InstantType()))
        Assertions.assertTrue(typeConverter.isFhirType(DateTimeType()))
        Assertions.assertTrue(typeConverter.isFhirType(TimeType()))
        Assertions.assertTrue(typeConverter.isFhirType(StringType()))
        Assertions.assertTrue(typeConverter.isFhirType(Coding()))
        Assertions.assertTrue(typeConverter.isFhirType(CodeableConcept()))
        Assertions.assertTrue(typeConverter.isFhirType(Period()))
        Assertions.assertTrue(typeConverter.isFhirType(Range()))

        Assertions.assertFalse(typeConverter.isFhirType(5))
        Assertions.assertFalse(typeConverter.isFhirType(BigDecimal(0)))
        Assertions.assertFalse(typeConverter.isFhirType(Code()))
    }

    @Test
    fun iterableIsFhirType() {
        val value = ArrayList<Any?>()
        Assertions.assertThrows(IllegalArgumentException::class.java) {
            typeConverter.isFhirType(value)
        }
    }

    @Test
    fun toFhirType() {
        var actual: IBase? = typeConverter.toFhirType(Code())
        MatcherAssert.assertThat<IBase?>(actual, Matchers.instanceOf<IBase?>(Coding::class.java))

        actual = typeConverter.toFhirType(5.toCqlInteger())
        MatcherAssert.assertThat(actual, Matchers.instanceOf(IntegerType::class.java))

        actual = typeConverter.toFhirType(null)
        Assertions.assertNull(actual)
    }

    @Test
    fun toFhirTypeIterable() {
        val value = List(emptyList())
        Assertions.assertThrows(IllegalArgumentException::class.java) {
            typeConverter.toFhirType(value)
        }
    }

    @Test
    fun toFhirTypes() {
        val innerExpected: MutableList<Any?> = ArrayList<Any?>()
        innerExpected.add(StringType("123"))
        innerExpected.add(null)
        val expected: MutableList<Any?> = ArrayList<Any?>()
        expected.add(innerExpected)
        expected.add(null)
        expected.add(IntegerType(5))

        val test =
            listOf(listOf("123".toCqlString(), null).toCqlList(), null, 5.toCqlInteger())
                .toCqlList()

        val actual = typeConverter.toFhirTypes(test)

        Assertions.assertTrue(compareIterables(expected, actual))
    }

    @Test
    fun stringToFhirId() {
        val expected = IdType("123")
        var actual = typeConverter.toFhirId("123".toCqlString())
        Assertions.assertEquals(expected.value, actual!!.value)

        actual = typeConverter.toFhirId(null)
        Assertions.assertNull(actual)
    }

    @Test
    fun emptyStringToFhirString() {
        val actual = typeConverter.toFhirString("".toCqlString()) as StringType
        Assertions.assertNull(actual.getValue())
        val extension = actual.getExtensionByUrl(FhirTypeConverter.EMPTY_STRING_EXT_URL)
        Assertions.assertNotNull(extension)
        Assertions.assertTrue((extension.value as BooleanType).booleanValue())
    }

    @Test
    fun emptyStringSerializesWithEmptyStringExtension() {
        val parameters = Parameters()
        parameters
            .addParameter()
            .setName("return")
            .setValue(typeConverter.toFhirString("".toCqlString()) as StringType)
        val json = FhirContext.forR4Cached().newJsonParser().encodeResourceToString(parameters)
        Assertions.assertEquals(
            "{\"resourceType\":\"Parameters\",\"parameter\":[{\"name\":\"return\"," +
                "\"_valueString\":{\"extension\":[{\"url\":\"" +
                FhirTypeConverter.EMPTY_STRING_EXT_URL +
                "\",\"valueBoolean\":true}]}}]}",
            json,
        )
    }

    @Test
    fun primitiveCqlTypeToFhirType() {
        val expectedBoolean = BooleanType(false)
        var actualBoolean = typeConverter.toFhirBoolean(false.toCqlBoolean())
        Assertions.assertEquals(expectedBoolean.getValue(), actualBoolean!!.getValue())

        actualBoolean = typeConverter.toFhirBoolean(null)
        Assertions.assertNull(actualBoolean)

        val expectedInteger = IntegerType(5)
        var actualInteger = typeConverter.toFhirInteger(5.toCqlInteger())
        Assertions.assertEquals(expectedInteger.getValue(), actualInteger!!.getValue())

        actualInteger = typeConverter.toFhirInteger(null)
        Assertions.assertNull(actualInteger)

        val expectedString = StringType("5")
        var actualString = typeConverter.toFhirString("5".toCqlString())
        Assertions.assertEquals(expectedString.getValue(), actualString!!.getValue())

        actualString = typeConverter.toFhirString(null)
        Assertions.assertNull(actualString)

        val expectedDecimal = DecimalType(BigDecimal("2.0"))
        var actualDecimal = typeConverter.toFhirDecimal(BigDecimal("2.0").toCqlDecimal())
        Assertions.assertEquals(expectedDecimal.getValue(), actualDecimal!!.getValue())

        actualDecimal = typeConverter.toFhirDecimal(null)
        Assertions.assertNull(actualDecimal)
    }

    @Test
    fun dateToFhirDate() {
        var expectedDate: IPrimitiveType<Date> = DateType("2019-02-03")
        var actualDate: IPrimitiveType<Date>? =
            typeConverter.toFhirDate(org.opencds.cqf.cql.engine.runtime.Date("2019-02-03"))
        Assertions.assertEquals(expectedDate.getValue(), actualDate!!.getValue())

        expectedDate = DateType("2019")
        actualDate = typeConverter.toFhirDate(org.opencds.cqf.cql.engine.runtime.Date("2019"))
        Assertions.assertEquals(expectedDate.value, actualDate!!.getValue())
    }

    @ParameterizedTest
    @MethodSource("nowsAndEvaluationTimes")
    fun dateTimeToFhirDateTime(now: LocalDateTime, evaluationTime: LocalDateTime) {
        val zonedDateTime = ZonedDateTime.of(now, ZoneId.systemDefault())
        val defaultOffset = zonedDateTime.offset

        val evalTimeWithOffset =
            DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(evaluationTime.atOffset(defaultOffset))
        val evalDate = DateTimeFormatter.ISO_DATE.format(evaluationTime)

        var expectedDate = DateTimeType(evalTimeWithOffset)
        var actualDate: IPrimitiveType<Date>? =
            typeConverter.toFhirDateTime(DateTime(evalDate, defaultOffset))
        Assertions.assertEquals(expectedDate.value, actualDate!!.getValue())

        expectedDate = DateTimeType(evalTimeWithOffset)
        actualDate = typeConverter.toFhirDateTime(DateTime("" + evaluationTime.year, defaultOffset))
        expectedDate.precision = TemporalPrecisionEnum.YEAR
        Assertions.assertEquals(expectedDate.value, actualDate!!.getValue())
        Assertions.assertEquals(expectedDate.valueAsString, actualDate.valueAsString)
    }

    @Test
    fun dateTimeToFhirDateTimeTimezones() {
        var expectedDate = DateTimeType("2019-10-10T01:00:00-06:00")
        expectedDate.timeZone = TimeZone.getTimeZone("MST")
        var actualDate: IPrimitiveType<Date>? =
            typeConverter.toFhirDateTime(DateTime("2019-10-10T00:00:00", ZoneOffset.ofHours(-7)))
        Assertions.assertEquals(expectedDate.valueAsString, actualDate!!.valueAsString)

        expectedDate = DateTimeType("2019-10-10T19:35:53.000Z")
        expectedDate.precision = TemporalPrecisionEnum.MILLI
        actualDate =
            typeConverter.toFhirDateTime(
                DateTime("2019-10-10T19:35:53", ZoneOffset.UTC).withPrecision(Precision.MILLISECOND)
            )
        Assertions.assertEquals(expectedDate.valueAsString, actualDate!!.valueAsString)
    }

    @Test
    fun hourAndMinutePrecisionDateTimesToFhirDateTimeWithTimePrecision() {
        val offset = ZoneOffset.ofHours(-6)

        var actual = typeConverter.toFhirDateTime(DateTime("2003-10-29T20", offset)) as DateTimeType
        Assertions.assertEquals("2003-10-29T20:00:00-06:00", actual.valueAsString)
        assertTimePrecision("h", actual)

        actual = typeConverter.toFhirDateTime(DateTime("2003-10-29T20:50", offset)) as DateTimeType
        Assertions.assertEquals("2003-10-29T20:50:00-06:00", actual.valueAsString)
        assertTimePrecision("min", actual)

        // The components below the precision are zero-filled even when the value has them
        actual =
            typeConverter.toFhirDateTime(
                DateTime("2003-10-29T20:50:33.123", offset).withPrecision(Precision.HOUR)
            ) as DateTimeType
        Assertions.assertEquals("2003-10-29T20:00:00-06:00", actual.valueAsString)
        assertTimePrecision("h", actual)

        actual =
            typeConverter.toFhirDateTime(DateTime("2015-02-04T14:30", ZoneOffset.UTC))
                as DateTimeType
        Assertions.assertEquals("2015-02-04T14:30:00Z", actual.valueAsString)
        assertTimePrecision("min", actual)

        // A second-precision DateTime is already a valid FHIR dateTime
        actual =
            typeConverter.toFhirDateTime(DateTime("2003-10-29T20:50:33", offset)) as DateTimeType
        Assertions.assertEquals("2003-10-29T20:50:33-06:00", actual.valueAsString)
        assertTimePrecision(null, actual)
    }

    @Test
    fun hourAndMinutePrecisionTimesToFhirTimeWithTimePrecision() {
        var actual = typeConverter.toFhirTime(Time("10")) as TimeType
        Assertions.assertEquals("10:00:00", actual.valueAsString)
        assertTimePrecision("h", actual)

        actual = typeConverter.toFhirTime(Time("10:30")) as TimeType
        Assertions.assertEquals("10:30:00", actual.valueAsString)
        assertTimePrecision("min", actual)

        actual = typeConverter.toFhirTime(Time("10:30:15")) as TimeType
        Assertions.assertEquals("10:30:15", actual.valueAsString)
        assertTimePrecision(null, actual)
    }

    @Test
    fun hourAndMinutePrecisionIntervalToFhirPeriodWithTimePrecision() {
        val offset = ZoneOffset.ofHours(-6)
        val actual =
            typeConverter.toFhirPeriod(
                Interval(
                    DateTime("2003-10-29T20", offset),
                    true,
                    DateTime("2003-10-29T22:15", offset),
                    true,
                )
            ) as Period
        Assertions.assertEquals("2003-10-29T20:00:00-06:00", actual.startElement.valueAsString)
        assertTimePrecision("h", actual.startElement)
        Assertions.assertEquals("2003-10-29T22:15:00-06:00", actual.endElement.valueAsString)
        assertTimePrecision("min", actual.endElement)
    }

    @Test
    fun hourAndMinutePrecisionRoundTripThroughTimePrecision() {
        val offset = ZoneOffset.ofHours(-6)
        for (text in listOf("2003-10-29T20", "2003-10-29T20:50")) {
            val expected = DateTime(text, offset)
            val actual = typeConverter.toCqlDateTime(typeConverter.toFhirDateTime(expected))!!
            Assertions.assertEquals(expected.precision, actual.precision)
            Assertions.assertTrue(equal(expected, actual)?.value == true)
        }

        for (text in listOf("10", "10:30")) {
            val expected = Time(text)
            val actual = typeConverter.toCqlTime(typeConverter.toFhirTime(expected))!!
            Assertions.assertEquals(expected.precision, actual.precision)
            Assertions.assertTrue(equal(expected, actual)?.value == true)
        }

        val expected =
            Interval(
                DateTime("2003-10-29T20", offset),
                true,
                DateTime("2003-10-29T22:15", offset),
                true,
            )
        val actual = typeConverter.toCqlInterval(typeConverter.toFhirPeriod(expected)) as Interval
        Assertions.assertEquals(Precision.HOUR, (actual.start as DateTime).precision)
        Assertions.assertEquals(Precision.MINUTE, (actual.end as DateTime).precision)
        Assertions.assertTrue(equal(expected, actual)?.value == true)

        // Without the extension, a FHIR dateTime with seconds is read at second precision
        val seconds = DateTime("2003-10-29T20:50:33", offset)
        Assertions.assertEquals(
            Precision.SECOND,
            typeConverter.toCqlDateTime(typeConverter.toFhirDateTime(seconds))!!.precision,
        )
    }

    private fun assertTimePrecision(expected: String?, actual: Element) {
        val codes =
            actual.extension
                .filter { it.url == FhirTypeConverter.TIME_PRECISION_EXT_URL }
                .map { (it.value as CodeType).value }
        Assertions.assertEquals(listOfNotNull(expected), codes)
    }

    @Test
    fun quantityToFhirQuantity() {
        val expected =
            Quantity()
                .setValue(BigDecimal("2.0"))
                .setCode("ml")
                .setSystem("http://unitsofmeasure.org")
                .setUnit("ml")
        val actual =
            typeConverter.toFhirQuantity(
                org.opencds.cqf.cql.engine.runtime
                    .Quantity()
                    .withValue(BigDecimal("2.0"))
                    .withUnit("ml")
            ) as Quantity?
        Assertions.assertTrue(expected.equalsDeep(actual))
    }

    @Test
    fun ratioToFhirRatio() {
        val expectedNumerator =
            Quantity()
                .setValue(BigDecimal("1.0"))
                .setCode("ml")
                .setSystem("http://unitsofmeasure.org")
                .setUnit("ml")
        val expectedDenominator =
            Quantity()
                .setValue(BigDecimal("2.0"))
                .setCode("ml")
                .setSystem("http://unitsofmeasure.org")
                .setUnit("ml")

        val expected = Ratio().setNumerator(expectedNumerator).setDenominator(expectedDenominator)

        val testData =
            org.opencds.cqf.cql.engine.runtime.Ratio(
                numerator =
                    (org.opencds.cqf.cql.engine.runtime
                        .Quantity()
                        .withValue(BigDecimal.valueOf(1.0))
                        .withUnit("ml")),
                denominator =
                    (org.opencds.cqf.cql.engine.runtime
                        .Quantity()
                        .withValue(BigDecimal.valueOf(2.0))
                        .withUnit("ml")),
            )

        val actual = typeConverter.toFhirRatio(testData) as Ratio?

        Assertions.assertTrue(expected.equalsDeep(actual))
    }

    @Test
    fun codeToFhirCoding() {
        val expected =
            Coding()
                .setSystem("http://the-system.com")
                .setCode("test")
                .setDisplay("system-test")
                .setVersion("1.5")
        var actual =
            typeConverter.toFhirCoding(
                Code()
                    .withSystem("http://the-system.com")
                    .withCode("test")
                    .withDisplay("system-test")
                    .withVersion("1.5")
            ) as Coding?
        Assertions.assertTrue(expected.equalsDeep(actual))

        actual = typeConverter.toFhirCoding(null) as Coding?
        Assertions.assertNull(actual)
    }

    @Test
    fun conceptToFhirCodeableConcept() {
        val expected =
            CodeableConcept(
                    Coding()
                        .setSystem("http://the-system.com")
                        .setCode("test")
                        .setDisplay("system-test")
                        .setVersion("1.5")
                )
                .setText("additional-text")
        var actual =
            typeConverter.toFhirCodeableConcept(
                Concept()
                    .withCode(
                        Code()
                            .withSystem("http://the-system.com")
                            .withCode("test")
                            .withDisplay("system-test")
                            .withVersion("1.5")
                    )
                    .withDisplay("additional-text")
            ) as CodeableConcept?
        Assertions.assertTrue(expected.equalsDeep(actual))

        actual = typeConverter.toFhirCodeableConcept(null) as CodeableConcept?
        Assertions.assertNull(actual)
    }

    @ParameterizedTest
    @MethodSource("startAndEndTimes")
    fun intervalToFhirPeriodYyyyMMdd(startTime: LocalDateTime, endTime: LocalDateTime) {
        val startTimeAsyyyyMMdd = YYYY_MM_DD.format(startTime)
        val endTimeAsyyyyMMdd = YYYY_MM_DD.format(endTime)

        val expected =
            Period()
                .setStartElement(DateTimeType(startTimeAsyyyyMMdd))
                .setEndElement(DateTimeType(endTimeAsyyyyMMdd))
        expected
            .addExtension()
            .setUrl(FhirTypeConverter.CQL_TYPE_EXT_URL)
            .setValue(StringType("Interval<System.Date>"))
        val actual =
            typeConverter.toFhirPeriod(
                Interval(
                    org.opencds.cqf.cql.engine.runtime.Date(startTimeAsyyyyMMdd),
                    true,
                    org.opencds.cqf.cql.engine.runtime.Date(endTimeAsyyyyMMdd),
                    true,
                )
            ) as Period?
        Assertions.assertTrue(expected.equalsDeep(actual))
        Assertions.assertEquals(startTimeAsyyyyMMdd, actual!!.startElement.valueAsString)
        Assertions.assertEquals(endTimeAsyyyyMMdd, actual.endElement.valueAsString)
    }

    @Test
    fun dateIntervalToFhirPeriodKeepsDatePrecision() {
        // Interval<System.Date> is a FHIR Period (Using CQL with FHIR). The boundaries keep the
        // Date's precision, with no time or offset, and cqf-cqlType says the point type is Date.
        for ((start, end) in
            listOf("2018-01-01" to "2018-01-04", "2018-01" to "2018-03", "2018" to "2020")) {
            val actual =
                typeConverter.toFhirPeriod(
                    Interval(
                        org.opencds.cqf.cql.engine.runtime.Date(start),
                        true,
                        org.opencds.cqf.cql.engine.runtime.Date(end),
                        true,
                    )
                ) as Period
            Assertions.assertEquals(start, actual.startElement.valueAsString)
            Assertions.assertEquals(end, actual.endElement.valueAsString)
            val cqlType = actual.extension.single { it.url == FhirTypeConverter.CQL_TYPE_EXT_URL }
            Assertions.assertEquals("Interval<System.Date>", (cqlType.value as StringType).value)
        }
    }

    @Test
    fun periodCqlTypeTellsDatesFromDateTimes() {
        // A day-precision DateTime boundary is written date-only, like a Date, so the Period's
        // cqf-cqlType decides which it reads back as
        val offset = ZonedDateTime.of(2020, 1, 1, 0, 0, 0, 0, ZoneId.systemDefault()).offset
        val dateTimes =
            Interval(DateTime("2020-01-01", offset), true, DateTime("2020-01-02", offset), true)
        val dateTimePeriod = typeConverter.toFhirPeriod(dateTimes) as Period
        Assertions.assertEquals("2020-01-01", dateTimePeriod.startElement.valueAsString)
        Assertions.assertEquals(
            "Interval<System.DateTime>",
            (dateTimePeriod.extension.single { it.url == FhirTypeConverter.CQL_TYPE_EXT_URL }.value
                    as StringType)
                .value,
        )
        val dateTimesBack = typeConverter.toCqlInterval(dateTimePeriod)!!
        Assertions.assertInstanceOf(DateTime::class.java, dateTimesBack.low)
        Assertions.assertInstanceOf(DateTime::class.java, dateTimesBack.high)
        Assertions.assertTrue(equal(dateTimes, dateTimesBack)?.value == true)

        val dates =
            Interval(
                org.opencds.cqf.cql.engine.runtime.Date(2018, 1, 1),
                true,
                org.opencds.cqf.cql.engine.runtime.Date(2018, 1, 4),
                true,
            )
        val datesBack = typeConverter.toCqlInterval(typeConverter.toFhirPeriod(dates))!!
        Assertions.assertInstanceOf(
            org.opencds.cqf.cql.engine.runtime.Date::class.java,
            datesBack.low,
        )
        Assertions.assertInstanceOf(
            org.opencds.cqf.cql.engine.runtime.Date::class.java,
            datesBack.high,
        )
        Assertions.assertTrue(equal(dates, datesBack)?.value == true)
    }

    @Test
    fun nullIntervalBoundariesInAPeriod() {
        // A closed null end runs to the end of time, which an absent end means
        val date = org.opencds.cqf.cql.engine.runtime.Date(2018, 1, 1)
        val ongoing = Interval(date, true, null, true)
        val ongoingPeriod = typeConverter.toFhirPeriod(ongoing) as Period
        Assertions.assertEquals("2018-01-01", ongoingPeriod.startElement.valueAsString)
        Assertions.assertFalse(ongoingPeriod.hasEndElement())

        // A closed null start is the minimum value of the point type, since an absent start is
        // unknown
        val fromTheStart = Interval(null, true, date, true)
        val fromTheStartPeriod = typeConverter.toFhirPeriod(fromTheStart) as Period
        Assertions.assertEquals("0001-01-01", fromTheStartPeriod.startElement.valueAsString)
        Assertions.assertEquals(fromTheStart, typeConverter.toCqlInterval(fromTheStartPeriod))
        Assertions.assertEquals(ongoing, typeConverter.toCqlInterval(ongoingPeriod))

        // An open null start is unknown, so there is no start
        val dateTime = DateTime("2020-01-01T10:30:00", ZoneOffset.ofHours(-6))
        val unknownStart = Interval(null, false, dateTime, true)
        val unknownStartPeriod = typeConverter.toFhirPeriod(unknownStart) as Period
        Assertions.assertFalse(unknownStartPeriod.hasStart())
        Assertions.assertEquals(
            "2020-01-01T10:30:00-06:00",
            unknownStartPeriod.endElement.valueAsString,
        )
        Assertions.assertEquals(unknownStart, typeConverter.toCqlInterval(unknownStartPeriod))

        // An open null end is unknown, while an absent end is ongoing, so it is an end with no
        // value and a data-absent-reason of unknown
        val unknownEnd = Interval(date, true, null, false)
        val unknownEndPeriod = typeConverter.toFhirPeriod(unknownEnd) as Period
        Assertions.assertNull(unknownEndPeriod.endElement.value)
        val reason = unknownEndPeriod.endElement.extension.single()
        Assertions.assertEquals(FhirTypeConverter.DATA_ABSENT_REASON_EXT_URL, reason.url)
        Assertions.assertEquals("unknown", (reason.value as CodeType).value)
        Assertions.assertEquals(unknownEnd, typeConverter.toCqlInterval(unknownEndPeriod))

        // An absent end is ongoing
        Assertions.assertEquals(
            ongoing,
            typeConverter.toCqlInterval(Period().setStartElement(DateTimeType("2018-01-01"))),
        )
    }

    @ParameterizedTest
    @MethodSource("dateTimes")
    fun intervalToFhirPeriodTimestampWithOffsets(
        now: LocalDateTime,
        startTime: LocalDateTime,
        endTime: LocalDateTime,
    ) {
        val zonedDateTime = ZonedDateTime.of(now, ZoneId.systemDefault())
        val defaultOffset = zonedDateTime.offset

        val startTimeWithOffset =
            DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(startTime.atOffset(defaultOffset))
        val endTimeWithOffset =
            DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(endTime.atOffset(defaultOffset))
        val startTimeNoOffset =
            DateTimeFormatter.ISO_DATE_TIME.format(startTime.atOffset(defaultOffset))
        val endTimeNoOffset =
            DateTimeFormatter.ISO_DATE_TIME.format(endTime.atOffset(defaultOffset))

        val dateTimeTypeStart = DateTimeType(startTimeWithOffset)
        val dateTimeTypeEnd = DateTimeType(endTimeWithOffset)
        val expected = Period().setStartElement(dateTimeTypeStart).setEndElement(dateTimeTypeEnd)
        expected
            .addExtension()
            .setUrl(FhirTypeConverter.CQL_TYPE_EXT_URL)
            .setValue(StringType("Interval<System.DateTime>"))

        val dateTimeStart = DateTime(startTimeNoOffset, defaultOffset)
        val dateTimeEnd = DateTime(endTimeNoOffset, defaultOffset)
        val intervalStartEnd = Interval(dateTimeStart, true, dateTimeEnd, true)
        val actual = typeConverter.toFhirPeriod(intervalStartEnd) as Period?

        Assertions.assertTrue(expected.equalsDeep(actual))
    }

    @ParameterizedTest
    @MethodSource("startAndEndYears")
    fun intervalToFhirPeriodStartAndEndYears(now: LocalDateTime, startYear: Int, endYear: Int) {
        val zonedDateTime = ZonedDateTime.of(now, ZoneId.systemDefault())
        val defaultOffset = zonedDateTime.offset

        val expected =
            Period()
                .setStartElement(DateTimeType("$startYear-01-01T00:00:00$defaultOffset"))
                .setEndElement(DateTimeType("$endYear-01-01T00:00:00$defaultOffset"))
        expected
            .addExtension()
            .setUrl(FhirTypeConverter.CQL_TYPE_EXT_URL)
            .setValue(StringType("Interval<System.DateTime>"))
        val actual =
            typeConverter.toFhirPeriod(
                Interval(
                    DateTime("" + startYear, defaultOffset),
                    true,
                    DateTime("" + endYear, defaultOffset),
                    true,
                )
            ) as Period?
        Assertions.assertTrue(expected.equalsDeep(actual))
    }

    @Test
    fun intervalToFhirPeriodNull() {
        Assertions.assertNull(typeConverter.toFhirPeriod(null))
    }

    @Test
    fun intervalToFhirRange() {
        val expected =
            Range()
                .setLow(
                    Quantity()
                        .setValue(BigDecimal("2.0"))
                        .setCode("ml")
                        .setUnit("ml")
                        .setSystem("http://unitsofmeasure.org")
                )
                .setHigh(
                    Quantity()
                        .setValue(BigDecimal("5.0"))
                        .setCode("ml")
                        .setUnit("ml")
                        .setSystem("http://unitsofmeasure.org")
                )
        var actual =
            typeConverter.toFhirRange(
                Interval(
                    org.opencds.cqf.cql.engine.runtime
                        .Quantity()
                        .withValue(BigDecimal("2.0"))
                        .withUnit("ml"),
                    true,
                    org.opencds.cqf.cql.engine.runtime
                        .Quantity()
                        .withValue(BigDecimal("5.0"))
                        .withUnit("ml"),
                    true,
                )
            ) as Range?
        Assertions.assertTrue(expected.equalsDeep(actual))

        actual = typeConverter.toFhirRange(null) as Range?
        Assertions.assertNull(actual)
    }

    @Test
    fun invalidIntervalToFhirRange() {
        val interval =
            Interval(
                org.opencds.cqf.cql.engine.runtime.Date("2019-02-03"),
                true,
                org.opencds.cqf.cql.engine.runtime.Date("2019-02-05"),
                true,
            )
        Assertions.assertThrows(IllegalArgumentException::class.java) {
            typeConverter.toFhirRange(interval)
        }
    }

    @Test
    fun intervalToFhirInterval() {
        val expectedPeriod =
            Period()
                .setStartElement(DateTimeType("2019-02-03"))
                .setEndElement(DateTimeType("2019-02-05"))
        expectedPeriod
            .addExtension()
            .setUrl(FhirTypeConverter.CQL_TYPE_EXT_URL)
            .setValue(StringType("Interval<System.Date>"))
        val actualPeriod =
            typeConverter.toFhirInterval(
                Interval(
                    org.opencds.cqf.cql.engine.runtime.Date("2019-02-03"),
                    true,
                    org.opencds.cqf.cql.engine.runtime.Date("2019-02-05"),
                    true,
                )
            ) as Period?
        Assertions.assertTrue(expectedPeriod.equalsDeep(actualPeriod))

        val expectedRange =
            Range()
                .setLow(
                    Quantity()
                        .setValue(BigDecimal("2.0"))
                        .setCode("ml")
                        .setUnit("ml")
                        .setSystem("http://unitsofmeasure.org")
                )
                .setHigh(
                    Quantity()
                        .setValue(BigDecimal("5.0"))
                        .setCode("ml")
                        .setUnit("ml")
                        .setSystem("http://unitsofmeasure.org")
                )
        val actualRange =
            typeConverter.toFhirInterval(
                Interval(
                    org.opencds.cqf.cql.engine.runtime
                        .Quantity()
                        .withValue(BigDecimal("2.0"))
                        .withUnit("ml"),
                    true,
                    org.opencds.cqf.cql.engine.runtime
                        .Quantity()
                        .withValue(BigDecimal("5.0"))
                        .withUnit("ml"),
                    true,
                )
            ) as Range?
        Assertions.assertTrue(expectedRange.equalsDeep(actualRange))

        val expected: IBase? = typeConverter.toFhirInterval(null)
        Assertions.assertNull(expected)
    }

    @Test
    fun integerIntervalToFhirRange() {
        val actual =
            typeConverter.toFhirInterval(Interval(5.toCqlInteger(), true, 6.toCqlInteger(), true))
                as Range?
        Assertions.assertTrue(
            numericRange("Interval<System.Integer>", rangeQuantity("5"), rangeQuantity("6"))
                .equalsDeep(actual)
        )

        // A Range has no open boundaries, so an open boundary moves in by one
        val open =
            typeConverter.toFhirRange(Interval(1.toCqlInteger(), false, 5.toCqlInteger(), false))
                as Range?
        Assertions.assertTrue(
            numericRange("Interval<System.Integer>", rangeQuantity("2"), rangeQuantity("4"))
                .equalsDeep(open)
        )

        // A null boundary gives no bound
        val unbounded =
            typeConverter.toFhirRange(Interval(1.toCqlInteger(), true, null, false)) as Range?
        Assertions.assertTrue(
            numericRange("Interval<System.Integer>", rangeQuantity("1"), null).equalsDeep(unbounded)
        )
    }

    @Test
    fun longIntervalToFhirRange() {
        val actual =
            typeConverter.toFhirInterval(
                Interval(3000000000L.toCqlLong(), true, 4000000000L.toCqlLong(), false)
            ) as Range?
        Assertions.assertTrue(
            numericRange(
                    "Interval<System.Long>",
                    rangeQuantity("3000000000"),
                    rangeQuantity("3999999999"),
                )
                .equalsDeep(actual)
        )
    }

    @Test
    fun decimalIntervalToFhirRange() {
        val actual =
            typeConverter.toFhirInterval(
                Interval(
                    BigDecimal("5.5").toCqlDecimal(),
                    true,
                    BigDecimal("10.5").toCqlDecimal(),
                    true,
                )
            ) as Range?
        Assertions.assertTrue(
            numericRange(
                    "Interval<System.Decimal>",
                    rangeQuantity("5.5", 1),
                    rangeQuantity("10.5", 1),
                )
                .equalsDeep(actual)
        )

        // An open boundary moves in by one step at the value's precision
        val open =
            typeConverter.toFhirRange(
                Interval(
                    BigDecimal("1.0").toCqlDecimal(),
                    true,
                    BigDecimal("1.4").toCqlDecimal(),
                    false,
                )
            ) as Range?
        Assertions.assertTrue(
            numericRange(
                    "Interval<System.Decimal>",
                    rangeQuantity("1.0", 1),
                    rangeQuantity("1.3", 1),
                )
                .equalsDeep(open)
        )
    }

    @Test
    fun decimalIntervalWithCloseOpenBoundariesToFhirRange() {
        // Moving both boundaries in at the precision of their values gives 1.1 to 1.0, so the
        // interval is invalid
        Assertions.assertThrows(InvalidInterval::class.java) {
            typeConverter.toFhirRange(
                Interval(
                    BigDecimal("1.0").toCqlDecimal(),
                    false,
                    BigDecimal("1.1").toCqlDecimal(),
                    false,
                )
            )
        }
    }

    @Test
    fun numericRangeToCqlInterval() {
        val intervals =
            listOf(
                Interval(5.toCqlInteger(), true, 10.toCqlInteger(), true),
                Interval(3000000000L.toCqlLong(), true, 4000000000L.toCqlLong(), true),
                Interval(
                    BigDecimal("5.5").toCqlDecimal(),
                    true,
                    BigDecimal("10.5").toCqlDecimal(),
                    true,
                ),
            )
        for (expected in intervals) {
            val actual = typeConverter.toCqlInterval(typeConverter.toFhirRange(expected))!!
            Assertions.assertEquals(expected.pointType, actual.pointType)
            Assertions.assertTrue(equal(expected, actual)?.value == true)
        }

        // An open boundary comes back as the closed boundary it moved in to
        val open =
            typeConverter.toCqlInterval(
                typeConverter.toFhirRange(
                    Interval(1.toCqlInteger(), false, 5.toCqlInteger(), false)
                )
            )!!
        Assertions.assertTrue(
            equal(Interval(2.toCqlInteger(), true, 4.toCqlInteger(), true), open)?.value == true
        )

        // A closed null boundary is the maximum Integer, and comes back as a closed null
        val unbounded =
            typeConverter.toCqlInterval(
                typeConverter.toFhirRange(Interval(5.toCqlInteger(), true, null, true))
            )!!
        Assertions.assertEquals(5.toCqlInteger(), unbounded.low)
        Assertions.assertNull(unbounded.high)
    }

    @Test
    fun timeIntervalToFhirPeriod() {
        // Interval<System.Time> is a FHIR Period of dateTimes on the minimum date, 0001-01-01
        val interval = Interval(Time("10:30:00"), true, Time("11:30:00"), true)
        val period =
            Assertions.assertInstanceOf(Period::class.java, typeConverter.toFhirInterval(interval))
        Assertions.assertEquals("0001-01-01T10:30:00Z", period.startElement.valueAsString)
        Assertions.assertEquals("0001-01-01T11:30:00Z", period.endElement.valueAsString)
        val cqlType = period.extension.single { it.url == FhirTypeConverter.CQL_TYPE_EXT_URL }
        Assertions.assertEquals("Interval<System.Time>", (cqlType.value as StringType).value)
        Assertions.assertEquals(interval, typeConverter.toCqlInterval(period))
    }

    private fun numericRange(cqlType: kotlin.String, low: Quantity?, high: Quantity?): Range {
        val range = Range()
        range
            .addExtension()
            .setUrl(FhirTypeConverter.CQL_TYPE_EXT_URL)
            .setValue(StringType(cqlType))
        if (low != null) {
            range.setLow(low)
        }
        if (high != null) {
            range.setHigh(high)
        }
        return range
    }

    private fun rangeQuantity(value: kotlin.String, precision: Int? = null): Quantity {
        val quantity = Quantity()
        quantity.setValue(BigDecimal(value))
        if (precision != null) {
            quantity.valueElement
                .addExtension()
                .setUrl(FhirTypeConverter.QUANTITY_PRECISION_EXT_URL)
                .setValue(IntegerType(precision))
        }
        return quantity
    }

    @Test
    fun exceptionToFhirOperationOutcome() {
        val exception = IllegalArgumentException("Test exception")
        exception.fillInStackTrace()
        val result: IBaseOperationOutcome? = typeConverter.toFhirOperationOutcome(exception)
        Assertions.assertNotNull(result)
        val outcome = Assertions.assertInstanceOf(OperationOutcome::class.java, result)
        Assertions.assertEquals(1, outcome.getIssue().size)
        val issue = outcome.getIssue()[0]
        Assertions.assertEquals(OperationOutcome.IssueType.EXCEPTION, issue.getCode())
        Assertions.assertEquals(OperationOutcome.IssueSeverity.ERROR, issue.getSeverity())
        Assertions.assertEquals("Test exception", issue.getDiagnostics())

        val stackTrace =
            issue
                .getExtension()
                .stream()
                .filter { e: Extension? ->
                    e!!.getUrl() == FhirTypeConverter.NATIVE_STACK_TRACE_EXT_URL
                }
                .findFirst()
        Assertions.assertTrue(stackTrace.isPresent)
        Assertions.assertNotNull(stackTrace.get().getValue().toString())
    }

    @Test
    fun tupleToFhirTuple() {
        var actual = typeConverter.toFhirTuple(null) as Parameters.ParametersParameterComponent?
        Assertions.assertNull(actual)

        actual = typeConverter.toFhirTuple(Tuple()) as Parameters.ParametersParameterComponent
        Assertions.assertNotNull(actual)
        Assertions.assertEquals(
            FhirTypeConverter.EMPTY_TUPLE_EXT_URL,
            actual.getValue().getExtension()[0].getUrl(),
        )

        val ints = mutableListOf<Integer>()
        for (i in 0..4) {
            ints.add(i.toCqlInteger())
        }

        val tuple =
            Tuple(
                mapOf(
                    "V" to ints.toCqlList(),
                    "W" to null,
                    "X" to 5.toCqlInteger(),
                    // "Y" to Encounter().setId("123"),
                    "Z" to List.EMPTY_LIST,
                )
            )

        actual = typeConverter.toFhirTuple(tuple) as Parameters.ParametersParameterComponent
        val first = actual
        Assertions.assertEquals(8, first.getPart().size)

        val v: MutableList<Parameters.ParametersParameterComponent> = getPartsByName(first, "V")
        Assertions.assertEquals(5, v.size)
        Assertions.assertEquals(0, (v[0].getValue() as IntegerType).value)

        val w: Parameters.ParametersParameterComponent = getPartsByName(first, "W")[0]
        Assertions.assertEquals(
            FhirTypeConverter.DATA_ABSENT_REASON_EXT_URL,
            w.getValue().getExtension()[0].getUrl(),
        )

        val x: Parameters.ParametersParameterComponent = getPartsByName(first, "X")[0]
        Assertions.assertEquals(5, (x.getValue() as IntegerType).value)

        //        val y: Parameters.ParametersParameterComponent = getPartsByName(first, "Y")[0]
        //        Assertions.assertEquals("123", y.getResource().getId())

        val z: Parameters.ParametersParameterComponent = getPartsByName(first, "Z")[0]
        Assertions.assertEquals(
            FhirTypeConverter.EMPTY_LIST_EXT_URL,
            z.getValue().getExtension()[0].getUrl(),
        )
    }

    @Test
    fun complexTupleToFhirTuple() {
        val tuple =
            Tuple(
                mapOf(
                    "A" to Tuple(mapOf("X" to Integer.ONE, "Y" to 2.toCqlInteger(), "Z" to null)),
                    "B" to
                        (0..2)
                            .map { i ->
                                Tuple(mapOf("P" to i.toCqlInteger(), "Q" to (i + 1).toCqlInteger()))
                            }
                            .toCqlList(),
                )
            )

        val actual = typeConverter.toFhirTuple(tuple) as Parameters.ParametersParameterComponent
        Assertions.assertEquals(4, actual.getPart().size)

        val a: MutableList<Parameters.ParametersParameterComponent> = getPartsByName(actual, "A")
        Assertions.assertEquals(1, a.size)
        Assertions.assertEquals(3, a[0].getPart().size)
        val x = a[0].getPart()[0]
        Assertions.assertEquals(1, (x.getValue() as IntegerType).value)
        val y = a[0].getPart()[1]
        Assertions.assertEquals(2, (y.getValue() as IntegerType).value)
        val z = a[0].getPart()[2]
        Assertions.assertEquals(
            FhirTypeConverter.DATA_ABSENT_REASON_EXT_URL,
            z.getValue().getExtension()[0].getUrl(),
        )

        val b: MutableList<Parameters.ParametersParameterComponent> = getPartsByName(actual, "B")
        Assertions.assertEquals(3, b.size)
        val b1 = b[0]
        val p: MutableList<Parameters.ParametersParameterComponent> = getPartsByName(b1, "P")
        Assertions.assertEquals(1, p.size)
        Assertions.assertEquals(0, (p[0].getValue() as IntegerType).value)
        val q: MutableList<Parameters.ParametersParameterComponent> = getPartsByName(b1, "Q")
        Assertions.assertEquals(1, q.size)
        Assertions.assertEquals(1, (q[0].getValue() as IntegerType).value)
    }

    // FHIR-to-CQL
    @Test
    fun isCqlType() {
        Assertions.assertTrue(typeConverter.isCqlType(5.toCqlInteger()))
        Assertions.assertTrue(typeConverter.isCqlType(BigDecimal(0).toCqlDecimal()))
        Assertions.assertTrue(typeConverter.isCqlType(Code()))

        Assertions.assertFalse(typeConverter.isCqlType(Patient()))
        Assertions.assertFalse(typeConverter.isCqlType(IdType()))
    }

    @Test
    fun iterableIsCqlType() {
        val value = ArrayList<Any?>()
        Assertions.assertFalse(typeConverter.isCqlType(value))
    }

    @Test
    fun toCqlType() {
        var actual = typeConverter.toCqlType(Code())
        assertIs<Code>(actual)

        actual = typeConverter.toCqlType(IntegerType(5))
        assertIs<Integer>(actual)

        actual = typeConverter.toCqlType(StringType("test"))
        assertIs<org.opencds.cqf.cql.engine.runtime.String>(actual)

        actual = typeConverter.toCqlType(IdType("test"))
        assertIs<org.opencds.cqf.cql.engine.runtime.String>(actual)

        actual = typeConverter.toCqlType(BooleanType(true))
        assertIs<org.opencds.cqf.cql.engine.runtime.Boolean>(actual)

        actual = typeConverter.toCqlType(DecimalType(1.0))
        assertIs<Decimal>(actual)

        actual = typeConverter.toCqlType(DateType(Calendar.getInstance().getTime()))
        assertIs<org.opencds.cqf.cql.engine.runtime.Date>(actual)

        actual = typeConverter.toCqlType(InstantType(Calendar.getInstance()))
        assertIs<DateTime>(actual)

        actual = typeConverter.toCqlType(DateTimeType(Calendar.getInstance()))
        assertIs<DateTime>(actual)

        actual = typeConverter.toCqlType(TimeType("10:00:00.0000"))
        assertIs<Time>(actual)

        actual = typeConverter.toCqlType(StringType("test"))
        assertIs<org.opencds.cqf.cql.engine.runtime.String>(actual)

        actual = typeConverter.toCqlType(Quantity())
        assertIs<org.opencds.cqf.cql.engine.runtime.Quantity>(actual)

        actual = typeConverter.toCqlType(Ratio())
        assertIs<org.opencds.cqf.cql.engine.runtime.Ratio>(actual)

        actual = typeConverter.toCqlType(Coding())
        assertIs<Code>(actual)

        actual = typeConverter.toCqlType(CodeableConcept())
        assertIs<Concept>(actual)

        actual =
            typeConverter.toCqlType(
                Period()
                    .setStart(Calendar.getInstance().getTime())
                    .setEnd(Calendar.getInstance().getTime())
            )
        assertIs<Interval>(actual)

        val low = SimpleQuantity()
        low.setValue(BigDecimal.valueOf(1.0))
        low.setUnit("d")

        val high = SimpleQuantity()
        high.setValue(BigDecimal.valueOf(4.0))
        high.setUnit("d")
        actual = typeConverter.toCqlType(Range().setLow(low).setHigh(high))
        assertIs<Interval>(actual)

        actual = typeConverter.toCqlType(null)
        Assertions.assertNull(actual)
    }

    @Test
    fun toCqlTypeIterable() {
        val list = ArrayList<Any?>()
        Assertions.assertThrows(IllegalArgumentException::class.java) {
            typeConverter.toCqlType(list)
        }
    }

    @Test
    fun toCqlTypeNotCql() {
        val offset = ZoneOffset.ofHours(3)
        Assertions.assertThrows(IllegalArgumentException::class.java) {
            typeConverter.toCqlType(offset)
        }
    }

    @Test
    fun toCqlTypes() {
        val expected =
            listOf(listOf("123".toCqlString(), null).toCqlList(), null, 5.toCqlInteger())
                .toCqlList()

        val innerTest: MutableList<Any?> = ArrayList<Any?>()
        innerTest.add(StringType("123"))
        innerTest.add(null)
        val test: MutableList<Any?> = ArrayList<Any?>()
        test.add(innerTest)
        test.add(null)
        test.add(IntegerType(5))

        val actual: Iterable<Any?> = typeConverter.toCqlTypes(test)

        Assertions.assertTrue(compareIterables(expected, actual))
    }

    @Test
    fun stringToCqlId() {
        val expected = "123".toCqlString()
        var actual = typeConverter.toCqlId(IdType("123"))
        Assertions.assertEquals(expected, actual)

        actual = typeConverter.toCqlId(null)
        Assertions.assertNull(actual)
    }

    @Test
    fun primitiveFhirTypeToCqlType() {
        var actualBoolean = typeConverter.toCqlBoolean(org.hl7.fhir.r4.model.BooleanType(false))
        Assertions.assertFalse(actualBoolean!!.value)

        actualBoolean = typeConverter.toCqlBoolean(null)
        Assertions.assertNull(actualBoolean)

        var expectedInteger: Integer? = 5.toCqlInteger()
        val actualInteger = typeConverter.toCqlInteger(org.hl7.fhir.r4.model.IntegerType(5))
        Assertions.assertEquals(expectedInteger, actualInteger)

        expectedInteger = typeConverter.toCqlInteger(null)
        Assertions.assertNull(expectedInteger)

        val expectedString = "5".toCqlString()
        var actualString = typeConverter.toCqlString(org.hl7.fhir.r4.model.StringType("5"))
        Assertions.assertEquals(expectedString, actualString)

        actualString = typeConverter.toCqlString(null)
        Assertions.assertNull(actualString)

        val expectedDecimal = BigDecimal("2.0").toCqlDecimal()
        var actualDecimal =
            typeConverter.toCqlDecimal(org.hl7.fhir.r4.model.DecimalType(BigDecimal("2.0")))
        Assertions.assertEquals(expectedDecimal, actualDecimal)

        actualDecimal = typeConverter.toCqlDecimal(null)
        Assertions.assertNull(actualDecimal)
    }

    @Test
    fun dateToCqlType() {
        var expectedDate = org.opencds.cqf.cql.engine.runtime.Date("2019-02-03")
        var actualDate: org.opencds.cqf.cql.engine.runtime.Date? =
            typeConverter.toCqlDate(DateType("2019-02-03"))
        Assertions.assertTrue(equal(expectedDate, actualDate)?.value == true)

        expectedDate = org.opencds.cqf.cql.engine.runtime.Date("2019")
        actualDate = typeConverter.toCqlDate(DateType("2019"))
        Assertions.assertTrue(equal(expectedDate, actualDate)?.value == true)
    }

    @Test
    fun dateTimeToCqlType() {
        var expectedDate = DateTime("2019-02-03", ZoneOffset.UTC)
        var actualDate: DateTime? = typeConverter.toCqlDateTime(DateTimeType("2019-02-03"))
        Assertions.assertTrue(equal(expectedDate, actualDate)?.value == true)

        expectedDate = DateTime("2019", ZoneOffset.UTC)
        actualDate = typeConverter.toCqlDateTime(DateTimeType("2019"))
        Assertions.assertTrue(equal(expectedDate, actualDate)?.value == true)

        expectedDate = DateTime("2019", ZoneOffset.UTC)
        actualDate = typeConverter.toCqlDateTime(DateTimeType("2019"))
        Assertions.assertTrue(equal(expectedDate, actualDate)?.value == true)
    }

    @Test
    fun quantityToCqlType() {
        val expected =
            (org.opencds.cqf.cql.engine.runtime
                .Quantity()
                .withValue(BigDecimal("2.0"))
                .withUnit("ml"))
        val actual: org.opencds.cqf.cql.engine.runtime.Quantity? =
            typeConverter.toCqlQuantity(
                Quantity()
                    .setValue(BigDecimal("2.0"))
                    .setUnit("ml")
                    .setSystem("http://unitsofmeasure.org")
            )
        Assertions.assertTrue(equal(expected, actual)?.value == true)
    }

    @Test
    fun ratioToCqlType() {
        val expected =
            org.opencds.cqf.cql.engine.runtime.Ratio(
                numerator =
                    (org.opencds.cqf.cql.engine.runtime
                        .Quantity()
                        .withValue(BigDecimal.valueOf(1.0))
                        .withUnit("ml")),
                denominator =
                    (org.opencds.cqf.cql.engine.runtime
                        .Quantity()
                        .withValue(BigDecimal.valueOf(2.0))
                        .withUnit("ml")),
            )

        val testNumerator =
            Quantity()
                .setValue(BigDecimal("1.0"))
                .setUnit("ml")
                .setSystem("http://unitsofmeasure.org")
        val testDenominator =
            Quantity()
                .setValue(BigDecimal("2.0"))
                .setUnit("ml")
                .setSystem("http://unitsofmeasure.org")

        val test = Ratio().setNumerator(testNumerator).setDenominator(testDenominator)

        val actual: org.opencds.cqf.cql.engine.runtime.Ratio? = typeConverter.toCqlRatio(test)
        Assertions.assertTrue(equal(expected, actual)?.value == true)
    }

    @Test
    fun nullToCqlType() {
        val expected: Any? = typeConverter.toCqlAny(null)
        Assertions.assertNull(expected)
    }

    @Test
    fun objectToCqlType() {
        val id = IdType()
        Assertions.assertThrows(NotImplementedException::class.java) { typeConverter.toCqlAny(id) }
    }

    @Test
    fun codingToCqlCode() {
        var expected: Code? =
            Code()
                .withSystem("http://the-system.com")
                .withCode("test")
                .withDisplay("system-test")
                .withVersion("1.5")
        val actual: Code? =
            typeConverter.toCqlCode(
                Coding()
                    .setSystem("http://the-system.com")
                    .setCode("test")
                    .setDisplay("system-test")
                    .setVersion("1.5")
            )
        Assertions.assertTrue(equal(expected, actual)?.value == true)

        expected = typeConverter.toCqlCode(null)
        Assertions.assertNull(expected)
    }

    @Test
    fun codeableConceptToCqlConcept() {
        var expected: Concept? =
            Concept()
                .withCode(
                    Code()
                        .withSystem("http://the-system.com")
                        .withCode("test")
                        .withDisplay("system-test")
                        .withVersion("1.5")
                )
                .withDisplay("additional-text")
        val actual: Concept? =
            typeConverter.toCqlConcept(
                CodeableConcept(
                        Coding()
                            .setSystem("http://the-system.com")
                            .setCode("test")
                            .setDisplay("system-test")
                            .setVersion("1.5")
                    )
                    .setText("additional-text")
            )

        Assertions.assertTrue(equal(expected, actual)?.value == true)

        expected = typeConverter.toCqlConcept(null)
        Assertions.assertNull(expected)
    }

    @Test
    fun periodToCqlInterval() {
        var expected =
            Interval(
                org.opencds.cqf.cql.engine.runtime.Date("2019-02-03"),
                true,
                org.opencds.cqf.cql.engine.runtime.Date("2019-02-05"),
                true,
            )
        var actual: Interval? =
            typeConverter.toCqlInterval(
                Period()
                    .setStartElement(DateTimeType("2019-02-03"))
                    .setEndElement(DateTimeType("2019-02-05"))
            )
        Assertions.assertTrue(equal(expected, actual)?.value == true)

        expected =
            Interval(
                org.opencds.cqf.cql.engine.runtime.Date("2019"),
                true,
                org.opencds.cqf.cql.engine.runtime.Date("2020"),
                true,
            )
        actual =
            typeConverter.toCqlInterval(
                Period().setStartElement(DateTimeType("2019")).setEndElement(DateTimeType("2020"))
            )
        Assertions.assertTrue(equal(expected, actual)?.value == true)

        expected =
            Interval(
                DateTime("2020-09-18T19:35:53", ZoneOffset.UTC),
                true,
                DateTime("2020-09-18T19:37:00", ZoneOffset.UTC),
                true,
            )
        actual =
            typeConverter.toCqlInterval(
                Period()
                    .setStartElement(DateTimeType("2020-09-18T19:35:53+00:00"))
                    .setEndElement(DateTimeType("2020-09-18T19:37:00+00:00"))
            )
        Assertions.assertTrue(equal(expected, actual)?.value == true)

        actual = typeConverter.toCqlInterval(null)
        Assertions.assertNull(actual)
    }

    @Test
    fun rangeToCqlInterval() {
        val expected =
            Interval(
                org.opencds.cqf.cql.engine.runtime
                    .Quantity()
                    .withValue(BigDecimal("2.0"))
                    .withUnit("ml"),
                true,
                org.opencds.cqf.cql.engine.runtime
                    .Quantity()
                    .withValue(BigDecimal("5.0"))
                    .withUnit("ml"),
                true,
            )
        var actual: Interval? =
            typeConverter.toCqlInterval(
                Range()
                    .setLow(
                        SimpleQuantity()
                            .setValue(BigDecimal("2.0"))
                            .setUnit("ml")
                            .setSystem("http://unitsofmeasure.org") as SimpleQuantity?
                    )
                    .setHigh(
                        SimpleQuantity()
                            .setValue(BigDecimal("5.0"))
                            .setUnit("ml")
                            .setSystem("http://unitsofmeasure.org") as SimpleQuantity?
                    )
            )
        Assertions.assertTrue(equal(expected, actual)?.value == true)

        actual = typeConverter.toCqlInterval(null)
        Assertions.assertNull(actual)
    }

    @Test
    fun invalidTypeToCqlInterval() {
        val attachment = Attachment()
        Assertions.assertThrows(IllegalArgumentException::class.java) {
            typeConverter.toCqlInterval(attachment)
        }
    }

    @Test
    fun tupleToCqlTuple() {
        val expected: Any? = typeConverter.toCqlTuple(null)
        Assertions.assertNull(expected)

        val p = Patient()
        Assertions.assertThrows(NotImplementedException::class.java) { typeConverter.toCqlTuple(p) }
    }

    @Test
    fun longToCqlLong() {
        val expected = 5L.toCqlLong()
        val actual = typeConverter.toCqlType(expected)
        Assertions.assertEquals(expected, actual)
    }

    @Test
    fun longToFhirInteger64() {
        Assertions.assertThrows(IllegalArgumentException::class.java) {
            typeConverter.toFhirInteger64(5L.toCqlLong())
        }
    }

    @Test
    fun longToFhirString() {
        for (value in listOf(5L, -1L, Long.MIN_VALUE, Long.MAX_VALUE)) {
            val actual = typeConverter.toFhirType(value.toCqlLong())
            val stringType = Assertions.assertInstanceOf(StringType::class.java, actual)
            Assertions.assertEquals(value.toString(), stringType.value)
            val cqlType = stringType.getExtensionByUrl(FhirTypeConverter.CQL_TYPE_EXT_URL)
            Assertions.assertNotNull(cqlType)
            Assertions.assertEquals("System.Long", (cqlType.value as StringType).value)
        }
    }

    @Test
    fun longInTupleToFhirString() {
        val tuple = Tuple(mapOf("X" to 5L.toCqlLong()))
        val actual = typeConverter.toFhirTuple(tuple) as Parameters.ParametersParameterComponent
        val x: Parameters.ParametersParameterComponent = getPartsByName(actual, "X")[0]
        Assertions.assertEquals("5", (x.getValue() as StringType).value)
    }

    companion object {
        private val typeConverter = R4FhirTypeConverter()

        @JvmStatic
        private fun nowsAndEvaluationTimes(): Array<Array<Any?>?> {
            return ConverterTestUtils.nowsAndEvaluationTimes()
        }

        @JvmStatic
        private fun startAndEndTimes(): Array<Array<Any?>?> {
            return ConverterTestUtils.startAndEndTimes()
        }

        @JvmStatic
        private fun dateTimes(): Array<Array<Any?>?> {
            return ConverterTestUtils.dateTimes()
        }

        @JvmStatic
        private fun startAndEndYears(): Array<Array<Any?>?> {
            return ConverterTestUtils.startAndEndYears()
        }

        private fun getPartsByName(
            ppc: Parameters.ParametersParameterComponent,
            name: String?,
        ): MutableList<Parameters.ParametersParameterComponent> {
            return ppc.getPart()
                .stream()
                .filter { p: Parameters.ParametersParameterComponent? -> p!!.getName() == name }
                .collect(Collectors.toList())
        }
    }
}
