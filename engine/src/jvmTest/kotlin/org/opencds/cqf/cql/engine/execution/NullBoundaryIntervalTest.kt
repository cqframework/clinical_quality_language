package org.opencds.cqf.cql.engine.execution

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.opencds.cqf.cql.engine.runtime.Boolean
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.anyTypeName
import org.opencds.cqf.cql.engine.runtime.dateTimeTypeName
import org.opencds.cqf.cql.engine.runtime.integerTypeName

/**
 * An interval with null boundaries is an interval, not null, whether its boundaries are closed,
 * open or half-open. Its boundaries stay null: Start and End give the minimum and maximum of the
 * point type for a closed null boundary.
 */
internal class NullBoundaryIntervalTest : CqlTestBase() {
    @Test
    fun nullBoundariesGiveAnInterval() {
        val results = engine.evaluate { library("NullBoundaryIntervalTest") }.onlyResultOrThrow

        val closed = results["Closed Integer"]!!.value as Interval
        assertNull(closed.low)
        assertNull(closed.high)
        assertTrue(closed.lowClosed)
        assertTrue(closed.highClosed)
        assertEquals(integerTypeName, closed.pointType)
        assertEquals("Interval[null, null]", closed.toString())

        val halfOpen = results["Half Open Integer"]!!.value as Interval
        assertNull(halfOpen.low)
        assertNull(halfOpen.high)
        assertTrue(halfOpen.lowClosed)
        assertFalse(halfOpen.highClosed)
        assertEquals(integerTypeName, halfOpen.pointType)

        val open = results["Open Integer"]!!.value as Interval
        assertFalse(open.lowClosed)
        assertFalse(open.highClosed)
        assertNull(open.start)
        assertNull(open.end)

        assertEquals(dateTimeTypeName, (results["Closed DateTime"]!!.value as Interval).pointType)

        val untyped = results["Untyped"]!!.value as Interval
        assertEquals(anyTypeName, untyped.pointType)
        assertNull(untyped.start)
        assertNull(untyped.end)

        assertEquals(Boolean.TRUE, results["Closed Integer Is Interval Of Integer"]!!.value)
        assertEquals(Boolean.FALSE, results["Closed Integer Is Interval Of Decimal"]!!.value)

        val missing = results["Missing Data"]!!.value as Interval
        assertNull(missing.low)
        assertNull(missing.high)
    }
}
