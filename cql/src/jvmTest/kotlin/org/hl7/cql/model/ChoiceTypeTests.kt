package org.hl7.cql.model

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

internal class ChoiceTypeTests {
    @Test
    fun choiceTypeIsCompatible() {
        val first =
            ChoiceType(setOf(SimpleType("Period"), SimpleType("Interval"), SimpleType("DateTime")))

        val second = ChoiceType(setOf(SimpleType("Period"), SimpleType("DateTime")))

        Assertions.assertTrue(first.isCompatibleWith(second))
        Assertions.assertTrue(second.isCompatibleWith(first))

        Assertions.assertTrue(first.isSuperSetOf(second))
        Assertions.assertFalse(first.isSubSetOf(second))
        Assertions.assertTrue(second.isSubSetOf(first))
        Assertions.assertFalse(second.isSuperSetOf(first))
    }

    @Test
    fun choiceTypeIsNotCompatible() {
        val first =
            ChoiceType(setOf(SimpleType("Period"), SimpleType("Interval"), SimpleType("DateTime")))

        val second = ChoiceType(setOf(SimpleType("Integer"), SimpleType("String")))

        Assertions.assertFalse(first.isCompatibleWith(second))
        Assertions.assertFalse(second.isCompatibleWith(first))
        Assertions.assertFalse(first.isSubSetOf(second))
        Assertions.assertFalse(first.isSuperSetOf(second))
    }

    @Test
    fun choiceOfSubtypesIsASubtype() {
        val resource = ClassType("Resource")
        val condition = ClassType("Condition", baseType = resource)
        val conditionA = ClassType("ConditionA", baseType = condition)
        val conditionB = ClassType("ConditionB", baseType = condition)
        val allergy = ClassType("AllergyIntolerance", baseType = resource)

        val conditions = ChoiceType(setOf(conditionA, conditionB))
        Assertions.assertTrue(conditions.isSubTypeOf(condition))
        Assertions.assertTrue(conditions.isSubTypeOf(resource))
        Assertions.assertTrue(condition.isSuperTypeOf(conditions))
        Assertions.assertTrue(DataType.ANY.isSuperTypeOf(conditions))

        val mixed = ChoiceType(setOf(conditionA, allergy))
        Assertions.assertFalse(mixed.isSubTypeOf(condition))
        Assertions.assertFalse(condition.isSuperTypeOf(mixed))
        Assertions.assertTrue(mixed.isSubTypeOf(resource))

        // Between choices, subtyping is unchanged
        Assertions.assertFalse(conditions.isSubTypeOf(ChoiceType(setOf(condition, allergy))))
        Assertions.assertFalse(conditions.isSuperTypeOf(conditionA))
    }
}
