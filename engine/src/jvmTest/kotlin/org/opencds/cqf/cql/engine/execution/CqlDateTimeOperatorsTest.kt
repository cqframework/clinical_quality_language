package org.opencds.cqf.cql.engine.execution

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.hl7.elm.r1.VersionedIdentifier
import org.opencds.cqf.cql.engine.elm.executing.AfterEvaluator
import org.opencds.cqf.cql.engine.elm.executing.BeforeEvaluator
import org.opencds.cqf.cql.engine.elm.executing.EquivalentEvaluator
import org.opencds.cqf.cql.engine.elm.executing.SameAsEvaluator
import org.opencds.cqf.cql.engine.elm.executing.SameOrAfterEvaluator
import org.opencds.cqf.cql.engine.elm.executing.SameOrBeforeEvaluator
import org.opencds.cqf.cql.engine.exception.CqlException
import org.opencds.cqf.cql.engine.exception.InvalidPrecision
import org.opencds.cqf.cql.engine.runtime.Boolean
import org.opencds.cqf.cql.engine.runtime.Date
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.Integer
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.Time
import org.opencds.cqf.cql.engine.runtime.toCqlInteger
import org.opencds.cqf.cql.engine.runtime.toCqlString

internal class CqlDateTimeOperatorsTest : CqlTestBase() {
    /** [org.opencds.cqf.cql.engine.elm.execution.AfterEvaluator.evaluate] */
    /**
     * [#1965](https://github.com/cqframework/clinical_quality_language/issues/1965): a Date can't
     * be compared at a time precision, and a Time can't be compared at a date precision
     */
    @Test
    fun comparisonPrecisionMustBeOneTheTypeHas() {
        val date1 = Date(2014, 1, 1)
        val date2 = Date(2013, 1, 1)
        val time1 = Time(10, 0)
        val time2 = Time(9, 0)
        val dates = Interval(date2, true, date1, true)
        assertFailsWith<InvalidPrecision> {
            AfterEvaluator.after(date1, date2, "hour", engine.state)
        }
        assertFailsWith<InvalidPrecision> {
            AfterEvaluator.after(time1, time2, "day", engine.state)
        }
        assertFailsWith<InvalidPrecision> {
            BeforeEvaluator.before(date2, date1, "minute", engine.state)
        }
        assertFailsWith<InvalidPrecision> {
            SameAsEvaluator.sameAs(time1, time1, "month", engine.state)
        }
        assertFailsWith<InvalidPrecision> {
            SameOrAfterEvaluator.sameOrAfter(date1, date2, "second", engine.state)
        }
        assertFailsWith<InvalidPrecision> {
            SameOrBeforeEvaluator.sameOrBefore(time2, time1, "year", engine.state)
        }
        // Interval overloads compare their boundaries the same way
        assertFailsWith<InvalidPrecision> {
            SameAsEvaluator.sameAs(dates, dates, "hour", engine.state)
        }
        // Precisions the type has still work
        assertEquals(Boolean.TRUE, AfterEvaluator.after(date1, date2, "year", engine.state))
        assertEquals(Boolean.TRUE, AfterEvaluator.after(time1, time2, "hour", engine.state))
    }

    @Test
    fun after() {
        assertFailsWith<CqlException> {
            AfterEvaluator.after(
                12.toCqlInteger(),
                "This is an error".toCqlString(),
                null,
                engine.state,
            )
        }
    }

