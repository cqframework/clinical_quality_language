package org.opencds.cqf.cql.engine.elm.executing

import kotlin.test.assertEquals
import org.hl7.elm.r1.VersionedIdentifier
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.opencds.cqf.cql.engine.execution.CqlEngine
import org.opencds.cqf.cql.engine.execution.CqlTestBase
import org.opencds.cqf.cql.engine.execution.Environment
import org.opencds.cqf.cql.engine.execution.MapLibrarySourceProvider
import org.opencds.cqf.cql.engine.runtime.toCqlInteger
import org.opencds.cqf.cql.engine.runtime.toCqlList

/** Operator behavior the CQL specification requires and the engine previously got wrong. */
class OperatorSpecConformanceTest : CqlTestBase() {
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
                // Arithmetic that cannot be represented is null rather than overflowed
                "(maximum Integer) + 1 | null",
                "(minimum Integer) - 1 | null",
                "(maximum Integer) * 2 | null",
                "-(minimum Integer) | null",
                "Abs(minimum Integer) | null",
                "(maximum Long) + 1L | null",
                "(minimum Long) - 1L | null",
                "(maximum Long) * 2L | null",
                "(minimum Long) * -1L | null",
                "-(minimum Long) | null",
                "Abs(minimum Long) | null",
                "(maximum Integer) - 1 + 1 | 2147483647",
                "(minimum Long) + 1L - 1L | -9223372036854775808L",
                "-(maximum Long) | -9223372036854775807L",
                "Product({ 65536, 65536 }) | null",
                // ToInteger and ToLong accept only (+|-)?#0
                "ToInteger('1.0') | null",
                "ToInteger('+12') | 12",
                "ToInteger('2147483648') | null",
                "ConvertsToInteger('1.0') | false",
                "ToLong('1.0') | null",
                "ToLong('-12') | -12L",
                "ConvertsToLong('1.0') | false",
                // ToInteger(Long) is null when the value is out of range
                "ToInteger(12L) | 12",
                "ToInteger(2147483648L) | null",
                "ConvertsToInteger(2147483648L) | false",
                "ConvertsToInteger(12L) | true",
                // IndexOf uses equality, not equivalence
                "IndexOf({ 'a', 'B' }, 'b') | -1",
                "IndexOf({ 1 'm', 1.1 'm' }, 1.1 'm') | 1",
                "IndexOf({ 1, null }, null) | null",
                // An empty pattern is last found at the end of the string
                "LastPositionOf('', 'Say hi to Ohio!') | 15",
                "LastPositionOf('hi', 'Say hi to Ohio!') | 11",
                // Product ignores null elements, as the other aggregates do
                "Product({ 5, 4, null }) | 20",
                "Product({ null as Integer, null }) | null",
                // A sum that overflows is null rather than restarting from the next element
                "Sum({ 2147483647, 1, 5 }) | null",
                "Sum({ 9223372036854775807L, 1L, 5L }) | null",
                "Sum({ 2147483647, -1, 1 }) | 2147483647",
                // Expand near the maximum keeps the intervals that fit
                "(expand { Interval[2147483640, 2147483646] } per 5 '1') = " +
                    "{ Interval[2147483640, 2147483644] } | true",
                "(expand { Interval[2147483645, 2147483646] } per 1 '1') = " +
                    "{ Interval[2147483645, 2147483645], Interval[2147483646, 2147483646] } | true",
                "Count(expand { Interval[2147483645, 2147483646] } per 5 '1') | 0",
                // Expand of an interval that ends at the maximum does not overflow
                "(expand { Interval[2147483640, 2147483647] } per 5 '1') = " +
                    "{ Interval[2147483640, 2147483644] } | true",
                "(expand { Interval[2147483643, 2147483647] } per 5 '1') = " +
                    "{ Interval[2147483643, 2147483647] } | true",
                "(expand Interval[2147483645, 2147483647] per 1 '1') = " +
                    "{ 2147483645, 2147483646, 2147483647 } | true",
                "(expand { Interval[9223372036854775805L, 9223372036854775807L] } per 3 '1') = " +
                    "{ Interval[9223372036854775805L, 9223372036854775807L] } | true",
                "(expand { Interval[1, 10] } per 3 '1') = " +
                    "{ Interval[1, 3], Interval[4, 6], Interval[7, 9] } | true",
                // Expand of an interval that starts at the minimum
                "(expand { Interval[-2147483648, -2147483646] } per 2 '1') = " +
                    "{ Interval[-2147483648, -2147483647] } | true",
                "(expand Interval[-2147483648, -2147483647] per 1 '1') = " +
                    "{ -2147483648, -2147483647 } | true",
                // Time arithmetic wraps past midnight, so an interval that would end after
                // midnight does not fit, whether it is the first interval or a later one
                "(expand { Interval[@T20:00, @T23:00] } per 3 hours) = " +
                    "{ Interval[@T20, @T22] } | true",
                "(expand { Interval[@T20:00, @T23:59] } per 3 hours) = " +
                    "{ Interval[@T20, @T22] } | true",
                "(expand Interval[@T20:00, @T23:00] per 3 hours) = { @T20 } | true",
                "Count(expand { Interval[@T22:00, @T23:30] } per 3 hours) | 0",
                "(expand { Interval[@T20:00, @T23:59:59.999] } per 1 hour) = " +
                    "{ Interval[@T20, @T20], Interval[@T21, @T21], Interval[@T22, @T22], " +
                    "Interval[@T23, @T23] } | true",
                // A step of a day or more wraps past midnight and can land after its start, and
                // no Time interval can hold one
                "Count(expand { Interval[@T01:00, @T23:00] } per 25 hours) | 0",
                "Count(expand { Interval[@T00:00, @T23:59] } per 1440 minutes) | 0",
                "Count(expand Interval[@T01:00, @T23:00] per 25 hours) | 0",
                "(expand { Interval[@T00:00, @T23:00] } per 23 hours) = " +
                    "{ Interval[@T00, @T22] } | true",
                // Date and DateTime arithmetic past the year 9999 throws rather than returning
                // null, so an interval that would end after the maximum does not fit
                "(expand { Interval[@9999-12-29, @9999-12-31] } per 1 day) = " +
                    "{ Interval[@9999-12-29, @9999-12-29], Interval[@9999-12-30, @9999-12-30], " +
                    "Interval[@9999-12-31, @9999-12-31] } | true",
                "(expand { Interval[@9999-12-28, @9999-12-31] } per 2 days) = " +
                    "{ Interval[@9999-12-28, @9999-12-29], " +
                    "Interval[@9999-12-30, @9999-12-31] } | true",
                "(expand { Interval[@9999-12-29, @9999-12-30] } per 1 day) = " +
                    "{ Interval[@9999-12-29, @9999-12-29], " +
                    "Interval[@9999-12-30, @9999-12-30] } | true",
                "(expand { Interval[@9999-12-31T22:00, @9999-12-31T23:59] } per 1 hour) = " +
                    "{ Interval[@9999-12-31T22, @9999-12-31T22], " +
                    "Interval[@9999-12-31T23, @9999-12-31T23] } | true",
                "(expand { Interval[@9999-12-01, @9999-12-31] } per 1 month) = " +
                    "{ Interval[@9999-12, @9999-12] } | true",
                // The size of the whole Integer range cannot be represented
                "Size(Interval[-2147483648, 2147483647]) | null",
                // Truncated division and power that overflow are null
                "(minimum Integer) div -1 | null",
                "(minimum Long) div -1L | null",
                "(minimum Integer) div 1 | -2147483648",
                "2 ^ 31 | null",
                "2 ^ 30 | 1073741824",
                "-2 ^ 31 | -2147483648",
                "2L ^ 64L | null",
                "2L ^ 62L | 4611686018427387904L",
                "1 ^ 2000000000 | 1",
                "-1 ^ 3 | -1",
                "0 ^ 0 | 1",
                // Negative exponents give a Decimal, divided as the Divide operator does
                "2 ^ -2 | 0.25",
                "3 ^ -1 | 0.33333333",
                "0 ^ -1 | null",
                "2 ^ (minimum Integer) | 0.00000000",
                "(-1) ^ (minimum Integer) | 1.0",
                "2L ^ -2L | 0.25",
                "2L ^ -4294967297L | 0.00000000",
                "(-1L) ^ -4294967297L | -1.0",
                "0L ^ -4294967297L | null",
            ],
    )
    fun conformsToSpec(cql: String, expected: String) {
        assertEquals(expected, evaluate(cql), cql)
    }

    // CQL defines Median only for Decimal and Quantity, so the translator converts Integer lists
    // to Decimal. The engine's Integer branch is reachable only from ELM built some other way, so
    // it is tested directly.
    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value =
            [
                "2147483647, 2147483647 | 2147483647",
                "-2147483648, 2147483647 | 0",
                "-2147483648, -2147483648 | -2147483648",
                "1, 4 | 2",
                "-4, -1 | -2",
            ],
    )
    fun integerMedianDoesNotOverflow(values: String, expected: String) {
        val list = values.split(",").map { it.trim().toInt().toCqlInteger() }.toCqlList()
        assertEquals(expected, MedianEvaluator.median(list, null).toString(), values)
    }
}
