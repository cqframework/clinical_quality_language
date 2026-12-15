package org.cqframework.cql.cql2elm

import org.cqframework.cql.cql2elm.model.Conversion
import org.cqframework.cql.cql2elm.model.Invocation
import org.cqframework.cql.cql2elm.tracking.Trackable.resultType
import org.hl7.cql.model.ChoiceType
import org.hl7.cql.model.DataType
import org.hl7.elm.r1.Case
import org.hl7.elm.r1.Expression

/**
 * Calls whose argument is a choice that the chosen overload takes only some types of (#1872).
 *
 * At compatibility level 2.0 such a call is dispatched on the argument's type (FHIR-60112): each of
 * the choice's types is resolved on its own, and the call becomes a Case that tests the argument
 * with Is and, in each branch, calls the overload for that type; a null argument gets the call as
 * it resolved without dispatch, if it did. Before 2.0, as CQL 1.5.3 specifies, the call is resolved
 * once and an implicit cast gives null for the types the overload doesn't take. When some type has
 * no overload, before 2.0, or with dispatch disabled, the call is left as resolved and a warning
 * names those types, unless the parameter is itself a choice.
 */
internal class ChoiceDispatch(private val builder: LibraryBuilder) {
    val isEnabled: Boolean
        get() = builder.isChoiceDispatchEnabled

    /** The choice operands of [operands] that [invocation] does not take every type of. */
    fun uncovered(invocation: Invocation, operands: List<Expression>): Map<Int, List<DataType>> {
        val resolution =
            invocation.resolution?.takeIf { it.operator.libraryName != "System" }
                ?: return emptyMap()
        val parameters = resolution.operator.signature.operandTypes
        return operands
            .withIndex()
            .mapNotNull { (i, operand) ->
                val choice = operand.resultType as? ChoiceType ?: return@mapNotNull null
                val conversion = resolution.conversions.getOrNull(i)
                val missing = choice.types.filterNot { covers(conversion, it, parameters[i]) }
                if (missing.isEmpty()) null else i to missing
            }
            .toMap()
    }

    // Whether a call converting a choice argument with this conversion handles a value of this type
    private fun covers(conversion: Conversion?, type: DataType, parameter: DataType): Boolean =
        when (conversion) {
            // No conversion: the choice is a subtype of the parameter
            null -> true
            // A Case over each of the types it converts, each of which also takes its subtypes,
            // e.g. FHIRHelpers.ToQuantity(FHIR.Quantity) for a FHIR.Age
            is Conversion.ChoiceNarrowingCast ->
                type.isSubTypeOf(conversion.innerConversion.fromType) ||
                    conversion.alternativeConversions.any { type.isSubTypeOf(it.fromType) }
            // An As, which passes only the types that are already the parameter's, or one of a
            // choice parameter's
            is Conversion.Cast ->
                (if (parameter is ChoiceType) parameter.types else listOf(parameter)).any {
                    type.isSubTypeOf(it) || type.isCompatibleWith(it)
                }
            else -> true
        }

    /**
     * A Case that calls, for each type of [operand], that type's [branches] expression, and
     * [otherwise] for a value none of them takes, which is a null. [otherwise] is the call as it
     * resolved without dispatch, so that a null argument reaches the overload it did before, or
     * null when the call didn't resolve.
     */
    fun dispatch(
        operand: Expression,
        branches: List<Pair<DataType, Expression>>,
        otherwise: Expression?,
    ): Case {
        val resultTypes =
            (branches.map { it.second.resultType!! } + listOfNotNull(otherwise?.resultType))
                .distinct()
        val resultType = resultTypes.singleOrNull() ?: ChoiceType(resultTypes)
        val case = builder.objectFactory.createCase()
        for ((type, call) in branches) {
            case.caseItem.add(
                builder.objectFactory
                    .createCaseItem()
                    .withWhen(builder.buildIs(operand, type))
                    .withThen(call)
            )
        }
        case.withElse(otherwise ?: builder.buildNull(resultType))
        case.resultType = resultType
        return case
    }

    /**
     * Warns that the call gives null for the [missing] types of the choice [operand] at [index],
     * unless the parameter is itself a choice: passing a wider choice to a choice parameter is
     * established practice (FHIR's choice elements to a helper's), so it isn't warned of.
     */
    fun warn(
        functionName: String,
        invocation: Invocation,
        index: Int,
        operand: Expression,
        missing: List<DataType>,
    ) {
        val operator = invocation.resolution!!.operator
        if (operator.signature.operandTypes[index] is ChoiceType) return
        builder.reportWarning(
            "The call to $functionName resolves to ${operator.name}${operator.signature}, which " +
                "doesn't take ${missing.joinToString(", ")} of the argument's type " +
                "${operand.resultType}, so for those the argument is null. Cast the argument, or " +
                "add an overload for those types.",
            operand,
        )
    }
}
