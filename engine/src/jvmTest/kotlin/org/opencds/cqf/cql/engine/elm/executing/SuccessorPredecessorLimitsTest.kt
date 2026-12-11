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
 * Successor and predecessor at the limits of a type are null, as the CQL specification requires,
 * and operators that use them internally still give the specified result.
 */
class SuccessorPredecessorLimitsTest : CqlTestBase() {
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
                // At the limits of the type, the result is null
                "successor of (maximum Integer) | null",
                "successor of (maximum Long) | null",
                "successor of (maximum Decimal) | null",
                "predecessor of (minimum Integer) | null",
                "predecessor of (minimum Long) | null",
                "predecessor of (minimum Decimal) | null",
                "successor of Quantity { value: maximum Decimal, unit: 'cm' } | null",
                "predecessor of Quantity { value: minimum Decimal, unit: 'cm' } | null",
                // Next to the limits, the result is the limit
                "successor of 2147483646 | 2147483647",
                "predecessor of -2147483647 | -2147483648",
                "successor of 9223372036854775806L | 9223372036854775807L",
                "predecessor of -9223372036854775807L | -9223372036854775808L",
                "(successor of 1.0 'cm') = 1.00000001 'cm' | true",
                // Size of an interval that ends at the maximum value can be represented
                "Size(Interval[1, 2147483647]) | 2147483647",
                "Size(Interval[1L, 9223372036854775807L]) | 9223372036854775807L",
                "Size(Interval[3, 7]) | 5",
                "Size(Interval[3, 8)) | 5",
                "Size(Interval[1.0, 2.0]) | 1.00000001",
                // Open boundaries next to the limits
                "start of Interval(2147483646, 2147483647] | 2147483647",
                "end of Interval[-2147483648, -2147483647) | -2147483648",
            ],
    )
    fun successorAndPredecessorAtLimits(cql: String, expected: String) {
        assertEquals(expected, evaluate(cql), cql)
    }
}
