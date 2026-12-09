package org.opencds.cqf.cql.engine.execution

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.Interval

/** Converting a null interval to another point type gives null, not Interval[null, null]. */
internal class Issue1871 : CqlTestBase() {
    @Test
    fun nullIntervalConversionStaysNull() {
        val results = engine.evaluate { library("Issue1871") }.onlyResultOrThrow

        assertNull(results["Null Literal Converted"]!!.value)
        assertNull(results["Null Operand Converted"]!!.value)
        assertNull(results["Null Else Literal"]!!.value)
        assertNull(results["Null Else Reference"]!!.value)

        val converted = results["Non-null Operand Converted"]!!.value as Interval
        assertEquals(0, BigDecimal("1").compareTo((converted.low as Decimal).value))
        assertEquals(0, BigDecimal("5").compareTo((converted.high as Decimal).value))
        assertTrue(converted.lowClosed)
        assertFalse(converted.highClosed)
    }
}
