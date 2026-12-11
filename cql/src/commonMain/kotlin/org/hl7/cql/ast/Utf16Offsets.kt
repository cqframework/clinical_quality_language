package org.hl7.cql.ast

import org.antlr.v4.kotlinruntime.CommonToken
import org.antlr.v4.kotlinruntime.Token

/**
 * Converts the positions the ANTLR runtime gives, which count code points, into UTF-16 positions in
 * [text], which is what [Locator] uses. The two differ after a character outside the Basic
 * Multilingual Plane, such as an emoji, which is one code point and two UTF-16 units.
 */
internal class Utf16Offsets(private val text: String) {

    /** The UTF-16 index of each code point, then of the end; `null` if they are the same. */
    private val indices: IntArray? =
        if (text.none { it.isHighSurrogate() }) null
        else {
            val result = mutableListOf<Int>()
            var i = 0
            while (i < text.length) {
                result += i
                i += if (text[i].isHighSurrogate() && i + 1 < text.length) 2 else 1
            }
            result += text.length
            result.toIntArray()
        }

    /** The UTF-16 index of the code point at [codePoint], or [codePoint] itself if negative. */
    fun index(codePoint: Int): Int {
        val indices = indices ?: return codePoint
        return when {
            codePoint < 0 -> codePoint
            codePoint < indices.size -> indices[codePoint]
            else -> text.length + codePoint - indices.lastIndex
        }
    }

    /**
     * The UTF-16 index of the last unit of the code point at [codePoint], for a stop index, so that
     * `text.substring(start, stop + 1)` is the whole text from start to stop, a final emoji
     * included.
     */
    fun stop(codePoint: Int): Int = if (codePoint < 0) codePoint else index(codePoint + 1) - 1

    /** The UTF-16 column of the code point at [codePoint], which is at code-point [column]. */
    fun column(codePoint: Int, column: Int): Int =
        if (codePoint < 0 || column < 0) column else index(codePoint) - index(codePoint - column)

    /**
     * Moves [token], lexed from [text], to UTF-16 positions in the text [text] starts at [offset]
     * of, [lines] lines down. The token must keep its own text (see
     * [org.antlr.v4.kotlinruntime.CommonTokenFactory]), since its positions no longer index the
     * stream it was lexed from.
     */
    fun place(token: Token, offset: Int = 0, lines: Int = 0): Token =
        (token as CommonToken).apply {
            val start = startIndex
            charPositionInLine = column(start, charPositionInLine)
            startIndex = index(start) + offset
            stopIndex = stop(stopIndex) + offset
            line += lines
        }
}
