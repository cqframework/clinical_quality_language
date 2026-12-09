package org.cqframework.cql.cql2elm

import org.hl7.cql.model.ChoiceType
import org.hl7.cql.model.DataType

/**
 * Overloads of a function where one takes a choice and the other takes only some of its types
 * (#1336), such as `Foo(Integer)` and `Foo(Choice<Integer, Decimal>)`.
 *
 * Such overloads are legal, but which of them a value reaches depends on the type the argument is
 * declared with, not the value's: `Foo(5)` calls `Foo(Integer)`, while an Integer held in a
 * `Choice<Integer, Decimal>` calls the choice overload. The translator warns where the second of
 * the two is defined.
 */
internal object ChoiceOverloads {
    /**
     * Whether [wider] takes every argument list [narrower] takes, and more because at least one of
     * its parameters is a choice that includes the other's type without being equal to it.
     */
    fun includes(wider: List<DataType>, narrower: List<DataType>): Boolean =
        wider.size == narrower.size &&
            wider.zip(narrower).all { (w, n) -> w == n || n.isSubTypeOf(w) || inChoice(w, n) } &&
            wider.zip(narrower).any { (w, n) -> w != n && inChoice(w, n) }

    // Whether the choice [wider] includes [narrower], a type or a choice of fewer types
    private fun inChoice(wider: DataType, narrower: DataType): Boolean =
        wider is ChoiceType &&
            when (narrower) {
                is ChoiceType -> narrower.isSubSetOf(wider)
                else -> wider.types.any { narrower.isSubTypeOf(it) }
            }

    fun message(name: String, wider: List<DataType>, narrower: List<DataType>): String =
        "${signature(name, wider)} overlaps ${signature(name, narrower)}: a value of a type " +
            "both take reaches ${signature(name, narrower)} when the argument is declared with " +
            "that type, but ${signature(name, wider)} when it is declared as the choice. " +
            "Consider giving the overloads different names, or removing the narrower one."

    private fun signature(name: String, types: List<DataType>): String =
        types.joinToString(", ", "$name(", ")")
}
