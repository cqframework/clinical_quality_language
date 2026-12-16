package org.cqframework.cql.cql2elm.model

import kotlin.jvm.JvmStatic
import org.hl7.cql.model.ChoiceType
import org.hl7.cql.model.DataType
import org.hl7.cql.model.IntervalType
import org.hl7.cql.model.ListType

@Suppress("TooManyFunctions")
class ConversionMap {
    @Suppress("MagicNumber")
    enum class TypePrecedenceScore(val score: Int) {
        Simple(1),
        Tuple(2),
        Class(3),
        Interval(4),
        List(5),
        Choice(6),
        Other(7),
    }

    @Suppress("MagicNumber")
    enum class ConversionScore(val score: Int) {
        ExactMatch(0),
        SubType(1),
        Compatible(2),
        Cast(3),
        SimpleConversion(4),
        ComplexConversion(5),
        IntervalPromotion(6),
        ListDemotion(7),
        IntervalDemotion(8),
        ListPromotion(9),
    }

    private val map: MutableMap<DataType, MutableList<Conversion.OperatorConversion>> = HashMap()
    val genericConversions: MutableList<Conversion.OperatorConversion> = ArrayList()
    var isListDemotionEnabled: Boolean = true
    var isListPromotionEnabled: Boolean = true
    var isIntervalDemotionEnabled: Boolean = false
    var isIntervalPromotionEnabled: Boolean = false

    /**
     * Whether a type of a choice that is a subtype of the target converts to it with a cast, so
     * that an overload taking a supertype of some of a choice's types competes for the call. This
     * is part of choice dispatch, at compatibility level 2.0 (#1872, FHIR-60112), so it is off
     * before 2.0 and with DisableChoiceDispatch, where calls resolve as CQL 1.5.3 specifies.
     */
    var isChoiceSubtypeCastEnabled: Boolean = false

    private fun hasConversion(
        conversion: Conversion.OperatorConversion,
        conversions: List<Conversion.OperatorConversion>,
    ): Boolean {
        return conversions.any { it.toType == conversion.toType }
    }

    fun getConversionOperator(fromType: DataType, toType: DataType): Operator? {
        return getConversions(fromType).firstOrNull { it.toType == toType }?.operator
    }

    fun add(conversion: Conversion.OperatorConversion) {
        // NOTE: The conversion map supports generic conversions, however, they turned out to be
        // quite expensive computationally, so we introduced list promotion and demotion instead.
        // Generic conversions could still be potentially useful, so I left the code, but it's
        // never used because the generic conversions are not added in the SystemLibraryHelper.
        if (conversion.isGeneric) {
            val conversions = genericConversions
            check(!hasConversion(conversion, conversions)) {
                "Conversion from ${conversion.fromType} to ${conversion.toType} is already defined."
            }

            conversions.add(conversion)
        } else {
            val conversions = getConversions(conversion.fromType)
            check(!hasConversion(conversion, conversions)) {
                "Conversion from ${conversion.fromType} to ${conversion.toType} is already defined."
            }

            conversions.add(conversion)
        }
    }

    fun getConversions(fromType: DataType): MutableList<Conversion.OperatorConversion> {
        return map.getOrPut(fromType) { ArrayList() }
    }

    /*
    Returns conversions for the given type, or any supertype, recursively
     */
    private fun getAllConversions(fromType: DataType?): List<Conversion.OperatorConversion> {
        val conversions: MutableList<Conversion.OperatorConversion> = ArrayList()
        var currentType = fromType
        while (currentType != null && currentType != DataType.ANY) {
            conversions.addAll(getConversions(currentType))
            currentType = currentType.baseType
        }
        return conversions
    }

    private fun findCompatibleConversion(fromType: DataType, toType: DataType): Conversion? {
        if (fromType.isCompatibleWith(toType)) {
            return Conversion.Cast(fromType, toType)
        }

        return null
    }

    private fun findChoiceConversion(
        fromType: ChoiceType,
        toType: DataType,
        allowPromotionAndDemotion: Boolean,
        operatorMap: OperatorMap,
    ): Conversion? {
        // A type that is a subtype of the target needs only a cast (#1872)
        val matches =
            fromType.types.mapNotNull { choice ->
                if (
                    isChoiceSubtypeCastEnabled &&
                        toType !is ChoiceType &&
                        choice.isSubTypeOf(toType)
                ) {
                    Conversion.Cast(choice, toType)
                } else {
                    findConversion(choice, toType, true, allowPromotionAndDemotion, operatorMap)
                }
            }

        if (matches.isEmpty()) return null

        return Conversion.ChoiceNarrowingCast(fromType, toType, matches.first(), matches.drop(1))
    }

