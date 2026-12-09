package org.cqframework.cql.cql2elm

import org.cqframework.cql.cql2elm.tracking.Trackable.resultType
import org.cqframework.cql.cql2elm.utils.IdentityHashMap
import org.hl7.cql.model.ChoiceType
import org.hl7.cql.model.DataType
import org.hl7.elm.r1.AliasRef
import org.hl7.elm.r1.And
import org.hl7.elm.r1.As
import org.hl7.elm.r1.Expression
import org.hl7.elm.r1.ExpressionRef
import org.hl7.elm.r1.FunctionRef
import org.hl7.elm.r1.Is
import org.hl7.elm.r1.OperandRef
import org.hl7.elm.r1.ParameterRef
import org.hl7.elm.r1.Property
import org.hl7.elm.r1.QueryLetRef

/**
 * Where a condition tests a value's type, the value has that type (#720), at compatibility level
 * 2.0 (FHIR-60113). CQL 1.5.3 has no such rule: a reference has its declared type everywhere, and
 * an explicit `as` is needed, so before 2.0 nothing is narrowed.
 *
 * In the `then` of a `case` item or an `if` whose condition is `X is T`, or a conjunction with `X
 * is T` among its terms, a reference to `X` is taken as `X as T`. `X` is an operand, alias, let,
 * expression or parameter, a property path from one, or a function call on them (such as the
 * conversion a model maps a property through), so the reference means the same value as the one
 * tested:
 * ```
 * case
 *   when vaccination is Immunization then vaccination.vaccineCode
 *   when vaccination is Procedure then vaccination.code
 * end
 * ```
 *
 * An `is` or `as` applied to a narrowed reference applies to the reference itself, so writing the
 * cast explicitly gives the same ELM as before, and testing for another type still compiles.
 */
internal class TypeNarrowing(private val builder: LibraryBuilder) {
    private class Narrowing(val key: String, val type: DataType)

    private var narrowings: List<Narrowing> = emptyList()
    private val casts = IdentityHashMap<As, Boolean>()

    /** Builds [block] with the references [condition] tests narrowed to the types it tests. */
    fun <T> within(condition: Expression?, block: () -> T): T {
        val saved = narrowings
        narrowings = if (builder.isCompatibleWith("2.0")) saved + narrowingsOf(condition) else saved
        return try {
            block()
        } finally {
            narrowings = saved
        }
    }

    /** Builds [block], a definition compiled on the way, with no references narrowed. */
    fun <T> without(block: () -> T): T {
        val saved = narrowings
        narrowings = emptyList()
        return try {
            block()
        } finally {
            narrowings = saved
        }
    }

    /** The reference [expression] cast to the type it is narrowed to, else [expression] itself. */
    fun narrow(expression: Expression?): Expression? {
        val key = keyOf(expression)
        val narrowing = key?.let { k -> narrowings.lastOrNull { it.key == k } }
        return if (narrowing == null) expression
        else builder.buildAs(expression, narrowing.type).also { casts[it] = true }
    }

    fun isCast(expression: Expression?): Boolean = expression is As && casts[expression] != null

    /**
     * The reference a narrowing cast was applied to, standing in for the cast in the ELM, else
     * [expression] itself.
     */
    fun discard(expression: Expression?): Expression? =
        if (isCast(expression)) {
            // Annotations point to the cast, by its localId
            (expression as As).operand!!.also { it.localId = expression.localId }
        } else expression

    private fun unwrap(expression: Expression?): Expression? =
        if (isCast(expression)) (expression as As).operand else expression

    /**
     * The reference a narrowing cast [expression] was applied to, when its declared type already
     * fits [type], else null.
     */
    fun declared(expression: Expression, type: DataType): Expression? =
        unwrap(expression)
            ?.takeIf { it !== expression }
            ?.takeIf { reference -> reference.resultType?.let { fits(it, type) } == true }
            ?.let { discard(expression) }

    private fun narrowingsOf(condition: Expression?): List<Narrowing> =
        when (condition) {
            is And -> condition.operand.flatMap { narrowingsOf(it) }
            is Is -> listOfNotNull(narrowingOf(condition))
            else -> emptyList()
        }

    // Only a test for a narrower type than the reference's declared type narrows
    private fun narrowingOf(test: Is): Narrowing? {
        val reference = unwrap(test.operand)
        val key = keyOf(reference) ?: return null
        val type = test.isTypeSpecifier?.resultType
        val narrows = type != null && reference?.resultType?.isSubTypeOf(type) == false
        return if (narrows) Narrowing(key, type!!) else null
    }

    /**
     * What a reference refers to, the same for two references to the same value, or null when
     * [expression], perhaps through narrowing casts, isn't a reference.
     */
    private fun keyOf(expression: Expression?): String? =
        when (val e = unwrap(expression)) {
            is OperandRef -> "operand ${e.name}"
            is AliasRef -> "alias ${e.name}"
            is QueryLetRef -> "let ${e.name}"
            is ParameterRef -> "parameter ${e.libraryName}.${e.name}"
            // A function is deterministic, so a call on references is a value too: a property a
            // model maps to a System type is reached through one, as FHIRHelpers.ToValue(X.p)
            is FunctionRef ->
                e.operand
                    .map { keyOf(it) ?: return null }
                    .joinToString(", ", "call ${e.libraryName}.${e.name}(", ")")
            is ExpressionRef -> "expression ${e.libraryName}.${e.name}"
            is Property ->
                if (e.source == null) "${e.scope}.${e.path}"
                else keyOf(e.source)?.let { "($it).${e.path}" }
            else -> null
        }
}

// Whether a value of the declared type goes where the type is expected with no cast
private fun fits(declared: DataType, type: DataType): Boolean =
    declared == type ||
        declared.isSubTypeOf(type) ||
        (declared is ChoiceType && type is ChoiceType && declared.isSubSetOf(type))
