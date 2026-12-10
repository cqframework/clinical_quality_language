package org.hl7.cql.ast

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Identifies a location within a CQL source.
 *
 * [startIndex], [stopIndex] and [column] count UTF-16 code units, as `String` indices do on the JVM
 * and in JavaScript, so `source.substring(startIndex, stopIndex + 1)` is the located text. A
 * character outside the Basic Multilingual Plane, such as an emoji, counts as two. [stopIndex] is
 * the index of the last unit, the second of a surrogate pair if the text ends with one. [line]
 * counts from 1 and [column] from 0. A position that is not known is -1 or `null`.
 */
@Serializable
data class Locator(
    val sourceId: String? = null,
    val startIndex: Int = -1,
    val stopIndex: Int = -1,
    val line: Int? = null,
    val column: Int? = null,
) {
    companion object {
        val UNKNOWN = Locator()
    }
}

/** Base contract implemented by every AST node. */
interface AstNode {
    val locator: Locator
}

@Serializable
enum class ProblemSeverity {
    @SerialName("error") ERROR,
    @SerialName("warning") WARNING,
    @SerialName("info") INFO,
}

@Serializable
data class Problem(
    val message: String,
    override val locator: Locator = Locator.UNKNOWN,
    val severity: ProblemSeverity = ProblemSeverity.ERROR,
    /**
     * Whether the problem is a fault in the Builder rather than in the source: a part of the parse
     * tree it has no case for, which only a change to the grammar can produce.
     */
    val internal: Boolean = false,
) : AstNode

@Serializable data class LibraryResult(val library: Library, val problems: List<Problem>)

@Serializable data class ExpressionResult(val expression: Expression, val problems: List<Problem>)
