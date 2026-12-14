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
 *
 * An alias or let is known by the query source or let clause that declares it, not by its name: a
 * query in the branch that declares the same name, hiding the tested one, refers to another value,
 * which is not narrowed.
 */
internal class TypeNarrowing(private val builder: LibraryBuilder) {
    private class Narrowing(val key: String, val type: DataType)

    private var narrowings: List<Narrowing> = emptyList()
    private val casts = IdentityHashMap<As, Boolean>()
    private val declarations = Declarations()

    /** References whose type has been tested where they aren't narrowed: see [TestedReferences]. */
    val tested = TestedReferences(::keyOf)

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
            is AliasRef -> declarations.key("alias", e.name, builder::resolveAlias)
            is QueryLetRef -> declarations.key("let", e.name, builder::resolveQueryLet)
            is ParameterRef -> "parameter ${e.libraryName}.${e.name}"
            // A function is deterministic, so a call on references is a value too: a property a
            // model maps to a System type is reached through one, as FHIRHelpers.ToValue(X.p)
            is FunctionRef ->
                e.operand
                    .map { keyOf(it) ?: return null }
                    .joinToString(", ", "call ${e.libraryName}.${e.name}(", ")")
            is ExpressionRef -> "expression ${e.libraryName}.${e.name}"
            is Property ->
                // A property with no source is on the alias its scope names
                if (e.source == null)
                    "${declarations.key("alias", e.scope, builder::resolveAlias)}.${e.path}"
                else keyOf(e.source)?.let { "($it).${e.path}" }
            else -> null
        }
}

/**
 * The references whose type a condition in force has tested, where they aren't narrowed: an alias
 * in a query's return or aggregate clause after `where X is T`, and `X` in the `else` of `if X is
 * T`, or in the items and `else` after a case item `when X is T`. A property only some of a
 * choice's types have is expected of them, as the test shows, so it isn't warned of (#719).
 */
internal class TestedReferences(private val keyOf: (Expression?) -> String?) {
    private var keys: Set<String> = emptySet()

    /**
     * Builds [block] with the references [conditions] test known as tested: by `X is T`, or, if
     * [conjunctions], by an `and` with `X is T` among its terms.
     */
    fun <T> after(conditions: List<Expression?>, conjunctions: Boolean, block: () -> T): T {
        val saved = keys
        keys = saved + conditions.flatMap { testsOf(it, conjunctions) }
        return try {
            block()
        } finally {
            keys = saved
        }
    }

    /** Builds [block], a definition compiled on the way, with no references known as tested. */
    fun <T> none(block: () -> T): T {
        val saved = keys
        keys = emptySet()
        return try {
            block()
        } finally {
            keys = saved
        }
    }

    operator fun contains(expression: Expression?): Boolean =
        keys.isNotEmpty() && keyOf(expression) in keys

    private fun testsOf(condition: Expression?, conjunctions: Boolean): List<String> =
        when {
            condition is Is -> listOfNotNull(keyOf(condition.operand))
            conjunctions && condition is And -> condition.operand.flatMap { testsOf(it, true) }
            else -> emptyList()
        }
}

/**
 * Keys for aliases and lets that tell apart two of the same name: each query source or let clause
 * that declares one has its own number.
 */
private class Declarations {
    private val numbers = IdentityHashMap<Any, Int>()
    private var next = 0

    /** The key of the alias or let [name], by the declaration in scope that [resolve] finds. */
    fun key(kind: String, name: String?, resolve: (String) -> Any?): String {
        val declaration = name?.let(resolve) ?: return "$kind $name"
        return "$kind $name #${numbers.getOrPut(declaration) { next++ }}"
    }
}

// Whether a value of the declared type goes where the type is expected with no cast
private fun fits(declared: DataType, type: DataType): Boolean =
    declared == type ||
        declared.isSubTypeOf(type) ||
        (declared is ChoiceType && type is ChoiceType && declared.isSubSetOf(type))
