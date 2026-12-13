package org.opencds.cqf.cql.engine.elm.executing

/**
 * Integer and Long arithmetic that returns null instead of overflowing. CQL requires arithmetic
 * whose result cannot be represented to evaluate to null rather than wrap around.
 */
@Suppress("TooManyFunctions") // One function per operator and type, kept together on purpose
internal object CheckedArithmetic {
    private fun Long.toIntOrNull(): Int? =
        if (this in Int.MIN_VALUE..Int.MAX_VALUE) this.toInt() else null

    fun add(left: Int, right: Int): Int? = (left.toLong() + right).toIntOrNull()

    fun subtract(left: Int, right: Int): Int? = (left.toLong() - right).toIntOrNull()

    fun multiply(left: Int, right: Int): Int? = (left.toLong() * right).toIntOrNull()

    fun negate(value: Int): Int? = if (value == Int.MIN_VALUE) null else -value

    /** Truncated division. [right] must not be zero. Only minimum / -1 overflows. */
    fun divide(left: Int, right: Int): Int? =
        if (left == Int.MIN_VALUE && right == -1) null else left / right

    /** [base] raised to a non-negative [exponent]. */
    fun power(base: Int, exponent: Int): Int? {
        val result = power(base.toLong(), exponent.toLong()) ?: return null
        return result.toIntOrNull()
    }

    fun add(left: Long, right: Long): Long? {
        val result = left + right
        // Overflow when both operands have the same sign and the result's sign differs
        return if ((left xor result) and (right xor result) < 0) null else result
    }

    fun subtract(left: Long, right: Long): Long? {
        val result = left - right
        // Overflow when the operands' signs differ and the result's sign differs from the left
        return if ((left xor right) and (left xor result) < 0) null else result
    }

    fun multiply(left: Long, right: Long): Long? {
        val result = left * right
        // Dividing back recovers the left operand unless the product wrapped. That check itself
        // wraps for minimum * -1, so that case is tested on its own.
        val minTimesMinusOne = left == Long.MIN_VALUE && right == -1L
        val wrapped = right != 0L && result / right != left
        return if (minTimesMinusOne || wrapped) null else result
    }

    fun negate(value: Long): Long? = if (value == Long.MIN_VALUE) null else -value

    /** Truncated division. [right] must not be zero. Only minimum / -1 overflows. */
    fun divide(left: Long, right: Long): Long? =
        if (left == Long.MIN_VALUE && right == -1L) null else left / right

    /** [base] raised to a non-negative [exponent]. */
    fun power(base: Long, exponent: Long): Long? {
        require(exponent >= 0L) { "exponent must not be negative" }
        return when (base) {
            // These bases never overflow, and a large exponent would make the loop below slow
            0L -> if (exponent == 0L) 1L else 0L
            1L -> 1L
            -1L -> if (exponent % 2L == 0L) 1L else -1L
            else -> {
                // Any other base overflows within 64 multiplications, so the loop is short
                var result: Long? = 1L
                var remaining = exponent
                while (result != null && remaining > 0L) {
                    result = multiply(result, base)
                    remaining--
                }
                result
            }
        }
    }
}
