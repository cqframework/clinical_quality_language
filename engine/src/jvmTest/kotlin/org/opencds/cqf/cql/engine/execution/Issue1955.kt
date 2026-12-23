package org.opencds.cqf.cql.engine.execution

import kotlin.test.Test
import kotlin.test.assertEquals
import org.opencds.cqf.cql.engine.runtime.Boolean

/** An "or less" or "less than" offset with a precision compares both ends at that precision. */
internal class Issue1955 : CqlTestBase() {
    @Test
    fun offsetRangeUsesPrecision() {
        val results = engine.evaluate { library("Issue1955") }.onlyResultOrThrow

        assertEquals(Boolean.FALSE, results["Or Less Before Day, Later Same Day"]!!.value)
        assertEquals(Boolean.FALSE, results["Or Less Before Day, Earlier Same Day"]!!.value)
        assertEquals(Boolean.TRUE, results["Or Less Before Day, Day Before"]!!.value)
        assertEquals(Boolean.TRUE, results["Or Less Before Day, Offset Day"]!!.value)
        assertEquals(Boolean.FALSE, results["Less Than Before Day, Offset Day"]!!.value)
        assertEquals(Boolean.TRUE, results["Less Than On Or Before Day, Same Day"]!!.value)

        assertEquals(Boolean.FALSE, results["Or Less After Day, Earlier Same Day"]!!.value)
        assertEquals(Boolean.TRUE, results["Or Less After Day, Day After"]!!.value)
        assertEquals(Boolean.TRUE, results["Or Less After Day, Offset Day"]!!.value)
        assertEquals(Boolean.FALSE, results["Less Than After Day, Offset Day"]!!.value)

        assertEquals(Boolean.FALSE, results["Date Or Less Before Month, Same Month"]!!.value)

        assertEquals(Boolean.FALSE, results["Interval Ends Or Less Before Day, Same Day"]!!.value)
    }
}
