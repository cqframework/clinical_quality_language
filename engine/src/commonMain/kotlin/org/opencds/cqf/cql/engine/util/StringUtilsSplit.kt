package org.opencds.cqf.cql.engine.util

/**
 * Splits [string] at every appearance of [separator], matched as a whole string from left to right,
 * and drops empty parts. For example, splitting `",a,,b,"` on `","` gives `["a", "b"]`, and
 * splitting `"A::B:C"` on `"::"` gives `["A", "B:C"]`. [separator] must not be empty.
 */
fun stringUtilsSplit(string: String, separator: String): Array<String> {
    require(separator.isNotEmpty()) { "separator must not be empty" }
    return string.split(separator).filter { it.isNotEmpty() }.toTypedArray()
}