    /** [org.opencds.cqf.cql.engine.elm.execution.DurationBetweenEvaluator.evaluate] */
    @Test
    fun duration() {
        // DateTime(2005) and DateTime(2010) are both uncertain through milliseconds (#1938)
        var value = engine.expression(library, "DateTimeDurationBetweenYear")
        assertIs<Interval>(value)
        assertEquals(4.toCqlInteger(), value.start)
        assertEquals(5.toCqlInteger(), value.end)

        value = engine.expression(library, "DateTimeDurationBetweenUncertainInterval")
        assertIs<Interval>(value)
        assertEquals(16.toCqlInteger(), value.start)
        assertEquals(44.toCqlInteger(), value.end)

        value = engine.expression(library, "DateTimeDurationBetweenUncertainInterval2")
        assertIs<Interval>(value)
        assertEquals(4.toCqlInteger(), value.start)
        assertEquals(16.toCqlInteger(), value.end)

        //        assertThat(((Uncertainty)result).getUncertaintyInterval(), is(new Interval(5,
        // true, 17, true)));
        value = engine.expression(library, "DateTimeDurationBetweenUncertainAdd")
        assertIs<Interval>(value)
        assertEquals(32.toCqlInteger(), value.start)
        assertEquals(88.toCqlInteger(), value.end)

        // The result of arithmetic on uncertainties ranges over every pair of values from the two
        // operands: [16, 44] - [4, 16] is [16 - 16, 44 - 4]
        value = engine.expression(library, "DateTimeDurationBetweenUncertainSubtract")
        assertIs<Interval>(value)
        assertEquals(0.toCqlInteger(), value.start)
        assertEquals(40.toCqlInteger(), value.end)
        assertTrue(value.isUncertain)

        value = engine.expression(library, "DateTimeDurationBetweenUncertainMultiply")
        assertIs<Interval>(value)
        assertEquals(256.toCqlInteger(), value.start)
        assertEquals(1936.toCqlInteger(), value.end)

        // [16, 44] div [4, 16] is [16 div 16, 44 div 4]
        value = engine.expression(library, "DateTimeDurationBetweenUncertainDiv")
        assertIs<Interval>(value)
        assertEquals(1.toCqlInteger(), value.start)
        assertEquals(11.toCqlInteger(), value.end)
        assertTrue(value.isUncertain)

        // [16, 44] - [58, 89] is [16 - 89, 44 - 58]
        value = engine.expression(library, "DateTimeDurationBetweenUncertainSubtractInverted")
        assertIs<Interval>(value)
        assertEquals((-73).toCqlInteger(), value.start)
        assertEquals((-14).toCqlInteger(), value.end)

        value = engine.expression(library, "DurationInDaysA")
        assertEquals(Integer.ONE, value)

        value = engine.expression(library, "DurationInDaysAA")
        assertEquals(Integer.ONE, value)
    }

    /** [org.opencds.cqf.cql.engine.elm.execution.NowEvaluator.evaluate] */
    @Test
    fun now() {
        val evaluationDateTime = DateTime(bigDecimalZoneOffset, 2016, 6, 10, 5, 5, 4, 999)
        val value =
            engine.expression(library, "Issue34A", evaluationDateTime.dateTime.toZonedDateTime())
        assertTrue(EquivalentEvaluator.equivalent(value, evaluationDateTime).value == true)
        assertEquals((value as DateTime).dateTime.offset, evaluationDateTime.dateTime.offset)
    }

    /** [org.opencds.cqf.cql.engine.elm.execution.TimeOfDayEvaluator.evaluate] */
    @Test
    fun timeOfDay() {
        // TODO: uncomment once Time(x,x,x,x,x) format is fixed
        // Context context = new Context(library);
        // var value = engine.expression(library, "TimeOfDayTest").value;
        // assertThat(((Time)result).getPartial().getValue(0), is(10));
    }

    /** [org.opencds.cqf.cql.engine.elm.execution.TodayEvaluator.evaluate] */
    @Test
    fun today() {
        //        context = new Context(library, new DateTime(TemporalHelper.getDefaultOffset(),
        // 2016, 6, 10, 5, 5, 4,
        // 999));
        //        value = engine.expression(library, "Issue34B").value;
        //        Assertions.assertTrue(EquivalentEvaluator.equivalent(value, new DateTime(null,
        // 2016, 6, 10)));
        //        Assertions.assertTrue(((DateTime)
        // result).getDateTime().getOffset().equals(TemporalHelper.getDefaultZoneOffset()));
    }

    @Test
    fun defaultTimezoneOffset() {
        // Disable expression caching so that we can re-evaluate the same expression in different
        // time zones
        val engine = CqlEngine(environment!!, mutableSetOf())

        for (zoneId in
            mutableListOf<String?>("America/New_York", "Europe/London", "Pacific/Auckland")) {
            val evaluationZonedDateTime =
                ZonedDateTime.of(2024, 10, 3, 15, 54, 0, 0, ZoneId.of(zoneId))

            // Issue1420 calculates the difference in hours between `DateTime(y, m, d, h, m, s, ms)`
            // and
            // `DateTime(y, m, d, h, m, s, ms, 0)`, so it returns the timezone offset of the first
            // DateTime.
            // The first DateTime should have the timezone offset of the evaluation request as per
            // the spec.
            // CQL also has `timezoneoffset from DateTime(...)` but here we are testing a more
            // complex scenario.
            val value = engine.expression(library, "Issue1420", evaluationZonedDateTime)
            val expected = evaluationZonedDateTime.offset.totalSeconds / 3600
            assertEquals(expected.toCqlInteger(), value)
        }
    }

    companion object {
        private val library = VersionedIdentifier().withId("CqlDateTimeOperatorsTest")
    }
}