    private fun findTargetChoiceConversion(
        fromType: DataType,
        toType: ChoiceType,
        allowPromotionAndDemotion: Boolean,
        operatorMap: OperatorMap,
    ): Conversion? {
        for (choice in toType.types) {
            findConversion(fromType, choice, true, allowPromotionAndDemotion, operatorMap)?.let {
                return Conversion.ChoiceWideningCast(fromType, toType, it)
            }
        }

        return null
    }

    private fun findListConversion(
        fromType: ListType,
        toType: ListType,
        operatorMap: OperatorMap,
    ): Conversion? {
        return findConversion(
                fromType.elementType,
                toType.elementType,
                isImplicit = true,
                allowPromotionAndDemotion = false,
                operatorMap = operatorMap,
            )
            ?.let { Conversion.ListConversion(fromType, toType, it) }
    }

    private fun findIntervalConversion(
        fromType: IntervalType,
        toType: IntervalType,
        operatorMap: OperatorMap,
    ): Conversion? {
        return findConversion(
                fromType.pointType,
                toType.pointType,
                isImplicit = true,
                allowPromotionAndDemotion = false,
                operatorMap = operatorMap,
            )
            ?.let { Conversion.IntervalConversion(fromType, toType, it) }
    }

    private fun findListDemotion(
        fromType: ListType,
        toType: DataType,
        operatorMap: OperatorMap,
    ): Conversion? {
        val elementType = fromType.elementType
        return if (elementType.isSubTypeOf(toType)) {
            Conversion.ListDemotion(fromType, toType, null)
        } else {
            findConversion(
                    elementType,
                    toType,
                    isImplicit = true,
                    allowPromotionAndDemotion = false,
                    operatorMap = operatorMap,
                )
                ?.let { Conversion.ListDemotion(fromType, toType, it) }
        }
    }

    private fun findListPromotion(
        fromType: DataType,
        toType: ListType,
        operatorMap: OperatorMap,
    ): Conversion? {
        return if (fromType.isSubTypeOf(toType.elementType)) {
            Conversion.ListPromotion(fromType, toType, null)
        } else {
            findConversion(
                    fromType,
                    toType.elementType,
                    isImplicit = true,
                    allowPromotionAndDemotion = false,
                    operatorMap = operatorMap,
                )
                ?.let { Conversion.ListPromotion(fromType, toType, it) }
        }
    }

    private fun findIntervalDemotion(
        fromType: IntervalType,
        toType: DataType,
        operatorMap: OperatorMap,
    ): Conversion? {
        val pointType = fromType.pointType
        return if (pointType.isSubTypeOf(toType)) {
            Conversion.IntervalDemotion(fromType, toType, null)
        } else {
            findConversion(
                    pointType,
                    toType,
                    isImplicit = true,
                    allowPromotionAndDemotion = false,
                    operatorMap = operatorMap,
                )
                ?.let { Conversion.IntervalDemotion(fromType, toType, it) }
        }
    }

    private fun findIntervalPromotion(
        fromType: DataType,
        toType: IntervalType,
        operatorMap: OperatorMap,
    ): Conversion? {
        return if (fromType.isSubTypeOf(toType.pointType)) {
            Conversion.IntervalPromotion(fromType, toType, null)
        } else {
            findConversion(
                    fromType,
                    toType.pointType,
                    isImplicit = true,
                    allowPromotionAndDemotion = false,
                    operatorMap = operatorMap,
                )
                ?.let { Conversion.IntervalPromotion(fromType, toType, it) }
        }
    }

    @Suppress("UnusedParameter")
    private fun ensureGenericConversionInstantiated(
        fromType: DataType,
        toType: DataType,
        isImplicit: Boolean,
        operatorMap: OperatorMap,
    ): Boolean {
        var operatorsInstantiated = false
        for (c in genericConversions) {
            // instantiate the generic...
            val instantiationResult =
                (c.operator as GenericOperator).instantiate(
                    Signature(fromType),
                    operatorMap,
                    this,
                    false,
                )
            val operator = instantiationResult.operator
            if (operator != null && !operatorMap.containsOperator(operator)) {
                operatorMap.addOperator(operator)
                val conversion = Conversion.OperatorConversion(operator, true)
                this.add(conversion)
                operatorsInstantiated = true
            }
        }

        return operatorsInstantiated
    }

