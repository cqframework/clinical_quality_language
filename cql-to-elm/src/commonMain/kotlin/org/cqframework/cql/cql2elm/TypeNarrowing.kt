package org.cqframework.cql.cql2elm

import org.cqframework.cql.cql2elm.tracking.Trackable.resultType
import org.cqframework.cql.cql2elm.utils.IdentityHashMap
import org.hl7.cql.model.ChoiceType
import org.hl7.cql.model.DataType
import org.hl7.cql.model.ListType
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
 * The references whose type a condition in force has tested, where they aren't narrowed, and the
 * types of a choice that can reach them there: an alias in a query's return or aggregate clause
 * after `where X is T`, which only values of `T` reach, and `X` in the `else` of `if X is T`, or in
 * the items and `else` after a case item `when X is T`, which values of `T` don't reach. A property
 * is warned of only for the types that reach it (#719).
 */
internal class TestedReferences(private val keyOf: (Expression?) -> String?) {
    // A test that X is, or isn't, of a type
    private class Test(val key: String, val type: DataType, val passed: Boolean)

    private var tests: List<Test> = emptyList()

    /**
     * Builds [block] where only values that pass [condition] reach: those `X is T` tests, or that
     * an `and` with `X is T` among its terms does.
     */
    fun <T> passing(condition: Expression?, block: () -> T): T =
        with(testsOf(condition, true), block)

    /** Builds [block] where only values that fail [conditions] reach: those `X is T` tests. */
    fun <T> failing(conditions: List<Expression?>, block: () -> T): T =
        with(conditions.flatMap { testsOf(it, false) }, block)

    /** Builds [block], a definition compiled on the way, with no references known as tested. */
    fun <T> none(block: () -> T): T {
        val saved = tests
        tests = emptyList()
        return try {
            block()
        } finally {
            tests = saved
        }
    }

    /**
     * Those of [types], the types of the choice [expression] is or is a list of, that can reach it,
     * as the tests in force say.
     */
    fun reaching(expression: Expression?, types: List<DataType>): List<DataType> {
        val key = if (tests.isEmpty()) null else keyOf(expression)
        return tests
            .filter { it.key == key }
            .fold(types) { reaching, test ->
                val tested = (test.type as? ListType)?.elementType ?: test.type
                if (test.passed) reaching.mapNotNull { passed(it, tested) }
                else reaching.filterNot { alwaysPasses(it, tested) }
            }
            .distinct()
    }

    private fun <T> with(more: List<Test>, block: () -> T): T {
        val saved = tests
        tests = saved + more
        return try {
            block()
        } finally {
            tests = saved
        }
    }

    private fun testsOf(condition: Expression?, passed: Boolean): List<Test> =
        when {
            condition is Is -> {
                val key = keyOf(condition.operand)
                val type = condition.isTypeSpecifier?.resultType
                if (key != null && type != null) listOf(Test(key, type, passed)) else emptyList()
            }
            passed && condition is And -> condition.operand.flatMap { testsOf(it, true) }
            else -> emptyList()
        }
}

// What a value of [type] that passes `is [tested]` is: [type] if it derives from [tested], [tested]
// if [tested] derives from it, else null, as no value of [type] passes
private fun passed(type: DataType, tested: DataType): DataType? =
    when {
        tested is ChoiceType -> tested.types.firstNotNullOfOrNull { passed(type, it) }
        type == tested || type.isSubTypeOf(tested) -> type
        tested.isSubTypeOf(type) -> tested
        else -> null
    }

// Whether every value of [type] passes `is [tested]`
private fun alwaysPasses(type: DataType, tested: DataType): Boolean =
    if (tested is ChoiceType) tested.types.any { alwaysPasses(type, it) }
    else type == tested || type.isSubTypeOf(tested)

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
