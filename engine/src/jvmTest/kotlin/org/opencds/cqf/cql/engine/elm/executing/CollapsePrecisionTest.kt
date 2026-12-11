package org.opencds.cqf.cql.engine.elm.executing

import kotlin.test.assertEquals
import org.hl7.elm.r1.VersionedIdentifier
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.opencds.cqf.cql.engine.execution.CqlEngine
import org.opencds.cqf.cql.engine.execution.CqlTestBase
import org.opencds.cqf.cql.engine.execution.Environment
import org.opencds.cqf.cql.engine.execution.MapLibrarySourceProvider

/**
 * Collapse compares Date intervals at a precision a Date has (#1965): Date and Time reject a
 * comparison precision their type doesn't have, and Collapse chooses the precision itself.
 */
@Suppress("MaxLineLength")
class CollapsePrecisionTest : CqlTestBase() {
    private fun evaluate(cql: String): String {
        val manager = libraryManager
        manager.librarySourceLoader.registerProvider(
            MapLibrarySourceProvider(
                mutableMapOf(VersionedIdentifier().withId("T") to "library T\ndefine X: $cql")
            )
        )
        return CqlEngine(Environment(manager))
            .evaluate { library("T") { expressions("X") } }
            .onlyResultOrThrow["X"]!!
            .value
            .toString()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value =
            [
                // A per of more than one unit compares at the finest precision of the point type
                "(collapse { Interval[@2018-01-01, @2018-01-05], Interval[@2018-01-08, @2018-01-10] } per 3 days) = { Interval[@2018-01-01, @2018-01-10] } | true",
                "(collapse { Interval[@2018-01-01, @2018-01-05], Interval[@2018-01-12, @2018-01-15] } per 3 days) = { Interval[@2018-01-01, @2018-01-05], Interval[@2018-01-12, @2018-01-15] } | true",
                // A time unit for Date intervals compares at day
                "(collapse { Interval[@2018-01-01, @2018-01-05], Interval[@2018-01-06, @2018-01-10] } per 1 hour) = { Interval[@2018-01-01, @2018-01-10] } | true",
                "(collapse { Interval[@2018-01-01, @2018-01-05], Interval[@2018-01-08, @2018-01-10] } per 1 hour) = { Interval[@2018-01-01, @2018-01-05], Interval[@2018-01-08, @2018-01-10] } | true",
                // Time intervals are unchanged
                "(collapse { Interval[@T10:00, @T11:00], Interval[@T12:00, @T13:00] } per 2 hours) = { Interval[@T10:00, @T13:00] } | true",
                "(collapse { Interval[@T10:00, @T11:00], Interval[@T12:00, @T13:00] } per 1 hour) = { Interval[@T10:00, @T13:00] } | true",
                "(collapse { Interval[@T10:00, @T11:00], Interval[@T13:00, @T14:00] } per 1 hour) = { Interval[@T10:00, @T11:00], Interval[@T13:00, @T14:00] } | true",
            ],
    )
    fun collapseDateAndTimeIntervals(cql: String, expected: String) {
        assertEquals(expected, evaluate(cql), cql)
    }
}