    @Suppress("NestedBlockDepth", "ComplexCondition")
    private fun internalFindConversion(
        fromType: DataType,
        toType: DataType,
        isImplicit: Boolean,
    ): Conversion? {
        var result: Conversion? = null
        var score = Int.MAX_VALUE
        for (conversion in getAllConversions(fromType)) {
            if (
                (!isImplicit || conversion.isImplicit) &&
                    (conversion.toType.isSuperTypeOf(toType) || conversion.toType.isGeneric)
            ) {
                // Lower score is better. If the conversion matches the target type exactly,
                // the score is 0.
                // If the conversion is generic, the score is 1 (because that will be
                // instantiated to an exact
                // match)
                // If the conversion is a super type, it should only be used if an exact match
                // cannot be found.
                // If the score is equal to an existing, it indicates a duplicate conversion
                val newScore =
                    ((if (conversion.fromType == fromType) 0
                    else (if (conversion.fromType.isGeneric) 1 else 2)) +
                        (if (conversion.toType == toType) 0
                        else (if (conversion.toType.isGeneric) 1 else 2)))
                if (newScore < score) {
                    result = conversion
                    score = newScore
                } else
                    require(newScore != score) {
                        // ERROR
                        "Ambiguous implicit conversion from $fromType to ${result!!.toType} or ${conversion.toType}."
                    }
            }
        }

        return result
    }

    @Suppress("CyclomaticComplexMethod")
    fun findConversion(
        fromType: DataType,
        toType: DataType,
        isImplicit: Boolean,
        allowPromotionAndDemotion: Boolean,
        operatorMap: OperatorMap,
    ): Conversion? {
        var result =
            findCompatibleConversion(fromType, toType)
                ?: internalFindConversion(fromType, toType, isImplicit)

        if (
            result == null &&
                ensureGenericConversionInstantiated(fromType, toType, isImplicit, operatorMap)
        ) {
            result = internalFindConversion(fromType, toType, isImplicit)
        }

        if (result == null) {
            // NOTE: FHIRPath Implicit conversion from list to singleton
            // If the fromType is a list and the target type is a singleton (potentially with a
            // compatible conversion),
            // Convert by invoking a singleton
            result =
                when {
                    fromType is ListType &&
                        toType !is ListType &&
                        (allowPromotionAndDemotion || isListDemotionEnabled) ->
                        findListDemotion(fromType, toType, operatorMap)
                    fromType !is ListType &&
                        toType is ListType &&
                        (allowPromotionAndDemotion || isListPromotionEnabled) ->
                        findListPromotion(fromType, toType, operatorMap)
                    fromType is IntervalType &&
                        toType !is IntervalType &&
                        (allowPromotionAndDemotion || isIntervalDemotionEnabled) ->
                        findIntervalDemotion(fromType, toType, operatorMap)
                    fromType !is IntervalType &&
                        toType is IntervalType &&
                        (allowPromotionAndDemotion || isIntervalPromotionEnabled) ->
                        findIntervalPromotion(fromType, toType, operatorMap)

                    // If the fromType is a choice, attempt to find a conversion from one of the
                    // choice
                    // types
                    fromType is ChoiceType ->
                        findChoiceConversion(
                            fromType,
                            toType,
                            allowPromotionAndDemotion,
                            operatorMap,
                        )

                    // If the target type is a choice,
                    // attempt to find a conversion to
                    // one of the choice types
                    fromType !is ChoiceType && toType is ChoiceType ->
                        findTargetChoiceConversion(
                            fromType,
                            toType,
                            allowPromotionAndDemotion,
                            operatorMap,
                        )

                    // If both types are lists,
                    // attempt to find a conversion between the element
                    // types
                    fromType is ListType && toType is ListType ->
                        findListConversion(fromType, toType, operatorMap)

                    // If both types are intervals, attempt to find a conversion between the point
                    // types
                    fromType is IntervalType && toType is IntervalType ->
                        findIntervalConversion(fromType, toType, operatorMap)
                    else -> null
                }
        }

        return result
    }

    companion object {
        @JvmStatic
        fun getTypePrecedenceScore(operand: DataType): Int {
            return when (operand::class.simpleName) {
                "SimpleType" -> TypePrecedenceScore.Simple.score
                "TupleType" -> TypePrecedenceScore.Tuple.score
                "ClassType" -> TypePrecedenceScore.Class.score
                "IntervalType" -> TypePrecedenceScore.Interval.score
                "ListType" -> TypePrecedenceScore.List.score
                "ChoiceType" -> TypePrecedenceScore.Choice.score
                else -> TypePrecedenceScore.Other.score
            }
        }

        fun getConversionScore(
            callOperand: DataType,
            operand: DataType,
            conversion: Conversion?,
        ): Int {
            return when {
                operand == callOperand -> ConversionScore.ExactMatch.score
                operand.isSuperTypeOf(callOperand) -> ConversionScore.SubType.score
                callOperand.isCompatibleWith(operand) -> ConversionScore.Compatible.score
                conversion != null -> conversion.score
                else ->
                    throw IllegalArgumentException(
                        "Could not determine conversion score for conversion"
                    )
            }
        }
    }
}
