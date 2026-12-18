package org.opencds.cqf.cql.engine.util

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import org.apache.commons.lang3.StringUtils

class StringUtilsSplitTest {
    /**
     * [#1870](https://github.com/cqframework/clinical_quality_language/issues/1870): The JVM used
     * Apache Commons Lang `StringUtils.split` before `stringUtilsSplit` was implemented for all
     * platforms. For a one-character separator, the two must keep returning the same results.
     * `StringUtils.split` treats a longer separator as a set of characters, which
     * [#2026](https://github.com/cqframework/clinical_quality_language/issues/2026) changes.
     */
    @Test
    fun matchesApacheCommonsStringUtilsSplitForOneCharacterSeparator() {
        val characters = "ab,;/ é"
        val random = Random(1870)
        fun randomString(maxLength: Int) = buildString {
            repeat(random.nextInt(maxLength + 1)) {
                append(characters[random.nextInt(characters.length)])
            }
        }

        repeat(10_000) {
            val string = randomString(12)
            val separator = characters[random.nextInt(characters.length)].toString()
            assertContentEquals(
                StringUtils.split(string, separator),
                stringUtilsSplit(string, separator),
                "string: \"$string\", separator: \"$separator\"",
            )
        }
    }

    /**
     * [#2026](https://github.com/cqframework/clinical_quality_language/issues/2026): A separator of
     * more than one character matches as a whole string, not as a set of characters.
     */
    @Test
    fun matchesMultiCharacterSeparatorAsWholeString() {
        assertContentEquals(arrayOf("A", "B", "C"), stringUtilsSplit("A--B--C", "--"))
        assertContentEquals(arrayOf("A", "B:C"), stringUtilsSplit("A::B:C", "::"))
        assertContentEquals(arrayOf("X", "YbaZ"), stringUtilsSplit("XabYbaZ", "ab"))
        assertContentEquals(arrayOf("a-b"), stringUtilsSplit("a-b", "ab"))
        // Appearances are matched from the left and don't overlap
        assertContentEquals(arrayOf("A", ":B"), stringUtilsSplit("A:::B", "::"))
        // Empty parts are still dropped
        assertContentEquals(arrayOf("a", "b"), stringUtilsSplit("::a::::b::", "::"))
    }
}
